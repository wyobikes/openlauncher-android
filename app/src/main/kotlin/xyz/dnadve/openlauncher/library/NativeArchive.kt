package xyz.dnadve.openlauncher.library

import android.annotation.SuppressLint
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * A zip, 7z or RAR archive read with libarchive (BSD licence), through the small C bridge in
 * `native/archive-bridge`.
 *
 * libarchive reads an archive from front to back: ask for the [next] entry, then either read its
 * contents or ask for the one after.
 *
 * One reader belongs to one thread at a time.
 */
class NativeArchive private constructor(private var handle: Long) : Closeable {
  data class Entry(val name: String, val size: Long, val isDirectory: Boolean, val isEncrypted: Boolean)

  /** Moves to the next entry; null at the end of the archive. */
  @Synchronized
  fun next(): Entry? {
    check(handle != 0L) { "archive is closed" }
    when (nativeNext(handle)) {
      0 -> return null
      1 -> {
        val flags = nativeEntryFlags(handle)
        // Names are not always valid text; anything that is not becomes a replacement character.
        val name = nativeEntryName(handle)?.toString(Charsets.UTF_8).orEmpty().replace('\\', '/')
        return Entry(name, nativeEntrySize(handle), flags and FLAG_DIRECTORY != 0, flags and FLAG_ENCRYPTED != 0)
      }
      else -> throw IOException(lastError() ?: "This archive is damaged")
    }
  }

  /**
   * Copies the current entry's contents to [out] and returns the count. [onChunk] is called after
   * every piece written, so the caller can show progress or stop by throwing.
   */
  @Synchronized
  fun copyTo(out: OutputStream, onChunk: () -> Unit = {}): Long {
    check(handle != 0L) { "archive is closed" }
    val buffer = ByteArray(256 * 1024)
    var total = 0L
    while (true) {
      val read = nativeRead(handle, buffer, buffer.size)
      if (read == 0) return total
      if (read < 0) throw IOException(lastError() ?: "This archive is damaged")
      total += read
      out.write(buffer, 0, read)
      onChunk()
    }
  }

  /** How much of the archive file (all volumes together) has been read so far. */
  @Synchronized fun bytesRead(): Long = if (handle != 0L) nativeBytesRead(handle) else 0

  /** Whether the archive says it holds password-protected content. Reliable once [next] has been called. */
  @Synchronized fun hasEncryptedEntries(): Boolean = handle != 0L && nativeHasEncryptedEntries(handle) == 1

  private fun lastError(): String? = nativeError(handle)?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }

  @Synchronized
  override fun close() {
    if (handle != 0L) nativeClose(handle)
    handle = 0L
  }

  companion object {
    private const val FLAG_DIRECTORY = 1
    private const val FLAG_ENCRYPTED = 2

    /** Whether the native library is there for this device's processor. */
    val available: Boolean by lazy { runCatching { loadBridge() }.isSuccess }

    /** The libarchive release in use, for the diagnostic log. */
    val version: String?
      get() = if (available) nativeVersion()?.toString(Charsets.UTF_8) else null

    // Loading by path happens only in tests on a computer, which point at a build of the bridge
    // for that computer. On a phone the property is never set and the app's own library is used.
    @SuppressLint("UnsafeDynamicallyLoadedCode")
    private fun loadBridge() {
      val path = System.getProperty("archive.bridge")
      if (path != null) System.load(path) else System.loadLibrary("archive_bridge")
    }

    /** Opens one archive, or every volume of a multi-part archive given in order. */
    fun open(volumes: List<File>): NativeArchive {
      require(volumes.isNotEmpty())
      if (!available) throw IOException("Archive support is not available on this device")
      val handle = nativeOpen(Array(volumes.size) { volumes[it].path.toByteArray(Charsets.UTF_8) })
      if (handle == 0L) throw IOException("This is not a zip, 7z or RAR archive the app can read")
      return NativeArchive(handle)
    }

    fun open(file: File): NativeArchive = open(listOf(file))

    @JvmStatic private external fun nativeOpen(paths: Array<ByteArray>): Long

    @JvmStatic private external fun nativeBytesRead(handle: Long): Long

    @JvmStatic private external fun nativeNext(handle: Long): Int

    @JvmStatic private external fun nativeEntryName(handle: Long): ByteArray?

    @JvmStatic private external fun nativeEntrySize(handle: Long): Long

    @JvmStatic private external fun nativeEntryFlags(handle: Long): Int

    @JvmStatic private external fun nativeHasEncryptedEntries(handle: Long): Int

    @JvmStatic private external fun nativeRead(handle: Long, buffer: ByteArray, length: Int): Int

    @JvmStatic private external fun nativeError(handle: Long): ByteArray?

    @JvmStatic private external fun nativeClose(handle: Long)

    @JvmStatic private external fun nativeVersion(): ByteArray?
  }
}
