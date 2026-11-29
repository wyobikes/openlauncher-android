package xyz.dnadve.openlauncher.engine

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import com.winlator.container.Container
import com.winlator.inputcontrols.ExternalController
import com.winlator.renderer.VulkanRenderer
import com.winlator.widget.TouchpadView
import com.winlator.widget.XServerView
import com.winlator.winhandler.WinHandler
import com.winlator.xserver.Keyboard
import com.winlator.xserver.ScreenInfo
import com.winlator.xserver.XServer
import com.winlator.renderer.AHBImage
import java.io.File
import kotlin.concurrent.thread

/**
 * The picture of a running game, and everything behind it. Put this view on screen, call [start],
 * pass it the key and controller events the activity receives, and call [stop] when leaving.
 *
 * It is the one thing the launcher needs to know about the engine: the display server, the
 * renderer, the touchpad layer and the [GameSession] are all made and owned here.
 */
@SuppressLint("ViewConstructor")
class GameView(
  context: Context,
  private val launch: GameLaunch,
  /** Told what the engine is doing and what Wine prints. May be called from any thread. */
  private val log: (String) -> Unit,
  /** Called when the game ends by itself, with its exit status. May be called from any thread. */
  private val onExit: (status: Int) -> Unit,
  /** Called when the game could not be started, with a message for the user. May be called from any thread. */
  private val onError: (message: String) -> Unit,
) : FrameLayout(context) {
  private val xServer: XServer
  private val touchpad: TouchpadView
  private val keyboard: Keyboard
  private var session: GameSession? = null

  init {
    EngineRuntime.applyDefaults()
    xServer = XServer(ScreenInfo(screenSizeFor(context)), false, false)
    // The picture is handed over in the byte order the default (Vulkan) renderer expects.
    AHBImage.setCpuScanoutRgba(false)
    val xServerView = XServerView(context, xServer, Container.DEFAULT_DISPLAY_RENDERER)
    xServerView.isGamescopeMode = false
    val renderer = xServerView.renderer
    // "fifo": wait for the screen's refresh, as upstream does unless told otherwise.
    if (renderer is VulkanRenderer) renderer.setVkPresentMode(2)
    // Wine's own desktop window stays hidden; only the game's windows are shown, and full screen.
    renderer.setUnviewableWMClasses("explorer.exe")
    renderer.forceFullscreenWMClass = File(launch.exe).name
    xServer.renderer = renderer
    touchpad = TouchpadView(context, xServer, true)
    // A touch is a click where the finger is, as on any touch screen. The engine's default is to
    // treat the whole screen as a laptop touchpad that pushes a pointer around, which suits a
    // phone held as a controller but leaves a tablet user tapping a button that never reacts.
    touchpad.setTouchscreenMode(true)
    xServer.winHandler = WinHandler(xServer, xServerView)
    keyboard = Keyboard(xServer)
    GameSession.configureInput(xServer.winHandler, null)
    addView(xServerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    // On top of the picture: turns touches into mouse movement and clicks.
    addView(touchpad, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
  }

  /** Sets the game up and starts it on a background thread. Call once. */
  fun start() {
    val session = GameSession(context.applicationContext, launch, xServer, log, onExit)
    this.session = session
    thread(name = "GameSetup") {
      try {
        session.prepareAndStart()
      } catch (e: Throwable) {
        log("! ${e.javaClass.simpleName}: ${e.message}")
        e.cause?.let { log("!   caused by ${it.javaClass.simpleName}: ${it.message}") }
        log(e.stackTrace.take(8).joinToString("\n") { "!     at $it" })
        runCatching { session.stop() }
        onError(e.message ?: e.javaClass.simpleName)
      }
    }
  }

  /** The end of the game's own log files, if it wrote any (see [GameSession.gameLogTails]). Reads the disk. */
  fun gameLogTails(): List<String> = session?.gameLogTails().orEmpty()

  /** Ends the game on a background thread; [done] is called on that thread when everything has shut down. */
  fun stop(done: () -> Unit = {}) {
    val session = session
    thread(name = "GameStop") {
      runCatching { session?.stop() }
      done()
    }
  }

  /**
   * Freezes the game where it is: its programs are stopped and its sound goes quiet, so it costs
   * no battery while the player is elsewhere. [resume] carries on from the same moment. Both
   * return at once and do the work on a background thread.
   */
  fun pause() {
    val session = session ?: return
    thread(name = "GamePause") { runCatching { session.pause() } }
  }

  fun resume() {
    val session = session ?: return
    thread(name = "GameResume") { runCatching { session.resume() } }
  }

  /** Give this every key event the activity gets; true means the game took it. */
  fun handleKey(event: KeyEvent): Boolean {
    val device = event.device
    if (ExternalController.isGameController(device) && xServer.winHandler.onKeyEvent(event)) return true
    if (Keyboard.isKeyboardDevice(device)) return keyboard.onKeyEvent(event)
    return false
  }

  /** Give this every stick, trigger and mouse event the activity gets; true means the game took it. */
  fun handleMotion(event: MotionEvent): Boolean {
    if (ExternalController.isGameController(event.device) && xServer.winHandler.onGenericMotionEvent(event)) return true
    if (event.isFromSource(InputDevice.SOURCE_MOUSE)) return touchpad.onExternalMouseEvent(event)
    return false
  }

  companion object {
    /**
     * The size of the game's screen, as "WIDTHxHEIGHT": about 720 lines, which is upstream's
     * default and light enough for every supported GPU, in the shape of this device's display so
     * that the picture fills it. A display close to a common shape gets the standard size for it
     * (16:9, 16:10, 4:3), because games offer those; anything else, such as a tall phone, gets
     * its own width.
     */
    fun screenSizeFor(context: Context): String {
      val mode = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)?.mode
      val longSide = maxOf(mode?.physicalWidth ?: 16, mode?.physicalHeight ?: 9)
      val shortSide = minOf(mode?.physicalWidth ?: 16, mode?.physicalHeight ?: 9).coerceAtLeast(1)
      return screenSizeFor(longSide.toFloat() / shortSide)
    }

    fun screenSizeFor(aspect: Float): String {
      val standard = listOf(16f / 9f to "1280x720", 16f / 10f to "1280x800", 4f / 3f to "1280x960")
      standard.firstOrNull { (shape, _) -> kotlin.math.abs(aspect - shape) / shape < 0.02f }?.let { return it.second }
      // An even width, as video modes are.
      val width = (720 * aspect / 2).toInt() * 2
      return "${width.coerceIn(960, 2560)}x720"
    }
  }
}
