package xyz.dnadve.openlauncher.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/** The game's screen is given the shape of the device's display, so the picture fills it. */
class ScreenSizeTest {
  @Test
  fun commonDisplayShapesGetTheStandardSizeGamesOffer() {
    assertEquals("1280x720", GameView.screenSizeFor(1920f / 1080f))
    assertEquals("1280x800", GameView.screenSizeFor(2560f / 1600f))
    // A tablet that is very nearly 16:10.
    assertEquals("1280x800", GameView.screenSizeFor(3040f / 1904f))
    assertEquals("1280x960", GameView.screenSizeFor(2048f / 1536f))
  }

  @Test
  fun otherShapesKeep720LinesAndAnEvenWidth() {
    // A tall phone held sideways.
    assertEquals("1600x720", GameView.screenSizeFor(2400f / 1080f))
    assertEquals("1728x720", GameView.screenSizeFor(2.4f))
    // Nothing absurd from a display that reports nonsense.
    assertEquals("960x720", GameView.screenSizeFor(1f))
    assertEquals("2560x720", GameView.screenSizeFor(10f))
  }
}
