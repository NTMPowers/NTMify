package com.example

import android.content.Context
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import com.example.data.PlaylistEntity
import com.example.data.PlaylistSummary
import com.example.data.SourceType
import com.example.data.TrackEntity
import com.example.data.UserPreferences
import com.example.lyrics.LyricLine
import com.example.lyrics.ParsedLyrics
import com.example.playback.AudioFormatInfo
import com.example.playback.PlaybackProgress
import com.example.playback.PlaybackState
import com.example.ui.NtmifyUiState
import com.example.ui.screens.PlayerAndQueuePane
import com.example.ui.theme.NtmifyTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
  fun `strings use Files terminology and sentence case`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("NTMify", context.getString(R.string.app_name))
    assertEquals("Files", context.getString(R.string.nav_nas))
    assertEquals("File shares", context.getString(R.string.files_shares_section))
    assertEquals("Keep screen on", context.getString(R.string.action_keep_screen_on))
    assertEquals("Create playlist", context.getString(R.string.action_scan_folder))
    assertEquals("In order", context.getString(R.string.action_sequential))
    assertFalse(context.getString(R.string.empty_nas_subtitle).contains("ZeroConfig", ignoreCase = true))
  }

  @OptIn(ExperimentalTestApi::class)
  @Test
  fun `player removes Show artwork button, shows unavailable state, and supports D-pad seeking`() {
    var rerandomizeClicked = false
    var removedTrackId: Long? = null
    var lastSeekPos = -1L

    val sampleTracks =
      listOf(
        TrackEntity(
          id = 10L,
          playlistId = 1L,
          smbUri = "file:///storage/emulated/0/Music/track1.flac",
          host = "primary",
          port = 0,
          shareName = "Internal storage",
          relativePath = "Music/track1.flac",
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
          sourceType = SourceType.LOCAL.name,
          sourceId = "primary",
        ),
        TrackEntity(
          id = 20L,
          playlistId = 1L,
          smbUri = "smb://192.168.1.50:445/Music/track2.flac",
          host = "192.168.1.50",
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
          sourceType = SourceType.SMB.name,
          sourceId = "192.168.1.50:445",
          fallbackHost = "truenas.local",
        ),
      )

    val uiState =
      NtmifyUiState(
        playlists =
          listOf(
            PlaylistSummary(
              id = 1L,
              name = "Living Room Mix",
              sourceLabel = "2 sources",
              isRandomMode = true,
              createdAt = 0L,
              trackCount = 2,
            )
          ),
        activePlaylist =
          PlaylistEntity(
            id = 1L,
            name = "Living Room Mix",
            sourceLabel = "2 sources",
            isRandomMode = true,
          ),
        queueTracks = sampleTracks,
        filteredQueueTracks = sampleTracks,
        currentTrack = sampleTracks.first(),
        playback =
          PlaybackState(
            isConnected = true,
            isPlaying = true,
            currentTrackId = 10L,
            audioFormat = AudioFormatInfo(trackId = 10L, mimeType = "audio/flac", sampleRateHz = 44100, channelCount = 2),
          ),
        preferences = UserPreferences(keepScreenOnWhilePlaying = true),
        isReady = true,
        unavailableTrackIds = setOf(20L),
        allSourcesUnavailable = false,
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
          progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 30_000L, durationMs = 210_000L)),
          lyricsFlow = MutableStateFlow(sampleLyrics),
          onSelectPlaylist = {},
          onPlayTrack = {},
          onTogglePlayPause = {},
          onSkipNext = {},
          onSkipPrevious = {},
          onSeekTo = { lastSeekPos = it },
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
    composeTestRule.onNodeWithTag("unavailable_indicator_20", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithTag("remove_track_20").assertIsDisplayed().performClick()
    assertEquals(20L, removedTrackId)

    // Verify D-pad seeking on custom focusable scrubber
    composeTestRule.onNodeWithTag("playback_scrubber")
      .assertIsDisplayed()
      .requestFocus()
      .performKeyInput { pressKey(Key.DirectionRight) }
    assertEquals(40_000L, lastSeekPos)

    composeTestRule.onNodeWithTag("playback_scrubber")
      .performKeyInput { pressKey(Key.DirectionLeft) }
    assertEquals(20_000L, lastSeekPos)

    // Verify filter prompt no longer shows "(press Done)" copy
    composeTestRule.onNodeWithText("press Done", substring = true, ignoreCase = true).assertDoesNotExist()
    composeTestRule.onNodeWithText("(Done)", substring = true).assertDoesNotExist()

    // Verify bottom transport button left-to-right order:
    // Repeat < Previous < Play/Pause < Next < Delete < Info
    val repeatX = composeTestRule.onNodeWithTag("repeat_mode_button").fetchSemanticsNode().boundsInRoot.left
    val prevX = composeTestRule.onNodeWithTag("previous_button").fetchSemanticsNode().boundsInRoot.left
    val playX = composeTestRule.onNodeWithTag("play_pause_button").fetchSemanticsNode().boundsInRoot.left
    val nextX = composeTestRule.onNodeWithTag("next_button").fetchSemanticsNode().boundsInRoot.left
    val deleteX = composeTestRule.onNodeWithTag("remove_current_track_button").fetchSemanticsNode().boundsInRoot.left
    val infoX = composeTestRule.onNodeWithTag("track_info_button").fetchSemanticsNode().boundsInRoot.left
    assertTrue("Expected Repeat < Previous < Play < Next < Delete < Info", repeatX < prevX && prevX < playX && playX < nextX && nextX < deleteX && deleteX < infoX)

    // Verify Info button opens track information card with Codec, without Source/Available/Fallback
    composeTestRule.onNodeWithTag("track_info_button").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithTag("track_info_card").assertIsDisplayed()
    composeTestRule.onNodeWithText("Track information").assertIsDisplayed()
    val artistY = composeTestRule.onNodeWithText("Artist", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
    val titleY = composeTestRule.onNodeWithText("Title", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
    assertTrue("Expected Artist ($artistY) above Title ($titleY)", artistY < titleY)
    composeTestRule.onNodeWithText("Codec").assertIsDisplayed()
    composeTestRule.onNodeWithText("FLAC • 44.1 kHz • Stereo").assertIsDisplayed()
    composeTestRule.onNodeWithText("primary/Music").assertIsDisplayed()
    composeTestRule.onNodeWithText("primary/Music/track1.flac").assertDoesNotExist()
    composeTestRule.onNodeWithText("Source").assertDoesNotExist()
    composeTestRule.onNodeWithText("Available", ignoreCase = true).assertDoesNotExist()
    composeTestRule.onNodeWithText("Fallback", substring = true, ignoreCase = true).assertDoesNotExist()
    composeTestRule.onNodeWithTag("track_info_button").performClick()
    composeTestRule.onNodeWithTag("track_info_card").assertDoesNotExist()

    // Verify lyrics open via caption text, show sentence case, and have no Show artwork button
    composeTestRule.onNodeWithTag("lyrics_toggle_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("live_lyric_caption").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithTag("synced_lyrics_panel").assertIsDisplayed()
    composeTestRule.onNodeWithText("Synced lyrics (select a line to seek)").assertIsDisplayed()
    composeTestRule.onNodeWithTag("lyrics_close_button").assertDoesNotExist()
    composeTestRule.onNodeWithText("Show artwork", ignoreCase = true).assertDoesNotExist()

    // Tapping metadata text toggles back to album art
    composeTestRule.onNodeWithTag("track_metadata_lyrics_toggle").performClick()
    composeTestRule.onNodeWithTag("synced_lyrics_panel").assertDoesNotExist()

    // Verify playlist selector chip omits redundant "Random" / "In order" suffix
    composeTestRule.onNodeWithText("Random", substring = true).let {
      composeTestRule.onNodeWithText("• Random", substring = true).assertDoesNotExist()
      composeTestRule.onNodeWithText("• In order", substring = true).assertDoesNotExist()
    }
    composeTestRule.onNodeWithText("2 tracks").assertIsDisplayed()
  }

  @OptIn(ExperimentalTestApi::class)
  @Test
  fun `filter DirectionDown requests focus on now playing track`() {
    var focusNowPlayingCalls = 0
    val sampleTracks =
      (1..30).map { i ->
        TrackEntity(
          id = i.toLong(),
          playlistId = 1L,
          smbUri = "file:///storage/emulated/0/Music/track$i.flac",
          host = "primary",
          port = 0,
          shareName = "Internal storage",
          relativePath = "Music/track$i.flac",
          fileName = "track$i.flac",
          title = "Track $i",
          artist = "Artist $i",
          album = "Album",
          hasTagTitle = true,
          hasTagArtist = true,
          durationMs = 180_000L,
          fileSizeBytes = 10_000_000L,
          artworkPath = null,
          originalOrder = i,
          playOrder = i,
          sourceType = SourceType.LOCAL.name,
          sourceId = "primary",
        )
      }
    val uiState =
      NtmifyUiState(
        playlists =
          listOf(
            PlaylistSummary(
              id = 1L,
              name = "Mix",
              sourceLabel = "Local",
              isRandomMode = true,
              createdAt = 0L,
              trackCount = sampleTracks.size,
            )
          ),
        activePlaylist = PlaylistEntity(id = 1L, name = "Mix", sourceLabel = "Local", isRandomMode = true),
        queueTracks = sampleTracks,
        filteredQueueTracks = sampleTracks,
        currentTrack = sampleTracks[19],
        playback = PlaybackState(isConnected = true, isPlaying = true, currentTrackId = 20L),
        isReady = true,
      )

    composeTestRule.setContent {
      NtmifyTheme(darkTheme = false) {
        PlayerAndQueuePane(
          uiState = uiState,
          progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 10_000L, durationMs = 180_000L)),
          lyricsFlow = MutableStateFlow(ParsedLyrics(emptyList(), isSynced = false)),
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
          onRequestFocusNowPlaying = { focusNowPlayingCalls++ },
        )
      }
    }

    composeTestRule.onNodeWithTag("queue_filter_input")
      .assertIsDisplayed()
      .requestFocus()
      .performKeyInput { pressKey(Key.DirectionDown) }

    assertEquals(1, focusNowPlayingCalls)
  }

  @Test
  fun `playlists pane omits Browse files header button and Play button while keeping Now playing`() {
    val playlists =
      listOf(
        PlaylistSummary(
          id = 1L,
          name = "Evening Chill",
          sourceLabel = "Local",
          isRandomMode = true,
          createdAt = 0L,
          trackCount = 12,
        ),
        PlaylistSummary(
          id = 2L,
          name = "Morning Jazz",
          sourceLabel = "File share",
          isRandomMode = true,
          createdAt = 0L,
          trackCount = 8,
        ),
      )

    composeTestRule.setContent {
      NtmifyTheme(darkTheme = false) {
        com.example.ui.screens.PlaylistsPane(
          playlists = playlists,
          activePlaylistId = 1L,
          onSelectPlaylist = {},
          onManageFolders = {},
          onCreatePlaylist = {},
          onRenamePlaylist = { _, _ -> },
          onDeletePlaylist = {},
          onBrowseNasClick = {},
        )
      }
    }

    composeTestRule.onNodeWithText("Browse files").assertDoesNotExist()
    composeTestRule.onNodeWithText("Play").assertDoesNotExist()
    composeTestRule.onNodeWithTag("playlist_now_playing_1", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("Now playing").assertIsDisplayed()
  }
}
