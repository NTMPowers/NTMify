package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ThemeMode
import com.example.lyrics.ParsedLyrics
import com.example.playback.PlaybackProgress
import com.example.ui.screens.NasBrowserPane
import com.example.ui.screens.PlayerAndQueuePane
import com.example.ui.screens.PlaylistsPane
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NtmifyApp(
  uiState: NtmifyUiState,
  nasState: NasBrowserState,
  playbackProgress: StateFlow<PlaybackProgress>,
  currentLyrics: StateFlow<ParsedLyrics>,
  events: SharedFlow<UiEvent>,
  viewModel: NtmifyViewModel,
) {
  val snackbarHostState = remember { SnackbarHostState() }
  val isSystemDark = isSystemInDarkTheme()
  val isDark =
    when (uiState.preferences.themeMode) {
      ThemeMode.DARK -> true
      ThemeMode.LIGHT -> false
      ThemeMode.SYSTEM -> isSystemDark
    }

  LaunchedEffect(events) {
    events.collect { event ->
      when (event) {
        is UiEvent.TrackRemoved -> {
          val result =
            snackbarHostState.showSnackbar(
              message = "Removed \"${event.track.title}\"",
              actionLabel = "Undo",
              withDismissAction = true,
              duration = SnackbarDuration.Short,
            )
          if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoLastRemove()
          }
        }
        is UiEvent.Message -> {
          snackbarHostState.showSnackbar(
            message = event.text,
            duration = SnackbarDuration.Short,
          )
        }
      }
    }
  }

  // Return to Player tab on Back from secondary tabs (Playlists / NAS root)
  BackHandler(enabled = uiState.destination != AppDestination.PLAYER) {
    viewModel.setDestination(AppDestination.PLAYER)
  }

  val scaffoldInsets =
    if (uiState.isFullscreen) WindowInsets(0, 0, 0, 0) else WindowInsets.safeDrawing

  Surface(
    color = MaterialTheme.colorScheme.background,
    modifier = Modifier.fillMaxSize(),
  ) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val useRail = maxWidth >= 720.dp

      if (useRail) {
        Scaffold(
          containerColor = MaterialTheme.colorScheme.background,
          snackbarHost = { SnackbarHost(snackbarHostState) },
          contentWindowInsets = scaffoldInsets,
        ) { innerPadding ->
          Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            NavigationRail(
              containerColor = MaterialTheme.colorScheme.surface,
              modifier = Modifier.fillMaxHeight(),
            ) {
              Spacer(Modifier.padding(top = 8.dp))
              NavigationRailItem(
                selected = uiState.destination == AppDestination.PLAYER,
                onClick = { viewModel.setDestination(AppDestination.PLAYER) },
                icon = {
                  Icon(
                    painterResource(R.drawable.ic_library_music),
                    contentDescription = stringResource(R.string.nav_player),
                  )
                },
                label = { Text(stringResource(R.string.nav_player)) },
                modifier = Modifier.testTag("nav_player"),
              )
              NavigationRailItem(
                selected = uiState.destination == AppDestination.PLAYLISTS,
                onClick = { viewModel.setDestination(AppDestination.PLAYLISTS) },
                icon = {
                  Icon(
                    painterResource(R.drawable.ic_queue_music),
                    contentDescription = stringResource(R.string.nav_playlists),
                  )
                },
                label = { Text(stringResource(R.string.nav_playlists)) },
                modifier = Modifier.testTag("nav_playlists"),
              )
              NavigationRailItem(
                selected = uiState.destination == AppDestination.NAS,
                onClick = { viewModel.setDestination(AppDestination.NAS) },
                icon = {
                  Icon(
                    painterResource(R.drawable.ic_folder_open),
                    contentDescription = stringResource(R.string.nav_nas),
                  )
                },
                label = { Text(stringResource(R.string.nav_nas)) },
                modifier = Modifier.testTag("nav_nas"),
              )

              Spacer(Modifier.weight(1f))

              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 16.dp),
              ) {
                IconButton(
                  onClick = { viewModel.toggleFullscreen() },
                  modifier = Modifier.testTag("fullscreen_toggle_button"),
                ) {
                  Icon(
                    painter =
                      painterResource(
                        if (uiState.isFullscreen) R.drawable.ic_fullscreen_exit
                        else R.drawable.ic_fullscreen
                      ),
                    contentDescription = stringResource(R.string.action_fullscreen),
                    tint =
                      if (uiState.isFullscreen) MaterialTheme.colorScheme.primary
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                IconButton(
                  onClick = { viewModel.toggleKeepScreenOn() },
                  modifier = Modifier.testTag("rail_keep_screen_on"),
                ) {
                  Icon(
                    painter = painterResource(R.drawable.ic_brightness_high),
                    contentDescription = stringResource(R.string.action_keep_screen_on),
                    tint =
                      if (uiState.preferences.keepScreenOnWhilePlaying) MaterialTheme.colorScheme.primary
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                IconButton(
                  onClick = { viewModel.toggleTheme(isDark) },
                  modifier = Modifier.testTag("theme_toggle_button"),
                ) {
                  Icon(
                    painter = painterResource(if (isDark) R.drawable.ic_light_mode else R.drawable.ic_dark_mode),
                    contentDescription = stringResource(R.string.action_theme_toggle),
                  )
                }
              }
            }

            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            DestinationContent(
              uiState = uiState,
              nasState = nasState,
              playbackProgress = playbackProgress,
              currentLyrics = currentLyrics,
              viewModel = viewModel,
              modifier = Modifier.weight(1f).fillMaxHeight(),
            )
          }
        }
      } else {
        Scaffold(
          containerColor = MaterialTheme.colorScheme.background,
          topBar = {
            if (!uiState.isFullscreen) {
              TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                actions = {
                  IconButton(
                    onClick = { viewModel.toggleFullscreen() },
                    modifier = Modifier.testTag("fullscreen_toggle_button"),
                  ) {
                    Icon(
                      painter = painterResource(R.drawable.ic_fullscreen),
                      contentDescription = stringResource(R.string.action_fullscreen),
                      tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  IconButton(
                    onClick = { viewModel.toggleKeepScreenOn() },
                    modifier = Modifier.testTag("top_keep_screen_on"),
                  ) {
                    Icon(
                      painter = painterResource(R.drawable.ic_brightness_high),
                      contentDescription = stringResource(R.string.action_keep_screen_on),
                      tint =
                        if (uiState.preferences.keepScreenOnWhilePlaying) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  IconButton(
                    onClick = { viewModel.toggleTheme(isDark) },
                    modifier = Modifier.testTag("theme_toggle_button"),
                  ) {
                    Icon(
                      painter = painterResource(if (isDark) R.drawable.ic_light_mode else R.drawable.ic_dark_mode),
                      contentDescription = stringResource(R.string.action_theme_toggle),
                    )
                  }
                },
              )
            }
          },
          bottomBar = {
            val navModifier =
              if (uiState.isFullscreen) Modifier
              else Modifier.windowInsetsPadding(WindowInsets.navigationBars)
            NavigationBar(
              containerColor = MaterialTheme.colorScheme.surface,
              modifier = navModifier,
            ) {
              NavigationBarItem(
                selected = uiState.destination == AppDestination.PLAYER,
                onClick = { viewModel.setDestination(AppDestination.PLAYER) },
                icon = {
                  Icon(
                    painterResource(R.drawable.ic_library_music),
                    contentDescription = stringResource(R.string.nav_player),
                  )
                },
                label = { Text(stringResource(R.string.nav_player)) },
                modifier = Modifier.testTag("nav_player"),
              )
              NavigationBarItem(
                selected = uiState.destination == AppDestination.PLAYLISTS,
                onClick = { viewModel.setDestination(AppDestination.PLAYLISTS) },
                icon = {
                  Icon(
                    painterResource(R.drawable.ic_queue_music),
                    contentDescription = stringResource(R.string.nav_playlists),
                  )
                },
                label = { Text(stringResource(R.string.nav_playlists)) },
                modifier = Modifier.testTag("nav_playlists"),
              )
              NavigationBarItem(
                selected = uiState.destination == AppDestination.NAS,
                onClick = { viewModel.setDestination(AppDestination.NAS) },
                icon = {
                  Icon(
                    painterResource(R.drawable.ic_folder_open),
                    contentDescription = stringResource(R.string.nav_nas),
                  )
                },
                label = { Text(stringResource(R.string.nav_nas)) },
                modifier = Modifier.testTag("nav_nas"),
              )
            }
          },
          snackbarHost = { SnackbarHost(snackbarHostState) },
          contentWindowInsets = scaffoldInsets,
        ) { innerPadding ->
          Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            DestinationContent(
              uiState = uiState,
              nasState = nasState,
              playbackProgress = playbackProgress,
              currentLyrics = currentLyrics,
              viewModel = viewModel,
              modifier = Modifier.fillMaxSize(),
            )

            if (uiState.isFullscreen) {
              Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp),
              ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  IconButton(
                    onClick = { viewModel.toggleKeepScreenOn() },
                    modifier = Modifier.testTag("top_keep_screen_on"),
                  ) {
                    Icon(
                      painter = painterResource(R.drawable.ic_brightness_high),
                      contentDescription = stringResource(R.string.action_keep_screen_on),
                      tint =
                        if (uiState.preferences.keepScreenOnWhilePlaying) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  IconButton(
                    onClick = { viewModel.toggleTheme(isDark) },
                    modifier = Modifier.testTag("theme_toggle_button"),
                  ) {
                    Icon(
                      painter = painterResource(if (isDark) R.drawable.ic_light_mode else R.drawable.ic_dark_mode),
                      contentDescription = stringResource(R.string.action_theme_toggle),
                    )
                  }
                  IconButton(
                    onClick = { viewModel.toggleFullscreen() },
                    modifier = Modifier.testTag("fullscreen_toggle_button"),
                  ) {
                    Icon(
                      painter = painterResource(R.drawable.ic_fullscreen_exit),
                      contentDescription = stringResource(R.string.action_fullscreen),
                      tint = MaterialTheme.colorScheme.primary,
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun DestinationContent(
  uiState: NtmifyUiState,
  nasState: NasBrowserState,
  playbackProgress: StateFlow<PlaybackProgress>,
  currentLyrics: StateFlow<ParsedLyrics>,
  viewModel: NtmifyViewModel,
  modifier: Modifier = Modifier,
) {
  when (uiState.destination) {
    AppDestination.PLAYER ->
      PlayerAndQueuePane(
        uiState = uiState,
        progressFlow = playbackProgress,
        lyricsFlow = currentLyrics,
        onSelectPlaylist = { viewModel.selectPlaylist(it, autoPlay = true) },
        onPlayTrack = viewModel::playTrack,
        onTogglePlayPause = viewModel::togglePlayPause,
        onSkipNext = viewModel::skipNext,
        onSkipPrevious = viewModel::skipPrevious,
        onSeekTo = viewModel::seekTo,
        onRerandomize = viewModel::rerandomizeQueue,
        onToggleRandomMode = viewModel::toggleRandomMode,
        onCycleRepeat = viewModel::cycleRepeatMode,
        onRemoveTrack = viewModel::removeTrack,
        onRemoveCurrentTrack = viewModel::removeCurrentTrack,
        onSearchQueryChange = viewModel::setQueueSearchQuery,
        onCommitSearchFilter = viewModel::commitQueueFilter,
        onClearSearchFilter = viewModel::clearQueueFilter,
        onBrowseNasClick = { viewModel.setDestination(AppDestination.NAS) },
        modifier = modifier,
      )

    AppDestination.PLAYLISTS ->
      PlaylistsPane(
        playlists = uiState.playlists,
        activePlaylistId = uiState.activePlaylist?.id,
        onSelectPlaylist = { viewModel.selectPlaylist(it, autoPlay = true) },
        onManageFolders = viewModel::openPlaylistFoldersInNas,
        onCreatePlaylist = viewModel::createEmptyPlaylist,
        onRenamePlaylist = viewModel::renamePlaylist,
        onDeletePlaylist = viewModel::deletePlaylist,
        onBrowseNasClick = { viewModel.setDestination(AppDestination.NAS) },
        modifier = modifier,
      )

    AppDestination.NAS ->
      NasBrowserPane(
        nasState = nasState,
        playlists = uiState.playlists,
        suggestedPlaylistName = viewModel.suggestedPlaylistName(),
        currentFolderKey = viewModel.currentFolderKey(),
        onRescanLan = { viewModel.startZeroConfigDiscovery() },
        onConnectHost = viewModel::connectToHost,
        onOpenShare = viewModel::openShare,
        onOpenFolder = viewModel::openFolder,
        onNavigateToBreadcrumb = viewModel::navigateToBreadcrumb,
        onNavigateUp = viewModel::navigateUpNas,
        onSelectTargetPlaylist = viewModel::setNasTargetPlaylist,
        onToggleFolderSelection = viewModel::toggleFolderSelection,
        onToggleCurrentFolderSelection = viewModel::toggleCurrentFolderSelection,
        onRemoveSelectedFolder = viewModel::removeSelectedFolder,
        onApplyNewPlaylist = viewModel::applySelectedFoldersToNewPlaylist,
        onSyncExistingPlaylist = viewModel::syncSelectedFoldersToExistingPlaylist,
        onCancelScan = viewModel::cancelScan,
        modifier = modifier,
      )
  }
}
