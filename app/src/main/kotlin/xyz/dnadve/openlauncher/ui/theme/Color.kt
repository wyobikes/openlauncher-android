package xyz.dnadve.openlauncher.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * The desktop launcher's palette (its `App.css` custom properties), kept exactly so the Android
 * app reads as the same product. Dark only, as on the desktop.
 */
object Palette {
  val Bg = Color(0xFF16181D)
  val Bg2 = Color(0xFF1D2027)
  val Bg3 = Color(0xFF252932)
  val Line = Color(0xFF313642)
  val Text = Color(0xFFE6E8EE)
  val Muted = Color(0xFF8D94A5)
  val Accent = Color(0xFF3DAEE9)
  val Accent2 = Color(0xFF2A8FC4)
  val Danger = Color(0xFFDA4453)
  val Ok = Color(0xFF27AE60)
  val Warn = Color(0xFFF67400)

  /** Text variants of the status colours, as the stylesheet's `.ok-text`, `.warn` and `button.danger`. */
  val OkText = Color(0xFF5FD68E)
  val WarnText = Color(0xFFFF9F5A)
  val DangerText = Color(0xFFFF8A95)

  /** The console (game output) background and text. */
  val Console = Color(0xFF0D0F12)
  val ConsoleText = Color(0xFFC8CCD6)

  /** The two ends of the gradient behind a game with no artwork. */
  val ArtGradientStart = Color(0xFF2A8FC4)
  val ArtGradientEnd = Color(0xFF5B3FA8)

  /** The tinted notice box: accent at 10% over the background, with a 35% accent border. */
  val NoticeFill = Accent.copy(alpha = 0.10f)
  val NoticeLine = Accent.copy(alpha = 0.35f)
  val WarnFill = Warn.copy(alpha = 0.10f)
  val WarnLine = Warn.copy(alpha = 0.50f)
  val OkLine = Ok.copy(alpha = 0.60f)
  val DangerLine = Danger.copy(alpha = 0.60f)
}
