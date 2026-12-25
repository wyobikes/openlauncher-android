package xyz.dnadve.openlauncher.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What the launcher can tell about a game from its folder, using small hand-built Windows program files. */
class GameProbeTest {
  @get:Rule val tmp = TemporaryFolder()

  /**
   * Writes the smallest file Windows would recognise as a program: headers, and one section
   * holding the list of libraries it links against. [delayed] are the load-on-first-use ones.
   */
  private fun program(file: File, sixtyFourBit: Boolean = true, imports: List<String> = emptyList(), delayed: List<String> = emptyList(), managed: Boolean = false, machine: Int? = null): File {
    val sectionRva = 0x1000
    val sectionAt = 0x400
    val section = ByteBuffer.allocate(0x800).order(ByteOrder.LITTLE_ENDIAN)
    // Import table, then delay-import table, then the names they point at.
    val importTable = 0
    val delayTable = (imports.size + 1) * 20
    var names = delayTable + (delayed.size + 1) * 32
    imports.forEachIndexed { index, name ->
      section.putInt(importTable + index * 20 + 12, sectionRva + names)
      section.position(names)
      section.put(name.toByteArray()).put(0)
      names = section.position()
    }
    delayed.forEachIndexed { index, name ->
      section.putInt(delayTable + index * 32, 1) // "addresses are offsets from the image's start"
      section.putInt(delayTable + index * 32 + 4, sectionRva + names)
      section.position(names)
      section.put(name.toByteArray()).put(0)
      names = section.position()
    }

    val out = ByteBuffer.allocate(sectionAt + 0x800).order(ByteOrder.LITTLE_ENDIAN)
    out.put(0, 'M'.code.toByte()).put(1, 'Z'.code.toByte())
    val pe = 0x80
    out.putInt(0x3C, pe)
    out.putInt(pe, 0x4550)
    out.putShort(pe + 4, (machine ?: if (sixtyFourBit) 0x8664 else 0x014C).toShort())
    out.putShort(pe + 6, 1) // one section
    val optionalSize = if (sixtyFourBit) 240 else 224
    out.putShort(pe + 20, optionalSize.toShort())
    val optional = pe + 24
    out.putShort(optional, (if (sixtyFourBit) 0x20B else 0x10B).toShort())
    val directories = optional + if (sixtyFourBit) 112 else 96
    out.putInt(directories - 4, 16)
    if (imports.isNotEmpty()) out.putInt(directories + 1 * 8, sectionRva + importTable)
    if (delayed.isNotEmpty()) out.putInt(directories + 13 * 8, sectionRva + delayTable)
    if (managed) out.putInt(directories + 14 * 8, sectionRva + 0x700)
    val table = optional + optionalSize
    out.putInt(table + 8, 0x800).putInt(table + 12, sectionRva).putInt(table + 16, 0x800).putInt(table + 20, sectionAt)
    out.position(sectionAt)
    out.put(section.array())
    file.parentFile?.mkdirs()
    file.writeBytes(out.array())
    return file
  }

  private fun touch(root: File, vararg paths: String) = paths.forEach { path ->
    File(root, path).apply { if (path.endsWith("/")) mkdirs() else { parentFile?.mkdirs(); writeBytes(ByteArray(1)) } }
  }

  @Test
  fun readsTheProcessorAndTheGraphicsInterfacesFromTheProgram() {
    val game = tmp.newFolder("Shooter")
    program(File(game, "shooter.exe"), imports = listOf("KERNEL32.dll", "d3d11.dll", "DXGI.dll"), delayed = listOf("D3D12.dll"))
    val facts = GameProbe.probe(game, "shooter.exe")
    assertEquals(GameFacts.Arch.X64, facts.arch)
    assertEquals(listOf("Direct3D 11", "Direct3D 12"), facts.graphics)
    assertTrue(facts.usesDirect3D12)
    assertNull(facts.engine)
    assertEquals("64-bit · Direct3D 11 / Direct3D 12", facts.summary)
    assertEquals(emptyList<String>(), facts.problems(monoInstalled = false))
  }

  @Test
  fun aThirtyTwoBitDirectX9Game() {
    val game = tmp.newFolder("Old")
    program(File(game, "bin/old.exe"), sixtyFourBit = false, imports = listOf("d3d9.dll", "d3dx9_43.dll", "DSOUND.dll"))
    val facts = GameProbe.probe(game, "bin/old.exe")
    assertEquals(GameFacts.Arch.X86, facts.arch)
    assertEquals(listOf("Direct3D 9"), facts.graphics)
    assertEquals("32-bit · Direct3D 9", facts.summary)
    assertTrue(facts.notes.any { "32-bit" in it })
  }

  @Test
  fun recognisesEnginesByTheFilesBesideTheProgram() {
    val unity = tmp.newFolder("Unity")
    program(File(unity, "Game.exe"), imports = listOf("UnityPlayer.dll"))
    touch(unity, "UnityPlayer.dll", "GameAssembly.dll", "Game_Data/")
    assertEquals("64-bit · Unity (IL2CPP) · Direct3D 11", GameProbe.probe(unity, "Game.exe").summary)

    val unreal = tmp.newFolder("Unreal")
    program(File(unreal, "Thing/Binaries/Win64/Thing-Win64-Shipping.exe"), imports = listOf("d3d11.dll"), delayed = listOf("d3d12.dll"))
    val facts = GameProbe.probe(unreal, "Thing/Binaries/Win64/Thing-Win64-Shipping.exe")
    assertEquals("Unreal Engine", facts.engine)
    assertTrue(facts.usesDirect3D12)

    val godot = tmp.newFolder("Godot")
    program(File(godot, "game.exe"), imports = listOf("vulkan-1.dll", "opengl32.dll"))
    touch(godot, "game.pck")
    assertEquals("64-bit · Godot · OpenGL / Vulkan", GameProbe.probe(godot, "game.exe").summary)
  }

  @Test
  fun aDotNetFrameworkGameNeedsMono() {
    val game = tmp.newFolder("Xna")
    program(File(game, "Game.exe"), sixtyFourBit = false, imports = listOf("mscoree.dll"), managed = true)
    touch(game, "FNA.dll")
    val facts = GameProbe.probe(game, "Game.exe")
    assertTrue(facts.dotNetFramework)
    assertEquals("FNA", facts.engine)
    assertTrue(facts.problems(monoInstalled = false).single().contains("Mono"))
    assertEquals(emptyList<String>(), facts.problems(monoInstalled = true))
  }

  @Test
  fun newerDotNetIsToldApartByWhetherTheGameBringsTheRuntime() {
    val bundled = tmp.newFolder("Bundled")
    program(File(bundled, "Game.exe"))
    touch(bundled, "coreclr.dll", "Game.runtimeconfig.json")
    val own = GameProbe.probe(bundled, "Game.exe")
    assertFalse(own.dotNetFramework)
    assertFalse(own.dotNetNeedsRuntime)
    assertEquals(mapOf("DOTNET_EnableWriteXorExecute" to "0"), own.fixes.single().env)

    val missing = tmp.newFolder("Missing")
    program(File(missing, "Game.exe"))
    touch(missing, "Game.runtimeconfig.json", "Game.dll")
    assertTrue(GameProbe.probe(missing, "Game.exe").dotNetNeedsRuntime)
  }

  @Test
  fun warnsAboutAntiCheatAndStoreLaunchers() {
    val game = tmp.newFolder("Online")
    program(File(game, "Game/Binaries/Win64/Game.exe"))
    touch(game, "EasyAntiCheat/", "EasyAntiCheat/EasyAntiCheat_EOS_Setup.exe", "Game/Binaries/Win64/steam_api64.dll", "Redistributables/UbisoftConnectInstaller.exe")
    val facts = GameProbe.probe(game, "Game/Binaries/Win64/Game.exe")
    assertEquals("Easy Anti-Cheat", facts.antiCheat)
    assertEquals("Ubisoft Connect", facts.launcher)
    assertTrue(facts.steamworks)
    val problems = facts.problems(monoInstalled = true)
    assertEquals(2, problems.size)
    assertTrue(problems[0].startsWith("Ships with Easy Anti-Cheat"))
  }

  @Test
  fun modLoadersInTheGameFolderAreLoadedInsteadOfWinesOwnLibraries() {
    val game = tmp.newFolder("Modded")
    program(File(game, "Game.exe"), imports = listOf("UnityPlayer.dll"))
    touch(game, "UnityPlayer.dll", "winhttp.dll", "doorstop_config.ini", "version.dll", "BepInEx/")
    val fix = GameProbe.probe(game, "Game.exe").fixes.single()
    assertEquals(mapOf("winhttp" to "n,b", "version" to "n,b"), fix.dllOverrides)
    assertTrue(fix.why, "winhttp.dll" in fix.why)
  }

  @Test
  fun chromiumGamesAreStartedWithoutTheirSandbox() {
    val electron = tmp.newFolder("Electron")
    program(File(electron, "Game.exe"))
    touch(electron, "resources/app.asar")
    val facts = GameProbe.probe(electron, "Game.exe")
    assertEquals("Electron", facts.engine)
    assertEquals(listOf("--no-sandbox"), facts.fixes.single().args)

    val rpg = tmp.newFolder("Rpg")
    program(File(rpg, "Game.exe"))
    touch(rpg, "nw.dll", "www/js/rpg_core.js")
    val made = GameProbe.probe(rpg, "Game.exe")
    assertEquals("RPG Maker MV/MZ", made.engine)
    assertEquals(listOf("--no-sandbox"), made.fixes.single().args)
  }

  @Test
  fun bethesdaGamesGetTheirInstallFolderInTheRegistry() {
    val game = tmp.newFolder("Fallout")
    program(File(game, "Fallout New Vegas/FalloutNVLauncher.exe"), sixtyFourBit = false)
    touch(game, "Fallout New Vegas/FalloutNV.exe")
    val value = GameProbe.probe(game, "Fallout New Vegas/FalloutNVLauncher.exe").fixes.single().registry.single()
    assertEquals("Software\\Wow6432Node\\Bethesda Softworks\\FalloutNV", value.key)
    assertEquals("Installed Path", value.name)
    assertEquals("A:\\Fallout New Vegas\\", value.value)

    val atRoot = tmp.newFolder("Oblivion")
    program(File(atRoot, "Oblivion.exe"), sixtyFourBit = false)
    assertEquals("A:\\", GameProbe.probe(atRoot, "Oblivion.exe").fixes.single().registry.single().value)
  }

  @Test
  fun anythingThatIsNotAWindowsProgramIsSaidToBeSo() {
    val game = tmp.newFolder("Odd")
    File(game, "run.exe").writeText("#!/bin/sh\necho not a program\n")
    val facts = GameProbe.probe(game, "run.exe")
    assertNull(facts.arch)
    assertEquals("Unknown kind of program", facts.summary)
    assertTrue(facts.problems(monoInstalled = true).single().contains("does not look like a Windows program"))
    // A missing file is the same, not a crash.
    assertNull(GameProbe.probe(game, "gone.exe").arch)
    // A Windows-on-ARM program is read, and flagged.
    program(File(game, "arm.exe"), machine = 0xAA64)
    assertEquals(GameFacts.Arch.ARM64, GameProbe.probe(game, "arm.exe").arch)
  }
}
