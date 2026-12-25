package xyz.dnadve.openlauncher.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/** Library overrides found from a game's files are added to, never in place of, what the player set. */
class DllOverridesTest {
  @Test
  fun addsToNothing() {
    assertEquals("winhttp=n,b;version=n,b", GameSession.mergeDllOverrides(linkedMapOf("winhttp" to "n,b", "version" to "n,b"), null))
    assertEquals("winhttp=n,b", GameSession.mergeDllOverrides(mapOf("winhttp" to "n,b"), "  "))
  }

  @Test
  fun keepsWhatThePlayerSetAndTheirChoiceForTheSameLibrary() {
    assertEquals("icu=d;winhttp=n,b", GameSession.mergeDllOverrides(mapOf("winhttp" to "n,b"), "icu=d"))
    // The player disabled it on purpose; a mod loader in the folder does not undo that.
    assertEquals("WinHTTP=d", GameSession.mergeDllOverrides(mapOf("winhttp" to "n,b"), "WinHTTP=d"))
    // Wine's form allows several names for one setting, and quotes around the lot.
    assertEquals("d3d11,dxgi=b;version=n,b", GameSession.mergeDllOverrides(mapOf("dxgi" to "n,b", "version" to "n,b"), "\"d3d11,dxgi=b\""))
  }
}
