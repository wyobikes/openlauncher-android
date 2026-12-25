package xyz.dnadve.openlauncher.engine

import java.io.File
import java.io.RandomAccessFile

/**
 * What can be told about a game from its files alone, before it is ever started: what kind of
 * program it is, what it will ask Windows for, and what is known to stand in its way here.
 *
 * It serves two readers. The player sees it in the game's dialog, so that "needs Mono" or "ships
 * with an anti-cheat" is said up front instead of discovered as a black screen. And [GameSession]
 * acts on [fixes], the adjustments that follow mechanically from what was found.
 */
data class GameFacts(
  /** The processor the program was built for, or null when the file is not a Windows program we can read. */
  val arch: Arch?,
  /** A .NET Framework program: it runs on Mono under Wine, which is a separate install. */
  val dotNetFramework: Boolean,
  /** A program for the newer .NET that expects the runtime to be installed in Windows, which it is not here. */
  val dotNetNeedsRuntime: Boolean,
  /** The game engine, when its files give it away. */
  val engine: String?,
  /** The graphics interfaces the program links against, in the order a player would name them. */
  val graphics: List<String>,
  /** An anti-cheat system shipped with the game. None of them run under Wine on Android. */
  val antiCheat: String?,
  /** A store launcher the game expects to be started through. */
  val launcher: String?,
  /** The game talks to Steam through Steamworks. Most carry on without Steam; some refuse to start. */
  val steamworks: Boolean,
  /** Adjustments that follow from the above, each with its reason. */
  val fixes: List<Fix>,
) {
  enum class Arch(val label: String) {
    X86("32-bit"),
    X64("64-bit"),
    ARM64("64-bit ARM"),
  }

  /** One adjustment to how the game is started, and why. */
  data class Fix(
    /** For the log: what was noticed and what is done about it. */
    val why: String,
    /** Environment variables, set unless the player's launch options already set them. */
    val env: Map<String, String> = emptyMap(),
    /** Windows libraries to load from the game's folder ("n,b") rather than Wine's own. */
    val dllOverrides: Map<String, String> = emptyMap(),
    /** Arguments added to the game's command line unless already there. */
    val args: List<String> = emptyList(),
    /** Values written to the machine registry (HKLM) unless already set. */
    val registry: List<RegistryValue> = emptyList(),
  )

  data class RegistryValue(val key: String, val name: String, val value: String)

  /** One line for a card or a log: "64-bit · Unity (IL2CPP) · Direct3D 11". */
  val summary: String
    get() = listOfNotNull(arch?.label, engine, graphics.takeIf { it.isNotEmpty() }?.joinToString(" / ")).joinToString(" · ").ifEmpty { "Unknown kind of program" }

  /** Whether the game uses Direct3D 12, as far as its files say. */
  val usesDirect3D12: Boolean
    get() = "Direct3D 12" in graphics

  /**
   * Things that will or may stop the game from running here, as sentences for the player.
   * [monoInstalled] says whether the optional Mono component is in place.
   */
  fun problems(monoInstalled: Boolean): List<String> = buildList {
    if (arch == null) add("This does not look like a Windows program.")
    if (arch == Arch.ARM64) add("This is a Windows-on-ARM program. Those are untested here.")
    if (antiCheat != null) add("Ships with $antiCheat. Anti-cheat systems do not run here: the game may refuse to start, or only work offline.")
    if (launcher != null) add("Expects to be started by $launcher, which is not installed here. It may work when its own program is started directly.")
    if (dotNetFramework && !monoInstalled) add("This is a .NET program and needs Mono. Install Mono on the Proton page.")
    if (dotNetNeedsRuntime) add("This needs Microsoft's .NET runtime installed in Windows, which is not available here yet.")
  }

  /** Things worth knowing that are not problems in themselves. */
  val notes: List<String>
    get() = buildList {
      if (steamworks) add("Uses Steamworks. Most games carry on without Steam running; a few refuse to start.")
      if (arch == Arch.X86) add("32-bit games use a different, less-tried part of the translator.")
    }
}

/** Reads [GameFacts] out of a game's folder. Touches the disk; call it off the main thread. */
object GameProbe {

  /** [exe] is relative to [folder], with forward slashes, as the library stores it. */
  fun probe(folder: File, exe: String): GameFacts {
    val exeFile = File(folder, exe)
    val exeDir = exeFile.parentFile ?: folder
    val image = PeImage.read(exeFile)
    val here = exeDir.list().orEmpty().toList()
    val names = here.map { it.lowercase() }.toSet()
    fun has(name: String) = name in names

    // Unity keeps the engine in UnityPlayer.dll; the game's own program only starts it.
    val unity = has("unityplayer.dll") || File(exeDir, exeFile.nameWithoutExtension + "_Data").isDirectory
    val imports = image?.imports.orEmpty()

    val unreal = exeFile.name.contains("-Win64-Shipping", ignoreCase = true) || exeFile.name.contains("-Win32-Shipping", ignoreCase = true) ||
      File(folder, "Engine/Binaries").isDirectory || File(exeDir, "Engine/Binaries").isDirectory
    val electron = File(exeDir, "resources/app.asar").isFile || (File(exeDir, "resources/app").isDirectory && has("v8_context_snapshot.bin"))
    val nwjs = has("nw.pak") || has("nw.dll") || has("package.nw")
    val bundledDotNet = has("coreclr.dll") || has("hostfxr.dll") || names.any { it.startsWith("microsoft.netcore.app") }
    val runtimeConfig = names.any { it.endsWith(".runtimeconfig.json") }

    val engine =
      when {
        unity -> if (has("gameassembly.dll")) "Unity (IL2CPP)" else "Unity (Mono)"
        unreal -> "Unreal Engine"
        names.any { it.endsWith(".pck") } -> "Godot"
        has("fna.dll") -> "FNA"
        has("monogame.framework.dll") -> "MonoGame"
        names.any { it.startsWith("microsoft.xna.framework") } -> "XNA"
        File(exeDir, "www/js/rpg_core.js").isFile || File(exeDir, "js/rpg_core.js").isFile -> "RPG Maker MV/MZ"
        names.any { it.endsWith(".rgss3a") || it.endsWith(".rgss2a") || it.endsWith(".rgssad") } -> "RPG Maker"
        has("data.win") -> "GameMaker"
        File(exeDir, "renpy").isDirectory -> "Ren'Py"
        has("love.dll") -> "LÖVE"
        electron -> "Electron"
        nwjs -> "NW.js"
        else -> null
      }

    val graphics =
      when {
        // Unity links every interface it could use; Direct3D 11 is what it picks unless told otherwise.
        unity -> listOf("Direct3D 11")
        else ->
          listOfNotNull(
            "DirectDraw".takeIf { "ddraw.dll" in imports },
            "Direct3D 8".takeIf { "d3d8.dll" in imports },
            "Direct3D 9".takeIf { "d3d9.dll" in imports },
            "Direct3D 10".takeIf { imports.any { it.startsWith("d3d10") } },
            "Direct3D 11".takeIf { "d3d11.dll" in imports },
            "Direct3D 12".takeIf { "d3d12.dll" in imports },
            "OpenGL".takeIf { "opengl32.dll" in imports },
            "Vulkan".takeIf { "vulkan-1.dll" in imports },
          )
      }

    val around = scan(folder)
    val dotNetFramework = image?.managed == true && !bundledDotNet && !runtimeConfig

    return GameFacts(
      arch = image?.arch,
      dotNetFramework = dotNetFramework,
      dotNetNeedsRuntime = runtimeConfig && !bundledDotNet,
      engine = engine,
      graphics = graphics,
      antiCheat = around.antiCheat,
      launcher = around.launcher,
      steamworks = around.steamworks,
      fixes = fixesFor(folder, exe, exeDir, names, electron || nwjs, bundledDotNet),
    )
  }

  private fun fixesFor(folder: File, exe: String, exeDir: File, names: Set<String>, chromium: Boolean, bundledDotNet: Boolean): List<GameFacts.Fix> = buildList {
    // Mod loaders work by sitting in the game's folder under the name of a Windows library, so
    // that the game loads them in its place. Wine prefers its own copy of these unless told.
    val proxies = PROXY_LIBRARIES.filter { "$it.dll" in names }
    if (proxies.isNotEmpty()) {
      add(
        GameFacts.Fix(
          why = "The game's folder has its own ${proxies.joinToString(", ") { "$it.dll" }} (a mod loader or wrapper), so Wine is told to load it instead of its own",
          dllOverrides = proxies.associateWith { "n,b" },
        )
      )
    }
    if (chromium) {
      add(GameFacts.Fix(why = "The game is built on Chromium, whose sandbox does not work under Wine, so it is started with --no-sandbox", args = listOf("--no-sandbox")))
    }
    if (bundledDotNet) {
      add(
        GameFacts.Fix(
          why = "The game brings its own .NET runtime, whose write-protection of generated code is turned off because it fails under Wine",
          env = mapOf("DOTNET_EnableWriteXorExecute" to "0"),
        )
      )
    }
    // These games read where they are installed from the registry, where an installer would have put it.
    val installPath = "A:\\" + exe.substringBeforeLast('/', "").replace('/', '\\').let { if (it.isEmpty()) "" else "$it\\" }
    for ((program, key) in BETHESDA) {
      if (program in names) {
        add(
          GameFacts.Fix(
            why = "$key looks up its install folder in the registry, so that is filled in",
            registry = listOf(GameFacts.RegistryValue("Software\\Wow6432Node\\Bethesda Softworks\\$key", "Installed Path", installPath)),
          )
        )
      }
    }
  }

  private class Around(val antiCheat: String?, val launcher: String?, val steamworks: Boolean)

  /** Looks a few folders deep for the files anti-cheat systems, store launchers and Steamworks leave. */
  private fun scan(folder: File): Around {
    var antiCheat: String? = null
    var launcher: String? = null
    var steamworks = false
    var seen = 0
    for (file in folder.walkTopDown().maxDepth(4)) {
      if (++seen > 20_000) break
      val name = file.name.lowercase()
      if (antiCheat == null) antiCheat = ANTI_CHEAT.firstOrNull { (_, matches) -> matches(name, file.isDirectory) }?.first
      if (launcher == null) launcher = LAUNCHERS[name]
      if (name == "steam_api.dll" || name == "steam_api64.dll") steamworks = true
    }
    return Around(antiCheat, launcher, steamworks)
  }

  /** Windows libraries that mod loaders and wrappers stand in for. */
  private val PROXY_LIBRARIES = listOf("winhttp", "version", "winmm", "dinput8", "dsound")

  private val BETHESDA = listOf("fallout3.exe" to "Fallout3", "falloutnv.exe" to "FalloutNV", "oblivion.exe" to "Oblivion")

  /** File and folder names each anti-cheat system installs, after GameNative's detection rules. */
  private val ANTI_CHEAT: List<Pair<String, (name: String, isDirectory: Boolean) -> Boolean>> =
    listOf(
      "Easy Anti-Cheat" to { name, dir ->
        (dir && name == "easyanticheat") || name in setOf("easyanticheat_setup.exe", "easyanticheat_eos_setup.exe", "easyanticheat.dll", "easyanticheat_x64.dll", "eac_server64.dll")
      },
      "BattlEye" to { name, dir -> (dir && name == "battleye") || name == "beservice.exe" || name == "beservice_x64.exe" },
      "PunkBuster" to { name, dir -> (dir && name == "punkbuster") || name in setOf("pnkbstra.exe", "pbsvc.exe", "pbsv.dll") },
      "EA AntiCheat" to { name, _ -> name == "eaanticheat.installer.exe" },
      "nProtect GameGuard" to { name, _ -> name == "gameguard.des" },
      "XIGNCODE3" to { name, dir -> !dir && name.endsWith(".xem") },
      "Ricochet" to { name, _ -> name == "randgrid.sys" },
      "Anti-Cheat Expert" to { name, dir -> dir && (name == "anticheatexpert" || name == "aceantibotclient") },
      "EQU8" to { name, _ -> name == "equ8_conf.json" },
    )

  private val LAUNCHERS =
    mapOf(
      "rockstar-games-launcher.exe" to "the Rockstar Games Launcher",
      "ubisoftconnectinstaller.exe" to "Ubisoft Connect",
      "uplayinstaller.exe" to "Ubisoft Connect",
      "eaappinstaller.exe" to "the EA app",
    )
}

/** The few facts needed from a Windows program file (a "PE image"): its processor, what it links against, and whether it is .NET. */
internal class PeImage(val arch: GameFacts.Arch?, val imports: Set<String>, val managed: Boolean) {
  companion object {
    private const val MAX_LIBRARIES = 512

    /** Null when [file] is missing, unreadable or not a Windows program. Never throws. */
    fun read(file: File): PeImage? = runCatching { RandomAccessFile(file, "r").use(::parse) }.getOrNull()

    private fun parse(raf: RandomAccessFile): PeImage? {
      fun u16(at: Long): Int {
        raf.seek(at)
        return raf.read() or (raf.read() shl 8)
      }
      fun u32(at: Long): Long = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
      if (raf.length() < 0x40 || u16(0) != 0x5A4D) return null // "MZ"
      val pe = u32(0x3C)
      if (pe + 24 > raf.length() || u32(pe) != 0x4550L) return null // "PE\0\0"
      val arch =
        when (u16(pe + 4)) {
          0x014C -> GameFacts.Arch.X86
          0x8664 -> GameFacts.Arch.X64
          0xAA64 -> GameFacts.Arch.ARM64
          else -> null
        }
      val sectionCount = u16(pe + 6)
      val optional = pe + 24
      val optionalSize = u16(pe + 20)
      val plus = u16(optional) == 0x20B // PE32+, the 64-bit layout
      val imageBase = if (plus) u32(optional + 24) else u32(optional + 28)
      val directories = optional + if (plus) 112 else 96
      val directoryCount = u32(directories - 4).coerceAtMost(16)
      fun directory(index: Int): Long = if (index < directoryCount) u32(directories + index * 8L) else 0

      // Addresses inside the file are given as they will be in memory; the section table says where that is on disk.
      val sections = (0 until sectionCount.coerceAtMost(96)).map { index ->
        val at = optional + optionalSize + index * 40L
        longArrayOf(u32(at + 12), maxOf(u32(at + 8), u32(at + 16)), u32(at + 20))
      }
      fun offset(rva: Long): Long? = sections.firstOrNull { rva >= it[0] && rva < it[0] + it[1] }?.let { rva - it[0] + it[2] }?.takeIf { it < raf.length() }
      fun text(rva: Long): String? {
        val at = offset(rva) ?: return null
        raf.seek(at)
        val bytes = ByteArray(128)
        val read = raf.read(bytes).coerceAtLeast(0)
        val end = (0 until read).firstOrNull { bytes[it] == 0.toByte() } ?: return null
        return String(bytes, 0, end, Charsets.US_ASCII).lowercase().takeIf { it.isNotEmpty() }
      }

      val imports = LinkedHashSet<String>()
      // Libraries loaded when the program starts.
      offset(directory(1))?.let { table ->
        for (index in 0 until MAX_LIBRARIES) {
          val name = u32(table + index * 20L + 12)
          if (name == 0L) break
          text(name)?.let(imports::add)
        }
      }
      // Libraries loaded only when first used; Direct3D 12 is often one of these.
      offset(directory(13))?.let { table ->
        for (index in 0 until MAX_LIBRARIES) {
          val entry = table + index * 32L
          val name = u32(entry + 4)
          if (name == 0L) break
          // The older layout gives a memory address instead of an offset from the image's start.
          text(if (u32(entry) and 1L == 1L) name else name - imageBase)?.let(imports::add)
        }
      }
      return PeImage(arch, imports, managed = directory(14) != 0L)
    }
  }
}
