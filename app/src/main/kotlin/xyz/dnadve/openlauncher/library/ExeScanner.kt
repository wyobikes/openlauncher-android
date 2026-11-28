package xyz.dnadve.openlauncher.library

import java.io.File

/** A Windows program found in a game's folder, with a guess at how likely it is to be the game. */
data class ExeCandidate(
  /** Path relative to the game's folder, with forward slashes. */
  val path: String,
  val size: Long,
  /** Looks like a setup program rather than the game itself. */
  val installer: Boolean,
  val score: Int,
)

/**
 * Finds the `.exe` files in a game's folder and puts the likeliest game first. The scoring is the
 * desktop launcher's (`library.rs`), so both editions suggest the same file.
 */
object ExeScanner {
  /** Folders that only ever hold helpers: runtimes, redistributables, Windows' own programs. */
  private val skipDirs =
    setOf(
      "_commonredist", "commonredist", "redist", "__redist", "redistributables", "directx", "dotnet", "vcredist", "support",
      "internet explorer", "windows nt", "windows media player", "common files", "microsoft.net", "programdata",
    )

  /** Words in a file name that mark a helper program, never the game. */
  private val junkWords =
    listOf(
      "unins", "uninstall", "redist", "vcredist", "vc_redist", "dxsetup", "dxwebsetup", "directx", "dotnet", "ndp", "crash", "report",
      "helper", "update", "updater", "physx", "ue4prereq", "ueprereq", "prereq", "easyanticheat", "eac", "battleye", "be_service",
      "cefprocess", "quicksfv", "7z", "unrar", "winrar", "notification", "overlay", "touchup", "dxsdk",
    )

  private fun looksLikeInstaller(stem: String) = listOf("setup", "install").any { it in stem } && "unins" !in stem

  private fun compact(text: String) = text.lowercase().filterNot { it == ' ' || it == '-' || it == '_' }

  internal fun score(relativePath: String, rootName: String, size: Long): Pair<Int, Boolean> {
    val stem = relativePath.substringAfterLast('/').substringBeforeLast('.').lowercase()
    val installer = looksLikeInstaller(stem)
    // The biggest program is usually the game.
    var score = (size / (1024 * 1024)).coerceAtMost(200).toInt()
    if (junkWords.any { it in stem }) score -= 300
    if (installer) score -= 50
    if ("launcher" in stem) score -= 20
    if (stem.endsWith("-win64-shipping") || stem.endsWith("_x64") || stem.endsWith("64")) score += 30
    val root = compact(rootName)
    val name = compact(stem)
    if (root.isNotEmpty() && name.isNotEmpty() && (name in root || root in name)) score += 60
    // Games keep their program near the top of the folder.
    score -= relativePath.count { it == '/' }.plus(1) * 4
    return score to installer
  }

  /** Looks through [root] for `.exe` files, best guesses first. Reads the disk, so call it off the main thread. */
  fun find(root: File): List<ExeCandidate> {
    val found = ArrayList<ExeCandidate>()
    val stack = ArrayDeque(listOf(root to 0))
    var visited = 0
    while (stack.isNotEmpty() && visited <= 50_000) {
      val (dir, depth) = stack.removeLast()
      for (file in dir.listFiles().orEmpty()) {
        if (++visited > 50_000) break
        val lower = file.name.lowercase()
        if (file.isDirectory) {
          if (depth < 8 && lower !in skipDirs) stack.addLast(file to depth + 1)
        } else if (lower.endsWith(".exe")) {
          val path = file.relativeTo(root).invariantSeparatorsPath
          val size = file.length()
          val (score, installer) = score(path, root.name, size)
          found += ExeCandidate(path, size, installer, score)
        }
      }
    }
    return found.sortedWith(compareByDescending<ExeCandidate> { it.score }.thenBy { it.path }).take(100)
  }
}
