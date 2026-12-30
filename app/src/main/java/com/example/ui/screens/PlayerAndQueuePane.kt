package com.example.ui.screens

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import coil.imageLoader
import coil.request.ImageRequest
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.PlaylistSummary
import com.example.data.RepeatModePref
import com.example.data.SourceType
import com.example.data.TrackEntity
import com.example.lyrics.ParsedLyrics
import com.example.playback.AudioFormatInfo
import com.example.playback.PlaybackProgress
import com.example.playback.formatAudioCodec
import com.example.ui.NtmifyUiState
import com.example.ui.UiEvent
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.FittedHeroArtwork
import com.example.ui.components.LiveLyricCaption
import com.example.ui.components.SyncedLyricsPanel
import com.example.ui.components.formatDuration
import com.example.ui.components.rememberIsTelevision
import com.example.ui.components.subtleOutlinedTextFieldColors
import com.example.ui.components.tvFocusRing
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

@Composable
fun PlayerAndQueuePane(
  uiState: NtmifyUiState,
  progressFlow: StateFlow<PlaybackProgress>,
  lyricsFlow: StateFlow<ParsedLyrics>,
  events: SharedFlow<UiEvent> = remember { MutableSharedFlow() },
  onSelectPlaylist: (Long) -> Unit,
  onPlayTrack: (TrackEntity) -> Unit,
  onTogglePlayPause: () -> Unit,
  onSkipNext: () -> Unit,
  onSkipPrevious: () -> Unit,
  onSeekTo: (Long) -> Unit,
  onRerandomize: () -> Unit,
  onToggleRandomMode: () -> Unit,
  onCycleRepeat: () -> Unit,
  onRemoveTrack: (TrackEntity) -> Unit,
  onRemoveCurrentTrack: () -> Unit,
  onSearchQueryChange: (String) -> Unit,
  onCommitSearchFilter: () -> Unit,
  onClearSearchFilter: () -> Unit,
  onBrowseNasClick: () -> Unit,
  filterFocusRequester: FocusRequester? = null,
  playPauseFocusRequester: FocusRequester? = null,
  repeatFocusRequester: FocusRequester? = null,
  focusNowPlayingTrigger: Int = 0,
  focusPlayPauseTrigger: Int = 0,
  onRequestFocusNowPlaying: () -> Unit = {},
  onMoveLeftToRail: () -> Boolean = { false },
  modifier: Modifier = Modifier,
) {
  if (uiState.playlists.isEmpty()) {
    EmptyLibraryState(onBrowseNasClick = onBrowseNasClick, modifier = modifier)
    return
  }

  val isTv = rememberIsTelevision()
  val lyricsEnabled = uiState.lyricsEnabled
  var showLyrics by remember { mutableStateOf(false) }
  var showTrackInfo by remember { mutableStateOf(false) }
  var focusInfoCardOnOpen by remember { mutableStateOf(false) }
  var playlistExpanded by remember { mutableStateOf(false) }
  val infoButtonFocusRequester = remember { FocusRequester() }
  val onMoveLeftFromQueue: () -> Boolean = {
    runCatching { infoButtonFocusRequester.requestFocus() }.isSuccess
  }

  LaunchedEffect(lyricsEnabled) {
    if (!lyricsEnabled && showLyrics) {
      showLyrics = false
    }
  }

  LaunchedEffect(uiState.currentTrack?.id) {
    if (uiState.currentTrack == null) {
      showTrackInfo = false
      focusInfoCardOnOpen = false
    }
  }

  LaunchedEffect(events, uiState.currentTrack?.id, lyricsEnabled) {
    events.collect { event ->
      when (event) {
        UiEvent.RemoteMenuTap -> {
          if (uiState.currentTrack != null && lyricsEnabled) {
            val openingLyrics = !showLyrics
            showLyrics = openingLyrics
            if (openingLyrics && showTrackInfo) {
              if (focusInfoCardOnOpen && isTv) {
                runCatching { infoButtonFocusRequester.requestFocus() }
              }
              focusInfoCardOnOpen = false
              showTrackInfo = false
            }
            if (playlistExpanded) {
              playlistExpanded = false
            }
          }
        }
        UiEvent.RemoteMenuHold -> {
          if (uiState.currentTrack != null) {
            if (showTrackInfo) {
              if (focusInfoCardOnOpen && isTv) {
                runCatching { infoButtonFocusRequester.requestFocus() }
              }
              focusInfoCardOnOpen = false
              showTrackInfo = false
            } else {
              focusInfoCardOnOpen = false
              showTrackInfo = true
            }
            if (playlistExpanded) {
              playlistExpanded = false
            }
          }
        }
        else -> Unit
      }
    }
  }

  BackHandler(enabled = showLyrics && !showTrackInfo) {
    showLyrics = false
  }
  BackHandler(enabled = playlistExpanded && !showLyrics && !showTrackInfo) {
    playlistExpanded = false
  }

  val context = LocalContext.current
  val currentTrackId = uiState.currentTrack?.id
  // Preload the next few tracks' artwork into Coil's memory cache so even first-time
  // playback of a track transitions immediately with no decode delay or flicker.
  LaunchedEffect(currentTrackId, uiState.filteredQueueTracks) {
    val queue = uiState.filteredQueueTracks
    if (queue.isEmpty() || currentTrackId == null) return@LaunchedEffect
    val idx = queue.indexOfFirst { it.id == currentTrackId }
    if (idx < 0) return@LaunchedEffect
    val loader = context.imageLoader
    for (offset in 1..3) {
      val nextIdx = (idx + offset) % queue.size
      val artPath = queue[nextIdx].artworkPath
      if (!artPath.isNullOrBlank()) {
        loader.enqueue(
          ImageRequest.Builder(context)
            .data(artPath)
            .size(coil.size.Size.ORIGINAL)
            .allowHardware(false)
            .build()
        )
      }
    }
  }

  LaunchedEffect(focusPlayPauseTrigger) {
    if (focusPlayPauseTrigger > 0 && playPauseFocusRequester != null) {
      kotlinx.coroutines.delay(50L)
      runCatching { playPauseFocusRequester.requestFocus() }
    }
  }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val isWideSplit = maxWidth >= 680.dp
    if (isWideSplit) {
      Row(modifier = Modifier.fillMaxSize()) {
        // 2/3 now playing stage with aspect-correct artwork & synced lyrics toggle
        NowPlayingStage(
          uiState = uiState,
          progressFlow = progressFlow,
          lyricsFlow = lyricsFlow,
          lyricsEnabled = lyricsEnabled,
          showLyrics = showLyrics && lyricsEnabled,
          onToggleLyrics = { if (lyricsEnabled) showLyrics = !showLyrics },
          showTrackInfo = showTrackInfo,
          focusInfoCardOnOpen = focusInfoCardOnOpen,
          onSetShowTrackInfo = { visible, focusCard ->
            focusInfoCardOnOpen = visible && focusCard
            showTrackInfo = visible
          },
          onTogglePlayPause = onTogglePlayPause,
          onSkipNext = onSkipNext,
          onSkipPrevious = onSkipPrevious,
          onSeekTo = onSeekTo,
          onCycleRepeat = onCycleRepeat,
          onRemoveCurrentTrack = onRemoveCurrentTrack,
          playPauseFocusRequester = playPauseFocusRequester,
          repeatFocusRequester = repeatFocusRequester,
          infoButtonFocusRequester = infoButtonFocusRequester,
          onMoveLeftToRail = onMoveLeftToRail,
          onMoveRightToNowPlaying = onRequestFocusNowPlaying,
          modifier = Modifier.weight(0.67f).fillMaxHeight(),
        )
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        // 1/3 always-visible randomized playlist queue
        RandomizedQueueSection(
          uiState = uiState,
          onSelectPlaylist = onSelectPlaylist,
          onPlayTrack = onPlayTrack,
          onRerandomize = onRerandomize,
          onRemoveTrack = onRemoveTrack,
          onSearchQueryChange = onSearchQueryChange,
          onCommitSearchFilter = onCommitSearchFilter,
          onClearSearchFilter = onClearSearchFilter,
          onBrowseNasClick = onBrowseNasClick,
          filterFocusRequester = filterFocusRequester,
          focusNowPlayingTrigger = focusNowPlayingTrigger,
          onRequestFocusNowPlaying = onRequestFocusNowPlaying,
          onMoveLeftFromQueue = onMoveLeftFromQueue,
          modifier = Modifier.weight(0.33f).fillMaxHeight(),
        )
      }
    } else {
      Column(modifier = Modifier.fillMaxSize()) {
        if (!playlistExpanded) {
          CompactNowPlayingStage(
            uiState = uiState,
            progressFlow = progressFlow,
            lyricsFlow = lyricsFlow,
            lyricsEnabled = lyricsEnabled,
            showLyrics = showLyrics && lyricsEnabled,
            onToggleLyrics = { if (lyricsEnabled) showLyrics = !showLyrics },
            showTrackInfo = showTrackInfo,
            onSetShowTrackInfo = { visible, focusCard ->
              focusInfoCardOnOpen = visible && focusCard
              showTrackInfo = visible
            },
            onTogglePlayPause = onTogglePlayPause,
            onSkipNext = onSkipNext,
            onSkipPrevious = onSkipPrevious,
            onSeekTo = onSeekTo,
            onCycleRepeat = onCycleRepeat,
            onRemoveCurrentTrack = onRemoveCurrentTrack,
            modifier = Modifier.weight(1f).fillMaxWidth(),
          )
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          CollapsedPlaylistBar(
            uiState = uiState,
            onExpandClick = { playlistExpanded = true },
            modifier = Modifier.fillMaxWidth(),
          )
        } else {
          CompactMiniNowPlayingBar(
            uiState = uiState,
            progressFlow = progressFlow,
            showLyrics = showLyrics,
            onToggleLyrics = {
              showLyrics = !showLyrics
              playlistExpanded = false
            },
            onTogglePlayPause = onTogglePlayPause,
            onSkipNext = onSkipNext,
            onSkipPrevious = onSkipPrevious,
            onExpandStage = { playlistExpanded = false },
            modifier = Modifier.fillMaxWidth(),
          )
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          RandomizedQueueSection(
            uiState = uiState,
            onSelectPlaylist = onSelectPlaylist,
            onPlayTrack = { track ->
              onPlayTrack(track)
              playlistExpanded = false
            },
            onRerandomize = onRerandomize,
            onRemoveTrack = onRemoveTrack,
            onSearchQueryChange = onSearchQueryChange,
            onCommitSearchFilter = onCommitSearchFilter,
            onClearSearchFilter = onClearSearchFilter,
            onBrowseNasClick = onBrowseNasClick,
            focusNowPlayingTrigger = focusNowPlayingTrigger,
            onRequestFocusNowPlaying = onRequestFocusNowPlaying,
            onCollapseClick = { playlistExpanded = false },
            modifier = Modifier.weight(1f).fillMaxWidth(),
          )
        }
      }
    }
  }
}

@Composable
private fun EmptyLibraryState(
  onBrowseNasClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(modifier = modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp),
      modifier = Modifier.widthIn(max = 420.dp),
    ) {
      Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.size(72.dp),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            painter = painterResource(R.drawable.ic_folder_open),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(34.dp),
          )
        }
      }
      Text(
        text = stringResource(R.string.empty_playlist_title),
        style = MaterialTheme.typography.headlineMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = stringResource(R.string.empty_playlist_subtitle),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      Button(
        onClick = onBrowseNasClick,
        modifier =
          Modifier.heightIn(min = 48.dp)
            .tvFocusRing(RoundedCornerShape(24.dp))
            .testTag("empty_browse_nas_button"),
      ) {
        Icon(
          painterResource(R.drawable.ic_folder_open),
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text("Browse files")
      }
    }
  }
}

@Composable
private fun NowPlayingStage(
  uiState: NtmifyUiState,
  progressFlow: StateFlow<PlaybackProgress>,
  lyricsFlow: StateFlow<ParsedLyrics>,
  lyricsEnabled: Boolean,
  showLyrics: Boolean,
  onToggleLyrics: () -> Unit,
  showTrackInfo: Boolean,
  focusInfoCardOnOpen: Boolean,
  onSetShowTrackInfo: (Boolean, Boolean) -> Unit,
  onTogglePlayPause: () -> Unit,
  onSkipNext: () -> Unit,
  onSkipPrevious: () -> Unit,
  onSeekTo: (Long) -> Unit,
  onCycleRepeat: () -> Unit,
  onRemoveCurrentTrack: () -> Unit,
  playPauseFocusRequester: FocusRequester? = null,
  repeatFocusRequester: FocusRequester? = null,
  infoButtonFocusRequester: FocusRequester = remember { FocusRequester() },
  onMoveLeftToRail: () -> Boolean = { false },
  onMoveRightToNowPlaying: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val isTv = rememberIsTelevision()
  val track = uiState.currentTrack
  val playback = uiState.playback
  val infoCardFocusRequester = remember { FocusRequester() }

  val closeTrackInfo: (Boolean) -> Unit = { refocusInfoButton ->
    if (refocusInfoButton && isTv) {
      runCatching { infoButtonFocusRequester.requestFocus() }
    }
    onSetShowTrackInfo(false, false)
  }

  BackHandler(enabled = showTrackInfo) {
    closeTrackInfo(focusInfoCardOnOpen)
  }

  val moveRightHandler = Modifier.onPreviewKeyEvent { ev ->
    if (isTv && ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionRight) {
      onMoveRightToNowPlaying()
      true
    } else false
  }
  val moveLeftToRailHandler = Modifier.onPreviewKeyEvent { ev ->
    if (isTv && ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionLeft) {
      onMoveLeftToRail()
    } else false
  }

  Column(
    modifier = modifier.padding(horizontal = 24.dp, vertical = 14.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Dedicated centered artwork area preserving aspect ratio (or synced lyrics / track info overlay)
    Box(
      modifier = Modifier.weight(1f).fillMaxWidth(),
      contentAlignment = Alignment.Center,
    ) {
      Crossfade(
        targetState = showLyrics,
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "wide_stage_lyrics_crossfade",
        modifier = Modifier.fillMaxSize(),
      ) { lyricsVisible ->
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          if (lyricsVisible) {
            SyncedLyricsPanel(
              lyricsFlow = lyricsFlow,
              progressFlow = progressFlow,
              onSeekTo = onSeekTo,
              modifier =
                Modifier.fillMaxSize()
                  .widthIn(max = 720.dp)
                  .then(moveLeftToRailHandler)
                  .then(moveRightHandler),
            )
          } else {
            FittedHeroArtwork(
              artworkPath = track?.artworkPath,
              contentDescription = track?.album ?: "Album art",
              cornerRadius = 16.dp,
              modifier = Modifier.fillMaxSize().testTag("hero_artwork"),
            )
          }
        }
      }

      if (showTrackInfo && track != null) {
        LaunchedEffect(focusInfoCardOnOpen) {
          if (isTv && focusInfoCardOnOpen) {
            runCatching { infoCardFocusRequester.requestFocus() }
          }
        }
        TrackInfoCard(
          track = track,
          audioFormat = playback.audioFormat?.takeIf { it.trackId == track.id },
          lyricsFlow = lyricsFlow,
          isUnavailable = track.id in uiState.unavailableTrackIds,
          focusRequester = infoCardFocusRequester,
          onDismiss = { closeTrackInfo(focusInfoCardOnOpen) },
          modifier = Modifier.align(Alignment.Center).widthIn(max = 520.dp).padding(16.dp),
        )
      }
    }

    // Track metadata + live synced lyric preview (press text to toggle synced lyrics / artwork)
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier =
        Modifier.fillMaxWidth()
          .then(moveLeftToRailHandler)
          .then(moveRightHandler)
          .clip(RoundedCornerShape(10.dp))
          .tvFocusRing(RoundedCornerShape(10.dp))
          .clickable(enabled = track != null && lyricsEnabled) { onToggleLyrics() }
          .padding(horizontal = 8.dp, vertical = 4.dp)
          .testTag("track_metadata_lyrics_toggle"),
    ) {
      AnimatedContent(
        targetState = track,
        transitionSpec = {
          fadeIn(animationSpec = tween(220, easing = FastOutSlowInEasing)) togetherWith
            fadeOut(animationSpec = tween(160, easing = FastOutSlowInEasing))
        },
        label = "wide_track_metadata_fade",
      ) { displayedTrack ->
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
          Text(
            text = displayedTrack?.title ?: "Select a track",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.height(2.dp))
          Text(
            text =
              if (displayedTrack != null) "${displayedTrack.artist} • ${displayedTrack.album}"
              else "Choose a song from the queue",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      if (!showLyrics && lyricsEnabled) {
        LiveLyricCaption(
          lyricsFlow = lyricsFlow,
          progressFlow = progressFlow,
          onClick = onToggleLyrics,
          modifier = Modifier.padding(top = 4.dp).then(moveRightHandler),
        )
      }
    }

    // Scrubber & transport controls
    Column(
      modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      if (uiState.allSourcesUnavailable) {
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.fillMaxWidth().testTag("all_sources_unavailable_banner"),
        ) {
          Text(
            text = stringResource(R.string.all_sources_unavailable_message),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
          )
        }
      } else if (playback.errorMessage != null) {
        Text(
          text = playback.errorMessage,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.error,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }

      PlaybackScrubber(
        progressFlow = progressFlow,
        fallbackDurationMs = playback.durationMs.takeIf { it > 0L } ?: (track?.durationMs ?: 0L),
        enabled = track != null && !uiState.allSourcesUnavailable,
        onSeekTo = onSeekTo,
        onTogglePlayPause = onTogglePlayPause,
      )

      BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val repeatButton: @Composable () -> Unit = {
          IconButton(
            onClick = onCycleRepeat,
            modifier =
              Modifier.size(54.dp)
                .then(
                  if (repeatFocusRequester != null) Modifier.focusRequester(repeatFocusRequester)
                  else Modifier
                )
                .then(moveLeftToRailHandler)
                .tvFocusRing(CircleShape)
                .testTag("repeat_mode_button"),
          ) {
            val repeatMode = uiState.preferences.repeatMode
            Icon(
              painter =
                painterResource(
                  if (repeatMode == RepeatModePref.ONE) R.drawable.ic_repeat_one
                  else R.drawable.ic_repeat
                ),
              contentDescription = "Repeat mode",
              tint =
                if (repeatMode == RepeatModePref.OFF) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(26.dp),
            )
          }
        }

        val previousButton: @Composable () -> Unit = {
          IconButton(
            onClick = onSkipPrevious,
            enabled = track != null,
            modifier = Modifier.size(58.dp).tvFocusRing(CircleShape).testTag("previous_button"),
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_skip_previous),
              contentDescription = "Previous track",
              modifier = Modifier.size(38.dp),
            )
          }
        }

        val playPauseButton: @Composable () -> Unit = {
          FilledIconButton(
            onClick = onTogglePlayPause,
            enabled = uiState.queueTracks.isNotEmpty(),
            colors =
              IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
              ),
            modifier =
              Modifier.size(72.dp)
                .then(
                  if (playPauseFocusRequester != null) Modifier.focusRequester(playPauseFocusRequester)
                  else Modifier
                )
                .tvFocusRing(CircleShape, strokeWidth = 1.5.dp, highContrast = true)
                .testTag("play_pause_button"),
          ) {
            if (playback.showPauseControl) {
              Icon(
                painter = painterResource(R.drawable.ic_pause),
                contentDescription = "Pause",
                modifier = Modifier.size(40.dp),
              )
            } else {
              Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Play",
                modifier = Modifier.size(40.dp),
              )
            }
          }
        }

        val nextButton: @Composable () -> Unit = {
          IconButton(
            onClick = onSkipNext,
            enabled = track != null,
            modifier = Modifier.size(58.dp).tvFocusRing(CircleShape).testTag("next_button"),
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_skip_next),
              contentDescription = "Next track",
              modifier = Modifier.size(38.dp),
            )
          }
        }

        val deleteButton: @Composable () -> Unit = {
          IconButton(
            onClick = onRemoveCurrentTrack,
            enabled = track != null,
            modifier =
              Modifier.size(54.dp)
                .tvFocusRing(CircleShape)
                .testTag("remove_current_track_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Delete,
              contentDescription = stringResource(R.string.action_remove_song),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(26.dp),
            )
          }
        }

        val infoButton: @Composable (Modifier) -> Unit = { extraMod ->
          IconButton(
            onClick = { if (track != null) onSetShowTrackInfo(!showTrackInfo, true) },
            enabled = track != null,
            modifier =
              extraMod
                .size(52.dp)
                .focusRequester(infoButtonFocusRequester)
                .then(moveRightHandler)
                .tvFocusRing(CircleShape)
                .testTag("track_info_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Info,
              contentDescription = "Track information",
              tint =
                if (showTrackInfo) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(24.dp),
            )
          }
        }

        if (maxWidth >= 464.dp) {
          val safeCenteredWidth = maxWidth - (52.dp + 16.dp) * 2
          val groupSpacing = ((safeCenteredWidth - 296.dp) / 4f).coerceIn(8.dp, 52.dp)
          Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(groupSpacing),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            repeatButton()
            previousButton()
            playPauseButton()
            nextButton()
            deleteButton()
          }
          infoButton(Modifier.align(Alignment.CenterEnd))
        } else {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            repeatButton()
            previousButton()
            playPauseButton()
            nextButton()
            deleteButton()
            infoButton(Modifier)
          }
        }
      }
    }
  }
}

internal fun formatTrackLocation(track: TrackEntity): String {
  val normalizedRel = track.relativePath.replace('\\', '/').trim('/')
  val folderRel =
    when {
      normalizedRel.isEmpty() -> ""
      normalizedRel.startsWith("content://", ignoreCase = true) ->
        normalizedRel.substringBeforeLast('/', normalizedRel)
      track.fileName.isNotBlank() && normalizedRel.equals(track.fileName, ignoreCase = true) -> ""
      track.fileName.isNotBlank() && normalizedRel.endsWith("/${track.fileName}", ignoreCase = true) ->
        normalizedRel.substringBeforeLast('/', "")
      '/' in normalizedRel -> normalizedRel.substringBeforeLast('/', "")
      else -> ""
    }.trim('/')

  return when (track.parsedSourceType) {
    SourceType.SMB -> {
      val sharePath = listOf(track.shareName.trim('/'), folderRel).filter { it.isNotBlank() }.joinToString("/")
      "smb://${track.host}/$sharePath"
    }
    SourceType.LOCAL -> {
      when {
        normalizedRel.startsWith("content://", ignoreCase = true) -> folderRel
        track.sourceId.isNotBlank() && folderRel.isNotBlank() -> "${track.sourceId}/$folderRel"
        track.sourceId.isNotBlank() -> track.sourceId
        else -> track.smbUri.substringBeforeLast('/', track.smbUri)
      }
    }
    SourceType.USB -> {
      val driveId = track.sourceId.ifBlank { "USB" }
      if (folderRel.isNotBlank()) "Drive $driveId: $folderRel" else "Drive $driveId"
    }
  }
}

@Composable
private fun TrackInfoCard(
  track: TrackEntity,
  audioFormat: AudioFormatInfo?,
  lyricsFlow: StateFlow<ParsedLyrics>,
  isUnavailable: Boolean,
  focusRequester: FocusRequester,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val lyrics by lyricsFlow.collectAsStateWithLifecycle()
  var isCardFocused by remember { mutableStateOf(false) }
  val locationText = formatTrackLocation(track)
  val codecText = formatAudioCodec(track.fileName, audioFormat)
  val sizeText =
    when {
      track.fileSizeBytes >= 1_048_576L ->
        "%.1f MB".format(track.fileSizeBytes / 1_048_576.0)
      track.fileSizeBytes >= 1024L ->
        "${track.fileSizeBytes / 1024L} KB"
      track.fileSizeBytes > 0L ->
        "${track.fileSizeBytes} B"
      else -> "Unknown"
    }

  Surface(
    shape = RoundedCornerShape(16.dp),
    tonalElevation = 8.dp,
    shadowElevation = 12.dp,
    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
    modifier =
      modifier
        .focusRequester(focusRequester)
        .onFocusChanged { isCardFocused = it.isFocused }
        .tvFocusRing(RoundedCornerShape(16.dp))
        .onPreviewKeyEvent { ev ->
          if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
          when (ev.key) {
            Key.Back, Key.Escape -> {
              onDismiss()
              true
            }
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
              if (isCardFocused) {
                onDismiss()
                true
              } else {
                false
              }
            }
            else -> false
          }
        }
        .clickable(onClick = onDismiss)
        .focusable()
        .testTag("track_info_card"),
  ) {
    Column(
      verticalArrangement = Arrangement.spacedBy(6.dp),
      modifier =
        Modifier.verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Track information",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        if (isUnavailable) {
          Text(
            text = "Unavailable",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
          )
        }
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      InfoRow(label = "Artist", value = track.artist)
      InfoRow(label = "Title", value = track.title)
      InfoRow(label = "Album", value = track.album)
      InfoRow(label = "Duration", value = formatDuration(track.durationMs))
      InfoRow(label = "Codec", value = codecText)
      InfoRow(label = "Size", value = sizeText)
      InfoRow(label = "File", value = track.fileName)
      InfoRow(label = "Location", value = locationText)
      InfoRow(
        label = "Lyrics",
        value = if (lyrics.lines.isNotEmpty()) lyrics.syncLevel.label else "None",
      )
    }
  }
}

@Composable
private fun InfoRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.Top,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(68.dp),
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun CompactNowPlayingStage(
  uiState: NtmifyUiState,
  progressFlow: StateFlow<PlaybackProgress>,
  lyricsFlow: StateFlow<ParsedLyrics>,
  lyricsEnabled: Boolean,
  showLyrics: Boolean,
  onToggleLyrics: () -> Unit,
  showTrackInfo: Boolean,
  onSetShowTrackInfo: (Boolean, Boolean) -> Unit,
  onTogglePlayPause: () -> Unit,
  onSkipNext: () -> Unit,
  onSkipPrevious: () -> Unit,
  onSeekTo: (Long) -> Unit,
  onCycleRepeat: () -> Unit,
  onRemoveCurrentTrack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val track = uiState.currentTrack
  val playback = uiState.playback
  val infoCardFocusRequester = remember { FocusRequester() }
  val currentIdx =
    remember(track?.id, uiState.filteredQueueTracks) {
      if (track == null) -1 else uiState.filteredQueueTracks.indexOfFirst { it.id == track.id }
    }

  BackHandler(enabled = showTrackInfo) {
    onSetShowTrackInfo(false, false)
  }

  Column(
    modifier =
      modifier
        .background(MaterialTheme.colorScheme.background)
        .padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Top compact utility row: position indicator on left; Lyrics, Remove (icon-only), Info aligned on right
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      val positionLabel =
        when {
          currentIdx >= 0 && uiState.filteredQueueTracks.isNotEmpty() ->
            "${currentIdx + 1} / ${uiState.filteredQueueTracks.size}"
          else -> ""
        }
      Text(
        text = if (showLyrics) "Lyrics" else positionLabel,
        style = MaterialTheme.typography.labelLarge,
        color =
          if (showLyrics) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp),
      )

      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
          onClick = onRemoveCurrentTrack,
          enabled = track != null,
          modifier = Modifier.size(48.dp).tvFocusRing(CircleShape).testTag("compact_remove_current_track"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Delete,
            contentDescription = stringResource(R.string.action_remove_song),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
          )
        }
        IconButton(
          onClick = { if (track != null) onSetShowTrackInfo(!showTrackInfo, true) },
          enabled = track != null,
          modifier = Modifier.size(48.dp).tvFocusRing(CircleShape).testTag("compact_track_info_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = "Track information",
            tint =
              if (showTrackInfo) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
          )
        }
      }
    }

    // Overlay area spanning everything below the top utility row so TrackInfoCard
    // has full portrait height to show every row without clipping, while keeping
    // the top-row Info icon directly tappable to toggle it closed.
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        // Main artwork or synced lyrics area filling most of the portrait screen
        Box(
          modifier = Modifier.weight(1f).fillMaxWidth(),
          contentAlignment = Alignment.Center,
        ) {
          Crossfade(
            targetState = showLyrics,
            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
            label = "compact_stage_lyrics_crossfade",
            modifier = Modifier.fillMaxSize(),
          ) { lyricsVisible ->
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              if (lyricsVisible) {
                SyncedLyricsPanel(
                  lyricsFlow = lyricsFlow,
                  progressFlow = progressFlow,
                  onSeekTo = onSeekTo,
                  modifier = Modifier.fillMaxSize(),
                )
              } else {
                FittedHeroArtwork(
                  artworkPath = track?.artworkPath,
                  contentDescription = track?.album ?: "Album art",
                  cornerRadius = 20.dp,
                  modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp).testTag("hero_artwork"),
                )
              }
            }
          }
        }

        // Track metadata + live lyric line (also tappable to toggle full lyrics)
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          modifier =
            Modifier.fillMaxWidth()
              .clip(RoundedCornerShape(10.dp))
              .tvFocusRing(RoundedCornerShape(10.dp))
              .clickable(enabled = track != null && lyricsEnabled) { onToggleLyrics() }
              .padding(horizontal = 8.dp, vertical = 4.dp)
              .testTag("compact_metadata_lyrics_toggle"),
        ) {
          AnimatedContent(
            targetState = track,
            transitionSpec = {
              fadeIn(animationSpec = tween(220, easing = FastOutSlowInEasing)) togetherWith
                fadeOut(animationSpec = tween(160, easing = FastOutSlowInEasing))
            },
            label = "compact_track_metadata_fade",
          ) { displayedTrack ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
              Text(
                text = displayedTrack?.title ?: "Select a track",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(Modifier.height(2.dp))
              Text(
                text =
                  if (displayedTrack != null) "${displayedTrack.artist} • ${displayedTrack.album}"
                  else "Expand playlist below to choose a song",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
          if (!showLyrics && lyricsEnabled) {
            LiveLyricCaption(
              lyricsFlow = lyricsFlow,
              progressFlow = progressFlow,
              onClick = onToggleLyrics,
              modifier = Modifier.padding(top = 4.dp),
            )
          }
        }

        if (uiState.allSourcesUnavailable) {
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().testTag("all_sources_unavailable_banner"),
          ) {
            Text(
              text = stringResource(R.string.all_sources_unavailable_message),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
          }
        }

        PlaybackScrubber(
          progressFlow = progressFlow,
          fallbackDurationMs = playback.durationMs.takeIf { it > 0L } ?: (track?.durationMs ?: 0L),
          enabled = track != null && !uiState.allSourcesUnavailable,
          onSeekTo = onSeekTo,
          onTogglePlayPause = onTogglePlayPause,
        )

        // Symmetrically centered portrait transport controls (Previous / Play-Pause / Next)
        Row(
          modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
          verticalAlignment = Alignment.CenterVertically,
        ) {
      IconButton(
        onClick = onSkipPrevious,
        enabled = track != null,
        modifier = Modifier.size(54.dp).tvFocusRing(CircleShape).testTag("previous_button"),
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_skip_previous),
          contentDescription = "Previous track",
          modifier = Modifier.size(34.dp),
        )
      }
      FilledIconButton(
        onClick = onTogglePlayPause,
        enabled = uiState.queueTracks.isNotEmpty(),
        colors =
          IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
          ),
        modifier = Modifier.size(68.dp).tvFocusRing(CircleShape).testTag("compact_play_pause_button"),
      ) {
        if (playback.showPauseControl) {
          Icon(
            painter = painterResource(R.drawable.ic_pause),
            contentDescription = "Pause",
            modifier = Modifier.size(36.dp),
          )
        } else {
          Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = "Play",
            modifier = Modifier.size(36.dp),
          )
        }
      }
          IconButton(
            onClick = onSkipNext,
            enabled = track != null,
            modifier = Modifier.size(54.dp).tvFocusRing(CircleShape).testTag("next_button"),
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_skip_next),
              contentDescription = "Next track",
              modifier = Modifier.size(34.dp),
            )
          }
        }
      }

      if (showTrackInfo && track != null) {
        Box(
          modifier =
            Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.35f))
              .clickable { onSetShowTrackInfo(false, false) }
              .padding(horizontal = 4.dp, vertical = 8.dp),
          contentAlignment = Alignment.Center,
        ) {
          TrackInfoCard(
            track = track,
            audioFormat = playback.audioFormat?.takeIf { it.trackId == track.id },
            lyricsFlow = lyricsFlow,
            isUnavailable = track.id in uiState.unavailableTrackIds,
            focusRequester = infoCardFocusRequester,
            onDismiss = { onSetShowTrackInfo(false, false) },
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }
  }
}

@Composable
private fun CollapsedPlaylistBar(
  uiState: NtmifyUiState,
  onExpandClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val total = uiState.queueTracks.size
  val visible = uiState.filteredQueueTracks.size
  val subtitle =
    when {
      uiState.appliedPlaybackFilter.isNotBlank() || uiState.hasUnappliedFilter ->
        "$visible/$total filtered"
      else -> "$total ${if (total == 1) "track" else "tracks"}"
    }
  Surface(
    onClick = onExpandClick,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = modifier.heightIn(min = 58.dp).testTag("expand_playlist_button"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        painter = painterResource(R.drawable.ic_queue_music),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(22.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = uiState.activePlaylist?.name ?: "Playlist",
          style = MaterialTheme.typography.titleSmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
      Icon(
        imageVector = Icons.Rounded.KeyboardArrowUp,
        contentDescription = "Expand playlist",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun CompactMiniNowPlayingBar(
  uiState: NtmifyUiState,
  progressFlow: StateFlow<PlaybackProgress>,
  showLyrics: Boolean,
  onToggleLyrics: () -> Unit,
  onTogglePlayPause: () -> Unit,
  onSkipNext: () -> Unit,
  onSkipPrevious: () -> Unit,
  onExpandStage: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val track = uiState.currentTrack
  val playback = uiState.playback
  val progress by progressFlow.collectAsStateWithLifecycle()
  val duration = (progress.durationMs.takeIf { it > 0L } ?: playback.durationMs).coerceAtLeast(1L)
  val frac = (progress.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)

  Surface(
    color = MaterialTheme.colorScheme.surface,
    modifier = modifier,
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .clickable(onClick = onExpandStage)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        AlbumArtwork(
          artworkPath = track?.artworkPath,
          contentDescription = track?.album ?: "Album art",
          cornerRadius = 8.dp,
          iconSize = 20.dp,
          modifier = Modifier.size(44.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = track?.title ?: "Select a track",
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = track?.artist ?: "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        IconButton(
          onClick = onSkipPrevious,
          enabled = track != null,
          modifier = Modifier.size(48.dp),
        ) {
          Icon(painterResource(R.drawable.ic_skip_previous), contentDescription = "Previous")
        }
        FilledIconButton(
          onClick = onTogglePlayPause,
          enabled = uiState.queueTracks.isNotEmpty(),
          modifier = Modifier.size(48.dp).testTag("compact_play_pause_button"),
        ) {
          if (playback.showPauseControl) {
            Icon(painter = painterResource(R.drawable.ic_pause), contentDescription = "Pause")
          } else {
            Icon(imageVector = Icons.Rounded.PlayArrow, contentDescription = "Play")
          }
        }
        IconButton(
          onClick = onSkipNext,
          enabled = track != null,
          modifier = Modifier.size(48.dp),
        ) {
          Icon(painterResource(R.drawable.ic_skip_next), contentDescription = "Next")
        }
      }
      Box(
        modifier =
          Modifier.fillMaxWidth()
            .height(2.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
      ) {
        Box(
          modifier =
            Modifier.fillMaxWidth(frac)
              .fillMaxHeight()
              .background(MaterialTheme.colorScheme.primary),
        )
      }
    }
  }
}

/**
 * D-pad-safe playback progress bar engineered for Google TV, Fire TV, DeX, and touchscreens.
 *
 * Replaces Material 3 [androidx.compose.material3.Slider], which can trap D-pad focus in Compose.
 * - Left/Right D-pad keys seek backward/forward by 10 seconds without trapping Up/Down.
 * - Up/Down D-pad keys cleanly transfer focus away to metadata or transport buttons.
 * - Center/Enter toggles play/pause.
 * - Touch tap & horizontal drag work seamlessly on phones, tablets, and DeX.
 */
@Composable
private fun PlaybackScrubber(
  progressFlow: StateFlow<PlaybackProgress>,
  fallbackDurationMs: Long,
  enabled: Boolean,
  onSeekTo: (Long) -> Unit,
  onTogglePlayPause: () -> Unit,
) {
  val progress by progressFlow.collectAsStateWithLifecycle()
  val focusManager = LocalFocusManager.current
  val positionMs = progress.positionMs
  val durationMs = progress.durationMs.takeIf { it > 0L } ?: fallbackDurationMs

  var isDragging by remember { mutableStateOf(false) }
  var dragFraction by remember { mutableFloatStateOf(0f) }
  var isFocused by remember { mutableStateOf(false) }

  val safeDuration = durationMs.coerceAtLeast(1L)
  val liveFraction = (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
  val sliderValue = if (isDragging) dragFraction else liveFraction
  val displayPositionMs =
    if (isDragging) (dragFraction * safeDuration).toLong() else positionMs

  val activeTrackColor = MaterialTheme.colorScheme.primary
  val inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
  val thumbColor = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
  val focusOutlineColor = MaterialTheme.colorScheme.primary

  val seekStepMs = 10_000L

  Column(modifier = Modifier.fillMaxWidth()) {
    Box(
      modifier =
        Modifier.fillMaxWidth()
          .height(38.dp)
          .clip(RoundedCornerShape(10.dp))
          .tvFocusRing(RoundedCornerShape(10.dp))
          .onFocusChanged { isFocused = it.isFocused }
          .onPreviewKeyEvent { keyEvent ->
            if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (keyEvent.key) {
              Key.DirectionLeft -> {
                if (enabled && durationMs > 0L) {
                  onSeekTo((positionMs - seekStepMs).coerceAtLeast(0L))
                }
                true
              }
              Key.DirectionRight -> {
                if (enabled && durationMs > 0L) {
                  onSeekTo((positionMs + seekStepMs).coerceAtMost(safeDuration))
                }
                true
              }
              Key.DirectionUp -> {
                focusManager.moveFocus(FocusDirection.Up)
                true
              }
              Key.DirectionDown -> {
                focusManager.moveFocus(FocusDirection.Down)
                true
              }
              Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                onTogglePlayPause()
                true
              }
              else -> false
            }
          }
          .focusable(enabled = true)
          .semantics {
            contentDescription = "Playback progress"
            progressBarRangeInfo = ProgressBarRangeInfo(sliderValue, 0f..1f)
          }
          .pointerInput(enabled, safeDuration) {
            if (!enabled || durationMs <= 0L) return@pointerInput
            detectTapGestures { offset ->
              val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
              onSeekTo((frac * safeDuration).toLong())
            }
          }
          .pointerInput(enabled, safeDuration) {
            if (!enabled || durationMs <= 0L) return@pointerInput
            detectHorizontalDragGestures(
              onDragStart = { offset ->
                isDragging = true
                dragFraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
              },
              onDragEnd = {
                isDragging = false
                onSeekTo((dragFraction * safeDuration).toLong())
              },
              onDragCancel = { isDragging = false },
              onHorizontalDrag = { change, _ ->
                change.consume()
                dragFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
              },
            )
          }
          .padding(horizontal = 10.dp)
          .testTag("playback_scrubber"),
      contentAlignment = Alignment.Center,
    ) {
      Canvas(modifier = Modifier.fillMaxWidth().height(20.dp)) {
        val trackHeight = 6.dp.toPx()
        val cy = size.height / 2f
        val topY = cy - trackHeight / 2f
        val thumbRadius = if (isFocused || isDragging) 9.dp.toPx() else 7.dp.toPx()
        val usableWidth = (size.width - thumbRadius * 2f).coerceAtLeast(1f)
        val thumbX = thumbRadius + usableWidth * sliderValue

        drawRoundRect(
          color = inactiveTrackColor,
          topLeft = Offset(thumbRadius, topY),
          size = Size(usableWidth, trackHeight),
          cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f),
        )
        drawRoundRect(
          color = if (enabled) activeTrackColor else activeTrackColor.copy(alpha = 0.35f),
          topLeft = Offset(thumbRadius, topY),
          size = Size((usableWidth * sliderValue).coerceAtLeast(0f), trackHeight),
          cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f),
        )
        drawCircle(
          color = thumbColor,
          radius = thumbRadius,
          center = Offset(thumbX, cy),
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = formatDuration(displayPositionMs),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = formatDuration(durationMs),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun RandomizedQueueSection(
  uiState: NtmifyUiState,
  onSelectPlaylist: (Long) -> Unit,
  onPlayTrack: (TrackEntity) -> Unit,
  onRerandomize: () -> Unit,
  onRemoveTrack: (TrackEntity) -> Unit,
  onSearchQueryChange: (String) -> Unit,
  onCommitSearchFilter: () -> Unit,
  onClearSearchFilter: () -> Unit,
  onBrowseNasClick: () -> Unit,
  filterFocusRequester: FocusRequester? = null,
  focusNowPlayingTrigger: Int = 0,
  onRequestFocusNowPlaying: () -> Unit = {},
  onMoveLeftFromQueue: () -> Boolean = { false },
  onCollapseClick: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val isTv = rememberIsTelevision()
  val listState = rememberLazyListState()
  val currentRowFocusRequester = remember { FocusRequester() }
  val acceleratedFocusRequester = remember { FocusRequester() }
  val queueHoldAnchorRequester = remember { FocusRequester() }
  val density = LocalDensity.current
  val bottomFadePx = with(density) { 52.dp.roundToPx() }
  var playlistMenuExpanded by remember { mutableStateOf(false) }
  var selectorWidthPx by remember { mutableIntStateOf(0) }
  var headerHeightPx by remember { mutableIntStateOf(0) }
  val selectedPlaylistFocusRequester = remember { FocusRequester() }
  var lastPlaylistId by remember { mutableStateOf(uiState.activePlaylist?.id) }
  var focusedQueueIndex by remember { mutableIntStateOf(-1) }
  var holdDirection by remember { mutableIntStateOf(0) }
  var fastScrollIndex by remember { mutableIntStateOf(-1) }
  var landRequestTrigger by remember { mutableIntStateOf(0) }
  var isAnchorFocused by remember { mutableStateOf(false) }
  var pendingEnterConsume by remember { mutableStateOf(false) }
  var isTransferringFocus by remember { mutableStateOf(false) }
  val currentTrackId = uiState.playback.currentTrackId
  val displayTracks = uiState.filteredQueueTracks
  val firstTrackId = displayTracks.firstOrNull()?.id
  val lastTrackId = displayTracks.lastOrNull()?.id
  val targetFocusIndex =
    remember(currentTrackId, displayTracks) {
      if (displayTracks.isEmpty()) {
        -1
      } else {
        val found = if (currentTrackId != null) displayTracks.indexOfFirst { it.id == currentTrackId } else -1
        if (found >= 0) found else 0
      }
    }

  LaunchedEffect(firstTrackId, lastTrackId, displayTracks.size) {
    if (displayTracks.isEmpty()) {
      focusedQueueIndex = -1
      holdDirection = 0
      fastScrollIndex = -1
    } else if (focusedQueueIndex >= displayTracks.size) {
      focusedQueueIndex = displayTracks.lastIndex
    }
  }

  val ensureIndexVisible: suspend (Int) -> Unit = { idx ->
    val layoutInfo = listState.layoutInfo
    val usableHeight = (layoutInfo.viewportEndOffset - bottomFadePx).coerceAtLeast(1)
    val items = layoutInfo.visibleItemsInfo
    val matching = items.firstOrNull { it.index == idx }
    if (matching != null && matching.offset >= 0 && matching.offset + matching.size <= usableHeight) {
      // Already comfortably visible; avoid shifting the list unnecessarily on single taps.
    } else if (items.isNotEmpty()) {
      val avgItemHeight = (items.sumOf { it.size } / items.size).coerceAtLeast(1)
      val firstVisible = listState.firstVisibleItemIndex
      if (idx < firstVisible || (matching != null && matching.offset < 0)) {
        listState.scrollToItem(idx, 0)
      } else {
        val desiredTopFloat = (idx.toFloat() - ((usableHeight - avgItemHeight).toFloat() / avgItemHeight)).coerceAtLeast(0f)
        val topIdx = desiredTopFloat.toInt().coerceIn(0, displayTracks.lastIndex)
        val offsetPx = ((desiredTopFloat - topIdx) * avgItemHeight).roundToInt().coerceAtLeast(0)
        listState.scrollToItem(topIdx, offsetPx)
      }
    } else {
      listState.scrollToItem(idx, 0)
    }
  }

  // Seamless 60fps queue scroller:
  // - Instant 1-row step on press
  // - Short 180ms key-repeat pause, then steady 8 tracks/sec through 1.0s
  // - Smooth quadratic ramp from 8 tracks/sec at 1.0s up to 450 tracks/sec at 4.0s
  // - Sub-pixel scrolling keeps the highlighted row centered smoothly with zero stutter or focus escape.
  LaunchedEffect(holdDirection) {
    if (holdDirection != 0) {
      val dir = holdDirection
      val startIdx = fastScrollIndex.takeIf { it in displayTracks.indices } ?: focusedQueueIndex.coerceIn(0, displayTracks.lastIndex)
      ensureIndexVisible(startIdx)

      val holdStartNanos = withFrameNanos { it }
      var lastFrameNanos = holdStartNanos
      var scrollPos = startIdx.toFloat()
      val initialRepeatDelaySec = 0.18f
      val rampStartSec = 1.0f
      val rampDurationSec = 3.0f
      val baseSpeed = 8f
      val maxSpeed = 450f
      var cameraBlend = 0f

      while (isActive && holdDirection == dir && displayTracks.isNotEmpty()) {
        val frameNanos = withFrameNanos { it }
        val dt = ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastFrameNanos = frameNanos
        val elapsedSec = (frameNanos - holdStartNanos) / 1_000_000_000f

        if (elapsedSec < initialRepeatDelaySec) {
          continue
        }

        val speed =
          if (elapsedSec < rampStartSec) {
            baseSpeed
          } else {
            val t = ((elapsedSec - rampStartSec) / rampDurationSec).coerceIn(0f, 1f)
            baseSpeed + (t * t) * (maxSpeed - baseSpeed)
          }

        val maxIdxFloat = displayTracks.lastIndex.toFloat()
        scrollPos = (scrollPos + dir * speed * dt).coerceIn(0f, maxIdxFloat)
        val targetIdx = scrollPos.roundToInt().coerceIn(0, displayTracks.lastIndex)
        fastScrollIndex = targetIdx
        focusedQueueIndex = targetIdx

        val layoutInfo = listState.layoutInfo
        val items = layoutInfo.visibleItemsInfo
        if (elapsedSec < rampStartSec) {
          // Keep taps & slow holds steady unless the highlight reaches the viewport edge.
          ensureIndexVisible(targetIdx)
        } else if (items.isNotEmpty()) {
          val usableHeight = (layoutInfo.viewportEndOffset - bottomFadePx).coerceAtLeast(1)
          val avgItemHeight = (items.sumOf { it.size } / items.size).coerceAtLeast(1)
          val currentTopFloat =
            listState.firstVisibleItemIndex.toFloat() +
              (listState.firstVisibleItemScrollOffset.toFloat() / avgItemHeight.toFloat())
          val desiredTopFloat =
            (scrollPos - ((usableHeight - avgItemHeight).toFloat() / (2f * avgItemHeight)))
              .coerceIn(0f, maxIdxFloat)
          // Smoothly ease camera toward centered tracking when acceleration kicks in.
          cameraBlend = (cameraBlend + dt * 5f).coerceAtMost(1f)
          val blendedTopFloat = currentTopFloat + (desiredTopFloat - currentTopFloat) * cameraBlend
          val topIdx = blendedTopFloat.toInt().coerceIn(0, displayTracks.lastIndex)
          val scrollOffsetPx = ((blendedTopFloat - topIdx) * avgItemHeight).roundToInt().coerceAtLeast(0)
          listState.scrollToItem(topIdx, scrollOffsetPx)
        }
      }
    }
  }

  // Dedicated landing effect so quick KeyDown -> KeyUp taps within a single frame
  // (where holdDirection coalesces 0 -> ±1 -> 0) never leave focus stranded on the hold anchor.
  LaunchedEffect(landRequestTrigger) {
    if (landRequestTrigger <= 0 || holdDirection != 0) return@LaunchedEffect
    val landIdx = fastScrollIndex
    if (landIdx !in displayTracks.indices) {
      fastScrollIndex = -1
      return@LaunchedEffect
    }
    ensureIndexVisible(landIdx)
    var landed = false
    for (attempt in 0 until 6) {
      withFrameNanos {}
      if (holdDirection != 0) return@LaunchedEffect
      if (listState.layoutInfo.visibleItemsInfo.none { it.index == landIdx }) {
        listState.scrollToItem(landIdx, 0)
        withFrameNanos {}
        if (holdDirection != 0) return@LaunchedEffect
      }
      isTransferringFocus = true
      landed =
        try {
          runCatching { acceleratedFocusRequester.requestFocus() }.getOrDefault(false)
        } finally {
          isTransferringFocus = false
        }
      if (landed) break
    }
    if (landed) {
      focusedQueueIndex = landIdx
      fastScrollIndex = -1
    }
  }

  LaunchedEffect(uiState.scrollToTopTrigger, uiState.activePlaylist?.id, firstTrackId) {
    val currentPlaylistId = uiState.activePlaylist?.id
    val playlistChanged = currentPlaylistId != null && currentPlaylistId != lastPlaylistId
    if (playlistChanged) {
      lastPlaylistId = currentPlaylistId
    }
    if ((uiState.scrollToTopTrigger > 0 || playlistChanged) && displayTracks.isNotEmpty() && uiState.isReady) {
      val idx = if (currentTrackId != null) displayTracks.indexOfFirst { it.id == currentTrackId } else 0
      val safeIdx = if (idx <= 0) 0 else (idx - 1).coerceAtLeast(0)
      listState.scrollToItem(safeIdx)
    }
  }

  // Keep the queue list aligned with the currently playing song whenever it changes OR list order refreshes.
  // Gated on uiState.isReady so cold-launch / playlist switches never flash or scroll to a stale index.
  LaunchedEffect(uiState.isReady, currentTrackId, displayTracks.size, firstTrackId, lastTrackId) {
    if (!uiState.isReady || displayTracks.isEmpty()) return@LaunchedEffect
    val targetId = currentTrackId ?: return@LaunchedEffect
    val idx = displayTracks.indexOfFirst { it.id == targetId }
    if (idx >= 0) {
      val targetScroll = if (idx == 0) 0 else (idx - 1).coerceAtLeast(0)
      val visible = listState.layoutInfo.visibleItemsInfo
      val isFullyVisible =
        visible.any { item ->
          item.index == idx &&
            item.offset >= 0 &&
            item.offset + item.size <= listState.layoutInfo.viewportEndOffset
        }
      if (!isFullyVisible) {
        if (abs(listState.firstVisibleItemIndex - targetScroll) > 20) {
          listState.scrollToItem(targetScroll)
        } else {
          listState.animateScrollToItem(targetScroll)
        }
      }
    }
  }

  // Direct D-pad jump from bottom rail, transport buttons, or filter box to the now-playing track.
  // Because the triggering key is consumed BEFORE focus enters LazyColumn,
  // focus lands directly on the playing row without flashing another track first.
  LaunchedEffect(focusNowPlayingTrigger) {
    if (focusNowPlayingTrigger <= 0) return@LaunchedEffect
    val idx = targetFocusIndex
    if (idx >= 0 && displayTracks.isNotEmpty()) {
      val isVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == idx }
      if (!isVisible) {
        listState.scrollToItem(if (idx == 0) 0 else (idx - 1).coerceAtLeast(0))
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.index == idx } }
          .first { it }
      }
      runCatching { currentRowFocusRequester.requestFocus() }
    }
  }

  LaunchedEffect(playlistMenuExpanded) {
    if (playlistMenuExpanded && isTv) {
      withFrameNanos {}
      runCatching { selectedPlaylistFocusRequester.requestFocus() }
    }
  }

  Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
    Column(modifier = Modifier.fillMaxSize()) {
      // Queue header: playlist switcher + randomize button
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .onSizeChanged { headerHeightPx = it.height }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Box(
          modifier = Modifier.weight(1f).onSizeChanged { selectorWidthPx = it.width },
        ) {
          PlaylistSelectorChip(
            activeName = uiState.activePlaylist?.name ?: "Playlist",
            visibleTrackCount = displayTracks.size,
            totalTrackCount = uiState.queueTracks.size,
            isPlaybackFiltered = uiState.appliedPlaybackFilter.isNotBlank(),
            hasPendingFilter = uiState.hasUnappliedFilter,
            onClick = { playlistMenuExpanded = !playlistMenuExpanded },
            onMoveLeftFromQueue = onMoveLeftFromQueue,
          )
        }

      FilledTonalButton(
        onClick = onRerandomize,
        enabled = uiState.queueTracks.size > 1,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier =
          Modifier.heightIn(min = 48.dp)
            .tvFocusRing(RoundedCornerShape(24.dp))
            .testTag("rerandomize_button"),
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_shuffle),
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
          text = stringResource(R.string.action_rerandomize),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (onCollapseClick != null) {
        IconButton(
          onClick = onCollapseClick,
          modifier = Modifier.size(48.dp).testTag("collapse_playlist_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = "Collapse playlist",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    if (uiState.queueTracks.isNotEmpty()) {
      QueueFilterField(
        query = uiState.queueSearchQuery,
        appliedFilter = uiState.appliedPlaybackFilter,
        hasUnappliedFilter = uiState.hasUnappliedFilter,
        onQueryChange = onSearchQueryChange,
        onCommitFilter = onCommitSearchFilter,
        onClearFilter = onClearSearchFilter,
        externalTriggerFocusRequester = filterFocusRequester,
        onMoveDownToNowPlaying =
          if (displayTracks.isNotEmpty()) onRequestFocusNowPlaying else null,
        onMoveLeftFromQueue = onMoveLeftFromQueue,
        modifier =
          Modifier.fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 8.dp),
      )
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    if (uiState.queueTracks.isEmpty()) {
      if (uiState.isReady) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
              text = "This playlist has no tracks yet.",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
              onClick = onBrowseNasClick,
              modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
            ) {
              Text("Browse files")
            }
          }
        }
      } else {
        Spacer(modifier = Modifier.fillMaxSize())
      }
    } else {
      val queueBg = MaterialTheme.colorScheme.surfaceContainerLowest
      Box(
        modifier =
          Modifier.weight(1f)
            .fillMaxWidth()
            .onFocusChanged { focusState ->
              if (!focusState.hasFocus && !isTransferringFocus) {
                holdDirection = 0
                pendingEnterConsume = false
                if (fastScrollIndex >= 0) {
                  fastScrollIndex = -1
                }
              }
            }
            .onPreviewKeyEvent { ev ->
              if (!isTv || displayTracks.isEmpty()) return@onPreviewKeyEvent false

              val isEnterKey =
                ev.key == Key.DirectionCenter ||
                  ev.key == Key.Enter ||
                  ev.key == Key.NumPadEnter
              if (isEnterKey) {
                if (ev.type == KeyEventType.KeyUp && pendingEnterConsume) {
                  pendingEnterConsume = false
                  return@onPreviewKeyEvent true
                }
                if (
                  ev.type == KeyEventType.KeyDown &&
                    ev.nativeKeyEvent.repeatCount == 0 &&
                    (isAnchorFocused || fastScrollIndex in displayTracks.indices || holdDirection != 0)
                ) {
                  val activeIdx =
                    fastScrollIndex.takeIf { it in displayTracks.indices }
                      ?: focusedQueueIndex.takeIf { it in displayTracks.indices }
                      ?: targetFocusIndex.takeIf { it in displayTracks.indices }
                  if (activeIdx != null) {
                    holdDirection = 0
                    pendingEnterConsume = true
                    onPlayTrack(displayTracks[activeIdx])
                    landRequestTrigger++
                    return@onPreviewKeyEvent true
                  }
                }
                return@onPreviewKeyEvent false
              }

              if (
                ev.type == KeyEventType.KeyDown &&
                  ev.key == Key.DirectionLeft &&
                  (isAnchorFocused || fastScrollIndex in displayTracks.indices || holdDirection != 0)
              ) {
                holdDirection = 0
                fastScrollIndex = -1
                return@onPreviewKeyEvent onMoveLeftFromQueue()
              }

              val isUp = ev.key == Key.DirectionUp
              val isDown = ev.key == Key.DirectionDown
              if (!isUp && !isDown) return@onPreviewKeyEvent false

              if (ev.type == KeyEventType.KeyUp) {
                val wasActive = holdDirection != 0 || fastScrollIndex >= 0
                holdDirection = 0
                if (fastScrollIndex >= 0) {
                  landRequestTrigger++
                }
                return@onPreviewKeyEvent wasActive
              }
              if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

              val dir = if (isDown) 1 else -1
              if (ev.nativeKeyEvent.repeatCount == 0) {
                val currentIdx =
                  fastScrollIndex.takeIf { it in displayTracks.indices }
                    ?: focusedQueueIndex.takeIf { it in displayTracks.indices }
                    ?: targetFocusIndex.coerceIn(0, displayTracks.lastIndex)
                // Only allow exiting UP to the filter box on a fresh press from row 0.
                if (dir < 0 && currentIdx == 0) {
                  holdDirection = 0
                  fastScrollIndex = -1
                  return@onPreviewKeyEvent false
                }
                val nextIdx = (currentIdx + dir).coerceIn(0, displayTracks.lastIndex)
                fastScrollIndex = nextIdx
                focusedQueueIndex = nextIdx
                holdDirection = dir
                isTransferringFocus = true
                try {
                  runCatching { queueHoldAnchorRequester.requestFocus() }
                } finally {
                  isTransferringFocus = false
                }
                return@onPreviewKeyEvent true
              }

              // While held, keep swallowing native repeats so Compose never steals focus out of the queue.
              if (holdDirection != dir) {
                holdDirection = dir
                isTransferringFocus = true
                try {
                  runCatching { queueHoldAnchorRequester.requestFocus() }
                } finally {
                  isTransferringFocus = false
                }
              }
              true
            }
      ) {
        // Unrecyclable anchor inside this Box keeps KeyUp and repeat events arriving while rows recycle.
        Box(
          modifier =
            Modifier.size(1.dp)
              .align(Alignment.BottomEnd)
              .focusRequester(queueHoldAnchorRequester)
              .onFocusChanged { state ->
                isAnchorFocused = state.isFocused
                if (isTv && state.isFocused && holdDirection == 0) {
                  if (fastScrollIndex in displayTracks.indices) {
                    landRequestTrigger++
                  } else if (focusedQueueIndex !in displayTracks.indices) {
                    runCatching { currentRowFocusRequester.requestFocus() }
                  }
                }
              }
              .focusable()
              .testTag("queue_hold_anchor")
        )
        LazyColumn(
          state = listState,
          contentPadding = PaddingValues(top = 6.dp, bottom = 48.dp),
          modifier = Modifier.fillMaxSize().testTag("queue_list"),
        ) {
          itemsIndexed(
            items = displayTracks,
            key = { _, item -> item.id },
            contentType = { _, _ -> "track" },
          ) { index, track ->
            val isCurrent = currentTrackId == track.id
            val isUnavailable = track.id in uiState.unavailableTrackIds
            QueueTrackRow(
              index = index + 1,
              track = track,
              isCurrent = isCurrent,
              isUnavailable = isUnavailable,
              isFastScrollSelected = index == fastScrollIndex,
              rowFocusRequester = if (index == targetFocusIndex) currentRowFocusRequester else null,
              secondaryFocusRequester =
                if (index == fastScrollIndex) acceleratedFocusRequester else null,
              onRowHasFocus = {
                if (holdDirection == 0) {
                  focusedQueueIndex = index
                }
              },
              onMoveLeftFromQueue = onMoveLeftFromQueue,
              onPlay = { onPlayTrack(track) },
              onRemove = { onRemoveTrack(track) },
            )
          }
        }
        // Soft fade into background so scrolled text never gets sliced in half at the screen edge.
        Box(
          modifier =
            Modifier.align(Alignment.BottomCenter)
              .fillMaxWidth()
              .height(52.dp)
              .background(
                Brush.verticalGradient(
                  0f to Color.Transparent,
                  0.72f to queueBg,
                  1f to queueBg,
                )
              )
        )
      }
    }
    }

    if (playlistMenuExpanded) {
      BackHandler(enabled = true) { playlistMenuExpanded = false }
      Box(
        modifier =
          Modifier.fillMaxSize()
            .clickable(
              indication = null,
              interactionSource = remember { MutableInteractionSource() },
            ) {
              playlistMenuExpanded = false
            }
      )
      val topOffsetDp = (with(density) { headerHeightPx.toDp() } - 4.dp).coerceAtLeast(0.dp)
      val minMenuWidthDp = with(density) { selectorWidthPx.toDp() }.coerceAtLeast(160.dp)
      val activePlaylistId = uiState.activePlaylist?.id
      val focusTargetPlaylistId =
        uiState.playlists.firstOrNull { it.id == activePlaylistId }?.id
          ?: uiState.playlists.firstOrNull()?.id
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier =
          Modifier.align(Alignment.TopStart)
            .padding(start = 12.dp, end = 12.dp, top = topOffsetDp, bottom = 12.dp)
            .widthIn(min = minMenuWidthDp)
            .width(IntrinsicSize.Max)
            .heightIn(max = 360.dp)
            .testTag("playlist_selector_menu"),
      ) {
        Column(
          modifier =
            Modifier.focusGroup()
              .verticalScroll(rememberScrollState())
              .padding(vertical = 4.dp),
        ) {
          uiState.playlists.forEach { playlist: PlaylistSummary ->
            val isSelected = playlist.id == activePlaylistId
            val isFocusTarget = playlist.id == focusTargetPlaylistId
            val countText =
              "${playlist.trackCount} ${if (playlist.trackCount == 1) "track" else "tracks"}"
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .then(
                    if (isFocusTarget) Modifier.focusRequester(selectedPlaylistFocusRequester)
                    else Modifier
                  )
                  .padding(horizontal = 6.dp, vertical = 2.dp)
                  .clip(RoundedCornerShape(8.dp))
                  .background(
                    if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                    else Color.Transparent
                  )
                  .tvFocusRing(RoundedCornerShape(8.dp))
                  .clickable {
                    playlistMenuExpanded = false
                    onSelectPlaylist(playlist.id)
                  }
                  .heightIn(min = 48.dp)
                  .padding(horizontal = 10.dp, vertical = 6.dp)
                  .testTag("playlist_menu_item_${playlist.id}"),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = playlist.name,
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                  color =
                    if (isSelected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                  softWrap = false,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = countText,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  softWrap = false,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (isSelected) {
                Icon(
                  imageVector = Icons.Rounded.Check,
                  contentDescription = "Selected playlist",
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(16.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun PlaylistSelectorChip(
  activeName: String,
  visibleTrackCount: Int,
  totalTrackCount: Int,
  isPlaybackFiltered: Boolean,
  hasPendingFilter: Boolean,
  onClick: () -> Unit,
  onMoveLeftFromQueue: () -> Boolean = { false },
) {
  val isTv = rememberIsTelevision()
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 48.dp)
        .onPreviewKeyEvent { ev ->
          if (isTv && ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionLeft) {
            onMoveLeftFromQueue()
          } else false
        }
        .tvFocusRing(RoundedCornerShape(12.dp))
        .testTag("playlist_selector_button"),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = activeName,
          style = MaterialTheme.typography.titleSmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val countLabel =
          when {
            hasPendingFilter -> "$visibleTrackCount/$totalTrackCount"
            isPlaybackFiltered -> "$visibleTrackCount/$totalTrackCount filtered"
            else -> "$totalTrackCount ${if (totalTrackCount == 1) "track" else "tracks"}"
          }
        Text(
          text = countLabel,
          style = MaterialTheme.typography.labelSmall,
          color =
            if (isPlaybackFiltered || hasPendingFilter) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
      Icon(
        imageVector = Icons.Rounded.ArrowDropDown,
        contentDescription = "Switch playlist",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/**
 * Filter input that works normally on phones/DeX, and on TV requires an explicit OK / Enter press
 * before activating the text field and opening the on-screen keyboard.
 */
@Composable
private fun QueueFilterField(
  query: String,
  appliedFilter: String,
  hasUnappliedFilter: Boolean,
  onQueryChange: (String) -> Unit,
  onCommitFilter: () -> Unit,
  onClearFilter: () -> Unit,
  externalTriggerFocusRequester: FocusRequester? = null,
  onMoveDownToNowPlaying: (() -> Unit)? = null,
  onMoveLeftFromQueue: () -> Boolean = { false },
  modifier: Modifier = Modifier,
) {
  val isTv = rememberIsTelevision()
  val focusManager = LocalFocusManager.current
  val keyboardController = LocalSoftwareKeyboardController.current
  val density = LocalDensity.current
  val shape = RoundedCornerShape(12.dp)

  if (!isTv) {
    // On touch devices (e.g. Samsung S10), closing the soft keyboard without typing leaves OutlinedTextField
    // focused/highlighted unless we explicitly clear focus when the IME transitions visible -> hidden.
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0
    var wasImeVisible by remember { mutableStateOf(false) }
    LaunchedEffect(isImeVisible) {
      if (wasImeVisible && !isImeVisible && query.isBlank()) {
        focusManager.clearFocus(force = true)
      }
      wasImeVisible = isImeVisible
    }

    OutlinedTextField(
      value = query,
      onValueChange = onQueryChange,
      singleLine = true,
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
      keyboardActions =
        KeyboardActions(
          onDone = {
            focusManager.clearFocus(force = true)
            onCommitFilter()
          }
        ),
      placeholder = { Text("Filter tracks") },
      leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
      trailingIcon = {
        if (query.isNotEmpty() || appliedFilter.isNotEmpty()) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            if (hasUnappliedFilter) {
              IconButton(
                onClick = {
                  focusManager.clearFocus(force = true)
                  onCommitFilter()
                },
                modifier = Modifier.tvFocusRing(CircleShape).testTag("apply_filter_button"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.Check,
                  contentDescription = "Apply filter to playback",
                  tint = MaterialTheme.colorScheme.primary,
                )
              }
            }
            IconButton(
              onClick = {
                focusManager.clearFocus(force = true)
                onClearFilter()
              },
              modifier = Modifier.tvFocusRing(CircleShape).testTag("clear_filter_button"),
            ) {
              Icon(Icons.Rounded.Close, contentDescription = "Clear filter")
            }
          }
        }
      },
      shape = shape,
      colors = subtleOutlinedTextFieldColors(),
      modifier =
        modifier
          .onPreviewKeyEvent { keyEvent ->
            if (
              keyEvent.type == KeyEventType.KeyDown &&
                keyEvent.key == Key.DirectionDown &&
                onMoveDownToNowPlaying != null
            ) {
              focusManager.clearFocus(force = true)
              onMoveDownToNowPlaying()
              true
            } else {
              false
            }
          }
          .testTag("queue_filter_input"),
    )
    return
  }

  // On Google TV / Fire TV: render a non-editable focusable box until OK/Enter is pressed,
  // so simply highlighting the filter box with D-pad never pops up the keyboard.
  var isEditing by remember { mutableStateOf(false) }
  var hasGainedInputFocus by remember { mutableStateOf(false) }
  var isTriggerFocused by remember { mutableStateOf(false) }
  var restoreTriggerFocus by remember { mutableStateOf(false) }
  var clearFocusOnExit by remember { mutableStateOf(false) }
  val localTriggerFocusRequester = remember { FocusRequester() }
  val triggerFocusRequester = externalTriggerFocusRequester ?: localTriggerFocusRequester
  val inputFocusRequester = remember { FocusRequester() }

  val finishEditing: (Boolean) -> Unit = { refocusTrigger ->
    keyboardController?.hide()
    onCommitFilter()
    val shouldClear = query.isBlank()
    clearFocusOnExit = shouldClear
    restoreTriggerFocus = refocusTrigger && !shouldClear
    isEditing = false
    hasGainedInputFocus = false
  }

  if (isEditing) {
    BackHandler(enabled = true) {
      finishEditing(true)
    }
    LaunchedEffect(Unit) {
      inputFocusRequester.requestFocus()
      keyboardController?.show()
    }
    OutlinedTextField(
      value = query,
      onValueChange = onQueryChange,
      singleLine = true,
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(onDone = { finishEditing(true) }),
      placeholder = { Text("Filter tracks") },
      leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
      trailingIcon = {
        if (query.isNotEmpty() || appliedFilter.isNotEmpty()) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = { finishEditing(true) },
              modifier = Modifier.tvFocusRing(CircleShape).testTag("apply_filter_button"),
            ) {
              Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "Apply filter to playback",
                tint = MaterialTheme.colorScheme.primary,
              )
            }
            IconButton(
              onClick = {
                keyboardController?.hide()
                onClearFilter()
                clearFocusOnExit = true
                restoreTriggerFocus = false
                isEditing = false
                hasGainedInputFocus = false
              },
              modifier = Modifier.tvFocusRing(CircleShape).testTag("clear_filter_button"),
            ) {
              Icon(Icons.Rounded.Close, contentDescription = "Clear filter")
            }
          }
        }
      },
      shape = shape,
      colors = subtleOutlinedTextFieldColors(),
      modifier =
        modifier
          .focusRequester(inputFocusRequester)
          .onFocusChanged { state ->
            if (state.isFocused) {
              hasGainedInputFocus = true
            } else if (hasGainedInputFocus && !state.hasFocus) {
              finishEditing(false)
            }
          }
          .onPreviewKeyEvent { keyEvent ->
            if (
              keyEvent.type == KeyEventType.KeyDown &&
                (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)
            ) {
              finishEditing(true)
              true
            } else {
              false
            }
          }
          .testTag("queue_filter_input"),
    )
  } else {
    LaunchedEffect(restoreTriggerFocus, clearFocusOnExit) {
      if (clearFocusOnExit) {
        isTriggerFocused = false
        focusManager.clearFocus(force = true)
        clearFocusOnExit = false
      } else if (restoreTriggerFocus) {
        runCatching { triggerFocusRequester.requestFocus() }
        restoreTriggerFocus = false
      }
    }
    Row(
      modifier = modifier,
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Surface(
        onClick = { isEditing = true },
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
          Modifier.weight(1f)
            .heightIn(min = 48.dp)
            .focusRequester(triggerFocusRequester)
            .onFocusChanged { isTriggerFocused = it.isFocused }
            .tvFocusRing(shape)
            .onPreviewKeyEvent { keyEvent ->
              if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
              when (keyEvent.key) {
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                  isEditing = true
                  true
                }
                Key.DirectionLeft -> onMoveLeftFromQueue()
                Key.DirectionDown -> {
                  if (onMoveDownToNowPlaying != null) {
                    onMoveDownToNowPlaying()
                    true
                  } else {
                    false
                  }
                }
                else -> false
              }
            }
            .testTag("queue_filter_trigger"),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = "Filter tracks",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = query.ifEmpty { "Filter tracks" },
            style = MaterialTheme.typography.bodyLarge,
            color =
              if (query.isNotEmpty()) MaterialTheme.colorScheme.onSurface
              else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
        }
      }
      if (query.isNotEmpty() || appliedFilter.isNotEmpty()) {
        IconButton(
          onClick = { onClearFilter() },
          modifier =
            Modifier.onPreviewKeyEvent { keyEvent ->
                if (
                  keyEvent.type == KeyEventType.KeyDown &&
                    keyEvent.key == Key.DirectionDown &&
                    onMoveDownToNowPlaying != null
                ) {
                  onMoveDownToNowPlaying()
                  true
                } else {
                  false
                }
              }
              .tvFocusRing(CircleShape)
              .testTag("clear_filter_button"),
        ) {
          Icon(Icons.Rounded.Close, contentDescription = "Clear filter")
        }
      }
    }
  }
}

@Composable
private fun QueueTrackRow(
  index: Int,
  track: TrackEntity,
  isCurrent: Boolean,
  isUnavailable: Boolean,
  isFastScrollSelected: Boolean = false,
  rowFocusRequester: FocusRequester? = null,
  secondaryFocusRequester: FocusRequester? = null,
  onRowHasFocus: () -> Unit = {},
  onMoveLeftFromQueue: () -> Boolean = { false },
  onPlay: () -> Unit,
  onRemove: () -> Unit,
) {
  val isTv = rememberIsTelevision()
  var isRowFocused by remember { mutableStateOf(false) }
  val bgColor =
    if (isCurrent && !isUnavailable) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
    else MaterialTheme.colorScheme.surfaceContainerLowest

  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 2.dp)
        .then(if (rowFocusRequester != null) Modifier.focusRequester(rowFocusRequester) else Modifier)
        .then(
          if (secondaryFocusRequester != null) Modifier.focusRequester(secondaryFocusRequester)
          else Modifier
        )
        .onFocusChanged {
          isRowFocused = it.isFocused
          if (it.hasFocus) onRowHasFocus()
        }
        .onPreviewKeyEvent { ev ->
          if (isTv && isRowFocused && ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionLeft) {
            onMoveLeftFromQueue()
          } else false
        }
        .clip(RoundedCornerShape(10.dp))
        .background(bgColor)
        .tvFocusRing(RoundedCornerShape(10.dp), forceFocused = isFastScrollSelected)
        .clickable(onClick = onPlay)
        .alpha(if (isUnavailable) 0.48f else 1f)
        .padding(start = 8.dp, end = 2.dp, top = 6.dp, bottom = 6.dp)
        .testTag("queue_track_row_${track.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Box(modifier = Modifier.widthIn(min = 34.dp), contentAlignment = Alignment.Center) {
      if (isCurrent && !isUnavailable) {
        Icon(
          painter = painterResource(R.drawable.ic_graphic_eq),
          contentDescription = "Now playing",
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
      } else {
        Text(
          text = index.toString(),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          softWrap = false,
        )
      }
    }

    AlbumArtwork(
      artworkPath = track.artworkPath,
      contentDescription = track.album,
      cornerRadius = 6.dp,
      iconSize = 18.dp,
      modifier = Modifier.size(38.dp),
    )

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = track.title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = if (isCurrent && !isUnavailable) FontWeight.SemiBold else FontWeight.Medium,
        color =
          when {
            isUnavailable -> MaterialTheme.colorScheme.onSurfaceVariant
            isCurrent -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurface
          },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text =
            if (isUnavailable) {
              "${track.artist} • ${stringResource(R.string.source_unavailable_label)}"
            } else {
              track.artist
            },
          style = MaterialTheme.typography.bodySmall,
          color =
            if (isUnavailable) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = if (isUnavailable) Modifier.testTag("unavailable_indicator_${track.id}") else Modifier,
        )
      }
    }

    IconButton(
      onClick = onRemove,
      modifier = Modifier.tvFocusRing(CircleShape).testTag("remove_track_${track.id}"),
    ) {
      Icon(
        imageVector = Icons.Rounded.Close,
        contentDescription = stringResource(R.string.action_remove_song),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}
