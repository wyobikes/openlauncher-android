package xyz.dnadve.openlauncher.library

import xyz.dnadve.openlauncher.diagnostics.DiagnosticLog
import java.io.File

/**
 * Where games live, and how they get there.
 *
 * Games must be in the app's private storage to run. Shared storage (everything under
 * `/storage/emulated`, the app's own `Android/data` folder included) is served by an Android
 * system service, and on at least one Android 16 tablet that service crashes as soon as Wine
 * starts reading a game's folders through it; Android then kills every program using the storage,
 * the game among them. Private storage is an ordinary file system with nothing in between.
 *
 * Shared storage is still the only place a person can put files over USB, so its `games` folder
 * is kept as a drop folder: whatever is found there is moved into private storage.
 */
class GameStorage(private val gamesDir: File, private val dropDir: File, private val library: LibraryStore) {

  /**
   * Moves every game folder in the drop folder into private storage and points the library's
   * entries at the new place. Slow for a large game (it is a copy, then a delete), so call it off
   * the main thread. Returns how many folders were moved.
   */
  @Synchronized
  fun importDropped(): Int {
    val dropped = dropDir.listFiles { file -> file.isDirectory && !file.name.startsWith(".") }.orEmpty()
    var moved = 0
    for (folder in dropped) {
      val target = Archives.unique(File(gamesDir.apply { mkdirs() }, folder.name))
      // Copied under a hidden name first, so a half-copied game never looks like a whole one.
      val partial = File(gamesDir, Archives.STAGING_PREFIX + "move-" + folder.name)
      partial.deleteRecursively()
      val copied = runCatching { folder.copyRecursively(partial, overwrite = true) }.getOrDefault(false)
      if (!copied || !partial.renameTo(target)) {
        partial.deleteRecursively()
        DiagnosticLog.log("library", "could not move \"${folder.name}\" into private storage; ${DiagnosticLog.freeSpace(gamesDir)}")
        continue
      }
      library.games.value.filter { it.folder == folder.path }.forEach { library.replace(it.copy(folder = target.path)) }
      folder.deleteRecursively()
      moved++
      DiagnosticLog.log("library", "moved \"${folder.name}\" into private storage")
    }
    return moved
  }

  companion object {
    /** Whether [folder] is on shared storage, where a game cannot be run from. */
    fun isOnSharedStorage(folder: File): Boolean = folder.path.startsWith("/storage/") || folder.path.startsWith("/sdcard") || folder.path.startsWith("/mnt/")
  }
}
