package xyz.dnadve.openlauncher.runtime

import xyz.dnadve.openlauncher.diagnostics.DiagnosticLog
import xyz.dnadve.openlauncher.download.Downloader
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** One file of the game runtime: what it is, where it is downloaded from, and what it must contain. */
data class RuntimeFile(
  /** The name the file is kept under. */
  val name: String,
  /** Where it is downloaded from. */
  val url: String,
  /** What it is, in a few words, for the Runtime page. */
  val label: String,
  val size: Long,
  /** The SHA-256 of the genuine file, in lower-case hex. A download that does not match is thrown away. */
  val sha256: String,
)

/**
 * Fetches the runtime's files into one folder and makes sure each is exactly the file that was
 * pinned: a file counts as present only once its SHA-256 has been checked, which is remembered in
 * a small marker beside it so a 180 MB file is not re-read on every start.
 */
class RuntimeFiles(private val dir: File, private val downloader: Downloader) {

  fun file(entry: RuntimeFile): File = File(dir, entry.name)

  private fun marker(entry: RuntimeFile) = File(dir, entry.name + ".ok")

  /** Whether [entry] has been downloaded and found genuine. */
  fun isReady(entry: RuntimeFile): Boolean {
    val file = file(entry)
    return file.length() == entry.size && runCatching { marker(entry).readText() }.getOrNull() == entry.sha256
  }

  /**
   * Makes [entry] present, downloading it if needed (an interrupted download carries on where it
   * stopped). Blocking; call from an IO thread. Throws [IOException] with a message meant for the
   * user when the file cannot be fetched or is not the pinned one.
   */
  fun fetch(entry: RuntimeFile, isCancelled: () -> Boolean = { false }, onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }): File {
    val file = file(entry)
    if (isReady(entry)) return file
    marker(entry).delete()
    // A complete file with no marker may be a copy the user put there by hand: check it before downloading again.
    if (file.length() != entry.size || sha256(file) != entry.sha256) {
      file.delete()
      try {
        downloader.download(entry.url, file, isCancelled = isCancelled) { done, _ -> onProgress(done, entry.size) }
      } catch (e: IOException) {
        throw IOException("${entry.label} could not be downloaded: ${e.message}", e)
      }
      val actual = sha256(file)
      if (actual != entry.sha256) {
        DiagnosticLog.log("runtime", "${entry.name}: expected sha256 ${entry.sha256}, got $actual (${file.length()} bytes)")
        file.delete()
        throw IOException("${entry.label} did not match its checksum after downloading, so it was deleted. Try again.")
      }
    }
    marker(entry).writeText(entry.sha256)
    onProgress(entry.size, entry.size)
    return file
  }

  /** Deletes [entry] once it has been unpacked and is no longer needed. */
  fun discard(entry: RuntimeFile) {
    file(entry).delete()
    marker(entry).delete()
  }

  companion object {
    fun sha256(file: File): String {
      val digest = MessageDigest.getInstance("SHA-256")
      file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
          val read = input.read(buffer)
          if (read < 0) break
          digest.update(buffer, 0, read)
        }
      }
      return digest.digest().joinToString("") { "%02x".format(it) }
    }
  }
}
