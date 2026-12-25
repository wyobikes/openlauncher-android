package xyz.dnadve.openlauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import xyz.dnadve.openlauncher.engine.EngineRuntime
import xyz.dnadve.openlauncher.engine.GameFacts
import xyz.dnadve.openlauncher.engine.GameProbe
import xyz.dnadve.openlauncher.library.Game
import xyz.dnadve.openlauncher.library.LaunchOptions
import xyz.dnadve.openlauncher.library.DEVICE_DRIVER
import xyz.dnadve.openlauncher.library.Steam
import xyz.dnadve.openlauncher.library.SteamGuess
import xyz.dnadve.openlauncher.library.SteamResult
import xyz.dnadve.openlauncher.ui.theme.CodeStyle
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
  onSaveLaunchOptions: (String) -> Unit = {},
  /** Given [DEVICE_DRIVER] or an empty string, as [Game.gpuDriver] holds it. */
  onSetGpuDriver: (String) -> Unit = {},
  /** Whether the game's files are in the app's games folder, the only place they may be deleted from. */
  filesDeletable: Boolean = false,
  onRemove: (deleteFiles: Boolean, deleteWindowsFolder: Boolean) -> Unit = { _, _ -> },
) {
  var searching by remember { mutableStateOf(false) }
  var removing by remember { mutableStateOf(false) }
  var launchOptions by remember(game.id) { mutableStateOf(game.launchOptions) }
  // What the game's own files say about it. Null while they are being read.
  val context = LocalContext.current.applicationContext
  val turnipAvailable = remember { EngineRuntime.isTurnipAvailable(context) }
  val facts by
    produceState<Pair<GameFacts, Boolean>?>(null, game.folder, game.exe) {
      value = if (game.exe.isEmpty()) null else withContext(Dispatchers.IO) { GameProbe.probe(File(game.folder), game.exe) to EngineRuntime.isMonoInstalled(context) }
    }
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
      Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Muted(if (game.exe.isEmpty()) "No executable chosen" else game.exe, small = true)
        when {
          game.exe.isEmpty() -> Notice("This game has no executable chosen, so it cannot be started.", warn = true)
          runtimeReady == false -> Notice("Install the game runtime on the Proton page before playing.", warn = true)
          else -> {
            Button(onClick = onPlay, enabled = runtimeReady == true, modifier = Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Play") }
            Muted("Starting games is new and untested on most devices. If it fails, the game screen shows a log you can copy.", small = true)
          }
        }

        facts?.let { (found, monoInstalled) -> GameFactsBlock(found, monoInstalled) }

        if (turnipAvailable) GpuDriverChoice(game.gpuDriver, onSetGpuDriver)

        LaunchOptionsField(launchOptions, saved = game.launchOptions, onChange = { launchOptions = it }, onSave = { onSaveLaunchOptions(launchOptions.trim()) })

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
    dismissButton = {
      TextButton(onClick = { removing = true }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Remove…", color = Palette.DangerText) }
    },
  )

  if (removing) {
    RemoveDialog(game, filesDeletable, onDismiss = { removing = false }, onRemove = onRemove)
  }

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

/**
 * The choice between Turnip and the device's own GPU driver, kept per game because which one works
 * better differs from game to game. Turnip is the usual one. Takes effect the next time the game
 * is started.
 */
@Composable
private fun GpuDriverChoice(current: String, onChoose: (String) -> Unit) {
  Text("GPU driver", style = MaterialTheme.typography.labelLarge)
  val shape = MaterialTheme.shapes.small
  for ((value, label) in listOf("" to "Turnip (${EngineRuntime.TURNIP.removePrefix("DD-")})", DEVICE_DRIVER to "The device's own")) {
    val chosen = (current == DEVICE_DRIVER) == (value == DEVICE_DRIVER)
    Row(
      Modifier.fillMaxWidth().clip(shape).background(Palette.Bg3).border(1.dp, if (chosen) Palette.Accent else Palette.Line, shape).focusRing(shape)
        .selectable(selected = chosen, role = Role.RadioButton, onClick = { onChoose(value) })
        .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
      Text(label, style = MaterialTheme.typography.bodyMedium)
    }
  }
  Muted(
    "Turnip is the open-source driver for Adreno GPUs, and the one games are started with. " +
      "If a game shows a black screen, draws wrongly or stops as it starts, try the device's own. On other GPUs the device's own is always used.",
    small = true,
  )
}

/**
 * What kind of program the game is, and anything known to stand in its way here, read from its
 * files before it is ever started (see [GameProbe]).
 */
@Composable
private fun GameFactsBlock(facts: GameFacts, monoInstalled: Boolean) {
  // Wraps onto a second line on a narrow screen instead of squeezing the last label.
  FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    facts.arch?.let { Tag(it.label) }
    facts.engine?.let { Tag(it) }
    facts.graphics.forEach { Tag(it) }
  }
  facts.problems(monoInstalled).forEach { Notice(it, warn = true) }
  facts.notes.forEach { Muted(it, small = true) }
}

/**
 * The desktop's launch options box: Steam's rules, with a note of anything in it that cannot be
 * used on Android. The text is kept as typed; Save stores it with the game.
 */
@Composable
private fun LaunchOptionsField(text: String, saved: String, onChange: (String) -> Unit, onSave: () -> Unit) {
  OutlinedTextField(
    value = text,
    onValueChange = onChange,
    modifier = Modifier.fillMaxWidth(),
    label = { Text("Launch options") },
    placeholder = { Text("e.g. DXVK_HUD=fps %command% -windowed") },
    textStyle = CodeStyle,
    maxLines = 3,
  )
  Muted(
    "Works like Steam's launch options: %command% is replaced by the game command, so a NAME=value before it is an environment variable " +
      "and anything after it goes to the game. Without %command%, the text is passed to the game as arguments.",
    small = true,
  )
  val ignored = remember(text) { LaunchOptions.parse(text).ignored }
  if (ignored.isNotEmpty()) {
    Text(
      "Not used on Android: ${ignored.joinToString(", ")}. Programs that wrap a game, such as mangohud, do not exist here.",
      color = Palette.WarnText,
      style = MaterialTheme.typography.bodySmall,
    )
  }
  if (text.trim() != saved) {
    OutlinedButton(onClick = onSave, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Save launch options") }
  }
}

/** The desktop's "Remove game?" dialog: out of the library, and optionally off the device. */
@Composable
private fun RemoveDialog(game: Game, filesDeletable: Boolean, onDismiss: () -> Unit, onRemove: (Boolean, Boolean) -> Unit) {
  var deleteFiles by remember { mutableStateOf(false) }
  var deleteWindowsFolder by remember { mutableStateOf(false) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Remove ${game.title}?") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("This removes the game from the library.")
        if (filesDeletable) {
          Check("Also delete the game files", deleteFiles) { deleteFiles = it }
          Muted(game.folder, small = true)
        } else {
          Muted("Its files are outside the app's games folder and are left alone.", small = true)
        }
        Check("Also delete its Windows folder. This deletes save games stored in it.", deleteWindowsFolder) { deleteWindowsFolder = it }
        if (!deleteFiles && filesDeletable) Muted("Kept files can be added again with + Add game.", small = true)
        if (deleteFiles || deleteWindowsFolder) Text("Deleted files can't be recovered.", color = Palette.WarnText, style = MaterialTheme.typography.bodySmall)
      }
    },
    confirmButton = {
      TextButton(onClick = { onRemove(deleteFiles, deleteWindowsFolder) }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Remove", color = Palette.DangerText) }
    },
    dismissButton = { TextButton(onClick = onDismiss, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Cancel") } },
  )
}

/** A tick box with its label; the whole row toggles it, for fingers and for a controller. */
@Composable
private fun Check(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
  val shape = MaterialTheme.shapes.small
  Row(
    Modifier.fillMaxWidth().clip(shape).focusRing(shape).toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Checkbox(checked = checked, onCheckedChange = null)
    Text(label, Modifier.weight(1f))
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
