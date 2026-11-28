package xyz.dnadve.openlauncher.library

import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * Recognising archives and unpacking them into the games folder. The rules match the desktop
 * launcher's `extract.rs`, so the same download ends up as the same folder on both.
 */
object Archives {
  private val extensions = listOf(".zip", ".7z", ".rar")

  /** One volume of a multi-part archive: the name the parts share (lower case) and this part's number. */
  data class Volume(val base: String, val index: Int)

  /** Recognises `game.part2.rar`, `game.7z.003`, `game.zip.001` and the old `game.r00`. */
  fun volumeInfo(file: File): Volume? {
    val name = file.name.lowercase()
    if (name.endsWith(".rar")) {
      val stem = name.removeSuffix(".rar")
      val at = stem.lastIndexOf(".part")
      if (at >= 0) {
        val digits = stem.substring(at + 5)
        if (digits.isNotEmpty() && digits.all { it in '0'..'9' }) return digits.toIntOrNull()?.let { Volume(stem.substring(0, at), it) }
      }
    }
    val dot = name.lastIndexOf('.')
    if (dot < 0) return null
    val ext = name.substring(dot + 1)
    if (ext.length != 3) return null
    if (ext.all { it in '0'..'9' }) return Volume(name.substring(0, dot), ext.toInt())
    // Old-style sets: name.rar is the first volume, then name.r00, name.r01 and so on.
    if (ext[0] == 'r' && ext.drop(1).all { it in '0'..'9' }) return Volume(name.substring(0, dot), ext.drop(1).toInt() + 2)
    return null
  }

  fun isMultiVolume(file: File): Boolean {
    if (volumeInfo(file) != null) return true
    // game.rar with game.r00 beside it is the first volume of an old-style set.
    val name = file.name
    return name.endsWith(".rar", ignoreCase = true) &&
      file.parentFile?.list()?.any { it.equals(name.dropLast(4) + ".r00", ignoreCase = true) } == true
  }

  /** Whether [file] is something to unpack, judged by its name and, failing that, by its first bytes. */
  fun isArchive(file: File): Boolean {
    val name = file.name.lowercase()
    return extensions.any { name.endsWith(it) } || isMultiVolume(file) || hasArchiveStart(file)
  }

  /** Download links do not always carry a file name with an extension, so look at the contents too. */
  private fun hasArchiveStart(file: File): Boolean {
    val head = ByteArray(6)
    val length = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
    fun startsWith(vararg bytes: Int) = length >= bytes.size && bytes.indices.all { head[it] == bytes[it].toByte() }
    return startsWith(0x50, 0x4b, 0x03, 0x04) || startsWith(0x52, 0x61, 0x72, 0x21, 0x1a, 0x07) || startsWith(0x37, 0x7a, 0xbc, 0xaf, 0x27, 0x1c)
  }

  /** Every file beside [file] that belongs to the same multi-part archive, first volume first. */
  fun volumeSet(file: File): List<File> {
    val base = volumeInfo(file)?.base ?: file.name.lowercase().removeSuffix(".rar")
    val members =
      file.parentFile?.listFiles().orEmpty().mapNotNull { other ->
        val info = volumeInfo(other)
        when {
          info != null -> if (info.base == base) info.index to other else null
          other.name.lowercase() == "$base.rar" -> 1 to other
          else -> null
        }
      }
    return if (members.isEmpty()) listOf(file) else members.sortedBy { it.first }.map { it.second }
  }

  /** The folder name an archive should become: `Game.part1.rar` and `Game.7z.001` both give `Game`. */
  fun archiveStem(file: File): String {
    val name = file.name
    // The base is lower case; cut the real name to the same length to keep its capitals.
    val base = volumeInfo(file)?.let { name.take(it.base.length) } ?: name
    val extension = extensions.firstOrNull { base.endsWith(it, ignoreCase = true) } ?: return base
    return base.dropLast(extension.length)
  }

  /**
   * Where the archive entry called [name] goes under [dest], or null for an entry with no name.
   * An entry that tries to climb out of the folder with `..` is refused outright: an honest
   * archive never contains one.
   */
  internal fun target(dest: File, name: String): File? {
    val parts = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
    if (parts.any { it == ".." }) throw IOException("This archive tries to write outside its own folder, so it was not unpacked")
    return if (parts.isEmpty()) null else parts.fold(dest) { dir, part -> File(dir, part) }
  }

  /**
   * Unpacks [archive] (for a multi-part archive, any of its parts) into a new folder inside [root]
   * and returns that folder.
   *
   * If the archive holds exactly one top-level folder, that folder becomes the result, so
   * `Game.zip` containing `Game/…` ends up as `root/Game` and not `root/Game/Game`.
   *
   * [onProgress] is given how much of the archive has been read and how large it is.
   */
  fun extractInto(
    archive: File,
    root: File,
    isCancelled: () -> Boolean = { false },
    onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
  ): File {
    val volumes = if (isMultiVolume(archive)) volumeSet(archive) else listOf(archive)
    // Unpack into a hidden folder first, so a half-finished game never looks like a finished one.
    val staging = File(root, "$STAGING_PREFIX${UUID.randomUUID()}")
    if (!staging.mkdirs()) throw IOException("Could not create a folder in ${root.path}")
    try {
      try {
        unpack(volumes, staging, isCancelled, onProgress)
      } catch (e: IOException) {
        // libarchive words this several ways ("header is encrypted", "Passphrase required"…).
        if (Regex("encrypt|passphrase|password", RegexOption.IGNORE_CASE).containsMatchIn(e.message.orEmpty())) throw IOException(NEEDS_PASSWORD, e)
        throw e
      }
      val children = staging.listFiles().orEmpty()
      val single = children.singleOrNull()?.takeIf { it.isDirectory }
      val source = single ?: staging
      val result = unique(File(root, safeName(single?.name ?: archiveStem(volumes.first()))))
      if (!source.renameTo(result)) throw IOException("Could not move the unpacked files to ${result.path}")
      return result
    } finally {
      // Gone already when it was renamed; otherwise this removes what a failure left behind.
      staging.deleteRecursively()
    }
  }

  private fun unpack(volumes: List<File>, dest: File, isCancelled: () -> Boolean, onProgress: (Long, Long) -> Unit) {
    val total = volumes.sumOf { it.length() }
    var files = 0
    NativeArchive.open(volumes).use { reader ->
      var lastReport = 0L
      val tick = {
        if (isCancelled()) throw CancellationException("Extraction cancelled")
        val now = System.nanoTime()
        if (now - lastReport > 250_000_000) {
          lastReport = now
          onProgress(reader.bytesRead(), total)
        }
      }
      while (true) {
        val entry = reader.next() ?: break
        tick()
        val target = target(dest, entry.name) ?: continue
        if (entry.isEncrypted) throw IOException(NEEDS_PASSWORD)
        if (entry.isDirectory) {
          target.mkdirs()
          continue
        }
        target.parentFile?.mkdirs()
        try {
          target.outputStream().use { reader.copyTo(it, tick) }
        } catch (e: IOException) {
          if (reader.hasEncryptedEntries()) throw IOException(NEEDS_PASSWORD)
          if (Regex("ENOSPC|No space left").containsMatchIn(e.message.orEmpty())) throw IOException("The device ran out of space while unpacking", e)
          throw e
        }
        files++
      }
      if (files == 0 && reader.hasEncryptedEntries()) throw IOException(NEEDS_PASSWORD)
    }
    if (files == 0) throw IOException("This archive is empty")
    onProgress(total, total)
  }

  /** A name turned into something a file system accepts. */
  fun safeName(name: String): String =
    name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimEnd('.').take(120).ifEmpty { "Game" }

  /** [file], or `name (2)` and so on if that name is taken. */
  fun unique(file: File): File {
    if (!file.exists()) return file
    return generateSequence(2) { it + 1 }.map { File(file.parentFile, "${file.name} ($it)") }.first { !it.exists() }
  }

  private const val NEEDS_PASSWORD = "This archive is password-protected, which the app cannot open yet"

  /** Folders that start with this are extractions in progress (or what a crash left of one). */
  const val STAGING_PREFIX = ".extracting-"
}
