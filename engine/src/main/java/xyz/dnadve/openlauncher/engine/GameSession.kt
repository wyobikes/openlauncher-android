package xyz.dnadve.openlauncher.engine

import android.content.Context
import android.util.Log
import com.winlator.alsaserver.ALSAClient
import com.winlator.container.Container
import com.winlator.container.ContainerManager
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
import com.winlator.xenvironment.components.SysVSharedMemoryComponent
import com.winlator.xenvironment.components.WineRequestComponent
import com.winlator.xenvironment.components.XServerComponent
import com.winlator.xserver.XServer
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** What is needed to start one game. */
data class GameLaunch(
  /** Names the game's Windows folder; the library's id for the game. */
  val id: String,
  val title: String,
  /** The folder the game's files are in. It becomes drive A: inside Wine. */
  val folder: File,
  /** The program to run, relative to [folder], with forward slashes. */
  val exe: String,
)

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
  private val outputCallback = Callback<String> { line -> log(line) }

  @Volatile private var stopped = false

  fun prepareAndStart() {
    EngineRuntime.applyDefaults()
    if (!EngineRuntime.isInstalled(context)) throw IOException("The game runtime is not installed. Install it on the Proton page first.")
    val exeFile = File(launch.folder, launch.exe)
    if (!exeFile.isFile) throw IOException("The game's executable is missing: ${exeFile.path}")

    val imageFs = ImageFs.find(context)
    val rootDir = imageFs.rootDir
    step("Stopping anything left from an earlier game")
    ProcessHelper.hardKillStaleWineProcesses()

    val contents = ContentsManager(context).apply { syncContents() }
    val containers = ContainerManager(context)
    val container = containers.getContainerById(launch.id) ?: createContainer(imageFs)
    step("Using the Windows folder ${container.rootDir.path}")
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

    val envVars = EnvVars()
    installDirectX(container)
    setUpGraphics(container, imageFs, envVars, firstBoot)
    setAudioDriver(container, imageFs)

    envVars.put("LC_ALL", container.lC_ALL)
    envVars.put("MESA_DEBUG", "silent")
    envVars.put("MESA_NO_ERROR", "1")
    envVars.put("WINEPREFIX", imageFs.wineprefix)
    // Errors only: enough to see why a game did not start without drowning the log.
    envVars.put("WINEDEBUG", "err+all,fixme-all")
    envVars.put("DXVK_LOG_LEVEL", "info")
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

    FileUtils.clear(imageFs.tmpDir)
    val launcher = BionicProgramLauncherComponent(contents, contents.getProfileByEntryName(container.wineVersion))
    // Upstream would choose gamescope on some devices; this session is always plain X11.
    launcher.setGamescopeModeOverride(false)
    launcher.setContainer(container)
    launcher.setWineInfo(wineInfo)
    val windowsPath = "A:\\" + launch.exe.replace('/', '\\')
    launcher.guestExecutable = "wine explorer /desktop=shell,${xServer.screenInfo} winhandler.exe \"$windowsPath\""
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
    envVars.put("ANDROID_ALSA_SERVER", rootPath + UnixSocketConfig.ALSA_SERVER_PATH)
    envVars.put("ANDROID_ASERVER_USE_SHM", "true")
    environment.addComponent(ALSAServerComponent(UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.ALSA_SERVER_PATH), ALSAClient.Options.fromKeyValueSet(null)))

    launcher.envVars = EnvVars().apply { putAll(envVars) }
    launcher.setTerminationCallback { status ->
      step("The game's process ended with status $status")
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

  private fun step(message: String) {
    Log.i(TAG, message)
    log("· $message")
  }

  /** The drive list in the engine's own format: letter, colon, path, with nothing between drives. */
  private fun drivesFor(folder: File) = "A:${folder.path}"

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
    container.drives = drivesFor(launch.folder)
    // Upstream picks gamescope on Adreno; the files for that are not part of this runtime.
    container.displayServer = "x11"
    // Sound through the engine's own small ALSA server; PulseAudio needs more prebuilt programs.
    container.audioDriver = "alsa"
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

  /** Puts DXVK (Direct3D 9 to 11 on Vulkan) and D8VK (Direct3D 8) into the Windows folder, once per version. */
  private fun installDirectX(container: Container) {
    val version = DXVKHelper.parseConfig(container.dxWrapperConfig).get("version", DefaultVersion.DXVK)
    val wanted = "dxvk-$version"
    if (container.getExtra("dxwrapper") == wanted) return
    step("Installing $wanted")
    val windowsDir = File(ImageFs.find(context).rootDir, ImageFs.WINEPREFIX + "/drive_c/windows")
    if (!SharedComponents.extractAndLink(context, wanted, TarCompressorUtils.Type.ZSTD, "dxwrapper/$wanted.tzst", windowsDir, null)) {
      throw IOException("$wanted could not be unpacked; it should be inside the app")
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
    if (!container.isUseDRI3) envVars.put("MESA_VK_WSI_DEBUG", "sw")
    envVars.put("VK_ICD_FILENAMES", imageFs.shareDir.path + "/vulkan/icd.d/wrapper_icd.aarch64.json")
    envVars.put("GALLIUM_DRIVER", "zink")
    envVars.put("LIBGL_KOPPER_DISABLE", "true")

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

    // Adreno reads the compressed texture formats games use by itself; other GPUs have them converted.
    val isAdreno = GPUInformation.getVendorID(null, null) == 0x5143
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
    private const val BUNDLED_FEX = "2605"

    /** The input the engine offers games by default: both XInput and DirectInput controllers. */
    @JvmStatic
    fun configureInput(handler: WinHandler, container: Container?) {
      handler.setPreferredInputApi(WinHandler.PreferredInputApi.values()[container?.inputType ?: WinHandler.PreferredInputApi.BOTH.ordinal])
      if (container != null) handler.setDInputMapperType(container.dinputMapperType)
    }
  }
}
