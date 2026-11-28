package xyz.dnadve.openlauncher

import android.app.Application
import android.os.Build
import android.util.Log
import app.gamenative.EngineHost
import okhttp3.OkHttpClient
import xyz.dnadve.openlauncher.diagnostics.DiagnosticLog
import xyz.dnadve.openlauncher.download.DownloadQueue
import xyz.dnadve.openlauncher.download.Downloader
import xyz.dnadve.openlauncher.library.ExtractQueue
import xyz.dnadve.openlauncher.library.GameStorage
import xyz.dnadve.openlauncher.library.KeystoreSecretBox
import xyz.dnadve.openlauncher.library.LibraryStore
import xyz.dnadve.openlauncher.library.NativeArchive
import xyz.dnadve.openlauncher.library.SecretBox
import xyz.dnadve.openlauncher.library.SecretSealer
import xyz.dnadve.openlauncher.library.Steam
import timber.log.Timber
import xyz.dnadve.openlauncher.engine.EngineRuntime
import xyz.dnadve.openlauncher.runtime.RuntimeFiles
import xyz.dnadve.openlauncher.runtime.RuntimeInstaller
import xyz.dnadve.openlauncher.runtime.RuntimeManifest
import java.io.File
import java.util.concurrent.TimeUnit

/** Holds the app's long-lived objects; screens reach them through the application context. */
class LauncherApp : Application() {
  override fun onCreate() {
    super.onCreate()
    DiagnosticLog.start(File(filesDir, "diagnostics.log"))
    // The game engine asks its host for the app's folders; tell it who that is before anything uses it.
    EngineHost.context = this
    EngineRuntime.applyDefaults()
    // The engine asks for some runtime files by name when it sets up a game's Windows folder.
    EngineHost.runtimeFile = { id ->
      RuntimeManifest.all.firstOrNull { it.name.substringBefore('.') == id }?.takeIf(runtimeFiles::isReady)?.let(runtimeFiles::file)
    }
    // What the engine reports through its own logger goes into the diagnostic log with everything else.
    Timber.plant(
      object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
          if (priority < Log.INFO) return
          if (t != null) DiagnosticLog.error("engine", "${tag.orEmpty()} $message", t) else DiagnosticLog.log("engine", "${tag.orEmpty()} $message")
        }
      }
    )
    val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
    DiagnosticLog.log(
      "app",
      "Open Launcher $version ($packageName) started on Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}; " +
        "archives are read with ${NativeArchive.version ?: "nothing (libarchive is not available on this device)"}",
    )
    // A crash is the one thing the user cannot describe afterwards, so note it before the app dies.
    // Games left in shared storage by an older build, or copied there over USB, are brought inside.
    Thread({ runCatching { gameStorage.importDropped() } }, "GameImport").start()
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
      DiagnosticLog.error("crash", "The app stopped unexpectedly on thread ${thread.name}", error)
      previous?.uncaughtException(thread, error)
    }
  }

  /**
   * Where the app keeps what the user should be able to reach over USB: downloads, logs, and the
   * folder games can be dropped into. External app storage, with internal storage as a fallback.
   */
  val dataRoot: File by lazy { getExternalFilesDir(null) ?: filesDir }

  /** Finished downloads. An archive stays here only until it has been unpacked into [gamesDir]. */
  val downloadsDir: File by lazy { File(dataRoot, "downloads") }

  /**
   * Installed games, one folder each, in private storage: a game cannot be run from shared
   * storage (see [GameStorage]).
   */
  val gamesDir: File by lazy { File(filesDir, "games") }

  /** Where a game copied over USB is picked up from, and where older builds kept games. */
  val gamesDropDir: File by lazy { File(dataRoot, "games") }

  val gameStorage: GameStorage by lazy { GameStorage(gamesDir, gamesDropDir, library) }

  val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .addInterceptor { chain ->
        // Browser downloads bring the page's own User-Agent; only fill it in when absent.
        val request = chain.request()
        chain.proceed(
          if (request.header("User-Agent") != null) request
          else request.newBuilder().header("User-Agent", "OpenLauncher/0.1").build()
        )
      }
      .build()
  }

  /** Encrypts cookies and tokens before they are stored, with a key held by the device's keystore. */
  val secrets: SecretBox by lazy { KeystoreSecretBox() }

  val library: LibraryStore by lazy { LibraryStore(File(filesDir, "library.json")) }

  /** Matches games to their Steam store entry for the official name and cover. No Steam client is involved. */
  val steam: Steam by lazy { Steam(httpClient, File(filesDir, "art")) }

  val downloader: Downloader by lazy { Downloader(httpClient) }

  val downloads: DownloadQueue by lazy { DownloadQueue(this, SecretSealer(secrets)) }

  /**
   * The game runtime's downloads. They go into the app's private files folder, which is where
   * the engine expects to find the root filesystem archive.
   */
  val runtimeFiles: RuntimeFiles by lazy { RuntimeFiles(filesDir, downloader) }

  val runtime: RuntimeInstaller by lazy { RuntimeInstaller(this) }

  /** Downloaded archives being unpacked into [gamesDir]. */
  val extractions: ExtractQueue by lazy { ExtractQueue(this) }
}
