package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.PlaylistEntity
import com.example.data.PlaylistSummary
import com.example.data.SourceType
import com.example.data.TrackEntity
import com.example.data.UserPreferences
import com.example.lyrics.LyricsParser
import com.example.playback.PlaybackProgress
import com.example.playback.PlaybackState
import com.example.ui.NtmifyUiState
import com.example.ui.screens.PlayerAndQueuePane
import com.example.ui.theme.NtmifyTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LyricsLayoutStabilityRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private val sampleLyricsRaw =
    """
    [00:10.00]<00:10.00>Morning <00:10.42>light <00:10.90>rises<00:11.60>
    [00:13.60]
    [00:21.00]Evening comes
    [00:30.00]This is an exceptionally long single lyric line designed to verify that wrapping or truncation never moves the album artwork or alters the reserved height of the lyrics caption container across the entire song playback
    """.trimIndent()

  private fun assertArtworkBoundsStableAcrossTimestamps() {
    val parsed = LyricsParser.parse(sampleLyricsRaw)
    val progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 5_000L, durationMs = 180_000L))
    val track =
      TrackEntity(
        id = 1L,
        playlistId = 1L,
        smbUri = "file:///storage/emulated/0/Music/harbour.flac",
        host = "primary",
        port = 0,
        shareName = "Internal storage",
        relativePath = "Music/harbour.flac",
        fileName = "harbour.flac",
        title = "Harbour Dawn",
        artist = "Nordic Echo",
        album = "Morning Light",
        hasTagTitle = true,
        hasTagArtist = true,
        durationMs = 180_000L,
        fileSizeBytes = 12_000_000L,
        artworkPath = null,
        originalOrder = 0,
        playOrder = 0,
        sourceType = SourceType.LOCAL.name,
        sourceId = "primary",
      )
    val uiState =
      NtmifyUiState(
        playlists =
          listOf(
            PlaylistSummary(
              id = 1L,
              name = "Demo",
              sourceLabel = "Local",
              isRandomMode = true,
              createdAt = 0L,
              trackCount = 1,
            ),
          ),
        activePlaylist =
          PlaylistEntity(
            id = 1L,
            name = "Demo",
            sourceLabel = "Local",
            isRandomMode = true,
          ),
        queueTracks = listOf(track),
        filteredQueueTracks = listOf(track),
        currentTrack = track,
        playback =
          PlaybackState(
            isConnected = true,
            isPlaying = true,
            playWhenReady = true,
            currentTrackId = 1L,
          ),
        preferences = UserPreferences(keepScreenOnWhilePlaying = true),
        isReady = true,
      )

    composeTestRule.setContent {
      NtmifyTheme(darkTheme = false) {
        PlayerAndQueuePane(
          uiState = uiState,
          progressFlow = progressFlow,
          lyricsFlow = MutableStateFlow(parsed),
          onSelectPlaylist = {},
          onPlayTrack = {},
          onTogglePlayPause = {},
          onSkipNext = {},
          onSkipPrevious = {},
          onSeekTo = {},
          onRerandomize = {},
          onToggleRandomMode = {},
          onCycleRepeat = {},
          onRemoveTrack = {},
          onRemoveCurrentTrack = {},
          onSearchQueryChange = {},
          onCommitSearchFilter = {},
          onClearSearchFilter = {},
          onBrowseNasClick = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    val baselineArtwork = composeTestRule.onNodeWithTag("hero_artwork").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    val baselineCaption = composeTestRule.onNodeWithTag("live_lyric_caption").fetchSemanticsNode().boundsInRoot

    val checkpoints = listOf(5_000L, 10_200L, 10_500L, 12_000L, 14_000L, 21_000L, 30_000L)
    for (posMs in checkpoints) {
      progressFlow.value = PlaybackProgress(positionMs = posMs, durationMs = 180_000L)
      composeTestRule.waitForIdle()

      val artworkBounds = composeTestRule.onNodeWithTag("hero_artwork").fetchSemanticsNode().boundsInRoot
      val captionBounds = composeTestRule.onNodeWithTag("live_lyric_caption").assertIsDisplayed().fetchSemanticsNode().boundsInRoot

      assertEquals("Artwork top shifted at ${posMs}ms", baselineArtwork.top, artworkBounds.top, 0.5f)
      assertEquals("Artwork bottom shifted at ${posMs}ms", baselineArtwork.bottom, artworkBounds.bottom, 0.5f)
      assertEquals("Artwork left shifted at ${posMs}ms", baselineArtwork.left, artworkBounds.left, 0.5f)
      assertEquals("Artwork right shifted at ${posMs}ms", baselineArtwork.right, artworkBounds.right, 0.5f)
      assertEquals("Caption height changed at ${posMs}ms", baselineCaption.height, captionBounds.height, 0.5f)

      // Ensure no '<' time tags ever appear in the single-line caption
      assertTrue(
        "Unexpected '<' time tag at ${posMs}ms",
        composeTestRule.onAllNodesWithTag("live_lyric_caption").fetchSemanticsNodes().all { node ->
          node.config.toString().contains("<00:").not()
        },
      )
    }

    // Also verify full scrolling panel contains sync level label, no '<00:' tags, and only real lyric rows
    progressFlow.value = PlaybackProgress(positionMs = 10_500L, durationMs = 180_000L)
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("live_lyric_caption").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("synced_lyrics_panel").assertIsDisplayed()
    composeTestRule.onNodeWithText("Word & line synced lyrics").assertIsDisplayed()
    composeTestRule.onNodeWithText("Morning light rises").assertIsDisplayed()
    composeTestRule.onNodeWithText("Evening comes").assertIsDisplayed()
    assertTrue(
      "Unexpected '<00:' tag in scrolling lyrics list",
      composeTestRule.onAllNodesWithTag("lyrics_list").fetchSemanticsNodes().all { node ->
        node.config.toString().contains("<00:").not()
      },
    )
  }

  @Test
  @Config(qualifiers = "w1280dp-h720dp-mdpi")
  fun wideLayout_artworkAndLyricsHeightStayIdenticalAcrossClearsAndLongLines() {
    assertArtworkBoundsStableAcrossTimestamps()
  }

  @Test
  @Config(qualifiers = "w411dp-h915dp-xxhdpi")
  fun compactPortraitLayout_artworkAndLyricsHeightStayIdenticalAcrossClearsAndLongLines() {
    assertArtworkBoundsStableAcrossTimestamps()
  }

  @Test
  @Config(qualifiers = "w1280dp-h720dp-mdpi")
  fun lyricsDisabled_hidesCaptionAndInfoCardSwitchTogglesLyrics() {
    val parsed = LyricsParser.parse(sampleLyricsRaw)
    val track =
      TrackEntity(
        id = 1L,
        playlistId = 1L,
        smbUri = "file:///storage/emulated/0/Music/harbour.flac",
        host = "primary",
        port = 0,
        shareName = "Internal storage",
        relativePath = "Music/harbour.flac",
        fileName = "harbour.flac",
        title = "Harbour Dawn",
        artist = "Nordic Echo",
        album = "Morning Light",
        hasTagTitle = true,
        hasTagArtist = true,
        durationMs = 180_000L,
        fileSizeBytes = 12_000_000L,
        artworkPath = null,
        originalOrder = 0,
        playOrder = 0,
        sourceType = SourceType.LOCAL.name,
        sourceId = "primary",
      )
    val uiState =
      NtmifyUiState(
        playlists =
          listOf(
            PlaylistSummary(
              id = 1L,
              name = "Demo",
              sourceLabel = "Local",
              isRandomMode = true,
              createdAt = 0L,
              trackCount = 1,
            ),
          ),
        activePlaylist =
          PlaylistEntity(
            id = 1L,
            name = "Demo",
            sourceLabel = "Local",
            isRandomMode = true,
          ),
        queueTracks = listOf(track),
        filteredQueueTracks = listOf(track),
        currentTrack = track,
        playback =
          PlaybackState(
            isConnected = true,
            isPlaying = true,
            playWhenReady = true,
            currentTrackId = 1L,
          ),
        lyricsEnabled = false,
        isReady = true,
      )

    composeTestRule.setContent {
      NtmifyTheme(darkTheme = false) {
        PlayerAndQueuePane(
          uiState = uiState,
          progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 10_500L, durationMs = 180_000L)),
          lyricsFlow = MutableStateFlow(parsed),
          onSelectPlaylist = {},
          onPlayTrack = {},
          onTogglePlayPause = {},
          onSkipNext = {},
          onSkipPrevious = {},
          onSeekTo = {},
          onRerandomize = {},
          onToggleRandomMode = {},
          onCycleRepeat = {},
          onRemoveTrack = {},
          onRemoveCurrentTrack = {},
          onSearchQueryChange = {},
          onCommitSearchFilter = {},
          onClearSearchFilter = {},
          onBrowseNasClick = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    assertTrue(composeTestRule.onAllNodesWithTag("live_lyric_caption").fetchSemanticsNodes().isEmpty())

    composeTestRule.onNodeWithTag("track_metadata_lyrics_toggle").performClick()
    composeTestRule.waitForIdle()
    assertTrue(composeTestRule.onAllNodesWithTag("synced_lyrics_panel").fetchSemanticsNodes().isEmpty())

    composeTestRule.onNodeWithTag("track_info_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText(parsed.syncLevel.label).assertIsDisplayed()
    assertTrue(composeTestRule.onAllNodesWithTag("toggle_lyrics_switch").fetchSemanticsNodes().isEmpty())

    // Verify styled playlist selector dropdown opens and shows matching item
    composeTestRule.onNodeWithTag("playlist_selector_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("playlist_selector_menu").assertIsDisplayed()
    composeTestRule.onNodeWithTag("playlist_menu_item_1").assertIsDisplayed()
  }
}
