package xyz.dnadve.openlauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import xyz.dnadve.openlauncher.library.Game
import xyz.dnadve.openlauncher.library.Steam
import xyz.dnadve.openlauncher.library.SteamGuess
import xyz.dnadve.openlauncher.library.SteamResult
import xyz.dnadve.openlauncher.ui.theme.Palette
import java.io.File
import java.io.IOException

/**
 * What tapping a game's card opens: the game's details and, as on the desktop, the question
 * "Is this game …?" for a game that has not been matched to Steam yet. [applying] is true while
 * the name and cover of a chosen match are being fetched.
 */
@Composable
fun GameDialog(
  game: Game,
  steam: Steam,
  applying: Boolean,
  onApply: (SteamResult) -> Unit,
  onClearMatch: () -> Unit,
  onDismiss: () -> Unit,
  /** Whether the game runtime is installed; null while that is being checked. */
  runtimeReady: Boolean? = null,
  onPlay: () -> Unit = {},
) {
  var searching by remember { mutableStateOf(false) }
  // Null while Steam is being asked; a failure carries the reason instead of a guess.
  val guess by
    produceState<Result<SteamGuess>?>(null, game.id, game.steamAppId) {
      value =
        if (game.steamAppId != null) null
        else withContext(Dispatchers.IO) { runCatching { steam.guess(game.title, File(game.folder).name) } }
    }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(game.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Muted(if (game.exe.isEmpty()) "No executable chosen" else game.exe, small = true)
        when {
          game.exe.isEmpty() -> Notice("This game has no executable chosen, so it cannot be started.", warn = true)
          runtimeReady == false -> Notice("Install the game runtime on the Proton page before playing.", warn = true)
          else -> {
            Button(onClick = onPlay, enabled = runtimeReady == true, modifier = Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Play") }
            Muted("Starting games is new and untested on most devices. If it fails, the game screen shows a log you can copy.", small = true)
          }
        }

        val found = guess
        val best = found?.getOrNull()?.best
        when {
          applying -> Muted("Fetching name and artwork from Steam…")
          game.steamAppId != null -> {
            Muted("Matched on Steam · app ${game.steamAppId}", small = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(onClick = { searching = true }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Change Steam match…") }
              OutlinedButton(onClick = onClearMatch, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Remove artwork") }
            }
          }
          found == null -> Muted("Looking for this game on Steam…")
          best != null -> {
            Text("Is this game ${best.name}?")
            Muted("Matched from \"${found.getOrNull()?.query}\" on Steam · app ${best.appId}", small = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(onClick = { onApply(best) }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Yes") }
              OutlinedButton(onClick = { searching = true }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("No, search") }
            }
          }
          else -> {
            val error = found.exceptionOrNull()
            if (error != null) Text(error.message ?: "Couldn't reach Steam.", color = Palette.WarnText, style = MaterialTheme.typography.bodySmall)
            else Text("Couldn't match ${found.getOrNull()?.query?.ifEmpty { null } ?: game.title} to a Steam game.")
            Button(onClick = { searching = true }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Search Steam") }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Close") } },
  )

  if (searching) {
    SteamSearchDialog(
      steam,
      initial = guess?.getOrNull()?.query?.ifEmpty { null } ?: game.title,
      onPick = {
        searching = false
        onApply(it)
      },
      onDismiss = { searching = false },
    )
  }
}

/** The desktop's "Search game" dialog: search Steam as you type and pick a game. */
@Composable
private fun SteamSearchDialog(steam: Steam, initial: String, onPick: (SteamResult) -> Unit, onDismiss: () -> Unit) {
  var query by remember { mutableStateOf(initial) }
  var results by remember { mutableStateOf(emptyList<SteamResult>()) }
  var loading by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }
  val shape = MaterialTheme.shapes.small

  // Restarted on every keystroke, so only the text the user stopped at is searched for.
  LaunchedEffect(query) {
    val term = query.trim()
    if (term.isEmpty()) {
      results = emptyList()
      loading = false
      return@LaunchedEffect
    }
    loading = true
    delay(300)
    try {
      results = withContext(Dispatchers.IO) { steam.search(term) }
      error = null
    } catch (e: IOException) {
      error = e.message
    }
    loading = false
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Search game") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true, placeholder = { Text("Game name") }, modifier = Modifier.fillMaxWidth())
        if (loading) Muted("Searching Steam…", small = true)
        error?.let { Text(it, color = Palette.WarnText, style = MaterialTheme.typography.bodySmall) }
        if (!loading && error == null && query.isNotBlank() && results.isEmpty()) {
          Muted("No Steam games found. Try a shorter or different name.", small = true)
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          items(results, key = { it.appId }) { result ->
            Row(
              Modifier.fillMaxWidth().clip(shape).background(Palette.Bg3).border(1.dp, Palette.Line, shape).focusRing(shape)
                .clickable { onPick(result) }
                .padding(horizontal = 10.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(result.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
              Muted(result.appId.toString(), small = true)
            }
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Cancel") } },
  )
}
