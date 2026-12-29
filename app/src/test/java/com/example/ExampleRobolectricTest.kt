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
    composeTestRule.onNodeWithText("Line synced lyrics").assertIsDisplayed()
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

  @Test
  fun `play pause button stays Pause during buffering and track changes`() {
    val track =
      TrackEntity(
        id = 1L,
        playlistId = 1L,
        smbUri = "file:///storage/emulated/0/Music/song.flac",
        host = "primary",
        port = 0,
        shareName = "Internal storage",
        relativePath = "Music/song.flac",
        fileName = "song.flac",
        title = "Song",
        artist = "Artist",
        album = "Album",
        hasTagTitle = true,
        hasTagArtist = true,
        durationMs = 180_000L,
        fileSizeBytes = 10_000_000L,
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
              name = "Mix",
              sourceLabel = "Local",
              isRandomMode = true,
              createdAt = 0L,
              trackCount = 1,
            )
          ),
        activePlaylist = PlaylistEntity(id = 1L, name = "Mix", sourceLabel = "Local", isRandomMode = true),
        queueTracks = listOf(track),
        filteredQueueTracks = listOf(track),
        currentTrack = track,
        playback =
          PlaybackState(
            isConnected = true,
            isPlaying = false,
            playWhenReady = true,
            isBuffering = true,
            playbackEnded = false,
            currentTrackId = 1L,
          ),
        isReady = true,
      )

    composeTestRule.setContent {
      NtmifyTheme(darkTheme = false) {
        PlayerAndQueuePane(
          uiState = uiState,
          progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 0L, durationMs = 180_000L)),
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
        )
      }
    }

    composeTestRule.onNodeWithTag("play_pause_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("play_pause_button", useUnmergedTree = true).assertIsDisplayed()
    val hasPauseIcon =
      runCatching {
        composeTestRule.onNodeWithTag("play_pause_button")
          .fetchSemanticsNode()
          .let { merged ->
            merged.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() } +
              merged.children.flatMap { child ->
                child.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() }
              }
          }
          .any { it.equals("Pause", ignoreCase = true) }
      }.getOrDefault(false)
    assertTrue("Expected Pause icon during buffering when playWhenReady=true", hasPauseIcon)
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h800dp-port")
  fun `files browser stacks header text above buttons in portrait phone mode`() {
    composeTestRule.setContent {
      NtmifyTheme(darkTheme = false) {
        com.example.ui.screens.NasBrowserPane(
          nasState = com.example.ui.NasBrowserState(activeSourceTab = SourceType.SMB),
          playlists = emptyList(),
          suggestedPlaylistName = "New playlist",
          currentFolderKey = null,
          buildEntryKey = { it.relativePath },
          onSelectSourceTab = {},
          onRefreshVolumes = {},
          onOpenVolume = {},
          onSafTreeGranted = {},
          onSafFilesSelected = {},
          onRescanLan = {},
          onConnectHost = { _, _, _, _, _, _, _ -> },
          onOpenShare = {},
          onOpenFolder = {},
          onNavigateToBreadcrumb = {},
          onNavigateUp = { false },
          onSelectTargetPlaylist = {},
          onToggleEntrySelection = {},
          onToggleCurrentFolderSelection = {},
          onRemoveSelectedFolder = {},
          onApplyNewPlaylist = {},
          onSyncExistingPlaylist = {},
          onCancelScan = {},
        )
      }
    }

    val subtitleBounds =
      composeTestRule.onNodeWithText("Browse local storage, USB drives, or network file shares")
        .assertIsDisplayed()
        .fetchSemanticsNode()
        .boundsInRoot
    val rescanBounds =
      composeTestRule.onNodeWithTag("rescan_lan_button")
        .assertIsDisplayed()
        .fetchSemanticsNode()
        .boundsInRoot

    assertTrue(
      "Expected Files subtitle ($subtitleBounds) above Rescan button ($rescanBounds)",
      subtitleBounds.bottom <= rescanBounds.top && subtitleBounds.width > 250f,
    )
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h800dp-port")
  fun `portrait player shows full now playing stage with top-row icons, lyrics toggle, and collapsible playlist`() {
    val track =
      TrackEntity(
        id = 42L,
        playlistId = 1L,
        smbUri = "smb://192.168.1.5/Music/song.flac",
        host = "192.168.1.5",
        port = 445,
        shareName = "Music",
        relativePath = "song.flac",
        fileName = "song.flac",
        title = "Midnight Harbor",
        artist = "Sora",
        album = "Coastlines",
        hasTagTitle = true,
        hasTagArtist = true,
        durationMs = 215_000L,
        fileSizeBytes = 14_000_000L,
        artworkPath = null,
        originalOrder = 0,
        playOrder = 0,
      )
    val playlist = PlaylistEntity(id = 1L, name = "Favorites", sourceLabel = "NAS", isRandomMode = true)
    val summary =
      PlaylistSummary(
        id = 1L,
        name = "Favorites",
        sourceLabel = "NAS",
        isRandomMode = true,
        createdAt = 0L,
        trackCount = 1,
      )
    val uiState =
      NtmifyUiState(
        playlists = listOf(summary),
        activePlaylist = playlist,
        queueTracks = listOf(track),
        filteredQueueTracks = listOf(track),
        currentTrack = track,
        playback =
          PlaybackState(
            isConnected = true,
            isPlaying = true,
            playWhenReady = true,
            currentTrackId = 42L,
          ),
        isReady = true,
      )

    composeTestRule.setContent {
      NtmifyTheme(darkTheme = false) {
        PlayerAndQueuePane(
          uiState = uiState,
          progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 10_000L, durationMs = 215_000L)),
          lyricsFlow = MutableStateFlow(ParsedLyrics(listOf(LyricLine(0L, "Hello harbor")), isSynced = true)),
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

    // Default collapsed state: top-row Remove & Info aligned; Lyrics & Repeat icons removed in portrait
    composeTestRule.onNodeWithTag("compact_lyrics_toggle_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("repeat_mode_button").assertDoesNotExist()
    val removeBounds = composeTestRule.onNodeWithTag("compact_remove_current_track").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    val infoBounds = composeTestRule.onNodeWithTag("compact_track_info_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    assertTrue("Top-row buttons should be vertically aligned", kotlin.math.abs(removeBounds.top - infoBounds.top) < 2f)

    // Verify Play/Pause is symmetrically centered between Previous and Next
    val prevBounds = composeTestRule.onNodeWithTag("previous_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    val playBounds = composeTestRule.onNodeWithTag("compact_play_pause_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    val nextBounds = composeTestRule.onNodeWithTag("next_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    val prevToPlayGap = playBounds.left - prevBounds.right
    val playToNextGap = nextBounds.left - playBounds.right
    assertTrue(
      "Play/Pause should be symmetrically centered between Previous and Next",
      kotlin.math.abs(prevToPlayGap - playToNextGap) < 2f,
    )

    val expandBar = composeTestRule.onNodeWithTag("expand_playlist_button").assertIsDisplayed()
    assertTrue("Collapsed playlist bar should sit near bottom", expandBar.fetchSemanticsNode().boundsInRoot.top > 500f)

    // Verify Track information OSD shows all rows including File, Location, and Lyrics unclipped
    composeTestRule.onNodeWithTag("compact_track_info_button").performClick()
    val cardBounds = composeTestRule.onNodeWithTag("track_info_card").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    val lyricsLabelBounds = composeTestRule.onNodeWithText("Lyrics").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    assertTrue("Lyrics row should fit completely inside info card", lyricsLabelBounds.bottom <= cardBounds.bottom + 1f)
    composeTestRule.onNodeWithText("Location").assertIsDisplayed()
    composeTestRule.onNodeWithTag("compact_track_info_button").performClick()
    composeTestRule.onNodeWithTag("track_info_card").assertDoesNotExist()

    // Toggle lyrics by tapping track metadata in portrait
    composeTestRule.onNodeWithTag("compact_metadata_lyrics_toggle").performClick()
    composeTestRule.onNodeWithText("Lyrics").assertIsDisplayed()

    // Expand playlist drawer and then collapse it again
    expandBar.performClick()
    composeTestRule.onNodeWithTag("queue_list").assertIsDisplayed()
    composeTestRule.onNodeWithTag("collapse_playlist_button").assertIsDisplayed().performClick()
    composeTestRule.onNodeWithTag("expand_playlist_button").assertIsDisplayed()
  }

  @Test
  fun `playback commands include remove, switch playlist, and skip for Android Auto`() {
    val actions = com.example.playback.PlaybackCommands.ALL_CUSTOM_COMMANDS.map { it.customAction }
    assertTrue(actions.contains(com.example.playback.PlaybackCommands.ACTION_REMOVE_CURRENT_TRACK))
    assertTrue(actions.contains(com.example.playback.PlaybackCommands.ACTION_CYCLE_PLAYLIST))
    assertTrue(actions.contains(com.example.playback.PlaybackCommands.ACTION_SKIP_NEXT))
    assertTrue(actions.contains(com.example.playback.PlaybackCommands.ACTION_SKIP_PREVIOUS))
  }

  @Test
  fun `queue from current rotates starting at active track`() {
    val tracks =
      (1..5).map { i ->
        TrackEntity(
          id = i.toLong(),
          playlistId = 1L,
          smbUri = "file:///Music/t$i.flac",
          host = "primary",
          port = 0,
          shareName = "Internal storage",
          relativePath = "Music/t$i.flac",
          fileName = "t$i.flac",
          title = "Track $i",
          artist = "Artist",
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
    val coordinator = com.example.playback.PlaybackQueueCoordinator()
    coordinator.setQueue(tracks, startIndex = 2)
    assertEquals(listOf(3L, 4L, 5L, 1L, 2L), coordinator.getQueueFromCurrent().map { it.id })

    coordinator.setRepeatMode(com.example.data.RepeatModePref.OFF)
    assertEquals(listOf(3L, 4L, 5L), coordinator.getQueueFromCurrent().map { it.id })
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h800dp-port")
  fun `portrait share browser compacts header and action bar to maximize folder space`() {
    val host =
      com.example.ui.HostTarget(
        hostAddress = "192.168.1.50",
        displayName = "TrueNAS",
        port = 445,
        useGuest = true,
      )
    val entries =
      (1..12).map { i ->
        com.example.smb.SmbDirectoryItem(
          name = "Folder $i",
          relativePath = "Folder $i",
          isDirectory = true,
        )
      }

    composeTestRule.setContent {
      NtmifyTheme(darkTheme = false) {
        com.example.ui.screens.NasBrowserPane(
          nasState =
            com.example.ui.NasBrowserState(
              activeSourceTab = SourceType.SMB,
              selectedHost = host,
              selectedShare = "Music",
              entries = entries,
              completedLoadKey = "smb:192.168.1.50:Music:",
            ),
          playlists = emptyList(),
          suggestedPlaylistName = "New playlist",
          currentFolderKey = "smb://192.168.1.50:445/Music",
          buildEntryKey = { it.relativePath },
          onSelectSourceTab = {},
          onRefreshVolumes = {},
          onOpenVolume = {},
          onSafTreeGranted = {},
          onSafFilesSelected = {},
          onRescanLan = {},
          onConnectHost = { _, _, _, _, _, _, _ -> },
          onOpenShare = {},
          onOpenFolder = {},
          onNavigateToBreadcrumb = {},
          onNavigateUp = { false },
          onSelectTargetPlaylist = {},
          onToggleEntrySelection = {},
          onToggleCurrentFolderSelection = {},
          onRemoveSelectedFolder = {},
          onApplyNewPlaylist = {},
          onSyncExistingPlaylist = {},
          onCancelScan = {},
        )
      }
    }

    // Helper subtitle is hidden inside a share in portrait
    composeTestRule
      .onNodeWithText("Select folders or audio files across any locations, then save")
      .assertDoesNotExist()

    // Target and Create buttons sit side-by-side on the same row
    val targetBounds =
      composeTestRule.onNodeWithTag("nas_target_playlist_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    val createBounds =
      composeTestRule.onNodeWithTag("scan_folder_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    assertTrue(
      "Expected Target ($targetBounds) and Create ($createBounds) side-by-side",
      kotlin.math.abs(targetBounds.top - createBounds.top) < 2f && targetBounds.right <= createBounds.left + 1f,
    )

    // Directory list starts well above the middle of the 800dp portrait screen
    val listBounds =
      composeTestRule.onNodeWithTag("nas_directory_list").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    assertTrue(
      "Expected folder list top (${listBounds.top}) to start high (< 240px on mdpi)",
      listBounds.top < 240f,
    )
  }

  @OptIn(ExperimentalTestApi::class)
  @Test
  fun `tv queue dpad step and Enter plays every consecutive song`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val pm = org.robolectric.Shadows.shadowOf(context.packageManager)
    pm.setSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK, true)

    val tracks =
      (1..40).map { i ->
        TrackEntity(
          id = i.toLong(),
          playlistId = 1L,
          smbUri = "file:///storage/emulated/0/Music/track$i.flac",
          host = "primary",
          port = 0,
          shareName = "Internal storage",
          relativePath = "Music/track$i.flac",
          fileName = "track$i.flac",
          title = "Song $i",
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
    val playedIds = mutableListOf<Long>()
    val currentIdState = androidx.compose.runtime.mutableStateOf(1L)

    composeTestRule.setContent {
      val curId = currentIdState.value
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
                trackCount = tracks.size,
              )
            ),
          activePlaylist = PlaylistEntity(id = 1L, name = "Mix", sourceLabel = "Local", isRandomMode = true),
          queueTracks = tracks,
          filteredQueueTracks = tracks,
          currentTrack = tracks.firstOrNull { it.id == curId },
          playback = PlaybackState(isConnected = true, isPlaying = true, currentTrackId = curId),
          isReady = true,
        )
      NtmifyTheme(darkTheme = true) {
        PlayerAndQueuePane(
          uiState = uiState,
          progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 10_000L, durationMs = 180_000L)),
          lyricsFlow = MutableStateFlow(ParsedLyrics(emptyList(), isSynced = false)),
          onSelectPlaylist = {},
          onPlayTrack = { track ->
            playedIds.add(track.id)
            currentIdState.value = track.id
          },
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

    composeTestRule.onNodeWithTag("queue_track_row_1").requestFocus()
    composeTestRule.waitForIdle()

    val log = StringBuilder()
    val expected = mutableListOf<Long>()
    for (id in 2L..7L) {
      expected.add(id)
      composeTestRule.onNode(androidx.compose.ui.test.isFocused()).performKeyInput {
        pressKey(Key.DirectionDown)
      }
      composeTestRule.waitForIdle()
      composeTestRule.mainClock.advanceTimeBy(100L)
      composeTestRule.waitForIdle()
      val focusedNodes =
        composeTestRule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes()
      val focusedTag =
        focusedNodes.firstOrNull()?.config?.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { "<no-tag>" }
          ?: "<none>"
      log.append("down step=$id focused=$focusedTag; ")
      assertEquals("Expected focus to land on row $id.\n$log", "queue_track_row_$id", focusedTag)
      val enterKey = if (id % 2L == 0L) Key.DirectionCenter else Key.Enter
      composeTestRule.onNode(androidx.compose.ui.test.isFocused()).performKeyInput {
        pressKey(enterKey)
      }
      composeTestRule.waitForIdle()
      log.append("played=$playedIds\n")
    }

    // Step back UP across rows 6..4 and press Enter/OK on every song
    for (id in 6L downTo 4L) {
      expected.add(id)
      composeTestRule.onNode(androidx.compose.ui.test.isFocused()).performKeyInput {
        pressKey(Key.DirectionUp)
      }
      composeTestRule.waitForIdle()
      composeTestRule.mainClock.advanceTimeBy(100L)
      composeTestRule.waitForIdle()
      val focusedNodes =
        composeTestRule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes()
      val focusedTag =
        focusedNodes.firstOrNull()?.config?.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { "<no-tag>" }
          ?: "<none>"
      log.append("up step=$id focused=$focusedTag; ")
      assertEquals("Expected focus to land on row $id.\n$log", "queue_track_row_$id", focusedTag)
      composeTestRule.onNode(androidx.compose.ui.test.isFocused()).performKeyInput {
        pressKey(Key.DirectionCenter)
      }
      composeTestRule.waitForIdle()
      log.append("played=$playedIds\n")
    }

    assertEquals("Expected every song to start via D-pad Enter/OK.\n$log", expected, playedIds)
  }
}
