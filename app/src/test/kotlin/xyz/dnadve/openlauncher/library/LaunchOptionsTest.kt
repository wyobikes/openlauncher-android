package xyz.dnadve.openlauncher.library

import org.junit.Assert.assertEquals
import org.junit.Test

class LaunchOptionsTest {
  @Test
  fun withoutTheCommandTokenEverythingGoesToTheGame() {
    val options = LaunchOptions.parse("  -windowed -screen-width 1280 ")
    assertEquals(listOf("-windowed", "-screen-width", "1280"), options.args)
    assertEquals(emptyMap<String, String>(), options.env)
    // Even something that looks like a variable: that is Steam's rule.
    assertEquals(listOf("DXVK_HUD=fps"), LaunchOptions.parse("DXVK_HUD=fps").args)
  }

  @Test
  fun variablesGoBeforeTheCommandAndArgumentsAfter() {
    val options = LaunchOptions.parse("DXVK_HUD=fps WINEDEBUG=-all %command% -dx11 -nolog")
    assertEquals(mapOf("DXVK_HUD" to "fps", "WINEDEBUG" to "-all"), options.env)
    assertEquals(listOf("-dx11", "-nolog"), options.args)
    assertEquals(emptyList<String>(), options.ignored)
  }

  @Test
  fun wrapperProgramsAreSetAsideNotPassedOn() {
    val options = LaunchOptions.parse("PROTON_LOG=1 mangohud gamemoderun %COMMAND% -windowed")
    assertEquals(mapOf("PROTON_LOG" to "1"), options.env)
    assertEquals(listOf("mangohud", "gamemoderun"), options.ignored)
    assertEquals(listOf("-windowed"), options.args)
  }

  @Test
  fun quotesKeepWordsTogether() {
    val options = LaunchOptions.parse("NAME=\"two words\" %command% -profile 'My Save' \"\" -x")
    assertEquals(mapOf("NAME" to "two words"), options.env)
    assertEquals(listOf("-profile", "My Save", "", "-x"), options.args)
  }

  @Test
  fun emptyOptionsAreNothing() {
    assertEquals(LaunchOptions(emptyMap(), emptyList(), emptyList()), LaunchOptions.parse("   "))
    assertEquals(LaunchOptions(emptyMap(), emptyList(), emptyList()), LaunchOptions.parse("%command%"))
  }
}
