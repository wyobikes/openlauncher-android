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
import androidx.compose.material3.OutlinedButton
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import xyz.dnadve.openlauncher.LauncherApp
import xyz.dnadve.openlauncher.download.DownloadItem
import xyz.dnadve.openlauncher.library.Extraction
import xyz.dnadve.openlauncher.library.Game
import xyz.dnadve.openlauncher.ui.theme.Palette
import java.io.File

/** Returns the trimmed link when it looks like a web address, else null. */
fun validDownloadUrl(text: String): String? =
  text.trim().takeIf { (it.startsWith("https://") || it.startsWith("http://")) && it.length > 10 && ' ' !in it }

/** The Downloads page: the add-link row, then one card per download, as the desktop's `.dl-item`. */
@Composable
fun DownloadsScreen(snackbar: SnackbarHostState, openMenu: (() -> Unit)?) {
  val app = LocalContext.current.applicationContext as LauncherApp
  val items by app.downloads.items.collectAsStateWithLifecycle(emptyList())
  val extractions by app.extractions.bySource.collectAsStateWithLifecycle(emptyMap())
  val games by app.library.games.collectAsStateWithLifecycle()
  var importing by rememberSaveable { mutableStateOf<String?>(null) }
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
      Empty(
        "No downloads yet.",
        "Paste a link above, start one from the Browser, or share a link to Open Launcher from another app. Archives are extracted into the games folder automatically.",
      )
      return@Page
    }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      items(items, key = { it.id }) { item ->
        val extraction = item.path?.let(extractions::get)
        val folder = extraction?.folder ?: item.folder
        DownloadRow(
          item,
          extraction,
          folder = folder,
          inLibrary = folder != null && games.any { it.folder == folder },
          onCancel = { if (extraction?.active == true) app.extractions.cancel(extraction.id) else app.downloads.cancel(item.id) },
          onExtract = { item.path?.let { path -> scope.launch(Dispatchers.IO) { app.extractions.enqueue(File(path)) } } },
          onImport = { importing = folder },
        )
      }
    }
  }

  importing?.let { folder ->
    ImportDialog(
      File(folder),
      onDismiss = { importing = null },
      onAdd = { title, exe ->
        app.library.add(Game(title = title, folder = folder, exe = exe))
        importing = null
      },
    )
  }
}

/** What a download's row says and offers, from the download itself and the unpacking that follows it. */
internal enum class Stage {
  WAITING,
  DOWNLOADING,
  EXTRACTING,
  /** Every part must be downloaded before the user presses Extract. */
  MULTIPART,
  EXTRACT_FAILED,
  /** Unpacked into the games folder and not in the library yet. */
  READY,
  IN_LIBRARY,
  /** A finished file that is not a game: nothing more to do with it. */
  SAVED,
  FAILED,
  CANCELLED,
}

internal fun stageOf(item: DownloadItem, extraction: Extraction?, hasFolder: Boolean, inLibrary: Boolean): Stage =
  when (item.status) {
    DownloadItem.Status.QUEUED -> Stage.WAITING
    DownloadItem.Status.RUNNING -> Stage.DOWNLOADING
    DownloadItem.Status.FAILED -> Stage.FAILED
    DownloadItem.Status.CANCELLED -> Stage.CANCELLED
    DownloadItem.Status.DONE ->
      when {
        extraction?.active == true -> Stage.EXTRACTING
        inLibrary -> Stage.IN_LIBRARY
        hasFolder -> Stage.READY
        extraction != null && extraction.status != Extraction.Status.DONE -> Stage.EXTRACT_FAILED
        item.multipart -> Stage.MULTIPART
        else -> Stage.SAVED
      }
  }

@Composable
private fun DownloadRow(
  item: DownloadItem,
  extraction: Extraction?,
  folder: String?,
  inLibrary: Boolean,
  onCancel: () -> Unit,
  onExtract: () -> Unit,
  onImport: () -> Unit,
) {
  val shape = MaterialTheme.shapes.medium
  val stage = stageOf(item, extraction, hasFolder = folder != null, inLibrary = inLibrary)
  val failed = stage == Stage.FAILED || stage == Stage.EXTRACT_FAILED
  val line =
    when {
      failed -> Palette.DangerLine
      stage == Stage.READY || stage == Stage.IN_LIBRARY -> Palette.OkLine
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
        if (stage == Stage.READY) Tag("ready", color = Palette.OkText, line = Palette.Ok.copy(alpha = 0.5f))
      }
      Text(
        when (stage) {
          Stage.WAITING -> "Waiting"
          Stage.DOWNLOADING ->
            if (item.bytesTotal > 0) "${formatSize(item.bytesDone)} of ${formatSize(item.bytesTotal)}"
            else if (item.bytesDone > 0) formatSize(item.bytesDone) else "Starting"
          Stage.EXTRACTING -> if (extraction?.status == Extraction.Status.QUEUED) "Waiting to extract" else "Extracting…"
          Stage.MULTIPART -> "Part of a multi-part archive. Download every part, then press Extract on any of them."
          Stage.EXTRACT_FAILED ->
            if (extraction?.status == Extraction.Status.CANCELLED) "Extraction cancelled" else "Extraction failed: ${extraction?.error ?: "unknown error"}"
          Stage.READY -> "Ready to add"
          Stage.IN_LIBRARY -> "In the library"
          Stage.SAVED -> item.note ?: "Finished"
          Stage.FAILED -> "Failed: ${item.error ?: "unknown error"}"
          Stage.CANCELLED -> "Cancelled"
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (failed) Palette.DangerText else Palette.Muted,
      )
      if (folder != null) Muted("→ $folder", small = true)
      // The desktop's 6px bar with the 3px radius.
      val barModifier = Modifier.fillMaxWidth().height(6.dp).clip(MaterialTheme.shapes.extraSmall)
      val fraction =
        when {
          stage == Stage.DOWNLOADING -> item.fraction
          stage == Stage.EXTRACTING && extraction?.status == Extraction.Status.RUNNING -> extraction.fraction
          else -> null
        }
      if (fraction != null) {
        LinearProgressIndicator(progress = { fraction }, modifier = barModifier, color = Palette.Accent, trackColor = Palette.Bg3, drawStopIndicator = {})
      } else if (stage == Stage.DOWNLOADING || (stage == Stage.EXTRACTING && extraction?.status == Extraction.Status.RUNNING)) {
        LinearProgressIndicator(modifier = barModifier, color = Palette.Accent, trackColor = Palette.Bg3)
      }
    }
    when (stage) {
      Stage.WAITING, Stage.DOWNLOADING, Stage.EXTRACTING ->
        IconButton(onClick = onCancel, Modifier.focusRing(MaterialTheme.shapes.small)) {
          Icon(Icons.Default.Close, contentDescription = if (stage == Stage.EXTRACTING) "Cancel extraction" else "Cancel download")
        }
      Stage.MULTIPART, Stage.EXTRACT_FAILED ->
        OutlinedButton(onClick = onExtract, Modifier.padding(end = 8.dp).focusRing(MaterialTheme.shapes.small)) { Text("Extract") }
      Stage.READY -> Button(onClick = onImport, Modifier.padding(end = 8.dp).focusRing(MaterialTheme.shapes.small)) { Text("Add to library") }
      else -> Box(Modifier.padding(end = 8.dp))
    }
  }
}
