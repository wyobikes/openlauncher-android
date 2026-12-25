package xyz.dnadve.openlauncher.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.dnadve.openlauncher.LauncherApp
import xyz.dnadve.openlauncher.diagnostics.DiagnosticLog
import xyz.dnadve.openlauncher.engine.EngineRuntime
import xyz.dnadve.openlauncher.library.Game
import xyz.dnadve.openlauncher.ui.theme.Palette
import java.io.File

/** The Library page: title, search, "+ Add game", and the grid of game cards. */
@Composable
fun LibraryScreen(snackbar: SnackbarHostState, openMenu: (() -> Unit)?) {
  val context = LocalContext.current
  val app = context.applicationContext as LauncherApp
  val games by app.library.games.collectAsStateWithLifecycle()
  var query by rememberSaveable { mutableStateOf("") }
  var adding by rememberSaveable { mutableStateOf(false) }
  var importing by rememberSaveable { mutableStateOf<String?>(null) }
  var openId by rememberSaveable { mutableStateOf<String?>(null) }
  // Checked when a game is opened, so that it is right after a visit to the Proton page. Null while checking.
  val runtimeReady by produceState<Boolean?>(null, openId) { value = withContext(Dispatchers.IO) { EngineRuntime.isInstalled(app) } }
  // The games whose Steam name and cover are being fetched right now.
  var applying by remember { mutableStateOf(emptySet<String>()) }
  val scope = rememberCoroutineScope()
  val shown = games.filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) }

  Page(Modifier.fillMaxSize()) {
    PageHead("Library") {
      MenuButton(openMenu)
      if (games.isNotEmpty()) {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          modifier = Modifier.widthIn(max = 260.dp).weight(1f, fill = false),
          singleLine = true,
          placeholder = { Text("Search") },
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )
      }
      Button(onClick = { adding = true }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("+ Add game") }
    }

    if (games.isEmpty()) {
      Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Empty(
          "No games yet.",
          "Add a game you already have with + Add game, or download one in the Browser. Downloads are extracted into the app's own storage. To copy a game over USB, put its folder here.",
        )
        Code(app.gamesDropDir.path)
      }
    } else if (shown.isEmpty()) {
      Empty("Nothing matches.", "No game in the library is called that.")
    } else {
      LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
      ) {
        items(shown, key = { it.id }) { game ->
          GameCard(game, onOpen = { openId = game.id })
        }
      }
    }
  }

  games.firstOrNull { it.id == openId }?.let { game ->
    GameDialog(
      game,
      app.steam,
      applying = game.id in applying,
      onApply = { match ->
        applying = applying + game.id
        // Started from the page, not the dialog, so closing the dialog does not stop the download.
        scope.launch {
          val cover = withContext(Dispatchers.IO) { app.steam.fetchCover(game.id, match.appId) }
          // Re-read the game: it may have been changed or removed while the cover was on its way.
          app.library.games.value.firstOrNull { it.id == game.id }?.let {
            app.library.replace(it.copy(title = match.name.trim(), steamAppId = match.appId, cover = cover?.path))
          }
          applying = applying - game.id
          if (cover == null) snackbar.showSnackbar("Steam has no cover for ${match.name}, or it could not be downloaded.")
        }
      },
      onClearMatch = {
        scope.launch(Dispatchers.IO) { app.steam.clearArt(game.id) }
        app.library.replace(game.copy(steamAppId = null, cover = null))
      },
      onDismiss = { openId = null },
      runtimeReady = runtimeReady,
      onPlay = {
        openId = null
        context.startActivity(GameActivity.intent(context, game))
      },
      onSaveLaunchOptions = { options -> app.library.replace(game.copy(launchOptions = options)) },
      onSetGpuDriver = { driver -> app.library.replace(game.copy(gpuDriver = driver)) },
      filesDeletable = File(game.folder).parentFile == app.gamesDir,
      onRemove = { deleteFiles, deleteWindowsFolder ->
        openId = null
        app.library.remove(game.id)
        // Deleting a game can take a while; the card is gone at once and the files follow.
        scope.launch(Dispatchers.IO) {
          app.steam.clearArt(game.id)
          val folder = File(game.folder)
          if (deleteFiles && folder.parentFile == app.gamesDir) {
            DiagnosticLog.log("library", "deleting the files of \"${game.title}\": ${if (folder.deleteRecursively()) "done" else "failed"}")
          }
          if (deleteWindowsFolder) {
            DiagnosticLog.log("library", "deleting the Windows folder of \"${game.title}\": ${if (EngineRuntime.deleteGameData(app, game.id)) "done" else "there was none"}")
          }
        }
      },
    )
  }

  if (adding) {
    AddGameDialog(
      gamesDir = app.gamesDir,
      dropDir = app.gamesDropDir,
      importDropped = app.gameStorage::importDropped,
      inLibrary = games.map { it.folder }.toSet(),
      onDismiss = { adding = false },
      onPick = { folder ->
        adding = false
        importing = folder.path
      },
    )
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

/**
 * Reads a saved cover from storage, at half size: the file is 1200×1800 and a card is far smaller.
 * Null while it loads and when there is no cover (or the file has gone).
 */
@Composable
private fun rememberCover(path: String?): ImageBitmap? {
  val cover by
    produceState<ImageBitmap?>(null, path) {
      value = path?.let { withContext(Dispatchers.IO) { BitmapFactory.decodeFile(it, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap() } }
    }
  return cover
}

/** The desktop `.game-card`: 2:3 artwork (or the gradient placeholder) over the title. */
@Composable
private fun GameCard(game: Game, onOpen: () -> Unit) {
  val shape = MaterialTheme.shapes.medium
  val cover = rememberCover(game.cover)
  Column(
    Modifier.clip(shape).background(Palette.Bg2).border(1.dp, Palette.Line, shape).focusRing(shape).clickable(onClick = onOpen)
  ) {
    Box(
      Modifier.fillMaxWidth().aspectRatio(2f / 3f)
        .background(Brush.linearGradient(listOf(Palette.ArtGradientStart, Palette.ArtGradientEnd))),
      contentAlignment = Alignment.Center,
    ) {
      if (cover != null) {
        Image(cover, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
      } else {
        Text(
          initials(game.title),
          fontSize = 36.sp,
          fontWeight = FontWeight.Black,
          letterSpacing = 2.sp,
          color = Color.White.copy(alpha = 0.85f),
        )
        // The desktop's `.identify-badge`: this game has not been matched to Steam yet.
        if (game.steamAppId == null) {
          Text(
            "Identify",
            Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).clip(MaterialTheme.shapes.large).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = Color.White.copy(alpha = 0.85f),
          )
        }
      }
    }
    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(game.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Muted(if (game.exe.isEmpty()) "No executable chosen" else game.exe, small = true)
    }
  }
}

/** Up to three initials for the placeholder art, as the desktop does. */
internal fun initials(title: String): String =
  title.split(Regex("[\\s\\-_:]+")).filter { it.isNotBlank() }.take(3).joinToString("") { it.first().uppercaseChar().toString() }.ifEmpty { "?" }

/**
 * The first step of "+ Add game": the folders in the games folder that are not in the library yet.
 * Choosing one opens the same dialog a finished download gets.
 */
@Composable
private fun AddGameDialog(gamesDir: File, dropDir: File, importDropped: () -> Int, inLibrary: Set<String>, onDismiss: () -> Unit, onPick: (File) -> Unit) {
  // Null while the folder is being read.
  val folders by
    produceState<List<File>?>(null, gamesDir, inLibrary) {
      value =
        withContext(Dispatchers.IO) {
          // Anything copied over USB since the app started is brought inside first.
          importDropped()
          gamesDir.listFiles { file -> file.isDirectory && !file.name.startsWith(".") && file.path !in inLibrary }.orEmpty().sortedBy { it.name.lowercase() }
        }
    }
  val found = folders
  val shape = MaterialTheme.shapes.small
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add game") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
          found == null -> Muted("Looking in the games folder… A game copied over USB is being moved in, which takes a while for a large one.")
          found.isEmpty() -> Muted("Every folder in the games folder is already in the library.")
          else -> {
            Muted("Choose the game's folder.")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              items(found, key = { it.path }) { folder ->
                Text(
                  folder.name,
                  Modifier.fillMaxWidth().clip(shape).background(Palette.Bg3).border(1.dp, Palette.Line, shape).focusRing(shape)
                    .clickable { onPick(folder) }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
        Muted("To add a game you already have, copy its folder here over USB, then open this again. It is moved into the app's own storage, where a game has to be to run.", small = true)
        Code(dropDir.path)
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Cancel") } },
  )
}
