package xyz.dnadve.openlauncher.runtime

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import xyz.dnadve.openlauncher.LauncherApp
import xyz.dnadve.openlauncher.diagnostics.DiagnosticLog
import xyz.dnadve.openlauncher.engine.EngineRuntime
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** Where installing the runtime has got to, for the Proton page. */
data class RuntimeInstall(
  val running: Boolean,
  /** What is happening now, such as "Downloading Proton 11.0-3". */
  val step: String? = null,
  /** How far the current step is, from 0 to 1; null when that is not known. */
  val fraction: Float? = null,
  val error: String? = null,
)

/** Starts and watches the one job that downloads and unpacks the game runtime. */
class RuntimeInstaller(context: Context) {
  private val workManager = WorkManager.getInstance(context)

  /** The latest install attempt; null if there has not been one since finished work was last cleared. */
  val state: Flow<RuntimeInstall?> = workManager.getWorkInfosForUniqueWorkFlow(NAME).map { infos -> infos.firstOrNull()?.let(::toInstall) }

  private fun toInstall(info: WorkInfo) =
    RuntimeInstall(
      running = !info.state.isFinished,
      step = info.progress.getString(KEY_STEP) ?: if (info.state == WorkInfo.State.ENQUEUED) "Waiting for a connection" else null,
      fraction = info.progress.getFloat(KEY_FRACTION, -1f).takeIf { it >= 0f },
      error = info.outputData.getString(KEY_ERROR) ?: if (info.state == WorkInfo.State.CANCELLED) "Cancelled" else null,
    )

  fun start() {
    workManager.enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<RuntimeWorker>().build())
  }

  fun cancel() {
    workManager.cancelUniqueWork(NAME)
  }

  /** The latest attempt at installing Mono, the optional extra for .NET games; null if there has been none. */
  val monoState: Flow<RuntimeInstall?> = workManager.getWorkInfosForUniqueWorkFlow(MONO_NAME).map { infos -> infos.firstOrNull()?.let(::toInstall) }

  fun startMono() {
    val request = OneTimeWorkRequestBuilder<RuntimeWorker>().setInputData(workDataOf(KEY_PART to PART_MONO)).build()
    workManager.enqueueUniqueWork(MONO_NAME, ExistingWorkPolicy.KEEP, request)
  }

  fun cancelMono() {
    workManager.cancelUniqueWork(MONO_NAME)
  }

  companion object {
    const val NAME = "runtime-install"
    const val MONO_NAME = "mono-install"
    const val KEY_PART = "part"
    const val PART_MONO = "mono"
    const val KEY_STEP = "step"
    const val KEY_FRACTION = "fraction"
    const val KEY_ERROR = "error"
  }
}

/**
 * Downloads the runtime's files, checks them, and has the engine unpack them. A foreground job,
 * because it takes minutes and should survive the app being put away. Safe to run again after a
 * failure: finished downloads are kept and an interrupted one carries on.
 */
class RuntimeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

  override suspend fun doWork(): Result {
    val app = applicationContext as LauncherApp
    runCatching { setForeground(foregroundInfo("Getting ready", null)) }
    return try {
      withContext(Dispatchers.IO) {
        if (inputData.getString(RuntimeInstaller.KEY_PART) == RuntimeInstaller.PART_MONO) {
          installMono(app)
          return@withContext
        }
        if (EngineRuntime.isInstalled(app)) return@withContext
        val files = app.runtimeFiles
        for (entry in RuntimeManifest.all) {
          report("Downloading ${entry.label}", 0f)
          files.fetch(entry, isCancelled = { isStopped }) { done, total -> report("Downloading ${entry.label}", done.toFloat() / total) }
        }
        DiagnosticLog.log("runtime", "all files downloaded and verified; unpacking")
        EngineRuntime.install(app, files.file(RuntimeManifest.rootFs), files.file(RuntimeManifest.proton)) { step, percent ->
          report(step, percent?.let { it / 100f })
        }
        // Unpacked now; keeping the archives would cost another 270 MB.
        files.discard(RuntimeManifest.rootFs)
        files.discard(RuntimeManifest.proton)
        DiagnosticLog.log("runtime", "installed ${EngineRuntime.PROTON} and the root filesystem; ${DiagnosticLog.freeSpace(app.filesDir)}")
      }
      Result.success()
    } catch (e: CancellationException) {
      throw e
    } catch (e: IOException) {
      DiagnosticLog.error("runtime", "installing the runtime failed", e)
      Result.failure(workDataOf(RuntimeInstaller.KEY_ERROR to (e.message ?: "The runtime could not be installed")))
    } catch (e: Exception) {
      DiagnosticLog.error("runtime", "installing the runtime failed unexpectedly", e)
      Result.failure(workDataOf(RuntimeInstaller.KEY_ERROR to "${e.javaClass.simpleName}: ${e.message}"))
    }
  }

  /** The optional Mono component: one download, unpacked into Proton's shared folder. */
  private fun installMono(app: LauncherApp) {
    if (EngineRuntime.isMonoInstalled(app)) return
    val entry = RuntimeManifest.mono
    report("Downloading ${entry.label}", 0f)
    val archive = app.runtimeFiles.fetch(entry, isCancelled = { isStopped }) { done, total -> report("Downloading ${entry.label}", done.toFloat() / total) }
    report("Unpacking ${entry.label}", null)
    EngineRuntime.installMono(app, archive)
    app.runtimeFiles.discard(entry)
    DiagnosticLog.log("runtime", "installed ${EngineRuntime.MONO}; ${DiagnosticLog.freeSpace(app.filesDir)}")
  }

  private var lastReport = 0L

  /** Passes progress to the page and the notification, a few times a second at most. */
  private fun report(step: String, fraction: Float?) {
    val now = System.currentTimeMillis()
    if (now - lastReport < 300 && fraction != null && fraction > 0f && fraction < 1f) return
    lastReport = now
    setProgressAsync(workDataOf(RuntimeInstaller.KEY_STEP to step, RuntimeInstaller.KEY_FRACTION to (fraction ?: -1f)))
    runCatching { setForegroundAsync(foregroundInfo(step, fraction)) }
  }

  private fun foregroundInfo(step: String, fraction: Float?): ForegroundInfo {
    val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    manager.createNotificationChannel(NotificationChannel(CHANNEL, "Game runtime", NotificationManager.IMPORTANCE_LOW))
    val notification =
      NotificationCompat.Builder(applicationContext, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle("Installing the game runtime")
        .setContentText(step)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setProgress(100, ((fraction ?: 0f) * 100).toInt(), fraction == null)
        .build()
    return ForegroundInfo(NOTIFICATION_ID, notification)
  }

  companion object {
    private const val CHANNEL = "runtime"
    private const val NOTIFICATION_ID = 0x52554e
  }
}
