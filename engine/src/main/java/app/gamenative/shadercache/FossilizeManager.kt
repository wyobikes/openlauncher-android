package app.gamenative.shadercache

import android.content.Context
import com.winlator.container.Container
import com.winlator.core.envvars.EnvVars

/** Upstream can pre-compile shaders with Fossilize. Not offered here yet; see app/gamenative/Host.kt. */
object FossilizeManager {
    @JvmStatic fun applyLaunchEnv(context: Context, container: Container?, envVars: EnvVars) = Unit
}
