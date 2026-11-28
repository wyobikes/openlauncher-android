/*
 * Stand-ins for the parts of the GameNative app that its engine code calls.
 *
 * The engine (com.winlator) is kept as upstream wrote it, and upstream's engine reaches into its
 * own app for things this launcher either provides differently or does not have at all: a Steam
 * client, gamescope, frame generation, shader pre-caching. Each class here has upstream's name and
 * the handful of members the engine uses, and gives the neutral answer ("not signed in", "not
 * supported", "nothing to do"). Where the launcher does have something to say, it says it through
 * [EngineHost].
 */
package app.gamenative

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import app.gamenative.events.EventDispatcher
import java.io.File

/** What the app embedding the engine supplies. Set once, before any engine class is used. */
object EngineHost {
    @Volatile var context: Context? = null

    /**
     * The app's private data folder, `/data/data/<package>`. Upstream writes its own package name
     * into several paths; those now ask here, which is the one edit made to its engine files (see
     * engine/README.md). Works before [context] is set, because some of those paths are constants.
     */
    @JvmStatic
    fun dataDir(): String = context?.applicationInfo?.dataDir ?: "/data/data/${android.app.Application.getProcessName().substringBefore(':')}"

    /**
     * Finds a runtime file the engine asks for by name (for example `container_pattern_common`),
     * or returns null if it has not been downloaded. The launcher's runtime installer sets this.
     */
    @Volatile var runtimeFile: (id: String) -> File? = { null }
}

/** Upstream's Application class; the engine only uses it for the event bus and the screen size. */
object PluviaApp {
    @JvmField val events: EventDispatcher = EventDispatcher()

    private fun display(): Display? =
        (EngineHost.context?.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)

    /** The panel's real size as "WxH", longer side first, or null before the host is set. */
    @JvmStatic
    fun getNativeDisplaySize(): String? {
        val mode = display()?.mode ?: return null
        return "${maxOf(mode.physicalWidth, mode.physicalHeight)}x${minOf(mode.physicalWidth, mode.physicalHeight)}"
    }

    /** The size a new container starts with. 720p is what upstream defaults to: light enough for every supported GPU. */
    @JvmStatic fun getDefaultScreenSize(): String = "1280x720"

    @JvmStatic
    fun getDisplayHdrCapabilities(): Display.HdrCapabilities? =
        @Suppress("DEPRECATION") display()?.hdrCapabilities?.takeIf { it.supportedHdrTypes.isNotEmpty() }
}

/** Upstream's main screen; only ever named as the target of an intent. */
class MainActivity

/** Upstream's app-wide settings. The engine reads the Steam identity from it; there is none here. */
object PrefManager {
    val username: String get() = ""
    val steamUserSteamId64: Long get() = 0L
    val refreshToken: String get() = ""
    val customGameManualFolders: Set<String> get() = emptySet()
}

/** Upstream starts a real Steam client inside the container. This launcher never does. */
object SteamBootstrap {
    fun start(vararg unused: Any?): Int = -1

    fun prepareApp(appId: Int) = Unit
}
