package xyz.dnadve.openlauncher.library

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.cancellation.CancellationException

/**
 * Unpacking real archives with the libarchive bridge built for this computer. The 7z files in
 * `src/test/resources/archives` were made with 7-Zip from a folder `My Game` holding
 * `bin/game.exe`, `data.bin` and `readme.txt`, and `zstd.zip` from the same folder; other zips and
 * the RARs are written by the tests themselves.
 */
class ArchivesTest {
  @get:Rule val tmp = TemporaryFolder()

  private val exe = ByteArray(50_000) { (it % 251).toByte() }
  private val data = ByteArray(70_000) { (it % 241).toByte() }

  /** Copies a fixture out of the test resources, since libarchive wants a real file. */
  private fun fixture(name: String, into: File = tmp.root): File =
    File(into, name).apply { outputStream().use { out -> ArchivesTest::class.java.getResourceAsStream("/archives/$name")!!.use { it.copyTo(out) } } }

  private fun zip(file: File, entries: Map<String, ByteArray>): File {
    ZipOutputStream(file.outputStream()).use { zip ->
      for ((name, bytes) in entries) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
      }
    }
    return file
  }

  private fun sha256(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

  private fun assertIsTheFixtureGame(folder: File) {
    assertEquals("7243bddd2ea2fce99be7603a1de1aca2212ffcd68a123e671b4905f2b0e61648", sha256(File(folder, "bin/game.exe")))
    assertEquals("8f272ca6d96caedf3d860ff34ed21868f04ce18a2f41686f513c3c989146ca79", sha256(File(folder, "data.bin")))
    assertTrue(File(folder, "readme.txt").readText().startsWith("hello from the fixture"))
  }

  @Test
  fun recognisesTheVolumesOfMultiPartArchives() {
    assertEquals(Archives.Volume("game", 1), Archives.volumeInfo(File("Game.part01.rar")))
    assertEquals(Archives.Volume("game.7z", 3), Archives.volumeInfo(File("Game.7z.003")))
    assertEquals(Archives.Volume("game", 2), Archives.volumeInfo(File("game.r00")))
    assertNull(Archives.volumeInfo(File("game.rar")))
    assertNull(Archives.volumeInfo(File("game.zip")))
    assertNull(Archives.volumeInfo(File("game.partial.rar")))
  }

  @Test
  fun namesTheFolderAfterTheArchive() {
    assertEquals("My Game v1.2", Archives.archiveStem(File("My Game v1.2.zip")))
    assertEquals("My Game", Archives.archiveStem(File("My Game.part1.rar")))
    assertEquals("My Game", Archives.archiveStem(File("My Game.7z.001")))
    assertEquals("setup.exe", Archives.archiveStem(File("setup.exe")))
  }

  @Test
  fun tellsArchivesFromOtherFiles() {
    assertTrue(Archives.isArchive(File("x.ZIP")))
    assertFalse(Archives.isArchive(tmp.newFile("setup.exe").apply { writeBytes(byteArrayOf(0x4d, 0x5a, 0, 0, 0, 0)) }))
    // A download whose link gave no useful name is still recognised by how it starts.
    assertTrue(Archives.isArchive(fixture("game.7z").let { file -> File(tmp.root, "download").also { file.renameTo(it) } }))
    // An old-style RAR set: the .rar is only "multi-part" when a .r00 sits beside it.
    val rar = tmp.newFile("old.rar")
    assertFalse(Archives.isMultiVolume(rar))
    tmp.newFile("old.r00")
    assertTrue(Archives.isMultiVolume(rar))
    assertEquals(listOf("old.rar", "old.r00"), Archives.volumeSet(rar).map { it.name })
  }

  @Test
  fun aZipWithOneTopFolderBecomesThatFolder() {
    val archive = zip(tmp.newFile("Download 123.zip"), mapOf("Cool Game/bin/game.exe" to exe, "Cool Game/data.pak" to data, "Cool Game/empty/" to ByteArray(0)))
    val games = tmp.newFolder("games")
    val progress = ArrayList<Pair<Long, Long>>()
    val folder = Archives.extractInto(archive, games) { done, total -> progress += done to total }
    assertEquals(File(games, "Cool Game"), folder)
    assertArrayEquals(exe, File(folder, "bin/game.exe").readBytes())
    assertArrayEquals(data, File(folder, "data.pak").readBytes())
    assertTrue(File(folder, "empty").isDirectory)
    assertEquals(archive.length() to archive.length(), progress.last())
    assertEquals("nothing half-unpacked is left behind", listOf("Cool Game"), games.list()!!.toList())
  }

  @Test
  fun aZipOfLooseFilesIsNamedAfterTheArchiveAndNeverOverwritesAGame() {
    val archive = zip(tmp.newFile("Loose Game.zip"), mapOf("game.exe" to exe, "data/data.pak" to data))
    val games = tmp.newFolder("games")
    assertEquals(File(games, "Loose Game"), Archives.extractInto(archive, games))
    val second = Archives.extractInto(archive, games)
    assertEquals(File(games, "Loose Game (2)"), second)
    assertArrayEquals(data, File(second, "data/data.pak").readBytes())
  }

  @Test
  fun unpacksA7z() {
    val games = tmp.newFolder("games")
    val folder = Archives.extractInto(fixture("game.7z"), games)
    assertEquals(File(games, "My Game"), folder)
    assertIsTheFixtureGame(folder)
  }

  @Test
  fun unpacksAZipCompressedWithZstandard() {
    // Newer archivers write these (zip method 93); the fixture was made with Python's zipfile.
    val folder = Archives.extractInto(fixture("zstd.zip"), tmp.newFolder("games"))
    assertEquals("My Game", folder.name)
    assertIsTheFixtureGame(folder)
  }

  @Test
  fun unpacksASplit7zFromAnyOfItsParts() {
    val downloads = tmp.newFolder("downloads")
    val parts = listOf("split.7z.001", "split.7z.002", "split.7z.003").map { fixture(it, downloads) }
    assertEquals(parts, Archives.volumeSet(parts[1]))
    val folder = Archives.extractInto(parts[2], tmp.newFolder("games"))
    assertEquals("My Game", folder.name)
    assertIsTheFixtureGame(folder)
  }

  @Test
  fun aSplitArchiveWithAPartMissingFailsCleanly() {
    val downloads = tmp.newFolder("downloads")
    fixture("split.7z.001", downloads)
    val last = fixture("split.7z.003", downloads)
    val games = tmp.newFolder("games")
    assertThrows(IOException::class.java) { Archives.extractInto(last, games) }
    assertEquals(emptyList<String>(), games.list()!!.toList())
  }

  @Test
  fun unpacksBothKindsOfRar() {
    val entries = linkedMapOf("Rar Game/game.exe" to exe, "Rar Game/data/data.pak" to data)
    val games = tmp.newFolder("games")
    for (archive in listOf(TestRars.rar4(tmp.newFile("old.rar"), entries), TestRars.rar5(tmp.newFile("new.rar"), entries))) {
      val folder = Archives.extractInto(archive, games)
      assertArrayEquals(archive.name, exe, File(folder, "game.exe").readBytes())
      assertArrayEquals(archive.name, data, File(folder, "data/data.pak").readBytes())
    }
    assertEquals(listOf("Rar Game", "Rar Game (2)"), games.list()!!.sorted())
  }

  @Test
  fun refusesAnArchiveThatWritesOutsideItsFolder() {
    val archive = zip(tmp.newFile("evil.zip"), mapOf("game.exe" to exe, "../../escaped.txt" to data))
    val games = tmp.newFolder("games")
    val error = assertThrows(IOException::class.java) { Archives.extractInto(archive, games) }
    assertTrue(error.message, "outside" in error.message!!)
    assertFalse(File(tmp.root, "escaped.txt").exists())
    assertFalse(File(tmp.root.parentFile, "escaped.txt").exists())
    assertEquals(emptyList<String>(), games.list()!!.toList())
    assertEquals(File(games, "a/b"), Archives.target(games, "./a\\b"))
    assertNull(Archives.target(games, "/"))
  }

  @Test
  fun saysWhenAnArchiveNeedsAPassword() {
    val games = tmp.newFolder("games")
    val error = assertThrows(IOException::class.java) { Archives.extractInto(fixture("locked.7z"), games) }
    assertTrue(error.message, "password" in error.message!!)
    assertEquals(emptyList<String>(), games.list()!!.toList())
  }

  @Test
  fun saysWhenAFileIsNotAnArchiveAtAll() {
    val page = tmp.newFile("game.zip").apply { writeText("<html>Sign in to download</html>") }
    assertThrows(IOException::class.java) { Archives.extractInto(page, tmp.newFolder("games")) }
  }

  @Test
  fun cancellingStopsAndCleansUp() {
    val archive = zip(tmp.newFile("big.zip"), mapOf("a.bin" to data, "b.bin" to data))
    val games = tmp.newFolder("games")
    assertThrows(CancellationException::class.java) { Archives.extractInto(archive, games, isCancelled = { true }) }
    assertEquals(emptyList<String>(), games.list()!!.toList())
  }
}
