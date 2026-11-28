package xyz.dnadve.openlauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.dnadve.openlauncher.LauncherApp
import xyz.dnadve.openlauncher.download.DownloadItem
import xyz.dnadve.openlauncher.ui.theme.Palette

/** Returns the trimmed link when it looks like a web address, else null. */
fun validDownloadUrl(text: String): String? =
  text.trim().takeIf { (it.startsWith("https://") || it.startsWith("http://")) && it.length > 10 && ' ' !in it }

/** The Downloads page: the add-link row, then one card per download, as the desktop's `.dl-item`. */
@Composable
fun DownloadsScreen(snackbar: SnackbarHostState, openMenu: (() -> Unit)?) {
  val app = LocalContext.current.applicationContext as LauncherApp
  val items by app.downloads.items.collectAsStateWithLifecycle(emptyList())
  val scope = rememberCoroutineScope()
  var url by rememberSaveable { mutableStateOf("") }
  val trimmed = url.trim()
  val valid = validDownloadUrl(trimmed)
  val submit = {
    when {
      valid != null -> {
        app.downloads.enqueue(title = trimmed.substringAfterLast('/').substringBefore('?').ifEmpty { trimmed }, url = valid)
        url = ""
      }
      trimmed.startsWith("magnet:") -> scope.launch { snackbar.showSnackbar("Magnet links need a debrid account, which this edition does not have yet.") }
      else -> Unit
    }
    Unit
  }

  Page(Modifier.fillMaxSize()) {
    PageHead("Downloads") {
      MenuButton(openMenu)
      if (items.any { it.status >= DownloadItem.Status.DONE }) {
        TextButton(onClick = app.downloads::clearFinished, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Clear finished") }
      }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedTextField(
        value = url,
        onValueChange = { url = it },
        modifier = Modifier.weight(1f),
        singleLine = true,
        placeholder = { Text("Paste a direct link, hoster link or magnet link") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { submit() }),
      )
      Button(onClick = submit, enabled = trimmed.isNotEmpty(), modifier = Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Add") }
    }

    if (items.isEmpty()) {
      Empty("No downloads yet.", "Paste a link above, start one from the Browser, or share a link to Open Launcher from another app.")
      return@Page
    }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      items(items, key = { it.id }) { item -> DownloadRow(item, onCancel = { app.downloads.cancel(item.id) }) }
    }
  }
}

@Composable
private fun DownloadRow(item: DownloadItem, onCancel: () -> Unit) {
  val shape = MaterialTheme.shapes.medium
  val active = item.status == DownloadItem.Status.RUNNING || item.status == DownloadItem.Status.QUEUED
  val line =
    when (item.status) {
      DownloadItem.Status.DONE -> Palette.OkLine
      DownloadItem.Status.FAILED -> Palette.DangerLine
      else -> Palette.Line
    }
  Row(
    Modifier.fillMaxWidth().clip(shape).background(Palette.Bg2).border(1.dp, line, shape).focusRing(shape).padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (item.status == DownloadItem.Status.DONE) Tag("ready", color = Palette.OkText, line = Palette.Ok.copy(alpha = 0.5f))
      }
      Text(
        when (item.status) {
          DownloadItem.Status.QUEUED -> "Waiting"
          DownloadItem.Status.RUNNING ->
            if (item.bytesTotal > 0) "${formatSize(item.bytesDone)} of ${formatSize(item.bytesTotal)}"
            else if (item.bytesDone > 0) formatSize(item.bytesDone) else "Starting"
          DownloadItem.Status.DONE -> item.note ?: "Finished"
          DownloadItem.Status.FAILED -> "Failed: ${item.error ?: "unknown error"}"
          DownloadItem.Status.CANCELLED -> "Cancelled"
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (item.status == DownloadItem.Status.FAILED) Palette.DangerText else Palette.Muted,
      )
      if (item.status == DownloadItem.Status.RUNNING) {
        // The desktop's 6px bar with the 3px radius.
        val fraction = item.fraction
        val barModifier = Modifier.fillMaxWidth().height(6.dp).clip(MaterialTheme.shapes.extraSmall)
        if (fraction != null) {
          LinearProgressIndicator(progress = { fraction }, modifier = barModifier, color = Palette.Accent, trackColor = Palette.Bg3, drawStopIndicator = {})
        } else {
          LinearProgressIndicator(modifier = barModifier, color = Palette.Accent, trackColor = Palette.Bg3)
        }
      }
    }
    if (active) {
      IconButton(onClick = onCancel, Modifier.focusRing(MaterialTheme.shapes.small)) { Icon(Icons.Default.Close, contentDescription = "Cancel download") }
    } else {
      Box(Modifier.padding(end = 8.dp))
    }
  }
}
