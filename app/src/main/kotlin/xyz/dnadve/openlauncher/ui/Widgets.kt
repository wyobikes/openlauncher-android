package xyz.dnadve.openlauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.dnadve.openlauncher.ui.theme.CodeStyle
import xyz.dnadve.openlauncher.ui.theme.Palette

/*
 * The desktop stylesheet's building blocks (`.page`, `.page-head`, `.card`, `.notice`, `.empty`,
 * `.tag`, `code`) as composables, so every screen is assembled from the same parts and looks like
 * its desktop counterpart.
 */

/**
 * Shows which control a game controller or keyboard has focus on: the same accent-coloured border
 * the desktop shows on hover. Touch never focuses a control, so touch users never see it.
 */
fun Modifier.focusRing(shape: Shape): Modifier = composed {
  var focused by remember { mutableStateOf(false) }
  this.onFocusChanged { focused = it.isFocused }.then(if (focused) Modifier.border(2.dp, Palette.Accent, shape) else Modifier)
}

/** A page: the desktop's 22px top padding and 28px sides, with 16px between its blocks. */
@Composable
fun Page(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
  Column(modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
}

/** The title row of a page: the h1 on the left, actions on the right. */
@Composable
fun PageHead(title: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
  Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    actions()
  }
}

/** A card: `bg-2` with a `line` border and the 8px radius. */
@Composable
fun Card(modifier: Modifier = Modifier, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
  val shape = MaterialTheme.shapes.medium
  Column(
    modifier.fillMaxWidth().clip(shape).background(Palette.Bg2).border(1.dp, Palette.Line, shape).padding(horizontal = 18.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
    content()
  }
}

/** The tinted information box; [warn] gives the orange variant. */
@Composable
fun Notice(text: String, modifier: Modifier = Modifier, warn: Boolean = false) {
  val shape = MaterialTheme.shapes.medium
  Box(
    modifier.fillMaxWidth().clip(shape)
      .background(if (warn) Palette.WarnFill else Palette.NoticeFill)
      .border(1.dp, if (warn) Palette.WarnLine else Palette.NoticeLine, shape)
      .padding(horizontal = 14.dp, vertical = 10.dp)
  ) {
    Text(text, style = MaterialTheme.typography.bodyMedium)
  }
}

/** The centred "nothing here yet" block. */
@Composable
fun Empty(title: String, detail: String, modifier: Modifier = Modifier) {
  Column(modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(title, textAlign = TextAlign.Center)
    Text(detail, textAlign = TextAlign.Center, color = Palette.Muted, modifier = Modifier.widthIn(max = 560.dp))
  }
}

/** Secondary text, as `.muted`. */
@Composable
fun Muted(text: String, modifier: Modifier = Modifier, small: Boolean = false) {
  Text(text, modifier, color = Palette.Muted, style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium)
}

/** A file path or other literal, in the monospace face on a `bg-3` chip, as `code`. */
@Composable
fun Code(text: String, modifier: Modifier = Modifier) {
  Text(
    text,
    modifier.clip(MaterialTheme.shapes.extraSmall).background(Palette.Bg3).padding(horizontal = 5.dp, vertical = 1.dp),
    style = CodeStyle,
    color = Palette.Text,
  )
}

/** The small rounded label, as `.tag`; [color] overrides the muted text, for the green "ready". */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier, color: Color = Palette.Muted, line: Color = Palette.Line) {
  Text(
    text,
    modifier.clip(MaterialTheme.shapes.extraLarge).background(Palette.Bg3).border(1.dp, line, MaterialTheme.shapes.extraLarge).padding(horizontal = 7.dp, vertical = 1.dp),
    style = MaterialTheme.typography.labelSmall,
    color = color,
  )
}

fun formatSize(bytes: Long): String =
  when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
  }
