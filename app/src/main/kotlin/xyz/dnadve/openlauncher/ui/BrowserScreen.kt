package xyz.dnadve.openlauncher.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.dnadve.openlauncher.LauncherApp
import xyz.dnadve.openlauncher.browser.BrowserEngineView
import xyz.dnadve.openlauncher.browser.BrowserState
import xyz.dnadve.openlauncher.browser.DownloadRequest
import xyz.dnadve.openlauncher.browser.ENGINE_LABEL
import xyz.dnadve.openlauncher.browser.HeldNavigation
import xyz.dnadve.openlauncher.ui.theme.Palette

/** The Browser page: the desktop's `.browser-bar`, status line and the page itself. */
@Composable
fun BrowserScreen(state: BrowserState, snackbar: SnackbarHostState, openMenu: (() -> Unit)?) {
  val context = LocalContext.current
  val app = context.applicationContext as LauncherApp
  BrowserContent(
    state,
    openMenu = openMenu,
    onDownload = { request ->
      val title = request.fileName ?: request.url.substringAfterLast('/').substringBefore('?').ifEmpty { request.url }
      app.downloads.enqueue(title = title, url = request.url, fileName = request.fileName, headers = request.headers)
      Toast.makeText(context, "Added to downloads: $title", Toast.LENGTH_SHORT).show()
    },
  )
}

@Composable
fun BrowserContent(state: BrowserState, onDownload: (DownloadRequest) -> Unit, modifier: Modifier = Modifier, openMenu: (() -> Unit)? = null) {
  val focusManager = LocalFocusManager.current
  var address by remember { mutableStateOf(state.url) }
  var editing by remember { mutableStateOf(false) }
  // Follow the page as it navigates, but never overwrite what is being typed.
  LaunchedEffect(state.url) { if (!editing) address = state.url }

  Column(modifier.fillMaxSize()) {
    // The bar: bg-2 with a line beneath, the address field rounded like the desktop's.
    Row(
      Modifier.fillMaxWidth().background(Palette.Bg2).bottomLine().padding(horizontal = 6.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      MenuButton(openMenu)
      IconButton(onClick = { state.controls?.back() }, enabled = state.canGoBack, modifier = Modifier.focusRing(MaterialTheme.shapes.small)) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Previous page")
      }
      IconButton(onClick = { state.controls?.forward() }, enabled = state.canGoForward, modifier = Modifier.focusRing(MaterialTheme.shapes.small)) {
        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Next page")
      }
      OutlinedTextField(
        value = address,
        onValueChange = { address = it },
        modifier =
          Modifier.weight(1f).padding(horizontal = 4.dp).onFocusChanged {
            editing = it.isFocused
            if (!it.isFocused) address = state.url
          },
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Palette.Bg, focusedContainerColor = Palette.Bg),
        placeholder = { Text("Search or enter address") },
        textStyle = MaterialTheme.typography.bodyMedium,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions =
          KeyboardActions(
            onGo = {
              val target = BrowserState.toUrl(address)
              state.url = target
              state.controls?.load(target)
              focusManager.clearFocus()
            }
          ),
      )
      if (state.loading) {
        IconButton(onClick = { state.controls?.stop() }, Modifier.focusRing(MaterialTheme.shapes.small)) { Icon(Icons.Default.Close, contentDescription = "Stop loading") }
      } else {
        IconButton(onClick = { state.controls?.reload() }, Modifier.focusRing(MaterialTheme.shapes.small)) { Icon(Icons.Default.Refresh, contentDescription = "Reload page") }
      }
    }

    Box(Modifier.fillMaxWidth().height(3.dp)) {
      if (state.loading) LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth(), color = Palette.Accent, trackColor = Palette.Bg2, drawStopIndicator = {})
    }

    // The status line: the engine, and how many requests it blocked on this page.
    Row(Modifier.fillMaxWidth().background(Palette.Bg2).bottomLine().padding(horizontal = 14.dp, vertical = 3.dp)) {
      Text(
        state.blockerNote ?: ENGINE_LABEL,
        style = MaterialTheme.typography.labelSmall,
        color = if (state.blockerNote != null) Palette.WarnText else Palette.Muted,
        modifier = Modifier.weight(1f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      state.blocked?.let { if (it > 0) Text("$it blocked", style = MaterialTheme.typography.labelSmall, color = Palette.OkText) }
    }

    state.held?.let { held ->
      HeldNavigationBar(
        held,
        onOpen = {
          state.held = null
          state.controls?.openAnyway(held.url)
        },
        onDismiss = { state.held = null },
      )
    }

    if (LocalInspectionMode.current) {
      // Design-time previews cannot host a real browser engine.
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Web page") }
    } else {
      BrowserEngineView(state, onDownload, Modifier.fillMaxWidth().weight(1f))
    }
  }
}

/** Tells the user that the page was stopped from leaving for another site, and lets them go there. */
@Composable
private fun HeldNavigationBar(held: HeldNavigation, onOpen: () -> Unit, onDismiss: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().background(Palette.WarnFill).bottomLine(Palette.WarnLine).padding(start = 12.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      if (held.onAdList) "Stopped a jump to ${held.host}, which is on the ad list" else "This page tried to send you to ${held.host}",
      style = MaterialTheme.typography.bodySmall,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    TextButton(onClick = onOpen) { Text("Open anyway") }
    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Dismiss") }
  }
}

/** A one-pixel `line` along the bottom edge, as the desktop's `border-bottom`. */
private fun Modifier.bottomLine(color: androidx.compose.ui.graphics.Color = Palette.Line): Modifier =
  drawBehind { drawLine(color, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
