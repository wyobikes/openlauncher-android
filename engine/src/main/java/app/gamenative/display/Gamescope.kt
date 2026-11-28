package app.gamenative.display

import android.view.Surface
import com.winlator.container.Container
import com.winlator.core.AppUtils

/**
 * Upstream can present a game through gamescope (a compositor with its own scaling and HDR).
 * That path needs extra runtime files this launcher does not ship yet, so these only carry the
 * setting names and defaults the engine's container format refers to. See app/gamenative/Host.kt.
 */
object GamescopeSettings {
    const val EXTRA_RESHADE = "gamescopeReshade"
    const val EXTRA_SCALER = "gamescopeScalingMode"
    const val EXTRA_OUTPUT_RESOLUTION = "gamescopeOutputResolution"
    const val EXTRA_GUEST_GL = "gamescopeGuestGl"
    const val GUEST_GL_ZINK = "zink"
    const val GUEST_GL_KOPPER = "kopper"
    const val GUEST_GL_DEFAULT = GUEST_GL_ZINK
    const val OUTPUT_RESOLUTION_OFF = "off"
    const val OUTPUT_RESOLUTION_DEFAULT = OUTPUT_RESOLUTION_OFF

    @JvmStatic fun scalerArg(container: Container?): String = ""

    @JvmStatic
    fun outputGeometryArg(container: Container?): String = scanoutSize(container)?.let { " -W ${it[0]} -H ${it[1]}" } ?: ""

    @JvmStatic fun scanoutSize(container: Container?): IntArray? = AppUtils.parseScreenSize(container?.screenSize)
}

/** The native side of the gamescope path. Never started here, so every call reports "no session". */
object GameNativeDrm {
    const val E_NO_SESSION: Int = -2

    @JvmStatic fun nativeStart(socketName: String, surface: Surface, width: Int, height: Int): Int = E_NO_SESSION

    @JvmStatic fun nativeRetargetSurface(surface: Surface, width: Int, height: Int): Int = E_NO_SESSION

    @JvmStatic fun nativeScanoutLayout(): String = ""
}

/** The engine asks its environment for this component to pause and resume gamescope; it is never added here. */
class GamescopeServerComponent : com.winlator.xenvironment.EnvironmentComponent() {
    override fun start() = Unit

    override fun stop() = Unit

    fun pause() = Unit

    fun resume() = Unit
}

object GamescopeCommandQueue
