package xyz.dnadve.openlauncher.library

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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.dnadve.openlauncher.LauncherApp
import xyz.dnadve.openlauncher.diagnostics.DiagnosticLog
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/** Where the unpacking of one downloaded archive has got to. */
data class Extraction(
  val id: UUID,
  val status: Status,
  val bytesDone: Long = 0,
  val bytesTotal: Long = 0,
  /** The game's new folder, once the archive is unpacked. */
  val folder: String? = null,
  val error: String? = null,
) {
  enum class Status {
    QUEUED,
    RUNNING,
    DONE,
    FAILED,
    CANCELLED,
  }

  val active: Boolean
    get() = status == Status.QUEUED || status == Status.RUNNING

  val fraction: Float?
    get() = if (bytesTotal > 0) (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f) else null
}

/**
 * The queue of archives being unpacked. Like the download queue it is kept by WorkManager, so a
 * long extraction carries on when the app is closed and its result is still there afterwards.
 */
class ExtractQueue(context: Context) {
  private val workManager = WorkManager.getInstance(context)

  /**
   * Extractions by the path of the archive they unpack. Every part of a multi-part archive leads
   * to the same extraction, so each part's download can show it.
   */
  val bySource: Flow<Map<String, Extraction>> =
    workManager.getWorkInfosByTagFlow(TAG).map { infos ->
      buildMap {
        // Finished ones first, so that one still in progress wins.
        for (info in infos.sortedBy { it.state.isFinished.not() }) {
          val extraction = toExtraction(info)
          info.tags.filter { it.startsWith(SOURCE_PREFIX) }.forEach { put(it.removePrefix(SOURCE_PREFIX), extraction) }
        }
      }
    }

  /** Queues [archive] (for a multi-part archive, any of its parts) for unpacking. Lists a folder, so not for the main thread. */
  fun enqueue(archive: File) {
    val volumes = if (Archives.isMultiVolume(archive)) Archives.volumeSet(archive) else listOf(archive)
    val request =
      OneTimeWorkRequestBuilder<ExtractWorker>()
        .setInputData(workDataOf(KEY_ARCHIVE to volumes.first().path))
        .addTag(TAG)
        .apply { volumes.forEach { addTag(SOURCE_PREFIX + it.path) } }
        .build()
    // Keyed by the first volume, so pressing Extract on two parts of one archive unpacks it once.
    workManager.enqueueUniqueWork("extract:${volumes.first().path}", ExistingWorkPolicy.KEEP, request)
  }

  fun cancel(id: UUID) {
    workManager.cancelWorkById(id)
  }

  private fun toExtraction(info: WorkInfo): Extraction {
    val status =
      when (info.state) {
        WorkInfo.State.RUNNING -> Extraction.Status.RUNNING
        WorkInfo.State.SUCCEEDED -> Extraction.Status.DONE
        WorkInfo.State.FAILED -> Extraction.Status.FAILED
        WorkInfo.State.CANCELLED -> Extraction.Status.CANCELLED
        else -> Extraction.Status.QUEUED
      }
    return Extraction(
      id = info.id,
      status = status,
      bytesDone = info.progress.getLong(KEY_DONE, 0),
      bytesTotal = info.progress.getLong(KEY_TOTAL, 0),
      folder = info.outputData.getString(KEY_FOLDER),
      error = info.outputData.getString(KEY_ERROR),
    )
  }

  companion object {
    const val TAG = "extract"
    const val SOURCE_PREFIX = "source:"
    const val KEY_ARCHIVE = "archive"
    const val KEY_DONE = "done"
    const val KEY_TOTAL = "total"
    const val KEY_FOLDER = "folder"
    const val KEY_ERROR = "error"
  }
}

/**
 * Unpacks one archive into its own folder in the games folder. The archive is deleted once it has
 * been unpacked without error, because a phone rarely has room for a game twice; if anything goes
 * wrong the archive is left alone and Extract can be pressed again.
 */
class ExtractWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

  override suspend fun doWork(): Result {
    val app = applicationContext as LauncherApp
    val archive = inputData.getString(ExtractQueue.KEY_ARCHIVE)?.let(::File) ?: return fail("No archive given")
    if (!archive.exists()) return fail("The downloaded file is missing.")
    val title = Archives.archiveStem(archive)
    runCatching { setForeground(foregroundInfo(title, 0, 0)) }

    return try {
      // One at a time: two games unpacking at once would only fight over the same storage.
      val folder =
        oneAtATime.withLock {
          withContext(Dispatchers.IO) {
            val games = app.gamesDir.apply { mkdirs() }
            // With nothing else unpacking, any half-unpacked folder is what a crash left behind.
            games.listFiles { file -> file.name.startsWith(Archives.STAGING_PREFIX) }?.forEach { it.deleteRecursively() }
            val volumes = if (Archives.isMultiVolume(archive)) Archives.volumeSet(archive) else listOf(archive)
            var lastNotified = 0L
            val result =
              Archives.extractInto(archive, games, isCancelled = { isStopped }) { done, total ->
                setProgressAsync(workDataOf(ExtractQueue.KEY_DONE to done, ExtractQueue.KEY_TOTAL to total))
                val now = System.currentTimeMillis()
                if (now - lastNotified > 1000) {
                  lastNotified = now
                  runCatching { setForegroundAsync(foregroundInfo(title, done, total)) }
                }
              }
            volumes.forEach { it.delete() }
            DiagnosticLog.log("extract", "\"$title\" unpacked from ${volumes.size} file(s) into \"${result.name}\"")
            result
          }
        }
      Result.success(workDataOf(ExtractQueue.KEY_FOLDER to folder.path))
    } catch (e: CancellationException) {
      throw e
    } catch (e: IOException) {
      DiagnosticLog.error("extract", "\"$title\" could not be unpacked: ${DiagnosticLog.describe(archive)}", e)
      fail(e.message ?: "The archive could not be unpacked")
    } catch (e: Exception) {
      DiagnosticLog.error("extract", "\"$title\" failed unexpectedly", e)
      fail(e.message ?: e.javaClass.simpleName)
    }
  }

  private fun fail(message: String): Result = Result.failure(workDataOf(ExtractQueue.KEY_ERROR to message))

  private fun foregroundInfo(title: String, done: Long, total: Long): ForegroundInfo {
    val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    manager.createNotificationChannel(NotificationChannel(CHANNEL, "Extracting", NotificationManager.IMPORTANCE_LOW))
    val notification =
      NotificationCompat.Builder(applicationContext, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setContentTitle("Extracting $title")
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setProgress(100, if (total > 0) (done * 100 / total).toInt() else 0, total <= 0)
        .build()
    return ForegroundInfo(id.hashCode(), notification)
  }

  companion object {
    private const val CHANNEL = "extracting"
    private val oneAtATime = Mutex()
  }
}
