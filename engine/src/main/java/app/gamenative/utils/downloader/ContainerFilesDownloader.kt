package app.gamenative.utils.downloader

import android.content.Context
import app.gamenative.EngineHost
import java.io.File

fun interface ProgressCallback {
    fun onProgress(progress: Float)
}

/**
 * Upstream downloads a missing runtime file on the spot. Here the launcher installs the runtime
 * beforehand, so this only looks the file up; null tells the engine it is not there.
 */
fun ensureContainerFileAvailableBlocking(context: Context, componentId: String, onProgress: ProgressCallback? = null): File? =
    EngineHost.runtimeFile(componentId)?.also { onProgress?.onProgress(1f) }
