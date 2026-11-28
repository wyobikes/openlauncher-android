package xyz.dnadve.openlauncher.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ExeScannerTest {
  @get:Rule val tmp = TemporaryFolder()

  private fun file(root: File, path: String, size: Int = 10) = File(root, path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(size)) }

  @Test
  fun putsTheGameFirstAndHelpersLast() {
    val root = tmp.newFolder("Cool Game")
    file(root, "unins000.exe", 3_000_000)
    file(root, "CoolGame.exe", 2_000_000)
    file(root, "Engine/Binaries/Win64/CoolGame-Win64-Shipping.exe", 4_000_000)
    file(root, "CrashReporter.exe")
    file(root, "_CommonRedist/vcredist/vc_redist.x64.exe")
    file(root, "notes.txt")
    val found = ExeScanner.find(root)
    // An Unreal game's real program is the "Shipping" one; the small one beside the folder only starts it.
    assertEquals(listOf("Engine/Binaries/Win64/CoolGame-Win64-Shipping.exe", "CoolGame.exe"), found.take(2).map { it.path })
    assertEquals(
      setOf("CoolGame.exe", "Engine/Binaries/Win64/CoolGame-Win64-Shipping.exe", "CrashReporter.exe", "unins000.exe"),
      found.map { it.path }.toSet(),
    )
    assertTrue("helpers come after anything that could be the game", found.takeLast(2).all { it.score < 0 })
    assertFalse(found.any { it.installer })
  }

  @Test
  fun marksAnInstallerButStillOffersIt() {
    val root = tmp.newFolder("setup_cool_game")
    file(root, "setup_cool_game.exe")
    val only = ExeScanner.find(root).single()
    assertTrue(only.installer)
    assertFalse("an uninstaller is not an installer", ExeScanner.score("uninstall.exe", "Game", 0).second)
  }

  @Test
  fun anEmptyOrMissingFolderHasNothing() {
    assertEquals(emptyList<ExeCandidate>(), ExeScanner.find(tmp.newFolder("empty")))
    assertEquals(emptyList<ExeCandidate>(), ExeScanner.find(File(tmp.root, "missing")))
  }
}
