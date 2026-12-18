package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.PlaylistSummary
import com.example.data.RepeatModePref
import com.example.data.TrackEntity
import com.example.lyrics.ParsedLyrics
import com.example.playback.PlaybackProgress
import com.example.ui.NtmifyUiState
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.LiveLyricCaption
import com.example.ui.components.SyncedLyricsPanel
import com.example.ui.components.formatDuration
import kotlinx.coroutines.flow.StateFlow

@Composable
fun PlayerAndQueuePane(
  uiState: NtmifyUiState,
  progressFlow: StateFlow<PlaybackProgress>,
  lyricsFlow: StateFlow<ParsedLyrics>,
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
  modifier: Modifier = Modifier,
) {
  if (uiState.playlists.isEmpty()) {
    EmptyLibraryState(onBrowseNasClick = onBrowseNasClick, modifier = modifier)
    return
  }

  var showLyrics by remember { mutableStateOf(false) }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val isWideSplit = maxWidth >= 680.dp
    if (isWideSplit) {
      Row(modifier = Modifier.fillMaxSize()) {
        // 2/3 Now Playing Stage with maximum artwork sizing & synced lyrics toggle
        NowPlayingStage(
          uiState = uiState,
          progressFlow = progressFlow,
          lyricsFlow = lyricsFlow,
          showLyrics = showLyrics,
          onToggleLyrics = { showLyrics = !showLyrics },
          onTogglePlayPause = onTogglePlayPause,
          onSkipNext = onSkipNext,
          onSkipPrevious = onSkipPrevious,
          onSeekTo = onSeekTo,
          onToggleRandomMode = onToggleRandomMode,
          onCycleRepeat = onCycleRepeat,
          onRemoveCurrentTrack = onRemoveCurrentTrack,
          modifier = Modifier.weight(0.67f).fillMaxHeight(),
        )
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        // 1/3 Always-visible Randomized Playlist Queue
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
          modifier = Modifier.weight(0.33f).fillMaxHeight(),
        )
      }
    } else {
      Column(modifier = Modifier.fillMaxSize()) {
        CompactNowPlayingHeader(
          uiState = uiState,
          progressFlow = progressFlow,
          lyricsFlow = lyricsFlow,
          showLyrics = showLyrics,
          onToggleLyrics = { showLyrics = !showLyrics },
          onTogglePlayPause = onTogglePlayPause,
          onSkipNext = onSkipNext,
          onSkipPrevious = onSkipPrevious,
          onSeekTo = onSeekTo,
          onRemoveCurrentTrack = onRemoveCurrentTrack,
          modifier = Modifier.fillMaxWidth(),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
          modifier = Modifier.weight(1f).fillMaxWidth(),
        )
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
      )
      Button(
        onClick = onBrowseNasClick,
        modifier = Modifier.heightIn(min = 48.dp).testTag("empty_browse_nas_button"),
      ) {
        Icon(
          painterResource(R.drawable.ic_folder_open),
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text("Browse TrueNAS")
      }
    }
  }
}

@Composable
private fun NowPlayingStage(
  uiState: NtmifyUiState,
  progressFlow: StateFlow<PlaybackProgress>,
  lyricsFlow: StateFlow<ParsedLyrics>,
  showLyrics: Boolean,
  onToggleLyrics: () -> Unit,
  onTogglePlayPause: () -> Unit,
  onSkipNext: () -> Unit,
  onSkipPrevious: () -> Unit,
  onSeekTo: (Long) -> Unit,
  onToggleRandomMode: () -> Unit,
  onCycleRepeat: () -> Unit,
  onRemoveCurrentTrack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val track = uiState.currentTrack
  val playback = uiState.playback
  val isRandom = uiState.activePlaylist?.isRandomMode ?: true
  val lyrics by lyricsFlow.collectAsStateWithLifecycle()

  Column(
    modifier = modifier.padding(horizontal = 24.dp, vertical = 14.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Dedicated maximized square Artwork area (or Synced Lyrics view) filling spare space in 2/3 window
    BoxWithConstraints(
      modifier = Modifier.weight(1f).fillMaxWidth(),
      contentAlignment = Alignment.Center,
    ) {
      if (showLyrics) {
        SyncedLyricsPanel(
          lyricsFlow = lyricsFlow,
          progressFlow = progressFlow,
          onSeekTo = onSeekTo,
          modifier = Modifier.fillMaxSize().widthIn(max = 720.dp),
        )
      } else {
        val artSize = minOf(maxWidth, maxHeight).coerceAtLeast(120.dp)
        AlbumArtwork(
          artworkPath = track?.artworkPath,
          contentDescription = track?.album ?: "Album art",
          cornerRadius = 18.dp,
          iconSize = (artSize * 0.22f).coerceIn(48.dp, 120.dp),
          modifier = Modifier.size(artSize).aspectRatio(1f),
        )
      }

      FilledTonalIconButton(
        onClick = onToggleLyrics,
        colors =
          IconButtonDefaults.filledTonalIconButtonColors(
            containerColor =
              if (showLyrics || lyrics.lines.isNotEmpty()) MaterialTheme.colorScheme.primaryContainer
              else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor =
              if (showLyrics || lyrics.lines.isNotEmpty()) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.onSurfaceVariant,
          ),
        modifier = Modifier.align(Alignment.TopEnd).size(48.dp).testTag("lyrics_toggle_button"),
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_lyrics),
          contentDescription = stringResource(R.string.action_lyrics),
          modifier = Modifier.size(22.dp),
        )
      }
    }

    // Track Metadata + Live Synced Lyric Preview
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    ) {
      Text(
        text = track?.title ?: "Select a track",
        style = MaterialTheme.typography.headlineMedium,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(2.dp))
      Text(
        text =
          if (track != null) "${track.artist} • ${track.album}"
          else "Choose a song from the queue",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (!showLyrics) {
        LiveLyricCaption(
          lyricsFlow = lyricsFlow,
          progressFlow = progressFlow,
          onClick = onToggleLyrics,
          modifier = Modifier.padding(top = 4.dp),
        )
      }
    }

    // Scrubber & Transport Controls
    Column(
      modifier = Modifier.fillMaxWidth().widthIn(max = 640.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      if (playback.errorMessage != null) {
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
        enabled = track != null,
        onSeekTo = onSeekTo,
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = onToggleRandomMode,
          modifier = Modifier.size(48.dp).testTag("random_mode_toggle"),
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_shuffle),
            contentDescription = if (isRandom) "Random mode on" else "Random mode off",
            tint =
              if (isRandom) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
          )
        }

        IconButton(
          onClick = onSkipPrevious,
          enabled = track != null,
          modifier = Modifier.size(52.dp).testTag("previous_button"),
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_skip_previous),
            contentDescription = "Previous track",
            modifier = Modifier.size(32.dp),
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
          modifier = Modifier.size(64.dp).testTag("play_pause_button"),
        ) {
          if (playback.isBuffering) {
            CircularProgressIndicator(
              color = MaterialTheme.colorScheme.onPrimary,
              strokeWidth = 2.5.dp,
              modifier = Modifier.size(26.dp),
            )
          } else {
            if (playback.isPlaying) {
              Icon(
                painter = painterResource(R.drawable.ic_pause),
                contentDescription = "Pause",
                modifier = Modifier.size(34.dp),
              )
            } else {
              Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Play",
                modifier = Modifier.size(34.dp),
              )
            }
          }
        }

        IconButton(
          onClick = onSkipNext,
          enabled = track != null,
          modifier = Modifier.size(52.dp).testTag("next_button"),
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_skip_next),
            contentDescription = "Next track",
            modifier = Modifier.size(32.dp),
          )
        }

        IconButton(
          onClick = onCycleRepeat,
          modifier = Modifier.size(48.dp).testTag("repeat_mode_button"),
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
            modifier = Modifier.size(22.dp),
          )
        }

        IconButton(
          onClick = onRemoveCurrentTrack,
          enabled = track != null,
          modifier = Modifier.size(48.dp).testTag("remove_current_track_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Delete,
            contentDescription = stringResource(R.string.action_remove_song),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun CompactNowPlayingHeader(
  uiState: NtmifyUiState,
  progressFlow: StateFlow<PlaybackProgress>,
  lyricsFlow: StateFlow<ParsedLyrics>,
  showLyrics: Boolean,
  onToggleLyrics: () -> Unit,
  onTogglePlayPause: () -> Unit,
  onSkipNext: () -> Unit,
  onSkipPrevious: () -> Unit,
  onSeekTo: (Long) -> Unit,
  onRemoveCurrentTrack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val track = uiState.currentTrack
  val playback = uiState.playback
  val lyrics by lyricsFlow.collectAsStateWithLifecycle()

  Column(
    modifier = modifier.background(MaterialTheme.colorScheme.surface).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      AlbumArtwork(
        artworkPath = track?.artworkPath,
        contentDescription = track?.album ?: "Album art",
        cornerRadius = 10.dp,
        iconSize = 28.dp,
        modifier = Modifier.size(64.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = track?.title ?: "No track selected",
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = track?.artist ?: "Tap any song below",
          style = MaterialTheme.typography.bodyMedium,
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
        if (playback.isPlaying) {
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

    PlaybackScrubber(
      progressFlow = progressFlow,
      fallbackDurationMs = playback.durationMs.takeIf { it > 0L } ?: (track?.durationMs ?: 0L),
      enabled = track != null,
      onSeekTo = onSeekTo,
    )

    if (showLyrics) {
      SyncedLyricsPanel(
        lyricsFlow = lyricsFlow,
        progressFlow = progressFlow,
        onSeekTo = onSeekTo,
        modifier = Modifier.fillMaxWidth().height(210.dp),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      FilledTonalButton(
        onClick = onToggleLyrics,
        modifier = Modifier.heightIn(min = 48.dp).testTag("compact_lyrics_toggle_button"),
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_lyrics),
          contentDescription = null,
          tint =
            if (showLyrics || lyrics.lines.isNotEmpty()) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(if (showLyrics) "Hide Lyrics" else "Lyrics")
      }

      OutlinedButton(
        onClick = onRemoveCurrentTrack,
        enabled = track != null,
        modifier = Modifier.heightIn(min = 48.dp).testTag("compact_remove_current_track"),
      ) {
        Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Remove This Song")
      }
    }
  }
}

@Composable
private fun PlaybackScrubber(
  progressFlow: StateFlow<PlaybackProgress>,
  fallbackDurationMs: Long,
  enabled: Boolean,
  onSeekTo: (Long) -> Unit,
) {
  val progress by progressFlow.collectAsStateWithLifecycle()
  val positionMs = progress.positionMs
  val durationMs = progress.durationMs.takeIf { it > 0L } ?: fallbackDurationMs

  var isDragging by remember { mutableStateOf(false) }
  var dragFraction by remember { mutableFloatStateOf(0f) }

  val safeDuration = durationMs.coerceAtLeast(1L)
  val liveFraction = (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
  val sliderValue = if (isDragging) dragFraction else liveFraction
  val displayPositionMs =
    if (isDragging) (dragFraction * safeDuration).toLong() else positionMs

  Column(modifier = Modifier.fillMaxWidth()) {
    Slider(
      value = sliderValue,
      enabled = enabled && durationMs > 0L,
      onValueChange = { fraction ->
        isDragging = true
        dragFraction = fraction
      },
      onValueChangeFinished = {
        isDragging = false
        onSeekTo((dragFraction * safeDuration).toLong())
      },
    )
    Row(
      modifier = Modifier.fillMaxWidth(),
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
  modifier: Modifier = Modifier,
) {
  val listState = rememberLazyListState()
  val focusManager = LocalFocusManager.current
  var playlistMenuExpanded by remember { mutableStateOf(false) }
  val currentTrackId = uiState.playback.currentTrackId
  val displayTracks = uiState.filteredQueueTracks

  LaunchedEffect(uiState.scrollToTopTrigger) {
    if (uiState.scrollToTopTrigger > 0 && displayTracks.isNotEmpty()) {
      listState.scrollToItem(0)
    }
  }

  // Keep the queue list aligned with the currently playing song whenever it moves off-screen
  LaunchedEffect(currentTrackId, displayTracks.size) {
    val targetId = currentTrackId ?: return@LaunchedEffect
    val idx = displayTracks.indexOfFirst { it.id == targetId }
    if (idx >= 0) {
      val visible = listState.layoutInfo.visibleItemsInfo
      val isFullyVisible =
        visible.any { item ->
          item.index == idx &&
            item.offset >= 0 &&
            item.offset + item.size <= listState.layoutInfo.viewportEndOffset
        }
      if (!isFullyVisible) {
        listState.animateScrollToItem((idx - 1).coerceAtLeast(0))
      }
    }
  }

  Column(modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
    // Queue Header: Playlist Switcher + Randomize Button
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Box(modifier = Modifier.weight(1f)) {
        PlaylistSelectorChip(
          activeName = uiState.activePlaylist?.name ?: "Playlist",
          visibleTrackCount = displayTracks.size,
          totalTrackCount = uiState.queueTracks.size,
          isPlaybackFiltered = uiState.appliedPlaybackFilter.isNotBlank(),
          hasPendingFilter = uiState.hasUnappliedFilter,
          isRandom = uiState.activePlaylist?.isRandomMode ?: true,
          onClick = { playlistMenuExpanded = true },
        )
        DropdownMenu(
          expanded = playlistMenuExpanded,
          onDismissRequest = { playlistMenuExpanded = false },
        ) {
          uiState.playlists.forEach { playlist: PlaylistSummary ->
            DropdownMenuItem(
              text = {
                Text("${playlist.name} (${playlist.trackCount})")
              },
              onClick = {
                playlistMenuExpanded = false
                onSelectPlaylist(playlist.id)
              },
            )
          }
        }
      }

      FilledTonalButton(
        onClick = onRerandomize,
        enabled = uiState.queueTracks.size > 1,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = Modifier.heightIn(min = 48.dp).testTag("rerandomize_button"),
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
    }

    if (uiState.queueTracks.isNotEmpty()) {
      OutlinedTextField(
        value = uiState.queueSearchQuery,
        onValueChange = onSearchQueryChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions =
          KeyboardActions(
            onDone = {
              focusManager.clearFocus()
              onCommitSearchFilter()
            }
          ),
        placeholder = { Text("Filter tracks (press Done)…") },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
          if (uiState.queueSearchQuery.isNotEmpty() || uiState.appliedPlaybackFilter.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              if (uiState.hasUnappliedFilter) {
                IconButton(
                  onClick = {
                    focusManager.clearFocus()
                    onCommitSearchFilter()
                  },
                  modifier = Modifier.testTag("apply_filter_button"),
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
                  focusManager.clearFocus()
                  onClearSearchFilter()
                },
                modifier = Modifier.testTag("clear_filter_button"),
              ) {
                Icon(Icons.Rounded.Close, contentDescription = "Clear filter")
              }
            }
          }
        },
        shape = RoundedCornerShape(12.dp),
        modifier =
          Modifier.fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 8.dp)
            .testTag("queue_filter_input"),
      )
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    if (uiState.queueTracks.isEmpty()) {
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
          OutlinedButton(onClick = onBrowseNasClick, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Scan a NAS folder")
          }
        }
      }
    } else {
      LazyColumn(
        state = listState,
        contentPadding = PaddingValues(vertical = 6.dp),
        modifier = Modifier.fillMaxSize().testTag("queue_list"),
      ) {
        itemsIndexed(
          items = displayTracks,
          key = { _, item -> item.id },
          contentType = { _, _ -> "track" },
        ) { index, track ->
          val isCurrent = currentTrackId == track.id
          QueueTrackRow(
            index = index + 1,
            track = track,
            isCurrent = isCurrent,
            onPlay = { onPlayTrack(track) },
            onRemove = { onRemoveTrack(track) },
          )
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
  isRandom: Boolean,
  onClick: () -> Unit,
) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("playlist_selector_button"),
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
            hasPendingFilter -> "$visibleTrackCount/$totalTrackCount (Done)"
            isPlaybackFiltered -> "$visibleTrackCount/$totalTrackCount filtered"
            else -> "$totalTrackCount"
          }
        Text(
          text = "$countLabel • ${if (isRandom) "Random" else "Folder"}",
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

@Composable
private fun QueueTrackRow(
  index: Int,
  track: TrackEntity,
  isCurrent: Boolean,
  onPlay: () -> Unit,
  onRemove: () -> Unit,
) {
  val bgColor =
    if (isCurrent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
    else MaterialTheme.colorScheme.surfaceContainerLowest

  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 2.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(bgColor)
        .clickable(onClick = onPlay)
        .padding(start = 8.dp, end = 2.dp, top = 6.dp, bottom = 6.dp)
        .testTag("queue_track_row_${track.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Box(modifier = Modifier.width(26.dp), contentAlignment = Alignment.Center) {
      if (isCurrent) {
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
        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
        color =
          if (isCurrent) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = track.artist,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    IconButton(
      onClick = onRemove,
      modifier = Modifier.testTag("remove_track_${track.id}"),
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
