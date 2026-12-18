package com.example

import com.example.data.QueueRandomizer
import com.example.data.RepeatModePref
import com.example.data.TrackEntity
import com.example.lyrics.LyricsParser
import com.example.playback.PlaybackQueueCoordinator
import com.example.smb.ScannedTrackCandidate
import com.example.smb.TrackDeduplicator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

  private fun candidate(
    fileName: String,
    title: String,
    artist: String,
    hasTagTitle: Boolean = true,
    hasTagArtist: Boolean = true,
    size: Long = 5_000_000L,
  ) =
    ScannedTrackCandidate(
      smbUri = "smb://nas:445/music/$fileName",
      host = "nas",
      port = 445,
      shareName = "music",
      relativePath = fileName,
      fileName = fileName,
      title = title,
      artist = artist,
      album = "Album",
      hasTagTitle = hasTagTitle,
      hasTagArtist = hasTagArtist,
      durationMs = 180_000L,
      fileSizeBytes = size,
      artworkPath = null,
    )

  private fun track(id: Long, order: Int) =
    TrackEntity(
      id = id,
      playlistId = 1L,
      smbUri = "smb://nas:445/music/$id.flac",
      host = "nas",
      port = 445,
      shareName = "music",
      relativePath = "$id.flac",
      fileName = "$id.flac",
      title = "Track $id",
      artist = "Artist",
      album = "Album",
      hasTagTitle = true,
      hasTagArtist = true,
      durationMs = 200_000L,
      fileSizeBytes = 10_000_000L,
      artworkPath = null,
      originalOrder = order,
      playOrder = order,
    )

  @Test
  fun deduplicator_prefersLosslessOverMp3_forMatchingTitleAndArtist() {
    val mp3 = candidate("01_song.mp3", "Midnight City", "M83", size = 8_000_000L)
    val flac = candidate("m83_midnight.flac", "Midnight City!", "M83", size = 28_000_000L)
    val other = candidate("02_other.mp3", "Wait", "M83")

    val result = TrackDeduplicator.deduplicate(listOf(mp3, flac, other))

    assertEquals(2, result.uniqueTracks.size)
    assertEquals(1, result.duplicatesSkipped)
    assertTrue(result.uniqueTracks.any { it.fileName == "m83_midnight.flac" })
  }

  @Test
  fun deduplicator_fallsBackToFilename_whenTagsMissing() {
    val untagged1 =
      candidate(
        fileName = "01 - Sunset Drive.mp3",
        title = "Sunset Drive",
        artist = "Unknown Artist",
        hasTagTitle = false,
        hasTagArtist = false,
        size = 4_000_000L,
      )
    val untagged2 =
      candidate(
        fileName = "04_sunset_drive.flac",
        title = "sunset drive",
        artist = "Unknown Artist",
        hasTagTitle = false,
        hasTagArtist = false,
        size = 24_000_000L,
      )

    val result = TrackDeduplicator.deduplicate(listOf(untagged1, untagged2))
    assertEquals(1, result.uniqueTracks.size)
    assertEquals(1, result.duplicatesSkipped)
    assertEquals("04_sunset_drive.flac", result.uniqueTracks.first().fileName)
  }

  @Test
  fun randomizer_anchorsCurrentTrackAndPreservesAllItems() {
    val tracks = (1L..25L).mapIndexed { index, id -> track(id, index) }
    val rerandomized = QueueRandomizer.rerandomize(tracks, anchorTrackId = 7L)

    assertEquals(25, rerandomized.size)
    assertEquals(7L, rerandomized.first().id)
    assertEquals((0..24).toList(), rerandomized.map { it.playOrder })
    assertEquals(tracks.map { it.id }.toSet(), rerandomized.map { it.id }.toSet())

    val secondRun = QueueRandomizer.rerandomize(tracks, anchorTrackId = 7L)
    assertNotEquals(rerandomized.map { it.id }, secondRun.map { it.id })
  }

  @Test
  fun coordinator_buildsBoundedRollingWindow_for4000TracksAndWrapsCleanly() {
    val tracks = (1L..4000L).mapIndexed { index, id -> track(id, index) }
    val coordinator = PlaybackQueueCoordinator()
    coordinator.setRepeatMode(RepeatModePref.ALL)
    coordinator.setQueue(tracks, startIndex = 0)

    val window = coordinator.buildRollingWindow()
    assertEquals(15, window.items.size)
    assertEquals(2, window.currentOffset)
    assertEquals(3999L, window.items[0].id)
    assertEquals(4000L, window.items[1].id)
    assertEquals(1L, window.items[2].id)
    assertEquals(13L, window.items.last().id)

    val nextAfterEnd = coordinator.nextAfterTrackId(4000L)
    assertEquals(1L, nextAfterEnd?.id)
  }

  @Test
  fun lyricsParser_parsesLrcMultiTagsOffsetsAndFindsActiveLine() {
    val lrc =
      """
      [ar:Nordic Echo]
      [offset:500]
      [00:05.00]First line
      [00:10.50][00:30.250]Chorus line
      [00:20.00]Verse two
      """.trimIndent()

    val parsed = LyricsParser.parse(lrc)
    assertTrue(parsed.isSynced)
    assertEquals(4, parsed.lines.size)
    assertEquals(4_500L, parsed.lines[0].timeMs)
    assertEquals("First line", parsed.lines[0].text)
    assertEquals(10_000L, parsed.lines[1].timeMs)
    assertEquals("Chorus line", parsed.lines[1].text)
    assertEquals(29_750L, parsed.lines[3].timeMs)
    assertEquals("Chorus line", parsed.lines[3].text)

    assertEquals(-1, parsed.activeLineIndexAt(2_000L))
    assertEquals(0, parsed.activeLineIndexAt(4_500L))
    assertEquals(0, parsed.activeLineIndexAt(9_999L))
    assertEquals(1, parsed.activeLineIndexAt(12_000L))
    assertEquals(3, parsed.activeLineIndexAt(45_000L))
  }

  @Test
  fun coordinator_getSmallQueueSlices_returnsBeforeAndAfterTracksForFilteredLists() {
    val tracks = (1L..5L).mapIndexed { index, id -> track(id, index) }
    val coordinator = PlaybackQueueCoordinator()
    coordinator.setQueue(tracks, startIndex = 0)
    coordinator.syncReordered(tracks, anchorTrackId = 3L)

    val slices = coordinator.getSmallQueueSlices(3L)
    assertEquals(listOf(1L, 2L), slices?.first?.map { it.id })
    assertEquals(listOf(4L, 5L), slices?.second?.map { it.id })
  }

  @Test
  fun lyricsParser_fallsBackCleanlyForPlainLyrics() {
    val plain = "Line one\nLine two"
    val parsed = LyricsParser.parse(plain)
    assertFalse(parsed.isSynced)
    assertEquals(2, parsed.lines.size)
    assertEquals(-1, parsed.activeLineIndexAt(10_000L))
  }
}
