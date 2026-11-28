package xyz.dnadve.openlauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.dnadve.openlauncher.download.DownloadItem
import xyz.dnadve.openlauncher.library.Extraction
import java.util.UUID

/** What a row on the Downloads page shows as a download moves on to being unpacked and added. */
class DownloadStageTest {
  private fun item(status: DownloadItem.Status = DownloadItem.Status.DONE, multipart: Boolean = false) =
    DownloadItem(UUID.randomUUID(), "Game.zip", status, path = "/downloads/Game.zip", multipart = multipart)

  private fun extraction(status: Extraction.Status) = Extraction(UUID.randomUUID(), status)

  @Test
  fun followsAnArchiveFromDownloadToLibrary() {
    assertEquals(Stage.DOWNLOADING, stageOf(item(DownloadItem.Status.RUNNING), null, hasFolder = false, inLibrary = false))
    assertEquals(Stage.EXTRACTING, stageOf(item(), extraction(Extraction.Status.QUEUED), hasFolder = false, inLibrary = false))
    assertEquals(Stage.EXTRACTING, stageOf(item(), extraction(Extraction.Status.RUNNING), hasFolder = false, inLibrary = false))
    assertEquals(Stage.READY, stageOf(item(), extraction(Extraction.Status.DONE), hasFolder = true, inLibrary = false))
    assertEquals(Stage.IN_LIBRARY, stageOf(item(), extraction(Extraction.Status.DONE), hasFolder = true, inLibrary = true))
  }

  @Test
  fun offersExtractAgainAfterAFailureAndForMultiPartArchives() {
    assertEquals(Stage.EXTRACT_FAILED, stageOf(item(), extraction(Extraction.Status.FAILED), hasFolder = false, inLibrary = false))
    assertEquals(Stage.EXTRACT_FAILED, stageOf(item(multipart = true), extraction(Extraction.Status.CANCELLED), hasFolder = false, inLibrary = false))
    assertEquals(Stage.MULTIPART, stageOf(item(multipart = true), null, hasFolder = false, inLibrary = false))
    // Retrying a multi-part archive shows the new attempt, not the parts waiting.
    assertEquals(Stage.EXTRACTING, stageOf(item(multipart = true), extraction(Extraction.Status.RUNNING), hasFolder = false, inLibrary = false))
  }

  @Test
  fun aPlainFileIsJustSavedAndAProgramIsReadyAtOnce() {
    assertEquals(Stage.SAVED, stageOf(item(), null, hasFolder = false, inLibrary = false))
    assertEquals(Stage.READY, stageOf(item(), null, hasFolder = true, inLibrary = false))
  }
}
