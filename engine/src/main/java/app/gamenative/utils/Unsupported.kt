/*
 * Upstream features this launcher does not have yet: frame generation (LSFG), FEX code caches,
 * Steam's install markers and its container naming. Each answers "off" or does nothing.
 * See app/gamenative/Host.kt.
 */
package app.gamenative.utils

import android.content.Context
import app.gamenative.enums.Marker
import com.winlator.container.Container
import com.winlator.core.WineRegistryEditor
import com.winlator.core.envvars.EnvVars
import java.io.File

object LsfgVkManager {
    @JvmStatic fun isSupported(container: Container?): Boolean = false

    @JvmStatic fun isArmed(container: Container?): Boolean = false

    @JvmStatic fun ensureRuntimeInstalled(context: Context, container: Container?) = Unit

    @JvmStatic fun writeConfig(container: Container?) = Unit

    @JvmStatic fun disableLayer(container: Container?) = Unit

    @JvmStatic fun applyLaunchEnv(container: Container?, envVars: EnvVars) = Unit

    @JvmStatic fun prepareNativeCache(context: Context, container: Container?) = Unit
}

object LsfgQuickMenuHelper {
    @JvmStatic fun applyDrmSettings(container: Container?) = Unit
}

object FexCodeMaps {
    @JvmStatic fun captureEnabled(vararg unused: Any?): Boolean = false

    @JvmStatic fun indirectBranchesEnabled(): Boolean = false
}

object FexCodeCaches {
    @JvmStatic fun onGuestStarting(vararg unused: Any?) = Unit

    @JvmStatic fun onGuestReady(launcher: Any?) = Unit
}

object MarkerUtils {
    fun removeMarker(dirPath: String, marker: Marker): Boolean = false
}

object ContainerUtils {
    fun extractGameIdFromContainerId(containerId: String): Int = containerId.substringAfterLast('_').toIntOrNull() ?: 0
}

/** The registry entries that tell a game NVIDIA PhysX is installed; copied from upstream once the redistributable is offered. */
object PhysXLayout {
    const val COMPONENT = "physx"

    @JvmStatic fun applyRegistry(systemRegFile: File, enabled: Boolean) = Unit
}
