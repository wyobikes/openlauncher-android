package xyz.dnadve.openlauncher.runtime

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.dnadve.openlauncher.download.Downloader
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class RuntimeFilesTest {
  @get:Rule val tmp = TemporaryFolder()
  private val server = MockWebServer()
  private val payload = ByteArray(300_000) { (it % 251).toByte() }
  private lateinit var entry: RuntimeFile
  private lateinit var files: RuntimeFiles
  private lateinit var dir: File

  private fun hex(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

  private fun reply(bytes: ByteArray) = server.enqueue(MockResponse.Builder().body(okio.Buffer().write(bytes)).build())

  @Before
  fun start() {
    server.start()
    dir = tmp.newFolder("runtime")
    entry = RuntimeFile("rootfs.txz", server.url("/mirror/rootfs.txz").toString(), "The root filesystem", payload.size.toLong(), hex(payload))
    files = RuntimeFiles(dir, Downloader(OkHttpClient()))
  }

  @After fun stop() = server.close()

  @Test
  fun downloadsOnceAndRemembersThatTheFileIsGenuine() {
    reply(payload)
    assertFalse(files.isReady(entry))
    val progress = ArrayList<Pair<Long, Long>>()
    val file = files.fetch(entry) { done, total -> progress += done to total }
    assertArrayEquals(payload, file.readBytes())
    assertEquals("/mirror/rootfs.txz", server.takeRequest().url.encodedPath)
    assertEquals(entry.size to entry.size, progress.last())
    assertTrue(files.isReady(entry))
    // Asking again touches neither the network nor the file.
    files.fetch(entry)
    assertEquals(1, server.requestCount)
  }

  @Test
  fun throwsAwayADownloadThatIsNotTheFilePinned() {
    reply(ByteArray(payload.size) { 7 })
    val error = assertThrows(IOException::class.java) { files.fetch(entry) }
    assertTrue(error.message, "checksum" in error.message!!)
    assertFalse(files.file(entry).exists())
    assertFalse(files.isReady(entry))
  }

  @Test
  fun acceptsAGenuineFileCopiedInByHandWithoutDownloading() {
    files.file(entry).writeBytes(payload)
    assertFalse("not trusted until it has been checked", files.isReady(entry))
    files.fetch(entry)
    assertTrue(files.isReady(entry))
    assertEquals(0, server.requestCount)
  }

  @Test
  fun aFileChangedAfterwardsIsFetchedAgain() {
    reply(payload)
    files.fetch(entry)
    files.file(entry).writeBytes(ByteArray(10))
    assertFalse(files.isReady(entry))
    reply(payload)
    assertArrayEquals(payload, files.fetch(entry).readBytes())
  }

  @Test
  fun saysWhichFileCouldNotBeDownloaded() {
    server.enqueue(MockResponse.Builder().code(404).build())
    val error = assertThrows(IOException::class.java) { files.fetch(entry) }
    assertTrue(error.message, error.message!!.startsWith("The root filesystem could not be downloaded: HTTP 404"))
  }
}
