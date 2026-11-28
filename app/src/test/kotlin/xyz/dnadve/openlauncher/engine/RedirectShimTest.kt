package xyz.dnadve.openlauncher.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Runs a real program (`cat`) with the path redirector loaded, using the build of it for this
 * computer: a file asked for under Winlator's install path must be found in the folder
 * OL_IMAGEFS names. See native/redirect-shim/redirect.c.
 */
class RedirectShimTest {
  @get:Rule val tmp = TemporaryFolder()

  private val shim = File(System.getProperty("redirect.shim")!!)

  private fun cat(path: String, imageFs: File?): Pair<Int, String> {
    val process = ProcessBuilder("cat", path).redirectErrorStream(true)
    process.environment()["LD_PRELOAD"] = shim.path
    if (imageFs != null) process.environment()["OL_IMAGEFS"] = imageFs.path
    val started = process.start()
    val output = started.inputStream.bufferedReader().readText()
    return started.waitFor() to output
  }

  @Test
  fun sendsWinlatorPathsToTheRealFolder() {
    assertTrue("the redirector for this computer should have been built by the Gradle build", shim.isFile)
    val root = tmp.newFolder("imagefs")
    File(root, "usr/share").mkdirs()
    File(root, "usr/share/greeting").writeText("hello")
    assertEquals(0 to "hello", cat("/data/data/com.winlator/files/imagefs/usr/share/greeting", root))
    assertEquals(0 to "hello", cat("/data/data/com.winlator.cmod/files/imagefs/usr/share/greeting", root))
  }

  @Test
  fun leavesEverythingElseAlone() {
    val root = tmp.newFolder("imagefs")
    val plain = tmp.newFile("plain.txt").apply { writeText("plain") }
    assertEquals(0 to "plain", cat(plain.path, root))
    // A folder that only starts with the same letters is somebody else's.
    assertEquals(1, cat("/data/data/com.winlator/files/imagefsX/usr/share/greeting", root).first)
    assertEquals(1, cat("/data/data/com.winlatorX/files/imagefs/usr/share/greeting", root).first)
    // Without OL_IMAGEFS nothing is redirected, and nothing crashes.
    assertEquals(1, cat("/data/data/com.winlator/files/imagefs/usr/share/greeting", null).first)
  }
}
