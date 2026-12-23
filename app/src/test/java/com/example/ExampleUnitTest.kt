package com.example

import com.example.data.QueueRandomizer
import com.example.data.RepeatModePref
import com.example.data.SourceType
import com.example.data.TrackEntity
import com.example.lyrics.LyricsParser
import com.example.playback.AudioFormatInfo
import com.example.playback.PlaybackQueueCoordinator
import com.example.playback.formatAudioCodec
import com.example.smb.ScannedTrackCandidate
import com.example.smb.TrackDeduplicator
import com.example.smb.ZeroConfigDiscovery
import com.example.source.LocalAndUsbRepository
import com.example.source.SourceConfig
import com.example.ui.components.computeTvScaleFactor
import com.example.ui.screens.formatTrackLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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

  private fun track(
    id: Long,
    order: Int,
    sourceType: SourceType = SourceType.SMB,
    host: String = "nas",
    sourceId: String = "nas:445",
  ) =
    TrackEntity(
      id = id,
      playlistId = 1L,
      smbUri =
        when (sourceType) {
          SourceType.SMB -> "smb://$host:445/music/$id.flac"
          SourceType.LOCAL -> "file:///storage/emulated/0/Music/$id.flac"
          SourceType.USB -> "file:///storage/$sourceId/Music/$id.flac"
        },
      host = host,
      port = if (sourceType == SourceType.SMB) 445 else 0,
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
      sourceType = sourceType.name,
      sourceId = sourceId,
    )

  @Test
  fun deduplicator_prefersLosslessOverMp3_forMatchingTitleAndArtist() {
    val mp3 = candidate("01_song.mp3", "Midnight City", "M83", size = 8_000_000L)
    val flac = candidate("m83_midnight.flac", "Midnight City!", "M83", size = 28_000_000L)
    val other = candidate("02_other.mp3", "Wait", "M83")

    val result = TrackDeduplicator.deduplicate(listOf(mp3, flac, other))

    assertEquals(2, result.uniqueTracks.size)
    assertEquals(1, result.duplicatesSkipped)
    assertEquals(listOf("01_song.mp3"), result.droppedDuplicates.map { it.fileName })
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
    assertEquals(listOf("01 - Sunset Drive.mp3"), result.droppedDuplicates.map { it.fileName })
  }

  @Test
  fun deduplicator_entityKeyMatchesCandidateKey() {
    val cand = candidate("01_song.mp3", "Midnight City", "M83")
    val entity =
      track(id = 1L, order = 0).copy(
        fileName = cand.fileName,
        title = cand.title,
        artist = cand.artist,
        hasTagTitle = cand.hasTagTitle,
        hasTagArtist = cand.hasTagArtist,
      )
    assertEquals(
      TrackDeduplicator.buildDedupeKey(cand),
      TrackDeduplicator.buildDedupeKey(entity),
    )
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
  fun coordinator_skipsUnavailableSourcesAndHandlesAllUnavailable() {
    val localTrack = track(1L, 0, sourceType = SourceType.LOCAL, host = "primary", sourceId = "primary")
    val smbTrack = track(2L, 1, sourceType = SourceType.SMB, host = "192.168.1.10", sourceId = "192.168.1.10:445")
    val usbTrack = track(3L, 2, sourceType = SourceType.USB, host = "ABCD-1234", sourceId = "ABCD-1234")

    val coordinator = PlaybackQueueCoordinator()
    coordinator.setRepeatMode(RepeatModePref.ALL)
    coordinator.setQueue(listOf(localTrack, smbTrack, usbTrack), startIndex = 0)
    coordinator.setUnavailableSourceKeys(setOf(smbTrack.availabilityKey, usbTrack.availabilityKey))

    assertTrue(coordinator.hasAnyAvailableTrack())
    val window = coordinator.buildRollingWindow()
    assertEquals(listOf(1L), window.items.map { it.id })
    assertEquals(1L, coordinator.advanceToNextAvailable(afterTrackId = 1L)?.id)

    coordinator.setUnavailableSourceKeys(
      setOf(localTrack.availabilityKey, smbTrack.availabilityKey, usbTrack.availabilityKey)
    )
    assertFalse(coordinator.hasAnyAvailableTrack())
    assertTrue(coordinator.buildRollingWindow().items.isEmpty())
    assertNull(coordinator.advanceToNextAvailable(afterTrackId = 1L))
  }

  @Test
  fun sourceConfig_exponentialBackoffCapsAtMaximum() {
    assertEquals(SourceConfig.INITIAL_RETRY_BACKOFF_MS, SourceConfig.computeBackoffMs(1))
    assertEquals(SourceConfig.INITIAL_RETRY_BACKOFF_MS * 2, SourceConfig.computeBackoffMs(2))
    assertEquals(SourceConfig.INITIAL_RETRY_BACKOFF_MS * 4, SourceConfig.computeBackoffMs(3))
    assertEquals(SourceConfig.MAX_RETRY_BACKOFF_MS, SourceConfig.computeBackoffMs(10))
    assertEquals(SourceConfig.MAX_RETRY_BACKOFF_MS, SourceConfig.computeBackoffMs(50))
  }

  @Test
  fun zeroConfig_ordersNumericIpFirstWithHostnameFallback() {
    assertEquals(
      listOf("192.168.1.50", "truenas.local"),
      ZeroConfigDiscovery.orderConnectionTargets("192.168.1.50", "truenas.local"),
    )
    assertEquals(
      listOf("10.0.0.12", "media.local"),
      ZeroConfigDiscovery.orderConnectionTargets("media.local", "10.0.0.12"),
    )
    assertEquals(
      listOf("192.168.1.50"),
      ZeroConfigDiscovery.orderConnectionTargets("192.168.1.50", "192.168.1.50"),
    )
  }

  @Test
  fun localAndUsb_extractsStableVolumeIdFromSafDocId() {
    assertEquals("ABCD-1234", LocalAndUsbRepository.extractStableVolumeIdFromDocId("abcd-1234:Music/Rock"))
    assertEquals("primary", LocalAndUsbRepository.extractStableVolumeIdFromDocId("primary:Music"))
    assertEquals("E1F2-9988", LocalAndUsbRepository.extractStableVolumeIdFromDocId("E1F2-9988%3A"))
    assertEquals("primary", LocalAndUsbRepository.extractStableVolumeIdFromDocId("audio:12345"))
    assertEquals("primary", LocalAndUsbRepository.extractStableVolumeIdFromDocId("msf:9876"))
    assertEquals("", LocalAndUsbRepository.extractStableVolumeIdFromDocId("no-colon-doc-id"))
  }

  @Test
  fun localAndUsb_mapsRelativePathInsideSafTreeDocId() {
    assertEquals("Rock", LocalAndUsbRepository.relativePathInsideTreeDocId("primary:Music", "Music/Rock"))
    assertEquals("", LocalAndUsbRepository.relativePathInsideTreeDocId("primary:Music", "Music"))
    assertEquals("Music/Rock", LocalAndUsbRepository.relativePathInsideTreeDocId("primary:", "Music/Rock"))
    assertNull(LocalAndUsbRepository.relativePathInsideTreeDocId("primary:Music", "Download/Song"))
    assertEquals("Albums/2025", LocalAndUsbRepository.relativePathInsideTreeDocId("ABCD-1234%3AMusic", "music/Albums/2025"))
  }

  @Test
  fun formatAudioCodec_formatsLiveMetadataAndExtensionFallbacks() {
    assertEquals(
      "FLAC • 44.1 kHz • Stereo",
      formatAudioCodec(
        "track.flac",
        AudioFormatInfo(trackId = 1L, mimeType = "audio/flac", sampleRateHz = 44100, channelCount = 2),
      ),
    )
    assertEquals(
      "MP3 • 320 kbps • 48 kHz • Stereo",
      formatAudioCodec(
        "song.mp3",
        AudioFormatInfo(trackId = 2L, mimeType = "audio/mpeg", bitrateBps = 320_000, sampleRateHz = 48000, channelCount = 2),
      ),
    )
    assertEquals("Ogg Vorbis", formatAudioCodec("ambient.ogg", null))
    assertEquals("WAV", formatAudioCodec("master.wav", null))
  }

  @Test
  fun formatTrackLocation_removesFilenameForAllSourceTypes() {
    val localNested =
      track(1L, 0, sourceType = SourceType.LOCAL, host = "primary", sourceId = "primary").copy(
        relativePath = "Music/Nordic/track.flac",
        fileName = "track.flac",
      )
    assertEquals("primary/Music/Nordic", formatTrackLocation(localNested))

    val smbNested =
      track(2L, 0, sourceType = SourceType.SMB, host = "192.168.1.50", sourceId = "192.168.1.50:445").copy(
        shareName = "Media",
        relativePath = "Rock\\Classic\\song.mp3",
        fileName = "song.mp3",
      )
    assertEquals("smb://192.168.1.50/Media/Rock/Classic", formatTrackLocation(smbNested))

    val smbRoot =
      track(3L, 0, sourceType = SourceType.SMB, host = "192.168.1.50", sourceId = "192.168.1.50:445").copy(
        shareName = "Music",
        relativePath = "song.mp3",
        fileName = "song.mp3",
      )
    assertEquals("smb://192.168.1.50/Music", formatTrackLocation(smbRoot))

    val usbNested =
      track(4L, 0, sourceType = SourceType.USB, host = "ABCD-1234", sourceId = "ABCD-1234").copy(
        relativePath = "Audio/Live/set.flac",
        fileName = "set.flac",
      )
    assertEquals("Drive ABCD-1234: Audio/Live", formatTrackLocation(usbNested))
  }

  @Test
  fun tvScaleFactor_scalesStandardTvDownAndLeavesDexSizeAtOne() {
    // 1080p / 4K Google TV (960x540 dp after density) scales down cleanly (~0.545x -> 1760x990 dp)
    val tvScale = computeTvScaleFactor(rawWidthDp = 960f, rawHeightDp = 540f)
    assertTrue("Expected TV scale around 0.545, got $tvScale", tvScale in 0.52f..0.58f)
    // 720p TV (1280x720 dp)
    val hdScale = computeTvScaleFactor(rawWidthDp = 1280f, rawHeightDp = 720f)
    assertTrue("Expected 720p TV scale around 0.727, got $hdScale", hdScale in 0.70f..0.76f)
    // Large DeX / desktop display (>=1760x990 dp) stays 1.0f
    assertEquals(1f, computeTvScaleFactor(rawWidthDp = 1920f, rawHeightDp = 1200f), 0.001f)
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

  @Test
  fun playbackState_showPauseControl_staysStableAcrossBufferingAndTrackChanges() {
    val buffering =
      com.example.playback.PlaybackState(
        isConnected = true,
        isPlaying = false,
        playWhenReady = true,
        isBuffering = true,
        playbackEnded = false,
        waitingForSources = false,
        currentTrackId = 42L,
      )
    assertTrue(buffering.showPauseControl)

    assertFalse(buffering.copy(playWhenReady = false).showPauseControl)
    assertFalse(buffering.copy(waitingForSources = true).showPauseControl)
    assertFalse(buffering.copy(playbackEnded = true).showPauseControl)
    assertFalse(buffering.copy(currentTrackId = null).showPauseControl)

    // When audio is actively playing, never lie and show Play even if flags are stale.
    assertTrue(buffering.copy(isPlaying = true, waitingForSources = true).showPauseControl)
    assertTrue(buffering.copy(isPlaying = true, playbackEnded = true).showPauseControl)
    assertTrue(buffering.copy(isPlaying = true, currentTrackId = null).showPauseControl)
    assertTrue(buffering.copy(isPlaying = true, playWhenReady = false).showPauseControl)
  }

  @Test
  fun autoLibraryIds_roundTripsAndPaginatesCleanly() {
    val playlistId = com.example.playback.AutoLibraryIds.playlistNode(7L)
    assertEquals(7L, com.example.playback.AutoLibraryIds.parsePlaylistNode(playlistId))
    assertNull(com.example.playback.AutoLibraryIds.parsePlayPlaylistAction(playlistId))

    val shuffleId = com.example.playback.AutoLibraryIds.playPlaylistAction(7L)
    assertEquals(7L, com.example.playback.AutoLibraryIds.parsePlayPlaylistAction(shuffleId))

    val trackId = com.example.playback.AutoLibraryIds.trackNode(7L, 99L)
    assertEquals(7L to 99L, com.example.playback.AutoLibraryIds.parseTrackNode(trackId))
    assertNull(com.example.playback.AutoLibraryIds.parseTrackNode("track:bad"))

    val items = (1..10).toList()
    assertEquals(listOf(1, 2, 3), com.example.playback.AutoLibraryIds.paginate(items, 0, 3))
    assertEquals(listOf(10), com.example.playback.AutoLibraryIds.paginate(items, 3, 3))
    assertEquals(emptyList<Int>(), com.example.playback.AutoLibraryIds.paginate(items, 5, 3))
  }
}
