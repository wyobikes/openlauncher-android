package xyz.dnadve.openlauncher.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import xyz.dnadve.openlauncher.LauncherApp
import xyz.dnadve.openlauncher.diagnostics.DiagnosticLog
import xyz.dnadve.openlauncher.engine.GameLaunch
import xyz.dnadve.openlauncher.engine.GpuDriver
import xyz.dnadve.openlauncher.engine.GameView
import xyz.dnadve.openlauncher.library.Game
import xyz.dnadve.openlauncher.library.LaunchOptions
import xyz.dnadve.openlauncher.library.DEVICE_DRIVER
import xyz.dnadve.openlauncher.ui.theme.CodeStyle
import xyz.dnadve.openlauncher.ui.theme.LauncherTheme
import xyz.dnadve.openlauncher.ui.theme.Palette
import java.io.File

/**
 * The screen a game runs on: the engine's picture filling the display, with the launcher's own
 * layer above it for the two things a player needs from outside the game, a way to quit and a
 * way to see what went wrong.
 *
 * Back (or B held on some controllers' system mapping) opens the menu. When a game ends by itself
 * with an error, or cannot be started, the log is shown instead of dropping back to the library
 * with no explanation.
 */
class GameActivity : ComponentActivity() {
  private var gameView: GameView? = null

  /** The engine's steps and Wine's output, newest last. Trimmed so a chatty game cannot fill memory. */
  private val lines = mutableStateListOf<String>()
  private var logFile: File? = null

  private var menuOpen by mutableStateOf(false)
  private var logOpen by mutableStateOf(false)
  private var status by mutableStateOf("Starting…")
  private var finished by mutableStateOf(false)

  /** The game is frozen because the player left the app; they choose what happens next. */
  private var paused by mutableStateOf(false)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val app = applicationContext as LauncherApp
    val game = app.library.games.value.firstOrNull { it.id == intent.getStringExtra(EXTRA_GAME) }
    if (game == null || game.exe.isEmpty()) {
      finish()
      return
    }

    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    WindowCompat.setDecorFitsSystemWindows(window, false)
    WindowInsetsControllerCompat(window, window.decorView).apply {
      hide(WindowInsetsCompat.Type.systemBars())
      systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    // Kept as a file too, in the folder reachable over USB, in case the screen cannot be read.
    logFile = File(app.dataRoot, "logs/last-game.log").apply {
      parentFile?.mkdirs()
      writeText("${game.title}: ${game.folder}/${game.exe}\n")
    }
    DiagnosticLog.log("game", "starting \"${game.title}\" (${game.exe})")

    val view =
      GameView(
        this,
        LaunchOptions.parse(game.launchOptions).let { options ->
          GameLaunch(id = game.id, title = game.title, folder = File(game.folder), exe = game.exe, env = options.env, args = options.args, gpuDriver = if (game.gpuDriver == DEVICE_DRIVER) GpuDriver.DEVICE else GpuDriver.TURNIP)
        },
        log = ::addLine,
        onExit = { code ->
          DiagnosticLog.log("game", "\"${game.title}\" ended with status $code")
          // What the game wrote in its own log often says more than Wine does. This runs on the
          // engine's thread, so reading files here is fine.
          if (code != 0) gameView?.gameLogTails()?.forEach(::addLine)
          runOnUiThread {
            // A clean exit goes straight back to the library; anything else stops to show why.
            if (code == 0) leave() else showFailure(describeExit(code))
          }
        },
        onError = { message ->
          DiagnosticLog.log("game", "\"${game.title}\" could not be started: $message")
          runOnUiThread { showFailure(message) }
        },
      )
    gameView = view

    setContent {
      LauncherTheme {
        Box(Modifier.fillMaxSize().background(Palette.Console)) {
          AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
          if (logOpen) LogPanel(game)
          if (menuOpen && !finished && !paused) GameMenu(game)
          if (paused && !finished) PausedPanel(game)
        }
      }
    }
    view.start()
  }

  private fun addLine(line: String) {
    runCatching { logFile?.appendText(line + "\n") }
    if (isNoise(line)) return
    runOnUiThread {
      if (line.startsWith("·")) status = line.removePrefix("· ")
      lines += line
      if (lines.size > MAX_LINES) lines.removeRange(0, lines.size - MAX_LINES)
    }
  }

  /** A sentence for an exit status. Above 128 the process was ended by a signal, not by itself. */
  private fun describeExit(code: Int): String =
    when (code) {
      137 -> "The game's processes were stopped (status 137). Either the game closed or crashed and Wine shut down after it, or Android stopped them. The last lines of the log usually say which."
      139 -> "The game crashed with a memory fault (status 139)."
      134 -> "The game stopped itself after an internal error (status 134)."
      else -> "The game ended with status $code."
    }

  /** Whether a line is the engine's routine chatter, which is kept in the log file but not shown or copied. */
  private fun isNoise(line: String) = line.startsWith("evshim:") || line == "_r_debug not found in ld.so" || "use_lsteamclient lsteamclient disabled" in line

  private fun showFailure(message: String) {
    status = message
    finished = true
    menuOpen = false
    logOpen = true
  }

  /**
   * Leaving the app (Home, another app, the screen turning off) freezes the game rather than
   * letting it run unseen, using battery and playing sound. Coming back does not start it again
   * by itself: the player is asked, because they may have come back to stop it.
   */
  override fun onStop() {
    super.onStop()
    if (!finished && gameView != null && !paused) {
      paused = true
      menuOpen = false
      gameView?.pause()
    }
  }

  private fun continueGame() {
    paused = false
    gameView?.resume()
  }

  /** What the player sees on coming back to a game they left: carry on, or stop it. */
  @Composable
  private fun PausedPanel(game: Game) {
    AlertDialog(
      // Nothing happens by tapping outside: the game stays frozen until one of the two is chosen.
      onDismissRequest = {},
      title = { Text("${game.title} is paused") },
      text = { Muted("The game was frozen when you left it. Continue from where you were, or quit it. Quitting closes the game at once, so anything not saved in the game is lost.") },
      confirmButton = { Button(onClick = ::continueGame, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Continue playing") } },
      dismissButton = { OutlinedButton(onClick = ::leave, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Quit game") } },
    )
  }

  /** Shuts the engine down, then closes the screen. */
  private fun leave() {
    val view = gameView
    gameView = null
    if (view == null) finish() else view.stop { runOnUiThread { finish() } }
  }

  @Composable
  private fun GameMenu(game: Game) {
    AlertDialog(
      onDismissRequest = { menuOpen = false },
      title = { Text(game.title) },
      text = { Muted("Quitting closes the game at once. Save in the game first.") },
      confirmButton = { TextButton(onClick = ::leave, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Quit game") } },
      dismissButton = {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          TextButton(
            onClick = {
              logOpen = !logOpen
              menuOpen = false
            },
            Modifier.focusRing(MaterialTheme.shapes.small),
          ) {
            Text(if (logOpen) "Hide log" else "Show log")
          }
          TextButton(onClick = { menuOpen = false }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Back to game") }
        }
      },
    )
  }

  /** The log over the game: what the engine did and what Wine printed, with a way to copy it out. */
  @Composable
  private fun LogPanel(game: Game) {
    val listState = rememberLazyListState()
    // Follow the newest line.
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) listState.scrollToItem(lines.size - 1) }
    Column(Modifier.fillMaxSize().background(Palette.Console.copy(alpha = if (finished) 1f else 0.85f)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(status, color = if (finished) Palette.WarnText else Palette.Text, style = MaterialTheme.typography.titleSmall)
      LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState) {
        items(lines) { line -> Text(line, style = CodeStyle, color = if (line.startsWith("!")) Palette.DangerText else Palette.ConsoleText) }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // The end of the log is where the reason is, and a short paste survives a chat app that
        // would cut a long one off in the middle.
        Button(onClick = { copy(game, lines.takeLast(COPY_LINES)) }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Copy last $COPY_LINES lines") }
        OutlinedButton(onClick = { copy(game, lines) }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Copy all") }
        if (finished) {
          OutlinedButton(onClick = ::leave, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Close") }
        } else {
          OutlinedButton(onClick = { logOpen = false }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Hide log") }
        }
      }
      Muted("Also saved as ${logFile?.path}", small = true)
    }
  }

  private fun copy(game: Game, text: List<String>) {
    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("${game.title} log", text.joinToString("\n")))
  }

  // While the menu or the log is up, keys belong to the launcher's own buttons, not to the game.
  private val overlayHasInput: Boolean
    get() = menuOpen || finished || logOpen || paused

  // Overriding this is the ordinary way to see every key; the lint rule that objects is about a
  // helper class further up, which AndroidX marks as its own.
  @SuppressLint("RestrictedApi")
  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    if (event.keyCode == KeyEvent.KEYCODE_BACK && !event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD)) {
      if (event.action == KeyEvent.ACTION_UP) {
        when {
          // Back on the paused question means "carry on": the safe one of the two.
          paused -> continueGame()
          finished -> leave()
          logOpen -> logOpen = false
          else -> menuOpen = !menuOpen
        }
      }
      return true
    }
    if (!overlayHasInput && gameView?.handleKey(event) == true) return true
    return super.dispatchKeyEvent(event)
  }

  override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
    if (!overlayHasInput && gameView?.handleMotion(event) == true) return true
    return super.dispatchGenericMotionEvent(event)
  }

  override fun onDestroy() {
    // If the screen is closed any other way, the game must not be left running without a picture.
    gameView?.stop()
    gameView = null
    super.onDestroy()
  }

  companion object {
    private const val EXTRA_GAME = "game"
    private const val MAX_LINES = 2000
    private const val COPY_LINES = 80

    fun intent(context: Context, game: Game): Intent = Intent(context, GameActivity::class.java).putExtra(EXTRA_GAME, game.id)
  }
}
