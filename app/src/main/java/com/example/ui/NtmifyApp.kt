package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.data.SourceType
import com.example.data.ThemeMode
import com.example.lyrics.ParsedLyrics
import com.example.playback.NtmifyPlaybackService
import com.example.playback.PlaybackProgress
import com.example.ui.components.computeTvScaleFactor
import com.example.ui.components.rememberIsTelevision
import com.example.ui.components.tvFocusRing
import com.example.ui.screens.NasBrowserPane
import com.example.ui.screens.PlayerAndQueuePane
import com.example.ui.screens.PlaylistsPane
import kotlin.system.exitProcess
import kotlinx.coroutines.delay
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

  var osdNoticeText by remember { mutableStateOf<String?>(null) }
  var osdNoticeSeq by remember { mutableIntStateOf(0) }
  var undoOsdTrack by remember { mutableStateOf<com.example.data.TrackEntity?>(null) }
  var undoOsdSeq by remember { mutableIntStateOf(0) }

  LaunchedEffect(events) {
    events.collect { event ->
      when (event) {
        is UiEvent.TrackRemoved -> {
          osdNoticeText = null
          undoOsdTrack = event.track
          undoOsdSeq++
        }
        is UiEvent.Message -> {
          snackbarHostState.showSnackbar(
            message = event.text,
            duration = SnackbarDuration.Short,
          )
        }
        is UiEvent.OsdNotice -> {
          undoOsdTrack = null
          osdNoticeText = event.text
          osdNoticeSeq++
        }
        UiEvent.DismissUndoOsd -> {
          undoOsdTrack = null
          viewModel.isUndoOsdActive = false
        }
        UiEvent.RemoteMenuTap,
        UiEvent.RemoteMenuHold -> Unit
      }
    }
  }

  LaunchedEffect(osdNoticeSeq) {
    if (osdNoticeSeq > 0) {
      delay(3_200L)
      osdNoticeText = null
    }
  }

  LaunchedEffect(undoOsdSeq) {
    if (undoOsdSeq > 0) {
      delay(4_000L)
      undoOsdTrack = null
      viewModel.isUndoOsdActive = false
    }
  }

  val context = LocalContext.current
  val isTv = rememberIsTelevision()
  val audioPermission =
    remember {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
      } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
      }
    }
  var requestedAudioPermission by rememberSaveable { mutableStateOf(false) }
  val audioPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        viewModel.refreshStorageVolumes()
      }
    }
  LaunchedEffect(Unit) {
    val hasPermission =
      ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
    if (!hasPermission && !requestedAudioPermission) {
      requestedAudioPermission = true
      audioPermissionLauncher.launch(audioPermission)
    }
  }
  var showExitConfirm by remember { mutableStateOf(false) }
  val filterFocusRequester = remember { FocusRequester() }
  val playPauseFocusRequester = remember { FocusRequester() }
  val repeatFocusRequester = remember { FocusRequester() }
  val navPlayerFocusRequester = remember { FocusRequester() }
  val navPlaylistsFocusRequester = remember { FocusRequester() }
  val navNasFocusRequester = remember { FocusRequester() }
  var focusNowPlayingTrigger by remember { mutableIntStateOf(0) }
  var focusPlayPauseTrigger by remember { mutableIntStateOf(0) }
  var focusFirstPlaylistTrigger by remember { mutableIntStateOf(0) }
  var focusFirstFileTrigger by remember { mutableIntStateOf(0) }
  val activeRailFocusRequester =
    when (uiState.destination) {
      AppDestination.PLAYER -> navPlayerFocusRequester
      AppDestination.PLAYLISTS -> navPlaylistsFocusRequester
      AppDestination.NAS -> navNasFocusRequester
    }

  val onDpadRightFromRail: () -> Boolean = {
    if (!isTv) {
      false
    } else {
      when (uiState.destination) {
        AppDestination.PLAYER ->
          runCatching { repeatFocusRequester.requestFocus() }.isSuccess ||
            runCatching { playPauseFocusRequester.requestFocus() }.isSuccess
        AppDestination.PLAYLISTS -> {
          focusFirstPlaylistTrigger++
          true
        }
        AppDestination.NAS -> {
          focusFirstFileTrigger++
          true
        }
      }
    }
  }

  LaunchedEffect(showExitConfirm) {
    if (showExitConfirm) {
      delay(3_000L)
      showExitConfirm = false
    }
  }

  // Return to Player tab on Back from secondary tabs (Playlists / Files root)
  BackHandler(enabled = uiState.destination != AppDestination.PLAYER) {
    showExitConfirm = false
    viewModel.setDestination(AppDestination.PLAYER)
  }

  // On root screen (phone, DeX, or TV): first Back shows confirmation box, second Back closes & kills the app
  BackHandler(enabled = uiState.destination == AppDestination.PLAYER) {
    if (showExitConfirm) {
      showExitConfirm = false
      runCatching {
        context.stopService(Intent(context, NtmifyPlaybackService::class.java))
      }
      val activity = context as? Activity
      activity?.finishAndRemoveTask() ?: activity?.finishAffinity()
      exitProcess(0)
    } else {
      showExitConfirm = true
    }
  }

  val scaffoldInsets =
    if (uiState.isFullscreen) WindowInsets(0, 0, 0, 0) else WindowInsets.safeDrawing

  Surface(
    color = MaterialTheme.colorScheme.background,
    modifier = Modifier.fillMaxSize(),
  ) {
    // Measure raw window bounds so density scaling produces DeX-like proportions on 1080p/4K TVs
    // without adding any overscan padding (Google TV OS handles overscan). S10 and DeX stay 100% untouched.
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val baseDensity = LocalDensity.current
      val appDensity =
        remember(isTv, baseDensity, maxWidth, maxHeight) {
          if (isTv) {
            val tvScale = computeTvScaleFactor(maxWidth.value, maxHeight.value)
            Density(
              density = baseDensity.density * tvScale,
              fontScale = baseDensity.fontScale,
            )
          } else {
            baseDensity
          }
        }

      CompositionLocalProvider(LocalDensity provides appDensity) {
        Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
          val useRail = maxWidth >= 720.dp

          if (useRail) {
            Scaffold(
              containerColor = MaterialTheme.colorScheme.background,
              snackbarHost = { SnackbarHost(snackbarHostState) },
              contentWindowInsets = scaffoldInsets,
            ) { innerPadding ->
              Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                Surface(
                  color = MaterialTheme.colorScheme.surface,
                  modifier = Modifier.width(88.dp).fillMaxHeight(),
                ) {
                  Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier =
                      Modifier.fillMaxSize()
                        .padding(vertical = 12.dp)
                        .focusProperties {
                          // When focus enters the rail from any content pane, always target the active tab.
                          onEnter = {
                            runCatching { activeRailFocusRequester.requestFocus() }
                          }
                        }
                        .focusGroup(),
                  ) {
                    Text(
                      text = stringResource(R.string.app_name),
                      style = MaterialTheme.typography.titleSmall,
                      fontWeight = FontWeight.SemiBold,
                      color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                      maxLines = 1,
                      textAlign = TextAlign.Center,
                      modifier =
                        Modifier.padding(top = 2.dp, bottom = 10.dp)
                          .testTag("rail_app_title"),
                    )
                    NtmifyRailItem(
                      selected = uiState.destination == AppDestination.PLAYER,
                      onClick = {
                        viewModel.setDestination(AppDestination.PLAYER)
                        if (isTv) focusPlayPauseTrigger++
                      },
                      iconRes = R.drawable.ic_library_music,
                      label = stringResource(R.string.nav_player),
                      onMoveRight = onDpadRightFromRail,
                      focusRequester = navPlayerFocusRequester,
                      testTag = "nav_player",
                    )
                    NtmifyRailItem(
                      selected = uiState.destination == AppDestination.PLAYLISTS,
                      onClick = {
                        viewModel.setDestination(AppDestination.PLAYLISTS)
                        if (isTv) focusFirstPlaylistTrigger++
                      },
                      iconRes = R.drawable.ic_queue_music,
                      label = stringResource(R.string.nav_playlists),
                      onMoveRight = onDpadRightFromRail,
                      focusRequester = navPlaylistsFocusRequester,
                      testTag = "nav_playlists",
                    )
                    NtmifyRailItem(
                      selected = uiState.destination == AppDestination.NAS,
                      onClick = {
                        viewModel.setDestination(AppDestination.NAS)
                        if (isTv) {
                          if (nasState.selectedHost == null && nasState.selectedVolume == null) {
                            viewModel.setSourceTab(SourceType.SMB)
                          }
                          focusFirstFileTrigger++
                        }
                      },
                      iconRes = R.drawable.ic_folder_open,
                      label = stringResource(R.string.nav_nas),
                      onMoveRight = onDpadRightFromRail,
                      focusRequester = navNasFocusRequester,
                      testTag = "nav_nas",
                    )

                    Spacer(Modifier.weight(1f))

                    Column(
                      horizontalAlignment = Alignment.CenterHorizontally,
                      verticalArrangement = Arrangement.spacedBy(8.dp),
                      modifier = Modifier.padding(bottom = 16.dp),
                    ) {
                      if (!isTv) {
                        IconButton(
                          onClick = { viewModel.toggleFullscreen() },
                          modifier = Modifier.tvFocusRing(RoundedCornerShape(24.dp)).testTag("fullscreen_toggle_button"),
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
                      }
                      IconButton(
                        onClick = { viewModel.toggleLyricsEnabled() },
                        modifier =
                          Modifier.onPreviewKeyEvent { ev ->
                              if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionRight) {
                                onDpadRightFromRail()
                              } else false
                            }
                            .tvFocusRing(RoundedCornerShape(24.dp))
                            .testTag("rail_lyrics_toggle"),
                      ) {
                        Icon(
                          painter =
                            painterResource(
                              if (uiState.lyricsEnabled) R.drawable.ic_lyrics
                              else R.drawable.ic_lyrics_off
                            ),
                          contentDescription = stringResource(R.string.action_toggle_lyrics),
                          tint =
                            if (uiState.lyricsEnabled) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                      }
                      IconButton(
                        onClick = { viewModel.toggleKeepScreenOn() },
                        modifier =
                          Modifier.onPreviewKeyEvent { ev ->
                              if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionRight) {
                                onDpadRightFromRail()
                              } else false
                            }
                            .tvFocusRing(RoundedCornerShape(24.dp))
                            .testTag("rail_keep_screen_on"),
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
                        modifier =
                          Modifier.onPreviewKeyEvent { ev ->
                              if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionRight) {
                                onDpadRightFromRail()
                              } else false
                            }
                            .tvFocusRing(RoundedCornerShape(24.dp))
                            .testTag("theme_toggle_button"),
                      ) {
                        Icon(
                          painter = painterResource(if (isDark) R.drawable.ic_light_mode else R.drawable.ic_dark_mode),
                          contentDescription = stringResource(R.string.action_theme_toggle),
                        )
                      }
                      Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 13.5.sp, lineHeight = 16.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp).testTag("app_version_label"),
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
                  events = events,
                  viewModel = viewModel,
                  filterFocusRequester = filterFocusRequester,
                  playPauseFocusRequester = playPauseFocusRequester,
                  repeatFocusRequester = repeatFocusRequester,
                  focusNowPlayingTrigger = focusNowPlayingTrigger,
                  focusPlayPauseTrigger = focusPlayPauseTrigger,
                  focusFirstPlaylistTrigger = focusFirstPlaylistTrigger,
                  focusFirstFileTrigger = focusFirstFileTrigger,
                  onRequestFocusNowPlaying = { focusNowPlayingTrigger++ },
                  onMoveLeftToPlayerRail = {
                    runCatching { navPlayerFocusRequester.requestFocus() }.isSuccess
                  },
                  onMoveLeftToPlaylistsRail = {
                    runCatching { navPlaylistsFocusRequester.requestFocus() }.isSuccess
                  },
                  onMoveLeftToFilesRail = {
                    runCatching { navNasFocusRequester.requestFocus() }.isSuccess
                  },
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
                  Row(
                    horizontalArrangement = Arrangement.spacedBy((-12).dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    if (!isTv) {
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
                    }
                    IconButton(
                      onClick = { viewModel.toggleLyricsEnabled() },
                      modifier = Modifier.testTag("top_lyrics_toggle"),
                    ) {
                      Icon(
                        painter =
                          painterResource(
                            if (uiState.lyricsEnabled) R.drawable.ic_lyrics
                            else R.drawable.ic_lyrics_off
                          ),
                        contentDescription = stringResource(R.string.action_toggle_lyrics),
                        tint =
                          if (uiState.lyricsEnabled) MaterialTheme.colorScheme.primary
                          else MaterialTheme.colorScheme.onSurfaceVariant,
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
                  }
                },
              )
            }
          },
          bottomBar = {
            Box(modifier = Modifier.fillMaxWidth()) {
              NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                windowInsets =
                  if (uiState.isFullscreen) WindowInsets(0, 0, 0, 0)
                  else androidx.compose.material3.NavigationBarDefaults.windowInsets,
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
              Text(
                text = "v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 7.5.sp, lineHeight = 9.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                maxLines = 1,
                modifier =
                  Modifier.align(Alignment.BottomStart)
                    .then(
                      if (uiState.isFullscreen) Modifier
                      else Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                    )
                    .padding(start = 13.dp, bottom = 6.dp)
                    .testTag("app_version_label"),
              )
            }
          },
          snackbarHost = { SnackbarHost(snackbarHostState) },
          contentWindowInsets = scaffoldInsets,
        ) { innerPadding ->
          Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (uiState.isFullscreen) {
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = stringResource(R.string.app_name),
                  style = MaterialTheme.typography.titleLarge,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                  modifier =
                    Modifier.weight(1f)
                      .padding(start = 12.dp)
                      .testTag("fullscreen_app_title"),
                )
                Row(
                  horizontalArrangement = Arrangement.spacedBy((-12).dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  if (!isTv) {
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
                  IconButton(
                    onClick = { viewModel.toggleLyricsEnabled() },
                    modifier = Modifier.testTag("top_lyrics_toggle"),
                  ) {
                    Icon(
                      painter =
                        painterResource(
                          if (uiState.lyricsEnabled) R.drawable.ic_lyrics
                          else R.drawable.ic_lyrics_off
                        ),
                      contentDescription = stringResource(R.string.action_toggle_lyrics),
                      tint =
                        if (uiState.lyricsEnabled) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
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
                }
              }
            }
            DestinationContent(
              uiState = uiState,
              nasState = nasState,
              playbackProgress = playbackProgress,
              currentLyrics = currentLyrics,
              events = events,
              viewModel = viewModel,
              filterFocusRequester = filterFocusRequester,
              playPauseFocusRequester = playPauseFocusRequester,
              focusNowPlayingTrigger = focusNowPlayingTrigger,
              focusPlayPauseTrigger = focusPlayPauseTrigger,
              focusFirstPlaylistTrigger = focusFirstPlaylistTrigger,
              focusFirstFileTrigger = focusFirstFileTrigger,
              onRequestFocusNowPlaying = { focusNowPlayingTrigger++ },
              modifier = Modifier.weight(1f).fillMaxWidth(),
            )
          }
        }
        }
        }
        val activeUndoTrack = if (showExitConfirm) null else undoOsdTrack
        LaunchedEffect(activeUndoTrack) {
          viewModel.isUndoOsdActive = activeUndoTrack != null
        }
        val bottomOsdMessage =
          when {
            showExitConfirm -> "Press back again to exit"
            activeUndoTrack != null -> "Removed \"${activeUndoTrack.title}\""
            else -> osdNoticeText
          }
        AnimatedVisibility(
          visible = bottomOsdMessage != null,
          enter = fadeIn(),
          exit = fadeOut(),
          modifier =
            Modifier.align(Alignment.BottomCenter)
              .then(
                if (uiState.isFullscreen) Modifier
                else Modifier.windowInsetsPadding(WindowInsets.navigationBars)
              )
              .padding(start = 24.dp, end = 24.dp, bottom = 72.dp),
        ) {
          Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 8.dp,
            shadowElevation = 10.dp,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier =
              Modifier.testTag(
                when {
                  showExitConfirm -> "tv_exit_confirm_dialog"
                  activeUndoTrack != null -> "undo_osd_notice"
                  else -> "bottom_osd_notice"
                }
              ),
          ) {
            if (activeUndoTrack != null) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
              ) {
                Text(
                  text = bottomOsdMessage.orEmpty(),
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                  overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f, fill = false),
                )
                TextButton(
                  onClick = {
                    undoOsdTrack = null
                    viewModel.undoLastRemove()
                  },
                  modifier =
                    Modifier.height(48.dp)
                      .tvFocusRing(RoundedCornerShape(24.dp))
                      .testTag("undo_remove_button"),
                ) {
                  Text(
                    text = "Undo",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                  )
                }
              }
            } else {
              Text(
                text = bottomOsdMessage.orEmpty(),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
              )
            }
          }
        }
        }
      }
    }
  }
}

/**
 * Custom navigation rail item with pixel-symmetric top and bottom padding inside the focus ring,
 * avoiding Material 3 NavigationRailItem's asymmetric internal indicator spacing.
 */
@Composable
private fun NtmifyRailItem(
  selected: Boolean,
  onClick: () -> Unit,
  iconRes: Int,
  label: String,
  onMoveRight: () -> Boolean = { false },
  focusRequester: FocusRequester? = null,
  testTag: String,
) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(16.dp),
    color = Color.Transparent,
    modifier =
      Modifier.fillMaxWidth()
        .padding(horizontal = 6.dp, vertical = 4.dp)
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .onPreviewKeyEvent { ev ->
          if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionRight) {
            onMoveRight()
          } else false
        }
        .tvFocusRing(RoundedCornerShape(16.dp))
        .testTag(testTag),
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
      modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
    ) {
      Box(
        contentAlignment = Alignment.Center,
        modifier =
          Modifier.width(56.dp)
            .height(32.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
              if (selected) MaterialTheme.colorScheme.secondaryContainer
              else Color.Transparent
            ),
      ) {
        Icon(
          painter = painterResource(iconRes),
          contentDescription = label,
          tint =
            if (selected) MaterialTheme.colorScheme.onSecondaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color =
          if (selected) MaterialTheme.colorScheme.onSurface
          else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun DestinationContent(
  uiState: NtmifyUiState,
  nasState: NasBrowserState,
  playbackProgress: StateFlow<PlaybackProgress>,
  currentLyrics: StateFlow<ParsedLyrics>,
  events: SharedFlow<UiEvent>,
  viewModel: NtmifyViewModel,
  filterFocusRequester: FocusRequester? = null,
  playPauseFocusRequester: FocusRequester? = null,
  repeatFocusRequester: FocusRequester? = null,
  focusNowPlayingTrigger: Int = 0,
  focusPlayPauseTrigger: Int = 0,
  focusFirstPlaylistTrigger: Int = 0,
  focusFirstFileTrigger: Int = 0,
  onRequestFocusNowPlaying: () -> Unit = {},
  onMoveLeftToPlayerRail: () -> Boolean = { false },
  onMoveLeftToPlaylistsRail: () -> Boolean = { false },
  onMoveLeftToFilesRail: () -> Boolean = { false },
  modifier: Modifier = Modifier,
) {
  when (uiState.destination) {
    AppDestination.PLAYER ->
      PlayerAndQueuePane(
        uiState = uiState,
        progressFlow = playbackProgress,
        lyricsFlow = currentLyrics,
        events = events,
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
        filterFocusRequester = filterFocusRequester,
        playPauseFocusRequester = playPauseFocusRequester,
        repeatFocusRequester = repeatFocusRequester,
        focusNowPlayingTrigger = focusNowPlayingTrigger,
        focusPlayPauseTrigger = focusPlayPauseTrigger,
        onRequestFocusNowPlaying = onRequestFocusNowPlaying,
        onMoveLeftToRail = onMoveLeftToPlayerRail,
        modifier = modifier,
      )

    AppDestination.PLAYLISTS ->
      PlaylistsPane(
        playlists = uiState.playlists,
        activePlaylistId = uiState.activePlaylist?.id,
        busyPlaylistActions = uiState.busyPlaylistActions,
        events = events,
        onSelectPlaylist = { viewModel.selectPlaylist(it, autoPlay = true) },
        onManageFolders = viewModel::openPlaylistFoldersInNas,
        onRescanPlaylist = viewModel::rescanPlaylist,
        onPrunePlaylist = viewModel::prunePlaylist,
        onCreatePlaylist = viewModel::createEmptyPlaylist,
        onRenamePlaylist = viewModel::renamePlaylist,
        onDeletePlaylist = viewModel::deletePlaylist,
        onBrowseNasClick = { viewModel.setDestination(AppDestination.NAS) },
        focusFirstPlaylistTrigger = focusFirstPlaylistTrigger,
        onMoveLeftToRail = onMoveLeftToPlaylistsRail,
        modifier = modifier,
      )

    AppDestination.NAS ->
      NasBrowserPane(
        nasState = nasState,
        playlists = uiState.playlists,
        suggestedPlaylistName = viewModel.suggestedPlaylistName(),
        currentFolderKey = viewModel.currentFolderKey(),
        buildEntryKey = viewModel::buildEntryKey,
        events = viewModel.events,
        decryptHostPassword = viewModel::decryptHostPassword,
        onSelectSourceTab = viewModel::setSourceTab,
        onRefreshVolumes = viewModel::refreshStorageVolumes,
        onOpenVolume = viewModel::openStorageVolume,
        onSafTreeGranted = viewModel::onSafTreeGranted,
        onSafFilesSelected = viewModel::onSafFilesSelected,
        onRescanLan = { viewModel.startZeroConfigDiscovery() },
        onPickLanDevice = viewModel::pickServerWithSystemPicker,
        onConnectHost = viewModel::connectToHost,
        onSaveHostConfig = viewModel::saveHostConfig,
        onDeleteSavedHost = viewModel::deleteSavedHost,
        onSubmitAuthPrompt = viewModel::submitAuthPrompt,
        onDismissAuthPrompt = viewModel::dismissAuthPrompt,
        onOpenShare = viewModel::openShare,
        onOpenFolder = viewModel::openFolder,
        onNavigateToBreadcrumb = viewModel::navigateToBreadcrumb,
        onNavigateUp = viewModel::navigateUpNas,
        onSelectTargetPlaylist = viewModel::setNasTargetPlaylist,
        onToggleEntrySelection = viewModel::toggleEntrySelection,
        onToggleCurrentFolderSelection = viewModel::toggleCurrentFolderSelection,
        onRemoveSelectedFolder = viewModel::removeSelectedFolder,
        onApplyNewPlaylist = viewModel::applySelectedFoldersToNewPlaylist,
        onSyncExistingPlaylist = viewModel::syncSelectedFoldersToExistingPlaylist,
        onCancelScan = viewModel::cancelScan,
        focusFirstFileTrigger = focusFirstFileTrigger,
        onMoveLeftToRail = onMoveLeftToFilesRail,
        modifier = modifier,
      )
  }
}
