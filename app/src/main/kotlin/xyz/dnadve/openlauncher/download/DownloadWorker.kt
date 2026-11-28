package xyz.dnadve.openlauncher.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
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
import xyz.dnadve.openlauncher.library.Archives
import xyz.dnadve.openlauncher.library.SecretSealer
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

data class DownloadItem(
  val id: UUID,
  val title: String,
  val status: Status,
  val bytesDone: Long = 0,
  val bytesTotal: Long = 0,
  val error: String? = null,
  /** Extra detail for a finished download, such as where the file went. */
  val note: String? = null,
  /** The finished file, once there is one. */
  val path: String? = null,
  /** The game folder the file was put in, for a download that needs no unpacking (a setup program). */
  val folder: String? = null,
  /** One part of a multi-part archive: it is unpacked when the user says every part is there. */
  val multipart: Boolean = false,
) {
  enum class Status {
    QUEUED,
    RUNNING,
    DONE,
    FAILED,
    CANCELLED,
  }

  val fraction: Float?
    get() = if (bytesTotal > 0) (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f) else null
}

/** The download queue. WorkManager persists it, so it survives the app being closed. */
class DownloadQueue(context: Context, private val sealer: SecretSealer) {
  private val workManager = WorkManager.getInstance(context)

  val items: Flow<List<DownloadItem>> =
    workManager.getWorkInfosByTagFlow(TAG).map { infos -> infos.map(::toItem).sortedBy { it.status.ordinal } }

  /** [headers] are what the browser passed along (cookies, referrer, user agent); they are encrypted at rest. */
  fun enqueue(title: String, url: String, fileName: String? = null, headers: Map<String, String> = emptyMap()) {
    val packedHeaders = DownloadHeaders.pack(headers, sealer)
    val request =
      OneTimeWorkRequestBuilder<DownloadWorker>()
        .setInputData(workDataOf(KEY_URL to url, KEY_NAME to fileName, KEY_TITLE to title, KEY_HEADERS to packedHeaders))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .addTag(TAG)
        .addTag(TITLE_PREFIX + title.take(100))
        .build()
    // Keyed by URL so tapping the same file twice does not download it twice.
    workManager.enqueueUniqueWork("download:$url", ExistingWorkPolicy.KEEP, request)
  }

  fun cancel(id: UUID) {
    workManager.cancelWorkById(id)
  }

  fun clearFinished() {
    workManager.pruneWork()
  }

  private fun toItem(info: WorkInfo): DownloadItem {
    val title = info.tags.firstOrNull { it.startsWith(TITLE_PREFIX) }?.removePrefix(TITLE_PREFIX) ?: "Download"
    val status =
      when (info.state) {
        WorkInfo.State.RUNNING -> DownloadItem.Status.RUNNING
        WorkInfo.State.SUCCEEDED -> DownloadItem.Status.DONE
        WorkInfo.State.FAILED -> DownloadItem.Status.FAILED
        WorkInfo.State.CANCELLED -> DownloadItem.Status.CANCELLED
        else -> DownloadItem.Status.QUEUED
      }
    return DownloadItem(
      id = info.id,
      title = title,
      status = status,
      bytesDone = info.progress.getLong(KEY_DONE, 0),
      bytesTotal = info.progress.getLong(KEY_TOTAL, 0),
      error = info.outputData.getString(KEY_ERROR),
      note = info.outputData.getString(KEY_NOTE),
      path = info.outputData.getString(KEY_PATH),
      folder = info.outputData.getString(KEY_FOLDER),
      multipart = info.outputData.getBoolean(KEY_MULTIPART, false),
    )
  }

  companion object {
    const val TAG = "download"
    const val TITLE_PREFIX = "title:"
    const val KEY_URL = "url"
    const val KEY_NAME = "name"
    const val KEY_TITLE = "title"
    const val KEY_HEADERS = "headers"
    const val KEY_DONE = "done"
    const val KEY_TOTAL = "total"
    const val KEY_ERROR = "error"
    const val KEY_NOTE = "note"
    const val KEY_PATH = "path"
    const val KEY_FOLDER = "folder"
    const val KEY_MULTIPART = "multipart"
  }
}

/**
 * Downloads one file into the app's downloads folder, then hands it on: an archive is queued for
 * unpacking, a Windows program gets its own folder in the games folder. Extraction and adding to
 * the library are separate steps, so a failed extraction never costs the download.
 */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

  override suspend fun doWork(): Result {
    val app = applicationContext as LauncherApp
    val url = inputData.getString(DownloadQueue.KEY_URL) ?: return fail("No URL given")
    val title = inputData.getString(DownloadQueue.KEY_TITLE) ?: "Download"

    // Long downloads need a foreground notification; if the system refuses, carry on in the
    // background and rely on resume + retry.
    runCatching { setForeground(foregroundInfo(title, 0, 0)) }

    val headers = DownloadHeaders.unpack(inputData.getString(DownloadQueue.KEY_HEADERS), SecretSealer(app.secrets))

    // A stable temp name per URL lets a retried job resume the same partial file.
    val temp = File(File(applicationContext.cacheDir, "downloads").apply { mkdirs() }, sha1(url))
    var downloaded = false
    return try {
      val output =
        withContext(Dispatchers.IO) {
          var lastNotified = 0L
          val result =
            app.downloader.download(url, temp, headers, isCancelled = { isStopped }) { done, total ->
              setProgressAsync(workDataOf(DownloadQueue.KEY_DONE to done, DownloadQueue.KEY_TOTAL to (total ?: 0L)))
              val now = System.currentTimeMillis()
              if (now - lastNotified > 1000) {
                lastNotified = now
                runCatching { setForegroundAsync(foregroundInfo(title, done, total ?: 0)) }
              }
            }
          downloaded = true
          val name =
            inputData.getString(DownloadQueue.KEY_NAME)
              ?: result.suggestedName
              ?: Downloader.fileNameFromUrl(url)
              ?: safeName(title)
          val dest = unique(File(app.downloadsDir.apply { mkdirs() }, name))
          if (!result.file.renameTo(dest)) {
            result.file.copyTo(dest, overwrite = true)
            result.file.delete()
          }
          DiagnosticLog.log("download", "\"${DiagnosticLog.label(title)}\" finished: ${DiagnosticLog.describe(dest)} (attempt ${runAttemptCount + 1})")
          handOn(app, dest)
        }
      Result.success(output)
    } catch (e: CancellationException) {
      throw e
    } catch (e: IOException) {
      DiagnosticLog.error("download", "\"${DiagnosticLog.label(title)}\" from ${DiagnosticLog.host(url)} failed on attempt ${runAttemptCount + 1}, after download=$downloaded", e)
      // Network trouble is worth retrying (the partial file is kept); a refusal from the server is not.
      val permanent = downloaded || Regex("HTTP 4\\d\\d").containsMatchIn(e.message.orEmpty())
      if (permanent || runAttemptCount >= 5) fail(e.message ?: "Download failed") else Result.retry()
    } catch (e: Exception) {
      DiagnosticLog.error("download", "\"${DiagnosticLog.label(title)}\" from ${DiagnosticLog.host(url)} failed unexpectedly", e)
      fail(e.message ?: e.javaClass.simpleName)
    }
  }

  /** Decides what a finished download is and starts whatever comes next. Returns what the Downloads page shows. */
  private fun handOn(app: LauncherApp, file: File): Data {
    val saved = workDataOf(DownloadQueue.KEY_NOTE to "Saved as ${file.name}", DownloadQueue.KEY_PATH to file.path)
    return when {
      // Nobody but the user knows when the last part has arrived, so the parts wait for Extract.
      Archives.isMultiVolume(file) -> Data.Builder().putAll(saved).putBoolean(DownloadQueue.KEY_MULTIPART, true).build()
      Archives.isArchive(file) -> saved.also { app.extractions.enqueue(file) }
      // A plain Windows program, usually an installer: give it its own folder in the games folder.
      file.extension.lowercase() in setOf("exe", "msi") -> {
        val folder = Archives.unique(File(app.gamesDir, Archives.safeName(file.nameWithoutExtension)))
        val moved = File(folder, file.name)
        if (folder.mkdirs() && (file.renameTo(moved) || runCatching { file.copyTo(moved); file.delete() }.isSuccess)) {
          workDataOf(DownloadQueue.KEY_NOTE to "Saved as ${file.name}", DownloadQueue.KEY_PATH to moved.path, DownloadQueue.KEY_FOLDER to folder.path)
        } else {
          saved
        }
      }
      else -> saved
    }
  }

  private fun fail(message: String): Result = Result.failure(workDataOf(DownloadQueue.KEY_ERROR to message))

  private fun foregroundInfo(title: String, done: Long, total: Long): ForegroundInfo {
    val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    manager.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
    val notification =
      NotificationCompat.Builder(applicationContext, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setProgress(100, if (total > 0) (done * 100 / total).toInt() else 0, total <= 0)
        .build()
    return ForegroundInfo(id.hashCode(), notification)
  }

  private fun sha1(text: String): String =
    MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

  companion object {
    private const val CHANNEL = "downloads"

    /** A title turned into something a file system accepts. */
    fun safeName(title: String): String =
      title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(120).ifEmpty { "download" }

    /** [file], or `name (2).ext` and so on if that name is taken. */
    fun unique(file: File): File {
      if (!file.exists()) return file
      val base = file.nameWithoutExtension
      val ext = file.extension.let { if (it.isEmpty()) "" else ".$it" }
      return generateSequence(2) { it + 1 }.map { File(file.parentFile, "$base ($it)$ext") }.first { !it.exists() }
    }
  }
}
