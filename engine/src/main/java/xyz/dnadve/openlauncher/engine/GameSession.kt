package xyz.dnadve.openlauncher.engine

import android.content.Context
import android.util.Log
import com.winlator.alsaserver.ALSAClient
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import com.winlator.contents.AdrenotoolsManager
import com.winlator.contents.ContentsManager
import com.winlator.core.Callback
import com.winlator.core.DXVKHelper
import com.winlator.core.DefaultVersion
import com.winlator.core.FileUtils
import com.winlator.core.GPUHelper
import com.winlator.core.GPUInformation
import com.winlator.core.KeyValueSet
import com.winlator.core.ProcessHelper
import com.winlator.core.SharedComponents
import com.winlator.core.TarCompressorUtils
import com.winlator.core.WineInfo
import com.winlator.core.WineRegistryEditor
import com.winlator.core.WineUtils
import com.winlator.core.envvars.EnvVars
import com.winlator.fexcore.FEXCoreManager
import com.winlator.winhandler.WinHandler
import com.winlator.xconnector.UnixSocketConfig
import com.winlator.xenvironment.ImageFs
import com.winlator.xenvironment.XEnvironment
import com.winlator.xenvironment.components.ALSAServerComponent
import com.winlator.xenvironment.components.BionicProgramLauncherComponent
import com.winlator.xenvironment.components.NetworkInfoUpdateComponent
import com.winlator.xenvironment.components.PulseAudioComponent
import com.winlator.xenvironment.components.SysVSharedMemoryComponent
import com.winlator.xenvironment.components.WineRequestComponent
import com.winlator.xenvironment.components.XServerComponent
import com.winlator.xserver.XServer
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** What is needed to start one game. */
data class GameLaunch(
  /** Names the game's Windows folder; the library's id for the game. */
  val id: String,
  val title: String,
  /** The folder the game's files are in. It becomes drive A: inside Wine. */
  val folder: File,
  /** The program to run, relative to [folder], with forward slashes. */
  val exe: String,
  /** Extra environment variables for the game, set after the engine's own so they can override them. */
  val env: Map<String, String> = emptyMap(),
  /** Arguments passed to the game's program. */
  val args: List<String> = emptyList(),
  val gpuDriver: GpuDriver = GpuDriver.TURNIP,
)

/** Which Vulkan driver a game's graphics go through. */
enum class GpuDriver {
  /**
   * Turnip, the open-source driver for Adreno GPUs packed into the app (see [EngineRuntime.TURNIP]),
   * wherever the device can use it, and the device's own everywhere else. The default: on the test
   * tablet a game that lost its graphics device on the maker's driver ran on this one.
   */
  TURNIP,

  /** The one the device's maker installed, even where Turnip could be used. */
  DEVICE,
}

/**
 * Runs one game: gives it a Windows folder (a "container") the first time, puts the pieces a game
 * needs into it (DirectX-to-Vulkan libraries, the x86 translator, the graphics wrapper), then
 * starts the engine's display, sound and input servers and Wine itself.
 *
 * This is the launcher's own, much smaller version of what GameNative's `XServerScreen` does. It
 * keeps to the steps that screen needs for a plain X11 session with no Steam client; where a step
 * was copied, the settings and their order are upstream's.
 *
 * [prepareAndStart] and [stop] block and must be called off the main thread.
 */
class GameSession(
  private val context: Context,
  private val launch: GameLaunch,
  private val xServer: XServer,
  /** Told each thing the session does and each line Wine prints. Called from background threads. */
  private val log: (String) -> Unit,
  /** Called once when the game's process ends, with its exit status. */
  private val onExit: (status: Int) -> Unit,
) {
  private var environment: XEnvironment? = null
  private var windowsFolder: File? = null
  private val startedAt = System.currentTimeMillis()
  private val outputCallback = Callback<String> { line -> log(line) }

  @Volatile private var stopped = false

  fun prepareAndStart() {
    EngineRuntime.applyDefaults()
    if (!EngineRuntime.isInstalled(context)) throw IOException("The game runtime is not installed. Install it on the Proton page first.")
    // Wine reading a game through Android's shared storage has been seen to crash the system
    // service behind it, after which Android kills the game. Refuse rather than risk that.
    if (launch.folder.path.startsWith("/storage/") || launch.folder.path.startsWith("/sdcard") || launch.folder.path.startsWith("/mnt/")) {
      throw IOException("This game is still in shared storage (${launch.folder.path}). It is moved into the app's own storage when the app starts; wait a moment and try again.")
    }
    val exeFile = File(launch.folder, launch.exe)
    if (!exeFile.isFile) throw IOException("The game's executable is missing: ${exeFile.path}")

    // What the game's files say about it goes at the top of the log: when a game fails, this is
    // the first thing anyone diagnosing it wants to know.
    val facts = GameProbe.probe(launch.folder, launch.exe)
    step("This game: ${facts.summary}")
    facts.problems(EngineRuntime.isMonoInstalled(context)).forEach { step("Note: $it") }
    facts.notes.forEach { step("Note: $it") }

    val imageFs = ImageFs.find(context)
    val rootDir = imageFs.rootDir
    step("Stopping anything left from an earlier game")
    ProcessHelper.hardKillStaleWineProcesses()

    val contents = ContentsManager(context).apply { syncContents() }
    val containers = ContainerManager(context)
    val container = containers.getContainerById(launch.id) ?: createContainer(imageFs)
    // The engine's built-in default is the driver for its other kind of container. A Windows
    // folder made by an earlier build of this app may still carry it.
    if (!container.graphicsDriver.startsWith("wrapper", ignoreCase = true)) {
      container.graphicsDriver = GRAPHICS_WRAPPER
      container.saveData()
    }
    step("Using the Windows folder ${container.rootDir.path}")
    windowsFolder = container.rootDir
    containers.activateContainer(container)

    val wineInfo = WineInfo.fromIdentifier(context, contents, container.wineVersion)
    imageFs.setWinePath(wineInfo.path)
    step("Wine is ${wineInfo.identifier()} at ${wineInfo.path}")

    val firstBoot = container.getExtra("appVersion").isEmpty()
    if (firstBoot) firstBootSetup(container, containers, contents, imageFs, wineInfo)

    // The game's folder may have moved since the Windows folder was made.
    val drives = drivesFor(launch.folder)
    if (container.drives != drives) {
      container.drives = drives
      container.saveData()
    }
    WineUtils.createDosdevicesSymlinks(context, container)

    // An earlier build of this app set the simpler ALSA sound path, which stutters on a real device.
    if (container.audioDriver != AUDIO_DRIVER) {
      container.audioDriver = AUDIO_DRIVER
      container.saveData()
    }

    applyRegistryFixes(facts, imageFs)

    val envVars = EnvVars()
    installDirectX(container)
    setUpGraphics(container, imageFs, envVars, firstBoot)
    setAudioDriver(container, imageFs)

    envVars.put("LC_ALL", container.lC_ALL)
    envVars.put("MESA_DEBUG", "silent")
    envVars.put("MESA_NO_ERROR", "1")
    envVars.put("WINEPREFIX", imageFs.wineprefix)
    // Errors only. Wine can also trace programs starting and stopping, and exceptions inside
    // them, but on a real game those run to thousands of lines a second: one game filled a 150 KB
    // log in under a minute, all of it written while it was trying to play. A player chasing a
    // failure can ask for more in the game's launch options, e.g. WINEDEBUG=+seh,+process.
    envVars.put("WINEDEBUG", "err+all,fixme-all")
    // Warnings and errors only: at "info" DXVK lists every feature of the GPU, hundreds of lines.
    envVars.put("DXVK_LOG_LEVEL", "warn")
    envVars.put("DXVK_LOG_PATH", "none")
    // Where the path redirector sends the root filesystem's built-in paths (native/redirect-shim).
    envVars.put("OL_IMAGEFS", rootDir.path)
    // Where the controller shim finds the shared memory the engine writes controller state to.
    envVars.put("EVSHIM_BASE_PATH", context.filesDir.path)
    // No Steam client is running, so Proton must not look for one.
    envVars.put("PROTON_DISABLE_LSTEAMCLIENT", "1")
    envVars.putAll(container.envVars)
    envVars.remove("DXVK_FRAME_RATE")
    envVars.remove("VKD3D_FRAME_RATE")
    if (!envVars.has("WINEESYNC")) envVars.put("WINEESYNC", "1")
    // Windows looks for a program's libraries along this path as well as beside the program.
    envVars.put("WINEPATH", "A:\\")
    // What follows from the game's own files (see GameProbe), each said in the log.
    val overrides = LinkedHashMap<String, String>()
    for (fix in facts.fixes) {
      if (fix.env.isEmpty() && fix.dllOverrides.isEmpty() && fix.args.isEmpty()) continue
      step(fix.why)
      fix.env.forEach { (name, value) -> envVars.put(name, value) }
      overrides.putAll(fix.dllOverrides)
    }
    // The player's own launch options have the last word.
    launch.env.forEach { (name, value) -> envVars.put(name, value) }
    if (overrides.isNotEmpty()) envVars.put("WINEDLLOVERRIDES", mergeDllOverrides(overrides, envVars.get("WINEDLLOVERRIDES")))

    FileUtils.clear(imageFs.tmpDir)
    val launcher = BionicProgramLauncherComponent(contents, contents.getProfileByEntryName(container.wineVersion))
    // Upstream would choose gamescope on some devices; this session is always plain X11.
    launcher.setGamescopeModeOverride(false)
    launcher.setContainer(container)
    launcher.setWineInfo(wineInfo)
    val windowsPath = "A:\\" + launch.exe.replace('/', '\\')
    // Arguments follow the program, as upstream passes its "exec args"; one with a space in it is quoted.
    val allArguments = launch.args + facts.fixes.flatMap { it.args }.filter { it !in launch.args }
    val arguments = allArguments.joinToString("") { " " + if (it.isEmpty() || it.any(Char::isWhitespace)) "\"$it\"" else it }
    launcher.guestExecutable = "wine explorer /desktop=shell,${xServer.screenInfo} winhandler.exe \"$windowsPath\"$arguments"
    launcher.setWorkingDir(exeFile.parentFile)
    launcher.isWoW64Mode = container.isWoW64Mode
    launcher.bindingPaths = container.drivesIterator().map { it[1] }.toTypedArray()
    launcher.box64Version = container.box64Version
    launcher.box64Preset = container.box64Preset
    launcher.setFEXCorePreset(container.fexCorePreset)

    val rootPath = rootDir.path
    val environment = XEnvironment(context, imageFs)
    environment.addComponent(SysVSharedMemoryComponent(xServer, UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.SYSVSHM_SERVER_PATH)))
    environment.addComponent(XServerComponent(xServer, UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.XSERVER_PATH)))
    environment.addComponent(NetworkInfoUpdateComponent())
    if (container.audioDriver == "alsa") {
      envVars.put("ANDROID_ALSA_SERVER", rootPath + UnixSocketConfig.ALSA_SERVER_PATH)
      envVars.put("ANDROID_ASERVER_USE_SHM", "true")
      environment.addComponent(ALSAServerComponent(UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.ALSA_SERVER_PATH), ALSAClient.Options.fromKeyValueSet(null)))
    } else {
      installPulseAudio()
      envVars.put("PULSE_SERVER", rootPath + UnixSocketConfig.PULSE_SERVER_PATH)
      // Sound out, no microphone.
      environment.addComponent(PulseAudioComponent(UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.PULSE_SERVER_PATH), container.pulseaudioLowLatency, false, true))
    }

    launcher.envVars = EnvVars().apply { putAll(envVars) }
    launcher.setTerminationCallback { status ->
      step("The game's process ended with status $status after ${(System.currentTimeMillis() - startedAt) / 1000} seconds")
      if (status != 0 && !stopped) reportAftermath()
      if (!stopped) onExit(status ?: -1)
    }
    environment.addComponent(launcher)
    environment.addComponent(WineRequestComponent())
    FEXCoreManager.ensureAppConfigOverrides(context)

    ProcessHelper.addDebugCallback(outputCallback)
    step("Starting: ${launcher.guestExecutable}")
    this.environment = environment
    xServer.winHandler.start()
    try {
      environment.startEnvironmentComponents()
    } catch (e: Exception) {
      stop()
      throw IOException("The engine could not be started: ${e.message}", e)
    }
    watchForExit()
  }

  /**
   * Notices when the game has closed. Wine's desktop and services keep running after the game's
   * own program exits, so the process this session started never ends by itself and the last
   * picture would stay on screen for ever. As upstream does, this asks the helper program inside
   * Wine for the list of running Windows programs: once something other than Wine's own programs
   * has been seen, and then is gone on two checks in a row, the game is over.
   */
  private fun watchForExit() {
    val handler = xServer.winHandler
    val lock = Object()
    var names = ArrayList<String>()
    var complete: List<String>? = null
    handler.setOnGetProcessInfoListener { index, count, info ->
      synchronized(lock) {
        if (index == 0) names = ArrayList()
        if (info != null) names.add(info.name.substringAfterLast('\\').substringAfterLast('/').lowercase().removeSuffix(".exe"))
        if (count == 0 || names.size >= count) {
          complete = names
          lock.notifyAll()
        }
      }
    }
    thread(name = "GameExitWatch", isDaemon = true) {
      var seenGame = false
      var announced = false
      var emptyChecks = 0
      while (!stopped) {
        Thread.sleep(1500)
        val running =
          synchronized(lock) {
            complete = null
            runCatching { handler.listProcesses() }
            if (complete == null) lock.wait(2000)
            complete
          } ?: continue
        val games = running.filter { it !in WINE_PROGRAMS }
        if (games.isNotEmpty()) {
          // A program still starting up is listed before it has a name; it counts as running,
          // but the log waits for the names.
          val named = games.filter { it.isNotBlank() }
          if (!announced && named.isNotEmpty()) {
            step("Running: ${named.joinToString(", ")}")
            announced = true
          }
          seenGame = true
          emptyChecks = 0
        } else if (seenGame && ++emptyChecks >= 2) {
          step("The game has closed")
          if (!stopped) onExit(0)
          return@thread
        }
      }
    }
  }

  /** Unpacks PulseAudio's helper program and modules next to the app's files, once per version of them. */
  private fun installPulseAudio() {
    val dir = File(context.filesDir, "pulseaudio")
    val marker = File(dir, ".version")
    if (runCatching { marker.readText() }.getOrNull() == PULSEAUDIO_ASSET) return
    step("Installing the sound server")
    dir.deleteRecursively()
    dir.mkdirs()
    if (!TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context.assets, PULSEAUDIO_ASSET, dir, null)) {
      throw IOException("The sound server could not be unpacked; it should be inside the app")
    }
    marker.writeText(PULSEAUDIO_ASSET)
  }

  /** Stops the game's programs where they are and quietens its sound. See [GameView.pause]. */
  fun pause() {
    if (stopped) return
    step("Paused")
    environment?.onPause()
  }

  fun resume() {
    if (stopped) return
    environment?.onResume()
    step("Continued")
  }

  /** Ends the game and shuts the engine's servers down. Safe to call more than once. */
  fun stop() {
    if (stopped) return
    stopped = true
    runCatching { xServer.winHandler.stop() }
    runCatching { environment?.stopEnvironmentComponents() }
    ProcessHelper.removeDebugCallback(outputCallback)
    environment = null
  }

  /**
   * The end of whatever log files the game itself wrote while it ran. Many games say why they
   * stopped only there: Unity games, for one, keep a `Player.log` in the Windows user's folder.
   * Looks in that folder and beside the game's program. Reads the disk; call off the main thread.
   */
  fun gameLogTails(lines: Int = 40): List<String> {
    val places = listOfNotNull(windowsFolder?.let { File(it, ".wine/drive_c/users") }, File(launch.folder, launch.exe).parentFile)
    val logs =
      places.flatMap { place ->
        place.walkTopDown().maxDepth(8)
          .filter { it.isFile && it.lastModified() >= startedAt - 2000 && it.length() > 0 && isLogName(it.name) }
          .take(200).toList()
      }
    return logs.sortedByDescending { it.lastModified() }.take(3).flatMap { file ->
      val tail = runCatching { file.useLines { all -> all.toList().takeLast(lines) } }.getOrDefault(emptyList())
      listOf("· The game's own log, ${file.name} (last ${tail.size} lines):") + tail.map { "  $it" }
    }
  }

  /**
   * Notes what could tell apart the ways a game can be cut short: whether Wine's other programs
   * outlived it (then only the game went), and anything a dying program wrote to Android's log,
   * which is where a crash in native code says what it was.
   */
  private fun reportAftermath() {
    runCatching {
      Thread.sleep(500)
      val left = ProcessHelper.listRunningWineProcesses()
      step(if (left.isEmpty()) "No Wine programs are left running: everything stopped together" else "${left.size} Wine programs were still running afterwards: only part of Wine stopped")
    }
    runCatching {
      val process = ProcessBuilder("logcat", "-d", "-t", "600", "-v", "brief").redirectErrorStream(true).start()
      val interesting = Regex("Fatal signal|SIGSEGV|SIGABRT|SIGILL|SIGBUS|abort|FEX|linker|CANNOT LINK|dlopen failed|Out of memory|lowmem|killed", RegexOption.IGNORE_CASE)
      val found = process.inputStream.bufferedReader().useLines { all -> all.filter { interesting.containsMatchIn(it) && "GameSession" !in it }.toList().takeLast(25) }
      process.destroy()
      if (found.isNotEmpty()) {
        step("From Android's log:")
        found.forEach { log("  $it") }
      }
    }
  }

  private fun isLogName(name: String): Boolean {
    val lower = name.lowercase()
    return lower.endsWith(".log") || lower == "output_log.txt" || lower == "error.log" || lower.startsWith("crash") && lower.endsWith(".txt")
  }

  private fun step(message: String) {
    Log.i(TAG, message)
    log("· $message")
  }

  /**
   * The drive list in the engine's own format: letter, colon, path, with nothing between drives.
   * A: is the game. D: and E: are given because the engine otherwise adds its own, and its D: is
   * the shared Downloads folder, which must be kept away from Wine (see [prepareAndStart]): here
   * D: is the folder all games are in and E: a private scratch folder.
   */
  private fun drivesFor(folder: File): String {
    val scratch = File(context.filesDir, "drive_e").apply { mkdirs() }
    return "A:${folder.path}D:${folder.parentFile?.path ?: folder.path}E:${scratch.path}"
  }

  /**
   * Makes the game's Windows folder. Upstream's `ContainerManager.createContainer` is not used
   * because for this kind of container it makes a "thin" folder layered over a shared one, which
   * needs another preloaded library this app does not ship; this makes an ordinary, complete one.
   */
  private fun createContainer(imageFs: ImageFs): Container {
    step("Creating a Windows folder for ${launch.title}")
    val dir = File(imageFs.rootDir, "home/${ImageFs.USER}-${launch.id}")
    if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create ${dir.path}")
    val container = Container(launch.id)
    container.rootDir = dir
    container.loadData(JSONObject().put("id", launch.id).put("name", launch.title))
    container.containerVariant = Container.BIONIC
    container.wineVersion = EngineRuntime.PROTON
    container.graphicsDriver = GRAPHICS_WRAPPER
    container.drives = drivesFor(launch.folder)
    // Upstream picks gamescope on Adreno; the files for that are not part of this runtime.
    container.displayServer = "x11"
    container.audioDriver = AUDIO_DRIVER
    // The newest FEX that is packed into the app. Upstream's default is a download.
    container.setFEXCoreVersion(BUNDLED_FEX)
    // Wine's own versions of these Windows components, instead of archives this app does not carry.
    container.winComponents = Container.DEFAULT_WINCOMPONENTS.replace("=1", "=0")
    container.saveData()
    return container
  }

  /** What a new Windows folder needs once: the helper programs, Proton's starter files, and Wine's settings. */
  private fun firstBootSetup(container: Container, containers: ContainerManager, contents: ContentsManager, imageFs: ImageFs, wineInfo: WineInfo) {
    step("First start: unpacking the Windows folder template")
    if (!containers.extractContainerPatternCommon(imageFs.rootDir, null)) {
      throw IOException("The Windows folder template could not be unpacked. Install the runtime again on the Proton page.")
    }
    step("First start: unpacking Proton's starter files")
    if (!containers.extractContainerPatternFile(container.wineVersion, contents, container.rootDir, null)) {
      throw IOException("Proton's starter files could not be unpacked")
    }
    step("First start: applying Wine settings")
    WineUtils.applySystemTweaks(context, wineInfo)
    WineUtils.changeServicesStatus(container, container.startupSelection != Container.STARTUP_SELECTION_NORMAL)
    container.putExtra("appVersion", "1")
    container.putExtra("imgVersion", imageFs.version)
    container.putExtra("dxwrapper", null)
    container.putExtra("audioDriver", null)
    container.saveData()
  }

  /**
   * Writes what a game expects an installer to have left in the registry (see [GameProbe]).
   * A value that is already there is left alone, so a player's own change survives.
   */
  private fun applyRegistryFixes(facts: GameFacts, imageFs: ImageFs) {
    val values = facts.fixes.flatMap { fix -> fix.registry.map { fix.why to it } }
    if (values.isEmpty()) return
    runCatching {
      WineRegistryEditor(File(imageFs.rootDir, ImageFs.WINEPREFIX + "/system.reg")).use { registry ->
        registry.setCreateKeyIfNotExist(true)
        for ((why, value) in values) {
          if (registry.getStringValue(value.key, value.name, "").isNullOrEmpty()) {
            step(why)
            registry.setStringValue(value.key, value.name, value.value)
          }
        }
      }
    }.onFailure { step("A registry setting could not be written: ${it.message}") }
  }

  /**
   * Puts DXVK (Direct3D 9 to 11 on Vulkan), D8VK (Direct3D 8) and vkd3d-proton (Direct3D 12) into
   * the Windows folder, once per version.
   */
  private fun installDirectX(container: Container) {
    val version = DXVKHelper.parseConfig(container.dxWrapperConfig).get("version", DefaultVersion.DXVK)
    val dxvk = "dxvk-$version"
    val vkd3d = "vkd3d-${DefaultVersion.VKD3D}"
    // Recorded together, so that a Windows folder made before Direct3D 12 was covered gets it added.
    val wanted = "$dxvk+$vkd3d"
    if (container.getExtra("dxwrapper") == wanted) return
    step("Installing $dxvk and $vkd3d")
    val windowsDir = File(ImageFs.find(context).rootDir, ImageFs.WINEPREFIX + "/drive_c/windows")
    if (!SharedComponents.extractAndLink(context, dxvk, TarCompressorUtils.Type.ZSTD, "dxwrapper/$dxvk.tzst", windowsDir, null)) {
      throw IOException("$dxvk could not be unpacked; it should be inside the app")
    }
    // Direct3D 12, by vkd3d-proton. Upstream installs it only when a game is known to need it,
    // which it learns from a store's records; a game here is just a folder, so it is always put
    // in. A game that never asks for Direct3D 12 never loads it. Wine's own Direct3D 12, which it
    // replaces, is not up to running games.
    if (!SharedComponents.extractAndLink(context, vkd3d, TarCompressorUtils.Type.ZSTD, "dxwrapper/$vkd3d.tzst", windowsDir, null)) {
      step("$vkd3d could not be unpacked; Direct3D 12 games will not work")
    }
    val d8vk = "d8vk-${DefaultVersion.D8VK}"
    SharedComponents.extractAndLink(context, d8vk, TarCompressorUtils.Type.ZSTD, "dxwrapper/$d8vk.tzst", windowsDir, null)
    container.putExtra("dxwrapper", wanted)
    container.saveData()
  }

  /**
   * The Vulkan wrapper that lets the runtime's Linux graphics code use Android's GPU driver, and
   * the settings it reads. Follows the Bionic branch of upstream's `extractGraphicsDriverFiles`.
   */
  private fun setUpGraphics(container: Container, imageFs: ImageFs, envVars: EnvVars, firstBoot: Boolean) {
    val config = KeyValueSet(container.graphicsDriverConfig)
    val rootDir = imageFs.rootDir
    DXVKHelper.setEnvVars(context, DXVKHelper.parseConfig(container.dxWrapperConfig), envVars)
    DXVKHelper.setVKD3DEnvVars(context, DXVKHelper.parseConfig(container.dxWrapperConfig), envVars)
    if (!container.isUseDRI3) envVars.put("MESA_VK_WSI_DEBUG", "sw")
    envVars.put("VK_ICD_FILENAMES", imageFs.shareDir.path + "/vulkan/icd.d/wrapper_icd.aarch64.json")
    envVars.put("GALLIUM_DRIVER", "zink")
    envVars.put("LIBGL_KOPPER_DISABLE", "true")

    // Adreno reads the compressed texture formats games use by itself; other GPUs have them converted.
    val isAdreno = GPUInformation.getVendorID(null, null) == 0x5143
    selectGpuDriver(container, config, imageFs, envVars, isAdreno)

    val wrapper = container.graphicsDriver.lowercase()
    if (firstBoot || wrapper != container.getExtra("lastInstalledMainWrapper")) {
      step("Installing the graphics wrapper ($wrapper)")
      // Only the standard wrapper is packed into the app.
      if (!TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context.assets, "graphics_driver/wrapper.tzst", rootDir, null)) {
        throw IOException("The graphics wrapper could not be unpacked; it should be inside the app")
      }
      TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context.assets, "graphics_driver/extra_libs.tzst", rootDir, null)
      // OpenGL for Windows programs, drawn through Vulkan.
      TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context.assets, "graphics_driver/zink_dlls.tzst", File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows"), null)
      container.putExtra("lastInstalledMainWrapper", wrapper)
      container.saveData()
    }

    envVars.put("WRAPPER_VK_VERSION", (config.get("vulkanVersion") ?: "1.0") + "." + GPUHelper.vkVersionPatch())
    envVars.put("WRAPPER_EXTENSION_BLACKLIST", config.get("blacklistedExtensions"))
    val gpuName = config.get("gpuName")
    if (gpuName != "Device") {
      envVars.put("WRAPPER_DEVICE_NAME", GPUInformation.getCardNameFromGPUName(context, gpuName))
      envVars.put("WRAPPER_DEVICE_ID", GPUInformation.getDeviceIdFromGPUName(context, gpuName))
      envVars.put("WRAPPER_VENDOR_ID", GPUInformation.getVendorIdFromGPUName(context, gpuName))
    }
    config.get("maxDeviceMemory", "0").toIntOrNull()?.takeIf { it > 0 }?.let { envVars.put("WRAPPER_VMEM_MAX_SIZE", it.toString()) }
    val presentMode = config.get("presentMode")
    if (presentMode.contains("immediate")) envVars.put("WRAPPER_MAX_IMAGE_COUNT", "1")
    envVars.put("MESA_VK_WSI_PRESENT_MODE", presentMode)
    envVars.put("WRAPPER_RESOURCE_TYPE", config.get("resourceType"))
    if (config.get("syncFrame") == "1") envVars.put("MESA_VK_WSI_DEBUG", "forcesync")
    envVars.put("WRAPPER_DISABLE_PRESENT_WAIT", config.get("disablePresentWait"))

    val compute = config.get("bcnEmulationType") == "compute" && !isAdreno
    when (config.get("bcnEmulation")) {
      "auto" -> {
        if (compute) {
          envVars.put("ENABLE_BCN_COMPUTE", "1")
          envVars.put("BCN_COMPUTE_AUTO", "1")
        }
        envVars.put("WRAPPER_EMULATE_BCN", "3")
      }
      "full" -> {
        if (compute) {
          envVars.put("ENABLE_BCN_COMPUTE", "1")
          envVars.put("BCN_COMPUTE_AUTO", "0")
        }
        envVars.put("WRAPPER_EMULATE_BCN", "2")
      }
      "none" -> envVars.put("WRAPPER_EMULATE_BCN", "0")
      else -> envVars.put("WRAPPER_EMULATE_BCN", "1")
    }
    envVars.put("WRAPPER_USE_BCN_CACHE", config.get("bcnEmulationCache"))
    envVars.put("WRAPPER_BCN_GPU", if (config.get("transcoder", "cpu").equals("gpu", ignoreCase = true)) "1" else "0")
    envVars.put("WRAPPER_ASTC_BLOCK", if (config.get("quality", "low").equals("high", ignoreCase = true)) "4x4" else "8x8")
  }

  /**
   * Points the graphics wrapper at the driver the player chose for this game. The wrapper uses
   * the device's own driver unless it is handed another through the ADRENOTOOLS variables, which
   * the engine's driver manager fills in for a driver installed in the app's files. The choice is
   * also written into the Windows folder's settings (where upstream keeps it) and said in the log.
   */
  private fun selectGpuDriver(container: Container, config: KeyValueSet, imageFs: ImageFs, envVars: EnvVars, isAdreno: Boolean) {
    // Turnip only drives Adreno GPUs and needs a recent Android; anywhere else the device's own
    // driver is the only one there is, which is not worth a line in the log.
    var turnip = launch.gpuDriver == GpuDriver.TURNIP && isAdreno && EngineRuntime.isTurnipAvailable(context)
    if (turnip && !EngineRuntime.installTurnip(context)) {
      step("Turnip could not be installed on this device; using the device's own driver")
      turnip = false
    }
    if (turnip) {
      AdrenotoolsManager(context).setDriverById(envVars, imageFs, EngineRuntime.TURNIP)
      if (!envVars.has("ADRENOTOOLS_DRIVER_NAME")) {
        step("Turnip could not be selected; using the device's own driver")
        turnip = false
      }
    }
    val version = if (turnip) EngineRuntime.TURNIP else "System"
    if (config.get("version") != version) {
      config.put("version", version)
      container.graphicsDriverConfig = config.toString()
      container.saveData()
    }
    step("GPU driver: " + if (turnip) "Turnip (${EngineRuntime.TURNIP})" else "the device's own")
  }

  /** Tells Wine which sound system to use, in the Windows folder's registry. */
  private fun setAudioDriver(container: Container, imageFs: ImageFs) {
    val driver = container.audioDriver
    if (driver == container.getExtra("audioDriver")) return
    WineRegistryEditor(File(imageFs.rootDir, ImageFs.WINEPREFIX + "/user.reg")).use { registry ->
      registry.setStringValue("Software\\Wine\\Drivers", "Audio", if (driver == "pulseaudio") "pulse" else if (driver == "alsa") "alsa" else "")
    }
    container.putExtra("audioDriver", driver)
    container.saveData()
  }

  companion object {
    private const val TAG = "GameSession"

    /**
     * Joins library overrides into the form Wine reads, `name=n,b;other=b`. [existing] is what is
     * already set (by the player's launch options, say) and wins for any library it names.
     */
    fun mergeDllOverrides(added: Map<String, String>, existing: String?): String {
      val current = existing.orEmpty().trim().trim('"')
      val named = current.split(';').flatMap { it.substringBefore('=').split(',') }.map { it.trim().lowercase() }.toSet()
      val extra = added.filterKeys { it.lowercase() !in named }.map { (name, order) -> "$name=$order" }
      return (listOf(current).filter { it.isNotEmpty() } + extra).joinToString(";")
    }
    private const val BUNDLED_FEX = "2605"

    /** PulseAudio, as upstream uses by default. The engine's simpler ALSA path stutters. */
    private const val AUDIO_DRIVER = "pulseaudio"
    private const val PULSEAUDIO_ASSET = "pulseaudio-gamenative-20260919.tzst"

    /** Wine's own programs, which are running whether or not a game is. From upstream's list. */
    private val WINE_PROGRAMS: Set<String> =
      setOf("wineserver", "services", "start", "winhandler", "tabtip", "explorer", "winedevice", "svchost", "plugplay", "rpcss", "conhost", "wineboot") +
        WineUtils.getEssentialServiceNames().map { it.lowercase().removeSuffix(".exe") }

    /** The Vulkan wrapper over Android's GPU driver: what upstream uses for this kind of container. */
    private const val GRAPHICS_WRAPPER = "Wrapper"

    /** The input the engine offers games by default: both XInput and DirectInput controllers. */
    @JvmStatic
    fun configureInput(handler: WinHandler, container: Container?) {
      handler.setPreferredInputApi(WinHandler.PreferredInputApi.values()[container?.inputType ?: WinHandler.PreferredInputApi.BOTH.ordinal])
      if (container != null) handler.setDInputMapperType(container.dinputMapperType)
    }
  }
}
