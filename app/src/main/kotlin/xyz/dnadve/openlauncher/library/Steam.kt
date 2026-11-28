package xyz.dnadve.openlauncher.library

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/** One game from the Steam store search. */
data class SteamResult(
  val appId: Long,
  val name: String,
  /** How alike the name and the search text are, from 0 to 1. */
  val score: Double,
)

/** Which Steam game a library entry probably is. */
data class SteamGuess(
  /** The cleaned-up title that was searched for. */
  val query: String,
  /** The best result, when it is a convincing match. */
  val best: SteamResult?,
)

/**
 * Turning the name of a download into a game's title and comparing titles. The rules are the
 * desktop launcher's (`steam.rs`), so both editions recognise the same games.
 */
object SteamTitles {
  /** Words that show up in download names but are not part of the game's title. */
  private val junk =
    setOf(
      "repack", "repacks", "fitgirl", "dodi", "elamigos", "steamrip", "gog", "codex", "plaza", "skidrow", "tenoke", "empress", "flt", "rune",
      "razor1911", "goldberg", "portable", "multi", "multi2", "multi5", "multi10", "multi11", "multi12", "multi13", "update", "incl",
      "including", "dlc", "dlcs", "build", "setup", "x64", "x86", "win64", "win32", "windows", "pc", "rip", "cracked", "crack",
      "preinstalled", "pre-installed", "games", "torrent", "free", "download", "early", "access", "bonus", "ost",
    )

  private fun isVersion(token: String): Boolean {
    val rest = token.trimStart('v', 'V')
    return rest.isNotEmpty() &&
      rest.first() in '0'..'9' &&
      rest.all { it in '0'..'9' || it == '.' || it in 'a'..'z' } &&
      ('.' in rest || token.startsWith('v', ignoreCase = true))
  }

  /**
   * `Hollow-Knight-Silksong-SteamRIP.com` becomes `Hollow Knight Silksong`, `Hades [FitGirl Repack]`
   * becomes `Hades`, and `Some_Game_v1.2.3_Build_456` becomes `Some Game`.
   */
  fun cleanTitle(raw: String): String {
    // Drop anything in brackets.
    val outside = StringBuilder()
    var depth = 0
    for (c in raw) {
      when (c) {
        '[', '(', '{' -> depth++
        ']', ')', '}' -> depth = maxOf(depth - 1, 0)
        else -> if (depth == 0) outside.append(c)
      }
    }
    val words = ArrayList<String>()
    var skipNextNumber = false
    for (token in outside.split(Regex("[\\s\\-_+]+"))) {
      if (token.isEmpty()) continue
      val lower = token.lowercase()
      if (lower.endsWith(".com") || lower.endsWith(".net") || lower.endsWith(".org") || lower.startsWith("www.")) continue
      if (isVersion(token)) continue
      if (skipNextNumber && token.all { it in '0'..'9' || it == '.' }) {
        skipNextNumber = false
        continue
      }
      skipNextNumber = lower == "build" || lower == "update"
      if (lower in junk) continue
      words += token.replace('.', ' ')
    }
    val cleaned = words.joinToString(" ").trim().replace(Regex("\\s+"), " ")
    return cleaned.ifEmpty { raw.trim() }
  }

  private fun normalize(text: String) = text.lowercase().filter { it.isLetterOrDigit() }

  /** How alike two titles are, from 0 to 1: the share of letter pairs they have in common (Sørensen–Dice). */
  fun similarity(first: String, second: String): Double {
    val a = normalize(first)
    val b = normalize(second)
    if (a.isEmpty() || b.isEmpty()) return 0.0
    if (a == b) return 1.0
    val pairsA = a.zipWithNext()
    val pairsB = b.zipWithNext().toMutableList()
    if (pairsA.isEmpty() || pairsB.isEmpty()) return if (b in a || a in b) 0.5 else 0.0
    val total = pairsA.size + pairsB.size
    val shared = pairsA.count { pairsB.remove(it) }
    return 2.0 * shared / total
  }
}

/**
 * Identifies games on Steam and fetches their cover, using the store's public pages (no account
 * and no key). Nothing here needs the Steam client. Every function waits for the network, so
 * call them off the main thread.
 *
 * [storeUrl], [apiUrl] and [cdnUrl] are only ever changed by the tests.
 */
class Steam(
  private val client: OkHttpClient,
  private val artDir: File,
  private val storeUrl: HttpUrl = "https://store.steampowered.com/".toHttpUrl(),
  private val apiUrl: HttpUrl = "https://api.steampowered.com/".toHttpUrl(),
  private val cdnUrl: HttpUrl = "https://shared.akamai.steamstatic.com/store_item_assets/".toHttpUrl(),
) {
  private val json = Json { ignoreUnknownKeys = true }

  private fun get(url: HttpUrl): ByteArray =
    try {
      client.newCall(Request.Builder().url(url).build()).execute().use { response ->
        if (!response.isSuccessful) throw IOException("Steam answered with HTTP ${response.code}")
        response.body.bytes()
      }
    } catch (e: IOException) {
      throw if (e.message?.startsWith("Steam answered") == true) e else IOException("Couldn't reach Steam: ${e.message}", e)
    }

  private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull

  /** Games in the Steam store whose name matches [term], in the store's order. */
  fun search(term: String): List<SteamResult> {
    val query = term.trim()
    if (query.isEmpty()) return emptyList()
    val url = storeUrl.newBuilder().addPathSegments("api/storesearch/").addQueryParameter("term", query).addQueryParameter("l", "english").addQueryParameter("cc", "US").build()
    val items =
      runCatching { json.parseToJsonElement(get(url).decodeToString()).jsonObject["items"]?.jsonArray }.getOrElse {
        if (it is IOException) throw it else throw IOException("Steam's answer could not be read")
      }
    return items.orEmpty().mapNotNull { item ->
      val fields = item as? JsonObject ?: return@mapNotNull null
      // The search also returns bundles and soundtracks, which are not games.
      if ((fields["type"].text() ?: "app") != "app") return@mapNotNull null
      val name = fields["name"].text() ?: return@mapNotNull null
      val id = fields["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
      SteamResult(id, name, SteamTitles.similarity(query, name))
    }
  }

  /**
   * Guesses which Steam game is meant by a library entry called [title] in a folder called
   * [folderName]. The title is tried first; the folder's name only if that finds nothing convincing.
   */
  fun guess(title: String, folderName: String): SteamGuess {
    val queries = listOf(SteamTitles.cleanTitle(title), SteamTitles.cleanTitle(folderName)).filter { it.isNotEmpty() }.distinct()
    var bestQuery = queries.firstOrNull().orEmpty()
    var results = emptyList<SteamResult>()
    var lastError: IOException? = null
    for (query in queries) {
      val found = try { search(query) } catch (e: IOException) { lastError = e; emptyList() }
      val top = found.maxOfOrNull { it.score } ?: 0.0
      if (results.isEmpty() || top > (results.maxOfOrNull { it.score } ?: 0.0)) {
        bestQuery = query
        results = found
      }
      if (top >= 0.95) break
    }
    // "Steam has no such game" and "Steam could not be asked" are different things to tell the user.
    if (results.isEmpty()) lastError?.let { throw it }
    return SteamGuess(bestQuery, results.maxByOrNull { it.score }?.takeIf { it.score >= CONVINCING })
  }

  /**
   * The address of a game's 600×900 library cover. Newer games keep their artwork under hashed
   * file names that only the store's item list gives; older ones use the classic fixed path.
   */
  internal fun coverUrl(appId: Long): HttpUrl {
    val input = buildJsonObject {
      putJsonArray("ids") { add(buildJsonObject { put("appid", appId) }) }
      putJsonObject("context") {
        put("language", "english")
        put("country_code", "US")
      }
      putJsonObject("data_request") { put("include_assets", true) }
    }
    val assets =
      runCatching {
          val url = apiUrl.newBuilder().addPathSegments("IStoreBrowseService/GetItems/v1/").addQueryParameter("input_json", input.toString()).build()
          val item = json.parseToJsonElement(get(url).decodeToString()).jsonObject["response"]?.jsonObject?.get("store_items")?.jsonArray?.firstOrNull()
          item?.jsonObject?.get("assets") as? JsonObject
        }
        .getOrNull()
    val format = assets?.get("asset_url_format").text()
    val file = assets?.get("library_capsule_2x").text() ?: assets?.get("library_capsule").text()
    val path = if (format != null && file != null) format.replace("\${FILENAME}", file) else "steam/apps/$appId/library_600x900_2x.jpg"
    return cdnUrl.resolve(path) ?: cdnUrl
  }

  /** Downloads the cover of Steam game [appId] for library entry [gameId]. Returns the saved file, or null if Steam has none. */
  fun fetchCover(gameId: String, appId: Long): File? {
    val url = coverUrl(appId)
    val bytes = runCatching { get(url) }.getOrNull()?.takeIf { it.size >= 512 } ?: return null
    val dir = File(artDir, gameId)
    dir.deleteRecursively()
    if (!dir.mkdirs()) return null
    // The app id is in the name so that a changed match is a different file, and the card redraws.
    val file = File(dir, "portrait-$appId." + if (url.encodedPath.endsWith(".png")) "png" else "jpg")
    return runCatching { file.apply { writeBytes(bytes) } }.getOrNull()
  }

  /** Deletes the artwork kept for library entry [gameId]. */
  fun clearArt(gameId: String) {
    File(artDir, gameId).deleteRecursively()
  }

  companion object {
    /** A best result scoring below this is not offered as "Is this game …?". */
    const val CONVINCING = 0.45
  }
}
