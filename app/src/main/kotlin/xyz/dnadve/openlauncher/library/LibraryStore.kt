package xyz.dnadve.openlauncher.library

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** A game in the library. The fields mirror the desktop launcher's `Game` where they apply. */
@Serializable
data class Game(
  val id: String = UUID.randomUUID().toString(),
  val title: String,
  /** The folder the game lives in: a path under the app's games folder, or a document tree URI the user picked. */
  val folder: String,
  /** The executable to run, relative to [folder]; empty until the user picks one. */
  val exe: String = "",
  /** Steam app id when the game has been matched, for artwork and save locations. */
  val steamAppId: Long? = null,
  /** The game's 600×900 cover from Steam, as a file the app has saved; null until the game is matched. */
  val cover: String? = null,
  /** Steam-style launch options, such as `DXVK_HUD=fps %command% -windowed`; see [LaunchOptions]. */
  val launchOptions: String = "",
  /**
   * Which GPU driver the game uses: [DEVICE_DRIVER] for the device's own, anything else for the
   * usual choice, which is Turnip where the device can use it.
   */
  val gpuDriver: String = "",
  val addedAt: Long = System.currentTimeMillis(),
  val lastPlayedAt: Long? = null,
)

/** The value of [Game.gpuDriver] that keeps a game on the driver the device's maker installed. */
const val DEVICE_DRIVER = "device"

/** The library, saved as one JSON file. Small enough to rewrite whole on every change. */
class LibraryStore(private val file: File) {
  private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

  private val _games = MutableStateFlow(load())
  val games: StateFlow<List<Game>> = _games

  fun add(game: Game) = update { it + game }

  fun remove(id: String) = update { games -> games.filterNot { it.id == id } }

  fun replace(game: Game) = update { games -> games.map { if (it.id == game.id) game else it } }

  @Synchronized
  private fun update(change: (List<Game>) -> List<Game>) {
    val next = change(_games.value).sortedBy { it.title.lowercase() }
    _games.value = next
    file.parentFile?.mkdirs()
    val temp = File(file.path + ".tmp")
    temp.writeText(json.encodeToString(next))
    if (!temp.renameTo(file)) {
      file.writeText(json.encodeToString(next))
      temp.delete()
    }
  }

  private fun load(): List<Game> =
    runCatching { if (file.exists()) json.decodeFromString<List<Game>>(file.readText()) else emptyList() }
      .getOrDefault(emptyList())
      .sortedBy { it.title.lowercase() }
}
