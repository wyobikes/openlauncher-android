package xyz.dnadve.openlauncher.library

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Matching games to Steam, against a stand-in for Steam's servers. */
class SteamTest {
  @get:Rule val tmp = TemporaryFolder()
  private val server = MockWebServer()
  private lateinit var steam: Steam
  private lateinit var art: File

  @Before
  fun start() {
    server.start()
    art = tmp.newFolder("art")
    steam = Steam(OkHttpClient(), art, storeUrl = server.url("/store/"), apiUrl = server.url("/api/"), cdnUrl = server.url("/cdn/"))
  }

  @After fun stop() = server.close()

  private fun reply(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

  private fun reply(bytes: ByteArray) = server.enqueue(MockResponse.Builder().body(okio.Buffer().write(bytes)).build())

  private fun items(vararg games: Pair<Long, String>) =
    """{"total":${games.size},"items":[${games.joinToString(",") { """{"type":"app","name":"${it.second}","id":${it.first},"tiny_image":"x"}""" }}]}"""

  @Test
  fun cleansDownloadNames() {
    assertEquals("Hades", SteamTitles.cleanTitle("Hades [FitGirl Repack]"))
    assertEquals("Hollow Knight Silksong", SteamTitles.cleanTitle("Hollow-Knight-Silksong-SteamRIP.com"))
    assertEquals("Megabonk", SteamTitles.cleanTitle("Megabonk-SteamRIP.com"))
    assertEquals("Some Game", SteamTitles.cleanTitle("Some_Game_v1.2.3_Build_456"))
    assertEquals("Cool Game", SteamTitles.cleanTitle("Cool Game (v2.0) - [DODI Repack]"))
    // A name made only of noise is kept rather than turned into nothing.
    assertEquals("Setup", SteamTitles.cleanTitle(" Setup "))
  }

  @Test
  fun comparesTitlesLoosely() {
    assertTrue(SteamTitles.similarity("Hollow Knight Silksong", "Hollow Knight: Silksong") > 0.95)
    assertTrue(SteamTitles.similarity("Hades", "Hades II") < SteamTitles.similarity("Hades", "Hades"))
    assertTrue(SteamTitles.similarity("Megabonk", "MEGABONK") > 0.99)
    assertEquals(0.0, SteamTitles.similarity("", "Hades"), 0.0)
    assertTrue(SteamTitles.similarity("Hades", "Stardew Valley") < Steam.CONVINCING)
  }

  @Test
  fun searchKeepsGamesAndScoresThem() {
    reply("""{"items":[{"type":"app","name":"Hades II","id":1145350},{"type":"bundle","name":"Hades Bundle","id":7},{"type":"app","name":"Hades","id":1145360},{"name":"no id"}]}""")
    val found = steam.search(" Hades ")
    assertEquals(listOf(1145350L to "Hades II", 1145360L to "Hades"), found.map { it.appId to it.name })
    assertEquals(1.0, found[1].score, 0.0)
    val request = server.takeRequest()
    assertEquals("/store/api/storesearch/", request.url.encodedPath)
    assertEquals("Hades", request.url.queryParameter("term"))
    // An empty search asks nobody.
    assertEquals(emptyList<SteamResult>(), steam.search("  "))
    assertEquals(1, server.requestCount)
  }

  @Test
  fun searchSaysWhenSteamCannotBeAsked() {
    reply("busy", code = 503)
    assertEquals("Steam answered with HTTP 503", assertThrows(IOException::class.java) { steam.search("Hades") }.message)
    reply("<html>not json</html>")
    assertThrows(IOException::class.java) { steam.search("Hades") }
  }

  @Test
  fun guessesFromTheTitleAndStopsAtAGoodMatch() {
    reply(items(1145350L to "Hades II", 1145360L to "Hades"))
    val guess = steam.guess("Hades [FitGirl Repack]", "Hades-v1.38-Repack")
    assertEquals("Hades", guess.query)
    assertEquals(1145360L, guess.best?.appId)
    assertEquals("the folder's name is not searched for once the title matched", 1, server.requestCount)
  }

  @Test
  fun guessFallsBackToTheFolderName() {
    reply(items())
    reply(items(1030300L to "Hollow Knight: Silksong"))
    val guess = steam.guess("My favourite", "Hollow-Knight-Silksong-SteamRIP.com")
    assertEquals("Hollow Knight Silksong", guess.query)
    assertEquals(1030300L, guess.best?.appId)
  }

  @Test
  fun guessOffersNothingWhenNothingIsClose() {
    reply(items(413150L to "Stardew Valley"))
    val guess = steam.guess("Hades", "Hades")
    assertNull(guess.best)
    assertEquals("Hades", guess.query)
    // Steam being unreachable is an error, not "no such game".
    reply("down", code = 500)
    assertThrows(IOException::class.java) { steam.guess("Hades", "Hades") }
  }

  @Test
  fun findsTheCoverOfNewAndOldGames() {
    reply("""{"response":{"store_items":[{"appid":5,"assets":{"asset_url_format":"steam/apps/5/${'$'}{FILENAME}?t=99","library_capsule":"abc/library_capsule.jpg","library_capsule_2x":"abc/library_capsule_2x.jpg"}}]}}""")
    assertEquals(server.url("/cdn/steam/apps/5/abc/library_capsule_2x.jpg?t=99"), steam.coverUrl(5))
    assertTrue(server.takeRequest().url.queryParameter("input_json")!!.contains("\"appid\":5"))
    // No asset list (an old game, or the lookup failed): the classic fixed address.
    reply("""{"response":{}}""")
    assertEquals(server.url("/cdn/steam/apps/6/library_600x900_2x.jpg"), steam.coverUrl(6))
    reply("nope", code = 500)
    assertEquals(server.url("/cdn/steam/apps/7/library_600x900_2x.jpg"), steam.coverUrl(7))
  }

  @Test
  fun savesTheCoverAndReplacesAnOlderOne() {
    val first = ByteArray(2000) { 1 }
    val second = ByteArray(3000) { 2 }
    reply("""{"response":{}}""")
    reply(first)
    val saved = steam.fetchCover("game-1", 10)!!
    assertEquals(File(art, "game-1/portrait-10.jpg"), saved)
    assertArrayEquals(first, saved.readBytes())
    reply("""{"response":{}}""")
    reply(second)
    val changed = steam.fetchCover("game-1", 11)!!
    assertArrayEquals(second, changed.readBytes())
    assertEquals(listOf("portrait-11.jpg"), File(art, "game-1").list()!!.toList())
    steam.clearArt("game-1")
    assertFalse(File(art, "game-1").exists())
  }

  @Test
  fun aMissingCoverLeavesWhatWasThere() {
    reply("""{"response":{}}""")
    reply(ByteArray(2000))
    val saved = steam.fetchCover("game-1", 10)!!
    // Steam answers a missing image with 404, or sometimes with a tiny placeholder.
    reply("""{"response":{}}""")
    reply("gone", code = 404)
    assertNull(steam.fetchCover("game-1", 11))
    reply("""{"response":{}}""")
    reply(ByteArray(40))
    assertNull(steam.fetchCover("game-1", 11))
    assertTrue(saved.exists())
  }
}
