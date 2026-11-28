package xyz.dnadve.openlauncher.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import xyz.dnadve.openlauncher.R

/** Noto Sans, the desktop launcher's first-choice face, bundled so every device shows the same thing. */
val NotoSans =
  FontFamily(
    Font(R.font.noto_sans_regular, FontWeight.Normal),
    Font(R.font.noto_sans_medium, FontWeight.Medium),
    Font(R.font.noto_sans_bold, FontWeight.Bold),
  )

/** Noto Sans Mono, for paths, pairing codes and game output (the desktop's monospace fallback). */
val NotoSansMono =
  FontFamily(
    Font(R.font.noto_sans_mono_regular, FontWeight.Normal),
    Font(R.font.noto_sans_mono_bold, FontWeight.Bold),
  )

/**
 * Sizes follow the desktop stylesheet: 14px body text, 22px page titles, 17px and 15px section
 * headings, 12px small print and 11px tags. The semibold weight the stylesheet uses for headings
 * resolves to the bold face, Noto Sans having no 600 cut.
 */
val Typography =
  Typography(
    // h1
    headlineSmall = TextStyle(fontFamily = NotoSans, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
    // h2
    titleLarge = TextStyle(fontFamily = NotoSans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 24.sp),
    // h3
    titleMedium = TextStyle(fontFamily = NotoSans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 22.sp),
    // game titles, download names
    titleSmall = TextStyle(fontFamily = NotoSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = NotoSans, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = NotoSans, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = NotoSans, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp),
    // buttons
    labelLarge = TextStyle(fontFamily = NotoSans, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = NotoSans, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp),
    // tags and badges
    labelSmall = TextStyle(fontFamily = NotoSans, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp),
  )

/** Inline code and the console, as the stylesheet's `code` rule. */
val CodeStyle = TextStyle(fontFamily = NotoSansMono, fontSize = 12.5.sp, lineHeight = 18.sp)
