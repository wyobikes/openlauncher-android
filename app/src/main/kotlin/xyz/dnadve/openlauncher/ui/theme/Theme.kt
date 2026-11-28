package xyz.dnadve.openlauncher.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Material's colour roles filled from the desktop palette, so every Material component (text
 * fields, buttons, progress bars, dialogs) comes out in the launcher's colours without per-use
 * overrides. The mapping: pages sit on `bg`, cards and bars on `bg-2`, raised controls on `bg-3`,
 * every border is `line`, and the accent blue is the primary colour.
 */
private val LauncherColors =
  darkColorScheme(
    primary = Palette.Accent,
    onPrimary = Color.White,
    primaryContainer = Palette.Accent2,
    onPrimaryContainer = Color.White,
    inversePrimary = Palette.Accent2,
    secondary = Palette.Muted,
    onSecondary = Palette.Bg,
    secondaryContainer = Palette.Bg3,
    onSecondaryContainer = Palette.Text,
    tertiary = Palette.Accent,
    onTertiary = Color.White,
    tertiaryContainer = Palette.Bg3,
    onTertiaryContainer = Palette.Text,
    background = Palette.Bg,
    onBackground = Palette.Text,
    surface = Palette.Bg,
    onSurface = Palette.Text,
    surfaceVariant = Palette.Bg3,
    onSurfaceVariant = Palette.Muted,
    surfaceTint = Color.Transparent,
    inverseSurface = Palette.Text,
    inverseOnSurface = Palette.Bg,
    error = Palette.Danger,
    onError = Color.White,
    errorContainer = Palette.Danger.copy(alpha = 0.15f),
    onErrorContainer = Palette.DangerText,
    outline = Palette.Line,
    outlineVariant = Palette.Line,
    scrim = Color.Black,
    surfaceBright = Palette.Bg3,
    surfaceDim = Palette.Bg,
    surfaceContainer = Palette.Bg2,
    surfaceContainerHigh = Palette.Bg3,
    surfaceContainerHighest = Palette.Bg3,
    surfaceContainerLow = Palette.Bg2,
    surfaceContainerLowest = Palette.Bg,
  )

/** The stylesheet's corner radii: 6px on controls, 8px (`--radius`) on cards, 10px on dialogs. */
private val LauncherShapes =
  Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(10.dp),
    extraLarge = RoundedCornerShape(16.dp),
  )

@Composable
fun LauncherTheme(content: @Composable () -> Unit) {
  MaterialTheme(colorScheme = LauncherColors, typography = Typography, shapes = LauncherShapes, content = content)
}
