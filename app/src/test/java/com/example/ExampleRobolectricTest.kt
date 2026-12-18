package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.PlaylistEntity
import com.example.data.PlaylistSummary
import com.example.data.TrackEntity
import com.example.data.UserPreferences
import com.example.lyrics.LyricLine
import com.example.lyrics.ParsedLyrics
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
@Config(sdk = [36], qualifiers = "w1280dp-h720dp-land")
class ExampleRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("NTMify", appName)
  }

  @Test
  fun `dex landscape shows player and always-visible randomized queue with rerandomize and remove`() {
    var rerandomizeClicked = false
    var removedTrackId: Long? = null

    val sampleTracks =
      listOf(
        TrackEntity(
          id = 10L,
          playlistId = 1L,
          smbUri = "smb://truenas.local:445/Music/track1.flac",
          host = "truenas.local",
          port = 445,
          shareName = "Music",
          relativePath = "track1.flac",
          fileName = "track1.flac",
          title = "Horizon Line",
          artist = "Nordic Echo",
          album = "Fjord",
          hasTagTitle = true,
          hasTagArtist = true,
          durationMs = 210_000L,
          fileSizeBytes = 20_000_000L,
          artworkPath = null,
          originalOrder = 0,
          playOrder = 0,
        ),
        TrackEntity(
          id = 20L,
          playlistId = 1L,
          smbUri = "smb://truenas.local:445/Music/track2.flac",
          host = "truenas.local",
          port = 445,
          shareName = "Music",
          relativePath = "track2.flac",
          fileName = "track2.flac",
          title = "Silver Birch",
          artist = "Klara",
          album = "Winter",
          hasTagTitle = true,
          hasTagArtist = true,
          durationMs = 195_000L,
          fileSizeBytes = 18_000_000L,
          artworkPath = null,
          originalOrder = 1,
          playOrder = 1,
        ),
      )

    val uiState =
      NtmifyUiState(
        playlists =
          listOf(
            PlaylistSummary(
              id = 1L,
              name = "Living Room Mix",
              sourceLabel = "truenas / Music",
              isRandomMode = true,
              createdAt = 0L,
              trackCount = 2,
            )
          ),
        activePlaylist =
          PlaylistEntity(
            id = 1L,
            name = "Living Room Mix",
            sourceLabel = "truenas / Music",
            isRandomMode = true,
          ),
        queueTracks = sampleTracks,
        filteredQueueTracks = sampleTracks,
        currentTrack = sampleTracks.first(),
        playback = PlaybackState(isConnected = true, isPlaying = true, currentTrackId = 10L),
        preferences = UserPreferences(keepScreenOnWhilePlaying = true),
        isReady = true,
      )

    val sampleLyrics =
      ParsedLyrics(
        lines =
          listOf(
            LyricLine(timeMs = 1_000L, text = "Opening chorus line"),
            LyricLine(timeMs = 5_000L, text = "Second synced line"),
          ),
        isSynced = true,
      )

    composeTestRule.setContent {
      NtmifyTheme(darkTheme = false) {
        PlayerAndQueuePane(
          uiState = uiState,
          progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 2_000L, durationMs = 210_000L)),
          lyricsFlow = MutableStateFlow(sampleLyrics),
          onSelectPlaylist = {},
          onPlayTrack = {},
          onTogglePlayPause = {},
          onSkipNext = {},
          onSkipPrevious = {},
          onSeekTo = {},
          onRerandomize = { rerandomizeClicked = true },
          onToggleRandomMode = {},
          onCycleRepeat = {},
          onRemoveTrack = { removedTrackId = it.id },
          onRemoveCurrentTrack = {},
          onSearchQueryChange = {},
          onCommitSearchFilter = {},
          onClearSearchFilter = {},
          onBrowseNasClick = {},
        )
      }
    }

    composeTestRule.onNodeWithText("Randomize").assertIsDisplayed()
    composeTestRule.onNodeWithTag("rerandomize_button").assertIsDisplayed().performClick()
    assertTrue(rerandomizeClicked)

    composeTestRule.onNodeWithTag("queue_list").assertIsDisplayed()
    composeTestRule.onNodeWithText("Silver Birch").assertIsDisplayed()
    composeTestRule.onNodeWithTag("remove_track_20").assertIsDisplayed().performClick()
    assertEquals(20L, removedTrackId)
    composeTestRule.onNodeWithTag("keep_screen_on_toggle").assertDoesNotExist()

    composeTestRule.onNodeWithTag("lyrics_toggle_button").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithTag("synced_lyrics_panel").assertIsDisplayed()
    composeTestRule.onNodeWithText("Second synced line").assertIsDisplayed()
  }
}
