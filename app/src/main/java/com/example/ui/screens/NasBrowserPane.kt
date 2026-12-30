package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.PlaylistSummary
import com.example.data.SavedHostEntity
import com.example.data.SourceType
import com.example.smb.FolderScanTarget
import com.example.smb.SmbDirectoryItem
import com.example.source.StorageVolumeInfo
import com.example.ui.NasBrowserState
import com.example.ui.UiEvent
import com.example.ui.components.rememberIsTelevision
import com.example.ui.components.subtleOutlinedTextFieldColors
import com.example.ui.components.tvFocusRing
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

private suspend fun requestFocusAcrossFrames(
  maxFrames: Int = 8,
  attempt: () -> Boolean,
): Boolean {
  repeat(maxFrames) {
    withFrameNanos {}
    if (attempt()) return true
  }
  return false
}

private data class EditingHostTarget(
  val originalHostAddress: String?,
  val hostAddress: String,
  val displayName: String,
  val port: Int,
  val useGuest: Boolean,
  val username: String,
  val password: String,
  val fallbackHost: String,
)

@Composable
fun NasBrowserPane(
  nasState: NasBrowserState,
  playlists: List<PlaylistSummary>,
  suggestedPlaylistName: String,
  currentFolderKey: String?,
  buildEntryKey: (SmbDirectoryItem) -> String,
  events: SharedFlow<UiEvent> = remember { MutableSharedFlow() },
  decryptHostPassword: (SavedHostEntity) -> String = { it.password },
  onSelectSourceTab: (SourceType) -> Unit,
  onRefreshVolumes: () -> Unit,
  onOpenVolume: (StorageVolumeInfo) -> Unit,
  onSafTreeGranted: (Uri) -> Unit,
  onSafFilesSelected: (List<Uri>) -> Unit,
  onRescanLan: () -> Unit,
  onPickLanDevice: () -> Unit = {},
  onConnectHost: (host: String, displayName: String, port: Int, useGuest: Boolean, user: String, pass: String, fallbackHost: String) -> Unit,
  onSaveHostConfig: (originalHostAddress: String?, host: String, displayName: String, port: Int, useGuest: Boolean, user: String, pass: String, fallbackHost: String) -> Unit = { _, _, _, _, _, _, _, _ -> },
  onDeleteSavedHost: (String) -> Unit = {},
  onSubmitAuthPrompt: (host: String, displayName: String, port: Int, useGuest: Boolean, user: String, pass: String, fallbackHost: String) -> Unit = { _, _, _, _, _, _, _ -> },
  onDismissAuthPrompt: () -> Unit = {},
  onOpenShare: (String) -> Unit,
  onOpenFolder: (String) -> Unit,
  onNavigateToBreadcrumb: (Int) -> Unit,
  onNavigateUp: () -> Boolean,
  onSelectTargetPlaylist: (Long?) -> Unit,
  onToggleEntrySelection: (SmbDirectoryItem) -> Unit,
  onToggleCurrentFolderSelection: () -> Unit,
  onRemoveSelectedFolder: (String) -> Unit,
  onApplyNewPlaylist: (String) -> Unit,
  onSyncExistingPlaylist: (Long) -> Unit,
  onCancelScan: () -> Unit,
  focusFirstFileTrigger: Int = 0,
  onMoveLeftToRail: () -> Boolean = { false },
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val isTv = rememberIsTelevision()
  val focusAnchorRequester = remember { FocusRequester() }
  val backButtonFocusRequester = remember { FocusRequester() }
  val rescanLanFocusRequester = remember { FocusRequester() }
  val pickFolderFocusRequester = remember { FocusRequester() }
  val tabSharesFocusRequester = remember { FocusRequester() }
  val tabLocalFocusRequester = remember { FocusRequester() }
  val tabUsbFocusRequester = remember { FocusRequester() }
  val allowPermissionFocusRequester = remember { FocusRequester() }
  val firstHostFocusRequester = remember { FocusRequester() }
  val firstVolumeFocusRequester = remember { FocusRequester() }
  val firstShareFocusRequester = remember { FocusRequester() }
  val targetBarFocusRequester = remember { FocusRequester() }
  val primaryActionFocusRequester = remember { FocusRequester() }
  val rootBreadcrumbFocusRequester = remember { FocusRequester() }
  val includeFolderFocusRequester = remember { FocusRequester() }
  val firstEntryFocusRequester = remember { FocusRequester() }
  val firstVisibleEntryFocusRequester = remember { FocusRequester() }
  val cancelScanFocusRequester = remember { FocusRequester() }
  val entryListState = rememberLazyListState()
  var lastSettledNavKey by remember { mutableStateOf<String?>(null) }
  var lastHandledFileTrigger by remember { mutableStateOf(0) }
  var showManualConnectDialog by remember { mutableStateOf(false) }
  var showCreatePlaylistDialog by remember { mutableStateOf(false) }
  var editingHostTarget by remember { mutableStateOf<EditingHostTarget?>(null) }
  var deletingSavedHost by remember { mutableStateOf<SavedHostEntity?>(null) }
  var activeHostCardKey by remember { mutableStateOf<String?>(null) }
  var focusedHostCardKey by remember { mutableStateOf<String?>(null) }

  val hasOpenDialog =
    showManualConnectDialog ||
      showCreatePlaylistDialog ||
      editingHostTarget != null ||
      deletingSavedHost != null ||
      nasState.authPrompt != null

  LaunchedEffect(events, isTv, hasOpenDialog, nasState.selectedHost, nasState.activeSourceTab) {
    events.collect { event ->
      if (
        event is UiEvent.RemoteMenuTap &&
          isTv &&
          !hasOpenDialog &&
          nasState.selectedHost == null &&
          nasState.activeSourceTab == SourceType.SMB
      ) {
        if (activeHostCardKey != null) {
          activeHostCardKey = null
        } else {
          focusedHostCardKey?.let { key -> activeHostCardKey = key }
        }
      }
    }
  }

  // Parks TV focus synchronously on an invisible, always-mounted node inside NasBrowserPane
  // right before any async transition so Compose never drops focus onto the Files rail button
  // or root folder breadcrumbs while a host, share, or folder is loading.
  val parkFocusAndRun: (() -> Unit) -> Unit = { action ->
    if (isTv) {
      runCatching { focusAnchorRequester.requestFocus() }
    }
    action()
  }

  val localNetworkPermission = "android.permission.ACCESS_LOCAL_NETWORK"
  var hasLocalNetworkPermission by remember {
    mutableStateOf(
      Build.VERSION.SDK_INT < 37 ||
        ContextCompat.checkSelfPermission(context, localNetworkPermission) ==
          PackageManager.PERMISSION_GRANTED
    )
  }
  val localNetworkPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasLocalNetworkPermission = granted
      if (granted) onRescanLan()
    }

  val audioPermission =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      Manifest.permission.READ_MEDIA_AUDIO
    } else {
      Manifest.permission.READ_EXTERNAL_STORAGE
    }

  var hasAudioPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
    )
  }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasAudioPermission = granted
      if (granted) onRefreshVolumes()
    }

  val openTreeLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
      if (uri != null) onSafTreeGranted(uri)
    }

  val openFilesLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      if (uris.isNotEmpty()) onSafFilesSelected(uris)
    }

  val isInsideSource = nasState.selectedHost != null || nasState.selectedVolume != null
  val activeTabFocusRequester =
    when (nasState.activeSourceTab) {
      SourceType.SMB -> tabSharesFocusRequester
      SourceType.LOCAL -> tabLocalFocusRequester
      SourceType.USB -> tabUsbFocusRequester
    }
  val hasHosts = nasState.discoveredHosts.isNotEmpty() || nasState.savedHosts.isNotEmpty()
  val activeRootVolumes =
    remember(nasState.storageVolumes, nasState.activeSourceTab) {
      nasState.storageVolumes.filter { it.sourceType == nasState.activeSourceTab }
    }
  val showActionBar =
    nasState.selectedShare != null ||
      nasState.selectedVolume != null ||
      nasState.selectedFolders.isNotEmpty() ||
      playlists.any { it.id == nasState.targetPlaylistId }

  val moveLeftEdgeModifier =
    if (isTv) {
      Modifier.onPreviewKeyEvent { ev ->
        if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionLeft) {
          onMoveLeftToRail()
        } else false
      }
    } else {
      Modifier
    }

  val navStateKey =
    when {
      nasState.selectedVolume != null ->
        "vol:${nasState.selectedVolume.sourceId}:${nasState.breadcrumbs.joinToString("/")}"
      nasState.selectedHost != null && nasState.selectedShare != null ->
        "smb:${nasState.selectedHost.hostAddress}:${nasState.selectedShare}:${nasState.breadcrumbs.joinToString("/")}"
      nasState.selectedHost != null ->
        "host:${nasState.selectedHost.hostAddress}"
      else ->
        "root:${nasState.activeSourceTab.name}"
    }
  val isRootNav = !isInsideSource
  val isNavReady =
    !nasState.isLoadingEntries && (isRootNav || nasState.completedLoadKey == navStateKey)

  val focusFirstVisibleEntry: () -> Boolean = {
    if (nasState.entries.isEmpty()) {
      false
    } else if (entryListState.firstVisibleItemIndex == 0) {
      runCatching { firstEntryFocusRequester.requestFocus() }.isSuccess ||
        runCatching { firstVisibleEntryFocusRequester.requestFocus() }.isSuccess
    } else {
      runCatching { firstVisibleEntryFocusRequester.requestFocus() }.isSuccess ||
        runCatching { firstEntryFocusRequester.requestFocus() }.isSuccess
    }
  }

  val focusCurrentContentTarget: () -> Boolean = {
    when {
      nasState.selectedVolume != null || nasState.selectedShare != null -> {
        if (nasState.entries.isNotEmpty()) {
          focusFirstVisibleEntry()
        } else {
          runCatching { includeFolderFocusRequester.requestFocus() }.isSuccess
        }
      }
      nasState.selectedHost != null -> {
        if (nasState.shares.isNotEmpty()) {
          runCatching { firstShareFocusRequester.requestFocus() }.isSuccess
        } else {
          runCatching { backButtonFocusRequester.requestFocus() }.isSuccess
        }
      }
      nasState.activeSourceTab == SourceType.SMB -> {
        if (hasHosts) {
          runCatching { firstHostFocusRequester.requestFocus() }.isSuccess
        } else {
          runCatching { tabSharesFocusRequester.requestFocus() }.isSuccess
        }
      }
      activeRootVolumes.isNotEmpty() -> {
        runCatching { firstVolumeFocusRequester.requestFocus() }.isSuccess
      }
      else -> {
        runCatching { activeTabFocusRequester.requestFocus() }.isSuccess
      }
    }
  }

  // Single calm focus controller for TV: NEVER move focus while a host, share, or folder is loading.
  // Once loading completes for the active path (or the user explicitly enters Files from the rail),
  // reset folder scroll to top and transfer focus ONCE directly to the target row/control.
  LaunchedEffect(navStateKey, isNavReady, focusFirstFileTrigger) {
    if (!isTv) return@LaunchedEffect
    val explicitTrigger = focusFirstFileTrigger > lastHandledFileTrigger
    if (!isNavReady) return@LaunchedEffect
    if (!explicitTrigger && lastSettledNavKey == navStateKey) return@LaunchedEffect

    val navChanged = lastSettledNavKey != navStateKey
    if (explicitTrigger) {
      lastHandledFileTrigger = focusFirstFileTrigger
    }
    lastSettledNavKey = navStateKey

    if ((nasState.selectedVolume != null || nasState.selectedShare != null) && navChanged) {
      entryListState.scrollToItem(0)
    }

    requestFocusAcrossFrames(maxFrames = 16) {
      when {
        nasState.selectedVolume != null || nasState.selectedShare != null -> {
          if (nasState.entries.isNotEmpty()) {
            runCatching { firstEntryFocusRequester.requestFocus() }.isSuccess ||
              runCatching { firstVisibleEntryFocusRequester.requestFocus() }.isSuccess
          } else {
            runCatching { includeFolderFocusRequester.requestFocus() }.isSuccess
          }
        }
        nasState.selectedHost != null -> {
          if (nasState.shares.isNotEmpty()) {
            runCatching { firstShareFocusRequester.requestFocus() }.isSuccess
          } else {
            runCatching { backButtonFocusRequester.requestFocus() }.isSuccess
          }
        }
        nasState.activeSourceTab == SourceType.SMB -> {
          if (hasHosts) {
            runCatching { firstHostFocusRequester.requestFocus() }.isSuccess
          } else {
            runCatching { tabSharesFocusRequester.requestFocus() }.isSuccess
          }
        }
        activeRootVolumes.isNotEmpty() -> {
          runCatching { firstVolumeFocusRequester.requestFocus() }.isSuccess
        }
        else -> {
          runCatching { activeTabFocusRequester.requestFocus() }.isSuccess
        }
      }
    }
  }

  // When a scan starts and disables Create/Save, park focus on Cancel instead of dropping to Player.
  LaunchedEffect(nasState.isScanning) {
    if (isTv && nasState.isScanning) {
      requestFocusAcrossFrames(maxFrames = 4) {
        runCatching { cancelScanFocusRequester.requestFocus() }.isSuccess
      }
    }
  }

  BackHandler(enabled = activeHostCardKey != null && !isInsideSource) {
    activeHostCardKey = null
  }

  BackHandler(enabled = isInsideSource) {
    parkFocusAndRun { onNavigateUp() }
  }

  BoxWithConstraints(modifier = modifier.fillMaxSize().focusGroup()) {
    // Always-mounted, invisible focus parking anchor used on TV during async folder/share loads.
    // Redirects immediately when not loading so D-pad focus can never get trapped here.
    Box(
      modifier =
        Modifier.size(1.dp)
          .align(Alignment.BottomEnd)
          .focusRequester(focusAnchorRequester)
          .onFocusChanged { state ->
            if (isTv && state.isFocused && isNavReady) {
              focusCurrentContentTarget()
            }
          }
          .onPreviewKeyEvent { ev ->
            if (!isTv || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
              ev.key == Key.DirectionLeft -> onMoveLeftToRail()
              nasState.isLoadingEntries && ev.key != Key.Back -> true
              ev.key == Key.DirectionDown || ev.key == Key.DirectionRight ->
                focusCurrentContentTarget()
              ev.key == Key.DirectionUp ->
                if (isInsideSource) runCatching { backButtonFocusRequester.requestFocus() }.isSuccess
                else runCatching { activeTabFocusRequester.requestFocus() }.isSuccess
              else -> false
            }
          }
          .focusable(),
    )
    val isCompact = maxWidth < 600.dp
    val isCompactFolderView =
      isCompact && (nasState.selectedShare != null || nasState.selectedVolume != null)
    val screenPaddingHorizontal = if (isCompactFolderView) 10.dp else if (isCompact) 16.dp else 24.dp
    val screenPaddingVertical = if (isCompactFolderView) 4.dp else if (isCompact) 16.dp else 24.dp

    Column(
      modifier =
        Modifier.fillMaxSize()
          .padding(horizontal = screenPaddingHorizontal, vertical = screenPaddingVertical)
    ) {
      val headerTitleText =
        when {
          nasState.selectedVolume != null -> nasState.selectedVolume.label
          nasState.selectedHost != null -> nasState.selectedHost.displayName
          else -> stringResource(R.string.files_title)
        }
      val headerSubtitleText =
        when {
          nasState.selectedVolume != null ->
            "Select folders or audio files to include in your playlist"
          nasState.selectedHost != null && nasState.selectedShare == null ->
            "Select a share on ${nasState.selectedHost.hostAddress}"
          nasState.selectedHost != null ->
            "Select folders or audio files across any locations, then save"
          else ->
            "Browse local storage, USB drives, or network file shares"
        }

      val headerActions: @Composable (Modifier) -> Unit = { actionsMod ->
        if (!isInsideSource && nasState.activeSourceTab == SourceType.SMB) {
          val downToActiveTab =
            Modifier.onPreviewKeyEvent { ev ->
              if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown) {
                runCatching { activeTabFocusRequester.requestFocus() }.isSuccess
              } else false
            }
          Row(
            modifier = actionsMod,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            OutlinedButton(
              onClick = {
                if (Build.VERSION.SDK_INT >= 37 && !hasLocalNetworkPermission) {
                  onPickLanDevice()
                } else {
                  onRescanLan()
                }
              },
              contentPadding = PaddingValues(horizontal = if (isCompact) 12.dp else 16.dp, vertical = 8.dp),
              modifier =
                (if (isCompact) Modifier.weight(1f) else Modifier)
                  .heightIn(min = 48.dp)
                  .focusRequester(rescanLanFocusRequester)
                  .then(moveLeftEdgeModifier)
                  .then(downToActiveTab)
                  .tvFocusRing(RoundedCornerShape(24.dp))
                  .testTag("rescan_lan_button"),
            ) {
              Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(
                text = stringResource(R.string.action_rescan),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            FilledTonalButton(
              onClick = { showManualConnectDialog = true },
              contentPadding = PaddingValues(horizontal = if (isCompact) 12.dp else 16.dp, vertical = 8.dp),
              modifier =
                (if (isCompact) Modifier.weight(1f) else Modifier)
                  .heightIn(min = 48.dp)
                  .then(downToActiveTab)
                  .tvFocusRing(RoundedCornerShape(24.dp))
                  .testTag("manual_host_button"),
            ) {
              Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(
                text = stringResource(R.string.action_manual_host),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        } else if (!isInsideSource) {
          val downToActiveTab =
            Modifier.onPreviewKeyEvent { ev ->
              if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown) {
                runCatching { activeTabFocusRequester.requestFocus() }.isSuccess
              } else false
            }
          Row(
            modifier = actionsMod,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            OutlinedButton(
              onClick = { openTreeLauncher.launch(null) },
              contentPadding = PaddingValues(horizontal = if (isCompact) 12.dp else 16.dp, vertical = 8.dp),
              modifier =
                (if (isCompact) Modifier.weight(1f) else Modifier)
                  .heightIn(min = 48.dp)
                  .focusRequester(pickFolderFocusRequester)
                  .then(moveLeftEdgeModifier)
                  .then(downToActiveTab)
                  .tvFocusRing(RoundedCornerShape(24.dp))
                  .testTag("pick_folder_saf_button"),
            ) {
              Icon(painterResource(R.drawable.ic_folder_open), contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(
                text = "Pick folder",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            FilledTonalButton(
              onClick = { openFilesLauncher.launch(arrayOf("audio/*")) },
              contentPadding = PaddingValues(horizontal = if (isCompact) 12.dp else 16.dp, vertical = 8.dp),
              modifier =
                (if (isCompact) Modifier.weight(1f) else Modifier)
                  .heightIn(min = 48.dp)
                  .then(downToActiveTab)
                  .tvFocusRing(RoundedCornerShape(24.dp))
                  .testTag("pick_files_saf_button"),
            ) {
              Icon(painterResource(R.drawable.ic_audio_file), contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(
                text = "Add files",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }

      // Header: stack full-width title/subtitle above buttons on portrait phones so text never squishes;
      // when browsing inside a share or volume in portrait, tighten spacing and hide helper subtext to
      // maximize space for folders.
      if (isCompact) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(bottom = if (isCompactFolderView) 4.dp else 12.dp),
          verticalArrangement = Arrangement.spacedBy(if (isCompactFolderView) 2.dp else 10.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isCompactFolderView) 2.dp else 6.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            if (isInsideSource) {
              IconButton(
                onClick = { parkFocusAndRun { onNavigateUp() } },
                modifier =
                  Modifier.focusRequester(backButtonFocusRequester)
                    .then(moveLeftEdgeModifier)
                    .onPreviewKeyEvent { ev ->
                      if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown) {
                        when {
                          showActionBar -> runCatching { targetBarFocusRequester.requestFocus() }.isSuccess
                          nasState.shares.isNotEmpty() -> runCatching { firstShareFocusRequester.requestFocus() }.isSuccess
                          else -> false
                        }
                      } else false
                    }
                    .tvFocusRing(RoundedCornerShape(24.dp))
                    .testTag("nas_back_button"),
              ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
              }
            }
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = headerTitleText,
                style =
                  if (isCompactFolderView) MaterialTheme.typography.titleMedium
                  else MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
              )
              if (!isCompactFolderView) {
                Text(
                  text = headerSubtitleText,
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = if (isInsideSource) 1 else Int.MAX_VALUE,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.fillMaxWidth(),
                )
              }
            }
          }
          if (!isInsideSource) {
            headerActions(Modifier.fillMaxWidth())
          }
        }
      } else {
        Row(
          modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f).padding(end = 12.dp),
          ) {
            if (isInsideSource) {
              IconButton(
                onClick = { parkFocusAndRun { onNavigateUp() } },
                modifier =
                  Modifier.focusRequester(backButtonFocusRequester)
                    .then(moveLeftEdgeModifier)
                    .onPreviewKeyEvent { ev ->
                      if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown) {
                        when {
                          showActionBar -> runCatching { targetBarFocusRequester.requestFocus() }.isSuccess
                          nasState.shares.isNotEmpty() ->
                            runCatching { firstShareFocusRequester.requestFocus() }.isSuccess
                          else -> false
                        }
                      } else false
                    }
                    .tvFocusRing(RoundedCornerShape(24.dp))
                    .testTag("nas_back_button"),
              ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
              }
            }
            Column {
              Text(
                text = headerTitleText,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = headerSubtitleText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          headerActions(Modifier)
        }
      }

      // Source tabs at root: File shares / This device / USB drives
      if (!isInsideSource) {
        val tabNavModifier =
          Modifier.onPreviewKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (ev.key) {
              Key.DirectionUp -> {
                val headerReq =
                  if (nasState.activeSourceTab == SourceType.SMB) rescanLanFocusRequester
                  else pickFolderFocusRequester
                runCatching { headerReq.requestFocus() }.isSuccess
              }
              Key.DirectionDown -> {
                when {
                  showActionBar -> runCatching { targetBarFocusRequester.requestFocus() }.isSuccess
                  nasState.activeSourceTab == SourceType.SMB && hasHosts ->
                    runCatching { firstHostFocusRequester.requestFocus() }.isSuccess
                  nasState.activeSourceTab != SourceType.SMB && !hasAudioPermission ->
                    runCatching { allowPermissionFocusRequester.requestFocus() }.isSuccess
                  nasState.activeSourceTab != SourceType.SMB && activeRootVolumes.isNotEmpty() ->
                    runCatching { firstVolumeFocusRequester.requestFocus() }.isSuccess
                  else -> false
                }
              }
              else -> false
            }
          }
        Row(
          modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = nasState.activeSourceTab == SourceType.SMB,
            onClick = { onSelectSourceTab(SourceType.SMB) },
            label = { Text(stringResource(R.string.files_shares_section), maxLines = 1) },
            modifier =
              Modifier.heightIn(min = 48.dp)
                .focusRequester(tabSharesFocusRequester)
                .then(moveLeftEdgeModifier)
                .then(tabNavModifier)
                .tvFocusRing(RoundedCornerShape(8.dp))
                .testTag("tab_file_shares"),
          )
          FilterChip(
            selected = nasState.activeSourceTab == SourceType.LOCAL,
            onClick = { onSelectSourceTab(SourceType.LOCAL) },
            label = { Text(stringResource(R.string.files_local_section), maxLines = 1) },
            modifier =
              Modifier.heightIn(min = 48.dp)
                .focusRequester(tabLocalFocusRequester)
                .then(tabNavModifier)
                .tvFocusRing(RoundedCornerShape(8.dp))
                .testTag("tab_local_storage"),
          )
          FilterChip(
            selected = nasState.activeSourceTab == SourceType.USB,
            onClick = { onSelectSourceTab(SourceType.USB) },
            label = { Text(stringResource(R.string.files_usb_section), maxLines = 1) },
            modifier =
              Modifier.heightIn(min = 48.dp)
                .focusRequester(tabUsbFocusRequester)
                .then(tabNavModifier)
                .tvFocusRing(RoundedCornerShape(8.dp))
                .testTag("tab_usb_drives"),
          )
        }
      }

      // Target playlist & selection action bar
      val selectedList = nasState.selectedFolders.values.toList()
      val targetPlaylist = playlists.firstOrNull { it.id == nasState.targetPlaylistId }
      if (nasState.selectedShare != null || nasState.selectedVolume != null || selectedList.isNotEmpty() || targetPlaylist != null) {
        TargetPlaylistActionBar(
          isCompact = isCompact,
          playlists = playlists,
          targetPlaylist = targetPlaylist,
          selectedFolders = selectedList,
          canCreateOrSync =
            !nasState.isScanning &&
              (targetPlaylist != null ||
                selectedList.isNotEmpty() ||
                nasState.selectedShare != null ||
                nasState.selectedVolume != null),
          isScanning = nasState.isScanning,
          onSelectTargetPlaylist = onSelectTargetPlaylist,
          onRemoveSelectedFolder = onRemoveSelectedFolder,
          onCreateClick = { showCreatePlaylistDialog = true },
          onSyncClick = {
            val id = targetPlaylist?.id ?: return@TargetPlaylistActionBar
            onSyncExistingPlaylist(id)
          },
          targetButtonFocusRequester = targetBarFocusRequester,
          primaryActionFocusRequester = primaryActionFocusRequester,
          moveLeftEdgeModifier = moveLeftEdgeModifier,
          onMoveUpFromBar =
            if (isInsideSource) ({ runCatching { backButtonFocusRequester.requestFocus() }.isSuccess })
            else ({ runCatching { activeTabFocusRequester.requestFocus() }.isSuccess }),
          onMoveDownFromTarget = {
            when {
              nasState.selectedVolume != null || nasState.selectedShare != null ->
                runCatching { rootBreadcrumbFocusRequester.requestFocus() }.isSuccess
              nasState.shares.isNotEmpty() ->
                runCatching { firstShareFocusRequester.requestFocus() }.isSuccess
              nasState.activeSourceTab == SourceType.SMB && hasHosts ->
                runCatching { firstHostFocusRequester.requestFocus() }.isSuccess
              activeRootVolumes.isNotEmpty() ->
                runCatching { firstVolumeFocusRequester.requestFocus() }.isSuccess
              else -> false
            }
          },
          onMoveDownFromPrimary = {
            when {
              nasState.selectedVolume != null || nasState.selectedShare != null ->
                runCatching { includeFolderFocusRequester.requestFocus() }.isSuccess
              nasState.shares.isNotEmpty() ->
                runCatching { firstShareFocusRequester.requestFocus() }.isSuccess
              else -> false
            }
          },
        )
      }

      // Active scan progress card
      if (nasState.isScanning) {
        val progress = nasState.scanProgress
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
          modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isCompact) {
              Text(
                text =
                  if (progress?.isFinalizing == true) "Deduplicating and randomizing playlist…"
                  else "Scanning sources (${progress?.audioFilesFound ?: 0} audio files found)…",
                style = MaterialTheme.typography.titleMedium,
              )
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                  onClick = onCancelScan,
                  modifier =
                    Modifier.heightIn(min = 48.dp)
                      .focusRequester(cancelScanFocusRequester)
                      .tvFocusRing(RoundedCornerShape(24.dp)),
                ) {
                  Text("Cancel")
                }
              }
            } else {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text =
                    if (progress?.isFinalizing == true) "Deduplicating and randomizing playlist…"
                    else "Scanning sources (${progress?.audioFilesFound ?: 0} audio files found)…",
                  style = MaterialTheme.typography.titleMedium,
                  modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                TextButton(
                  onClick = onCancelScan,
                  modifier =
                    Modifier.heightIn(min = 48.dp)
                      .focusRequester(cancelScanFocusRequester)
                      .tvFocusRing(RoundedCornerShape(24.dp)),
                ) {
                  Text("Cancel")
                }
              }
            }
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            val currentFolder = progress?.currentFolder
            if (!currentFolder.isNullOrBlank()) {
              Text(
                text = currentFolder,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }

      // Error notice
      if (nasState.errorMessage != null) {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
          modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        ) {
          Text(
            text = nasState.errorMessage,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(14.dp),
          )
        }
      }

      // Content area
      when {
        nasState.selectedVolume != null -> {
          UnifiedDirectoryBrowser(
            isCompact = isCompact,
            rootLabel = nasState.selectedVolume.label,
            breadcrumbs = nasState.breadcrumbs,
            entries = nasState.entries,
            isLoading = nasState.isLoadingEntries,
            currentFolderKey = currentFolderKey,
            selectedFolders = nasState.selectedFolders,
            buildEntryKey = buildEntryKey,
            onNavigateToBreadcrumb = { idx -> parkFocusAndRun { onNavigateToBreadcrumb(idx) } },
            onToggleCurrentFolderSelection = onToggleCurrentFolderSelection,
            onOpenFolder = { name -> parkFocusAndRun { onOpenFolder(name) } },
            onToggleEntrySelection = onToggleEntrySelection,
            listState = entryListState,
            rootBreadcrumbFocusRequester = rootBreadcrumbFocusRequester,
            includeFolderFocusRequester = includeFolderFocusRequester,
            firstEntryFocusRequester = firstEntryFocusRequester,
            firstVisibleEntryFocusRequester = firstVisibleEntryFocusRequester,
            onFocusFirstVisibleEntry = focusFirstVisibleEntry,
            moveLeftEdgeModifier = moveLeftEdgeModifier,
            onMoveUpFromBreadcrumbs = {
              if (showActionBar) runCatching { targetBarFocusRequester.requestFocus() }.isSuccess
              else runCatching { backButtonFocusRequester.requestFocus() }.isSuccess
            },
            onMoveUpFromIncludeFolder = {
              if (showActionBar) runCatching { primaryActionFocusRequester.requestFocus() }.isSuccess
              else runCatching { backButtonFocusRequester.requestFocus() }.isSuccess
            },
            isTv = isTv,
          )
        }

        nasState.selectedHost == null && nasState.activeSourceTab == SourceType.SMB -> {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
            if (Build.VERSION.SDK_INT >= 37 && !hasLocalNetworkPermission) {
              Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
              ) {
                if (isCompact) {
                  Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    Text(
                      text = "Allow local network access to discover file shares automatically, or tap Select device.",
                      style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                      OutlinedButton(
                        onClick = { localNetworkPermissionLauncher.launch(localNetworkPermission) },
                        modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
                      ) {
                        Text("Allow")
                      }
                      FilledTonalButton(
                        onClick = onPickLanDevice,
                        modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
                      ) {
                        Text("Select device")
                      }
                    }
                  }
                } else {
                  Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Text(
                      text = "Allow local network access to discover file shares automatically, or tap Select device.",
                      style = MaterialTheme.typography.bodyMedium,
                      modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                      OutlinedButton(
                        onClick = { localNetworkPermissionLauncher.launch(localNetworkPermission) },
                        modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
                      ) {
                        Text("Allow")
                      }
                      FilledTonalButton(
                        onClick = onPickLanDevice,
                        modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
                      ) {
                        Text("Select device")
                      }
                    }
                  }
                }
              }
            }
            HostDiscoveryList(
              nasState = nasState,
              isTv = isTv,
              activeCardKey = activeHostCardKey,
              decryptHostPassword = decryptHostPassword,
              firstHostFocusRequester = firstHostFocusRequester,
              moveLeftEdgeModifier = moveLeftEdgeModifier,
              onMoveUpFromFirstHost = {
                if (showActionBar) runCatching { targetBarFocusRequester.requestFocus() }.isSuccess
                else runCatching { tabSharesFocusRequester.requestFocus() }.isSuccess
              },
              onSelectHost = { host, name, port, guest, user, pass, fallback ->
                activeHostCardKey = null
                parkFocusAndRun { onConnectHost(host, name, port, guest, user, pass, fallback) }
              },
              onEditHost = { target ->
                activeHostCardKey = null
                editingHostTarget = target
              },
              onDeleteHost = { saved ->
                activeHostCardKey = null
                deletingSavedHost = saved
              },
              onEnterCardMode = { key -> activeHostCardKey = key },
              onExitCardMode = { activeHostCardKey = null },
              onCardFocusChange = { key, focused ->
                if (focused) {
                  focusedHostCardKey = key
                } else if (focusedHostCardKey == key) {
                  focusedHostCardKey = null
                }
              },
            )
          }
        }

        nasState.selectedHost == null -> {
          val targetType = nasState.activeSourceTab
          val volumes = nasState.storageVolumes.filter { it.sourceType == targetType }
          Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
            if (!hasAudioPermission) {
              Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
              ) {
                if (isCompact) {
                  Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    Text(
                      text = "Allow audio permission for direct browsing, or use Pick folder / Add files.",
                      style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(
                      onClick = { permissionLauncher.launch(audioPermission) },
                      modifier =
                        Modifier.heightIn(min = 48.dp)
                          .focusRequester(allowPermissionFocusRequester)
                          .tvFocusRing(RoundedCornerShape(24.dp)),
                    ) {
                      Text("Allow")
                    }
                  }
                } else {
                  Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Text(
                      text = "Allow audio permission for direct browsing, or use Pick folder / Add files.",
                      style = MaterialTheme.typography.bodyMedium,
                      modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    OutlinedButton(
                      onClick = { permissionLauncher.launch(audioPermission) },
                      modifier =
                        Modifier.heightIn(min = 48.dp)
                          .focusRequester(allowPermissionFocusRequester)
                          .then(moveLeftEdgeModifier)
                          .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (ev.key) {
                              Key.DirectionUp ->
                                if (showActionBar) runCatching { targetBarFocusRequester.requestFocus() }.isSuccess
                                else runCatching { activeTabFocusRequester.requestFocus() }.isSuccess
                              Key.DirectionDown ->
                                if (volumes.isNotEmpty()) runCatching { firstVolumeFocusRequester.requestFocus() }.isSuccess
                                else false
                              else -> false
                            }
                          }
                          .tvFocusRing(RoundedCornerShape(24.dp)),
                    ) {
                      Text("Allow")
                    }
                  }
                }
              }
            }

            if (volumes.isEmpty()) {
              Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                  Text(
                    text =
                      if (targetType == SourceType.USB) "No USB drives detected"
                      else "Local storage unavailable",
                    style = MaterialTheme.typography.titleMedium,
                  )
                  Text(
                    text =
                      if (targetType == SourceType.USB) {
                        "Connect a USB drive and refresh, or use Pick folder to grant access. Previously added USB tracks stay in your playlists and reconnect automatically."
                      } else {
                        "Use Pick folder or Add files to choose music from this device."
                      },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  OutlinedButton(
                    onClick = onRefreshVolumes,
                    modifier =
                      Modifier.heightIn(min = 48.dp)
                        .then(moveLeftEdgeModifier)
                        .onPreviewKeyEvent { ev ->
                          if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                            if (!hasAudioPermission) runCatching { allowPermissionFocusRequester.requestFocus() }.isSuccess
                            else runCatching { activeTabFocusRequester.requestFocus() }.isSuccess
                          } else false
                        }
                        .tvFocusRing(RoundedCornerShape(24.dp)),
                  ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Refresh")
                  }
                }
              }
            } else {
              LazyColumn(
                contentPadding = PaddingValues(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
              ) {
                itemsIndexed(volumes, key = { _, it -> "${it.sourceType.name}_${it.sourceId}" }) { index, vol ->
                  val subtitle =
                    buildString {
                      append(if (vol.isMounted) "Connected" else "Disconnected")
                      if (vol.sourceType == SourceType.USB) append(" • ID ${vol.sourceId}")
                      if (!vol.persistedTreeUri.isNullOrBlank()) append(" • Folder access granted")
                    }
                  Surface(
                    onClick = { parkFocusAndRun { onOpenVolume(vol) } },
                    enabled = vol.isMounted,
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier =
                      Modifier.fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .then(moveLeftEdgeModifier)
                        .then(
                          if (index == 0) {
                            Modifier.focusRequester(firstVolumeFocusRequester)
                              .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                                  when {
                                    !hasAudioPermission ->
                                      runCatching { allowPermissionFocusRequester.requestFocus() }.isSuccess
                                    showActionBar ->
                                      runCatching { targetBarFocusRequester.requestFocus() }.isSuccess
                                    else ->
                                      runCatching { activeTabFocusRequester.requestFocus() }.isSuccess
                                  }
                                } else false
                              }
                          } else Modifier
                        )
                        .tvFocusRing(RoundedCornerShape(12.dp)),
                  ) {
                    Row(
                      modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                      Icon(
                        painterResource(R.drawable.ic_storage),
                        contentDescription = null,
                        tint =
                          if (vol.isMounted) MaterialTheme.colorScheme.primary
                          else MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                      Column(modifier = Modifier.weight(1f)) {
                        Text(
                          text = vol.label,
                          style = MaterialTheme.typography.titleMedium,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                          text = subtitle,
                          style = MaterialTheme.typography.bodyMedium,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                          maxLines = 2,
                          overflow = TextOverflow.Ellipsis,
                        )
                      }
                      Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
                    }
                  }
                }
              }
            }
          }
        }

        nasState.selectedShare == null -> {
          Box(modifier = Modifier.fillMaxWidth().height(4.dp)) {
            if (nasState.isLoadingEntries) {
              LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
          }
          LazyColumn(
            contentPadding = PaddingValues(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            itemsIndexed(nasState.shares, key = { _, name -> "share_$name" }) { index, shareName ->
              Surface(
                onClick = {
                  if (!nasState.isLoadingEntries) {
                    parkFocusAndRun { onOpenShare(shareName) }
                  }
                },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier =
                  Modifier.fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .then(moveLeftEdgeModifier)
                    .then(
                      if (index == 0) {
                        Modifier.focusRequester(firstShareFocusRequester)
                          .onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                              if (showActionBar) runCatching { targetBarFocusRequester.requestFocus() }.isSuccess
                              else runCatching { backButtonFocusRequester.requestFocus() }.isSuccess
                            } else false
                          }
                      } else Modifier
                    )
                    .tvFocusRing(RoundedCornerShape(12.dp)),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                  Icon(painterResource(R.drawable.ic_storage), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                  Text(
                    text = shareName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                  )
                  Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
                }
              }
            }
          }
        }

        else -> {
          UnifiedDirectoryBrowser(
            isCompact = isCompact,
            rootLabel = nasState.selectedShare,
            breadcrumbs = nasState.breadcrumbs,
            entries = nasState.entries,
            isLoading = nasState.isLoadingEntries,
            currentFolderKey = currentFolderKey,
            selectedFolders = nasState.selectedFolders,
            buildEntryKey = buildEntryKey,
            onNavigateToBreadcrumb = { idx -> parkFocusAndRun { onNavigateToBreadcrumb(idx) } },
            onToggleCurrentFolderSelection = onToggleCurrentFolderSelection,
            onOpenFolder = { name -> parkFocusAndRun { onOpenFolder(name) } },
            onToggleEntrySelection = onToggleEntrySelection,
            listState = entryListState,
            rootBreadcrumbFocusRequester = rootBreadcrumbFocusRequester,
            includeFolderFocusRequester = includeFolderFocusRequester,
            firstEntryFocusRequester = firstEntryFocusRequester,
            firstVisibleEntryFocusRequester = firstVisibleEntryFocusRequester,
            onFocusFirstVisibleEntry = focusFirstVisibleEntry,
            moveLeftEdgeModifier = moveLeftEdgeModifier,
            onMoveUpFromBreadcrumbs = {
              if (showActionBar) runCatching { targetBarFocusRequester.requestFocus() }.isSuccess
              else runCatching { backButtonFocusRequester.requestFocus() }.isSuccess
            },
            onMoveUpFromIncludeFolder = {
              if (showActionBar) runCatching { primaryActionFocusRequester.requestFocus() }.isSuccess
              else runCatching { backButtonFocusRequester.requestFocus() }.isSuccess
            },
            isTv = isTv,
          )
        }
      }
    }
  }

  if (showCreatePlaylistDialog) {
    PlaylistNameDialog(
      title = "Create randomized playlist",
      initialName = suggestedPlaylistName,
      confirmLabel = "Scan and create",
      onDismiss = { showCreatePlaylistDialog = false },
      onConfirm = { name ->
        showCreatePlaylistDialog = false
        onApplyNewPlaylist(name)
      },
    )
  }

  if (showManualConnectDialog) {
    HostAuthDialog(
      title = "Connect to file share",
      confirmLabel = "Connect",
      initialHost = "",
      initialDisplayName = "",
      initialPort = 445,
      initialUseGuest = true,
      initialUsername = "",
      initialPassword = "",
      showDisplayNameField = false,
      showConnectionFields = true,
      helperMessage = "Tries guest access first, and asks for a username and password if required.",
      onDismiss = { showManualConnectDialog = false },
      onConfirm = { host, displayName, port, useGuest, user, pass ->
        showManualConnectDialog = false
        onConnectHost(host, displayName.ifBlank { host }, port, useGuest, user, pass, "")
      },
    )
  }

  editingHostTarget?.let { target ->
    HostAuthDialog(
      title = "Edit file share",
      confirmLabel = "Save",
      initialHost = target.hostAddress,
      initialDisplayName = target.displayName,
      initialPort = target.port,
      initialUseGuest = target.useGuest,
      initialUsername = target.username,
      initialPassword = target.password,
      showDisplayNameField = true,
      showConnectionFields = true,
      helperMessage = null,
      onDismiss = { editingHostTarget = null },
      onConfirm = { host, displayName, port, useGuest, user, pass ->
        editingHostTarget = null
        onSaveHostConfig(
          target.originalHostAddress,
          host,
          displayName.ifBlank { host },
          port,
          useGuest,
          user,
          pass,
          target.fallbackHost,
        )
      },
    )
  }

  nasState.authPrompt?.let { prompt ->
    HostAuthDialog(
      title = "Sign in to ${prompt.displayName}",
      confirmLabel = "Connect",
      initialHost = prompt.hostAddress,
      initialDisplayName = prompt.displayName,
      initialPort = prompt.port,
      initialUseGuest = prompt.useGuest,
      initialUsername = prompt.username,
      initialPassword = prompt.password,
      showDisplayNameField = false,
      showConnectionFields = false,
      helperMessage = prompt.message,
      onDismiss = onDismissAuthPrompt,
      onConfirm = { host, displayName, port, useGuest, user, pass ->
        onSubmitAuthPrompt(host, displayName, port, useGuest, user, pass, prompt.fallbackHost)
      },
    )
  }

  deletingSavedHost?.let { target ->
    AlertDialog(
      onDismissRequest = { deletingSavedHost = null },
      title = { Text("Remove file share?") },
      text = {
        Text(
          "Remove \"${target.displayName}\" (${target.hostAddress}) and its saved credentials from this device?"
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            deletingSavedHost = null
            onDeleteSavedHost(target.hostAddress)
          },
          modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
        ) {
          Text("Remove", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(
          onClick = { deletingSavedHost = null },
          modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
        ) {
          Text("Cancel")
        }
      },
    )
  }
}

@Composable
private fun UnifiedDirectoryBrowser(
  isCompact: Boolean,
  rootLabel: String,
  breadcrumbs: List<String>,
  entries: List<SmbDirectoryItem>,
  isLoading: Boolean,
  currentFolderKey: String?,
  selectedFolders: Map<String, FolderScanTarget>,
  buildEntryKey: (SmbDirectoryItem) -> String,
  onNavigateToBreadcrumb: (Int) -> Unit,
  onToggleCurrentFolderSelection: () -> Unit,
  onOpenFolder: (String) -> Unit,
  onToggleEntrySelection: (SmbDirectoryItem) -> Unit,
  listState: LazyListState,
  rootBreadcrumbFocusRequester: FocusRequester,
  includeFolderFocusRequester: FocusRequester,
  firstEntryFocusRequester: FocusRequester,
  firstVisibleEntryFocusRequester: FocusRequester,
  onFocusFirstVisibleEntry: () -> Boolean,
  moveLeftEdgeModifier: Modifier,
  onMoveUpFromBreadcrumbs: () -> Boolean,
  onMoveUpFromIncludeFolder: () -> Boolean,
  isTv: Boolean,
) {
  val currentChecked = currentFolderKey != null && currentFolderKey in selectedFolders
  val firstVisibleIndex by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex } }

  val breadcrumbKeyModifier =
    Modifier.onPreviewKeyEvent { ev ->
      if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
      when (ev.key) {
        Key.DirectionUp -> onMoveUpFromBreadcrumbs()
        Key.DirectionDown -> onFocusFirstVisibleEntry()
        else -> false
      }
    }

  val breadcrumbRow: @Composable (Modifier) -> Unit = { mod ->
    Row(
      modifier = mod.horizontalScroll(rememberScrollState()),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TextButton(
        onClick = { onNavigateToBreadcrumb(-1) },
        contentPadding =
          if (isCompact) PaddingValues(horizontal = 6.dp, vertical = 2.dp)
          else PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier =
          Modifier.heightIn(min = 48.dp)
            .focusRequester(rootBreadcrumbFocusRequester)
            .then(moveLeftEdgeModifier)
            .then(breadcrumbKeyModifier)
            .tvFocusRing(RoundedCornerShape(8.dp)),
      ) {
        Text(
          text = rootLabel,
          style = if (isCompact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelLarge,
          maxLines = 1,
        )
      }
      breadcrumbs.forEachIndexed { idx, segment ->
        Icon(
          Icons.AutoMirrored.Rounded.KeyboardArrowRight,
          contentDescription = null,
          modifier = Modifier.size(if (isCompact) 14.dp else 18.dp),
        )
        TextButton(
          onClick = { onNavigateToBreadcrumb(idx) },
          contentPadding =
            if (isCompact) PaddingValues(horizontal = 6.dp, vertical = 2.dp)
            else PaddingValues(horizontal = 12.dp, vertical = 8.dp),
          modifier =
            Modifier.heightIn(min = 48.dp)
              .then(breadcrumbKeyModifier)
              .tvFocusRing(RoundedCornerShape(8.dp)),
        ) {
          Text(segment, maxLines = 1)
        }
      }
    }
  }

  val includeFolderToggle: @Composable () -> Unit = {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier.clip(RoundedCornerShape(10.dp))
          .focusRequester(includeFolderFocusRequester)
          .onPreviewKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (ev.key) {
              Key.DirectionUp -> onMoveUpFromIncludeFolder()
              Key.DirectionDown -> onFocusFirstVisibleEntry()
              else -> false
            }
          }
          .tvFocusRing(RoundedCornerShape(10.dp))
          .clickable { onToggleCurrentFolderSelection() }
          .heightIn(min = 48.dp)
          .padding(end = if (isCompact) 4.dp else 10.dp)
          .testTag("include_current_folder_toggle"),
    ) {
      Checkbox(
        checked = currentChecked,
        onCheckedChange = { onToggleCurrentFolderSelection() },
      )
      Text(
        text = if (isCompact) "Add folder" else "Include this folder",
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
      )
    }
  }

  Row(
    modifier = Modifier.fillMaxWidth().padding(bottom = if (isCompact) 2.dp else 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    breadcrumbRow(Modifier.weight(1f))
    Spacer(Modifier.width(if (isCompact) 4.dp else 8.dp))
    includeFolderToggle()
  }

  HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

  Box(modifier = Modifier.fillMaxWidth().height(4.dp)) {
    if (isLoading) {
      LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
  }

  LazyColumn(
    state = listState,
    contentPadding = PaddingValues(vertical = if (isCompact) 2.dp else 8.dp),
    verticalArrangement = Arrangement.spacedBy(if (isCompact) 0.dp else 4.dp),
    modifier = Modifier.fillMaxSize().testTag("nas_directory_list"),
  ) {
    itemsIndexed(entries, key = { _, it -> it.relativePath }) { index, entry ->
      val entryKey = buildEntryKey(entry)
      val isChecked = entryKey.isNotEmpty() && entryKey in selectedFolders
      val moveUpFromFirst =
        if (index == 0) {
          Modifier.onPreviewKeyEvent { ev ->
            if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
              runCatching { rootBreadcrumbFocusRequester.requestFocus() }.isSuccess
            } else false
          }
        } else Modifier

      Row(
        modifier =
          Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .then(if (index == 0) Modifier.focusRequester(firstEntryFocusRequester) else Modifier)
            .then(
              if (index == firstVisibleIndex) {
                Modifier.focusRequester(firstVisibleEntryFocusRequester)
              } else Modifier
            )
            .then(moveUpFromFirst)
            .tvFocusRing(RoundedCornerShape(10.dp))
            .clickable {
              if (!isLoading) {
                if (entry.isDirectory) {
                  onOpenFolder(entry.name)
                } else {
                  onToggleEntrySelection(entry)
                }
              }
            }
            .heightIn(min = if (isCompact) 48.dp else 52.dp)
            .padding(
              start = if (isCompact) 0.dp else 6.dp,
              end = if (isCompact) 6.dp else 14.dp,
              top = if (isCompact) 2.dp else 6.dp,
              bottom = if (isCompact) 2.dp else 6.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 10.dp),
      ) {
        Checkbox(
          checked = isChecked,
          onCheckedChange = { onToggleEntrySelection(entry) },
          modifier =
            Modifier.then(moveLeftEdgeModifier)
              .then(moveUpFromFirst)
              .tvFocusRing(RoundedCornerShape(8.dp))
              .testTag(if (entry.isDirectory) "folder_checkbox_${entry.name}" else "file_checkbox_${entry.name}"),
        )
        Icon(
          painter = painterResource(if (entry.isDirectory) R.drawable.ic_folder else R.drawable.ic_audio_file),
          contentDescription = null,
          tint =
            if (entry.isDirectory) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = entry.name,
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        if (entry.isDirectory) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = "Open subfolder",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
private fun TargetPlaylistActionBar(
  isCompact: Boolean,
  playlists: List<PlaylistSummary>,
  targetPlaylist: PlaylistSummary?,
  selectedFolders: List<FolderScanTarget>,
  canCreateOrSync: Boolean,
  isScanning: Boolean,
  onSelectTargetPlaylist: (Long?) -> Unit,
  onRemoveSelectedFolder: (String) -> Unit,
  onCreateClick: () -> Unit,
  onSyncClick: () -> Unit,
  targetButtonFocusRequester: FocusRequester,
  primaryActionFocusRequester: FocusRequester,
  moveLeftEdgeModifier: Modifier,
  onMoveUpFromBar: () -> Boolean,
  onMoveDownFromTarget: () -> Boolean,
  onMoveDownFromPrimary: () -> Boolean,
) {
  var targetMenuExpanded by remember { mutableStateOf(false) }

  val targetButton: @Composable (Modifier) -> Unit = { mod ->
    Box(modifier = mod) {
      OutlinedButton(
        onClick = { targetMenuExpanded = true },
        enabled = !isScanning,
        contentPadding =
          if (isCompact) PaddingValues(horizontal = 10.dp, vertical = 4.dp)
          else PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        modifier =
          Modifier.then(if (isCompact) Modifier.fillMaxWidth() else Modifier)
            .heightIn(min = 48.dp)
            .focusRequester(targetButtonFocusRequester)
            .then(moveLeftEdgeModifier)
            .onPreviewKeyEvent { ev ->
              if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
              when (ev.key) {
                Key.DirectionUp -> onMoveUpFromBar()
                Key.DirectionDown -> onMoveDownFromTarget()
                else -> false
              }
            }
            .tvFocusRing(RoundedCornerShape(24.dp))
            .testTag("nas_target_playlist_button"),
      ) {
        Text(
          text =
            when {
              isCompact && targetPlaylist == null -> "New playlist"
              isCompact && targetPlaylist != null -> targetPlaylist.name
              targetPlaylist == null -> "Target: new playlist"
              else -> "Editing: ${targetPlaylist.name}"
            },
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = if (isCompact) Modifier.weight(1f, fill = false) else Modifier,
        )
        Spacer(Modifier.width(if (isCompact) 2.dp else 4.dp))
        Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Choose target playlist")
      }

      val density = LocalDensity.current
      DropdownMenu(
        expanded = targetMenuExpanded,
        onDismissRequest = { targetMenuExpanded = false },
        shape = RoundedCornerShape(12.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier.heightIn(max = 360.dp),
      ) {
        CompositionLocalProvider(LocalDensity provides density) {
          val newSelected = targetPlaylist == null
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 2.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(
                  if (newSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                  else Color.Transparent
                )
                .tvFocusRing(RoundedCornerShape(8.dp))
                .clickable {
                  targetMenuExpanded = false
                  onSelectTargetPlaylist(null)
                }
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "New playlist",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = if (newSelected) FontWeight.SemiBold else FontWeight.Medium,
              color =
                if (newSelected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            if (newSelected) {
              Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
              )
            }
          }
          playlists.forEach { playlist ->
            val isSelected = targetPlaylist?.id == playlist.id
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .padding(horizontal = 6.dp, vertical = 2.dp)
                  .clip(RoundedCornerShape(8.dp))
                  .background(
                    if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                    else Color.Transparent
                  )
                  .tvFocusRing(RoundedCornerShape(8.dp))
                  .clickable {
                    targetMenuExpanded = false
                    onSelectTargetPlaylist(playlist.id)
                  }
                  .heightIn(min = 48.dp)
                  .padding(horizontal = 12.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "Update \"${playlist.name}\"",
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                  color =
                    if (isSelected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (isSelected) {
                Icon(
                  imageVector = Icons.Rounded.Check,
                  contentDescription = null,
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

  val primaryActionButton: @Composable (Modifier) -> Unit = { mod ->
    val primaryKeyMod =
      Modifier.focusRequester(primaryActionFocusRequester)
        .onPreviewKeyEvent { ev ->
          if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
          when (ev.key) {
            Key.DirectionUp -> onMoveUpFromBar()
            Key.DirectionDown -> onMoveDownFromPrimary()
            else -> false
          }
        }
    val btnPadding =
      if (isCompact) PaddingValues(horizontal = 10.dp, vertical = 4.dp)
      else PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    if (targetPlaylist == null) {
      val countLabel = if (selectedFolders.isNotEmpty()) " (${selectedFolders.size})" else ""
      Button(
        onClick = onCreateClick,
        enabled = canCreateOrSync,
        contentPadding = btnPadding,
        modifier =
          mod.heightIn(min = 48.dp)
            .then(primaryKeyMod)
            .tvFocusRing(RoundedCornerShape(24.dp))
            .testTag("scan_folder_button"),
      ) {
        Icon(painterResource(R.drawable.ic_playlist_add), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(if (isCompact) 4.dp else 6.dp))
        Text(
          text = (if (isCompact) "Create" else stringResource(R.string.action_scan_folder)) + countLabel,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    } else {
      Button(
        onClick = onSyncClick,
        enabled = canCreateOrSync,
        contentPadding = btnPadding,
        modifier =
          mod.heightIn(min = 48.dp)
            .then(primaryKeyMod)
            .tvFocusRing(RoundedCornerShape(24.dp))
            .testTag("sync_playlist_folders_button"),
      ) {
        Icon(painterResource(R.drawable.ic_playlist_add), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(if (isCompact) 4.dp else 6.dp))
        Text(
          text = (if (isCompact) "Save" else "Save sources") + " (${selectedFolders.size})",
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }

  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    modifier = Modifier.fillMaxWidth().padding(bottom = if (isCompact) 4.dp else 12.dp),
  ) {
    Column(
      modifier =
        Modifier.padding(
          horizontal = if (isCompact) 8.dp else 14.dp,
          vertical = if (isCompact) 4.dp else 10.dp,
        ),
      verticalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 8.dp),
    ) {
      if (isCompact) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          targetButton(Modifier.weight(1.1f))
          primaryActionButton(Modifier.weight(1f))
        }
      } else {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          targetButton(Modifier)
          primaryActionButton(Modifier)
        }
      }

      if (selectedFolders.isNotEmpty()) {
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          selectedFolders.forEach { folder ->
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = if (isCompact) 8.dp else 12.dp, end = 2.dp),
              ) {
                Text(
                  text = folder.label,
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                  maxLines = 1,
                )
                IconButton(
                  onClick = { onRemoveSelectedFolder(folder.folderKey) },
                  modifier =
                    Modifier.onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key) {
                          Key.DirectionUp -> runCatching { targetButtonFocusRequester.requestFocus() }.isSuccess
                          Key.DirectionDown -> onMoveDownFromTarget()
                          else -> false
                        }
                      }
                      .tvFocusRing(RoundedCornerShape(24.dp))
                      .testTag("remove_folder_chip_${folder.folderKey}"),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Remove ${folder.label}",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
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

@Composable
private fun HostDiscoveryList(
  nasState: NasBrowserState,
  isTv: Boolean,
  activeCardKey: String?,
  decryptHostPassword: (SavedHostEntity) -> String,
  firstHostFocusRequester: FocusRequester,
  moveLeftEdgeModifier: Modifier,
  onMoveUpFromFirstHost: () -> Boolean,
  onSelectHost: (host: String, displayName: String, port: Int, useGuest: Boolean, user: String, pass: String, fallbackHost: String) -> Unit,
  onEditHost: (EditingHostTarget) -> Unit,
  onDeleteHost: (SavedHostEntity) -> Unit,
  onEnterCardMode: (String) -> Unit,
  onExitCardMode: () -> Unit,
  onCardFocusChange: (String, Boolean) -> Unit,
) {
  LazyColumn(
    contentPadding = PaddingValues(vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    modifier = Modifier.fillMaxSize(),
  ) {
    if (nasState.discoveredHosts.isNotEmpty()) {
      item(key = "header_discovered") {
        Text(
          text = "Discovered on local network",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(bottom = 4.dp),
        )
      }
      itemsIndexed(
        nasState.discoveredHosts,
        key = { _, it -> "mdns_${it.serviceName}_${it.hostAddress}" },
      ) { index, host ->
        val cardKey = "mdns_${host.serviceName}_${host.hostAddress}"
        val savedMatch =
          nasState.savedHosts.firstOrNull { saved ->
            saved.hostAddress.equals(host.hostAddress, ignoreCase = true) ||
              (host.fallbackHost.isNotBlank() && saved.hostAddress.equals(host.fallbackHost, ignoreCase = true)) ||
              (saved.fallbackHost.isNotBlank() && saved.fallbackHost.equals(host.hostAddress, ignoreCase = true))
          }
        val effectiveUseGuest = savedMatch?.useGuest ?: true
        val effectiveUser = savedMatch?.username.orEmpty()
        val effectivePort = savedMatch?.port ?: host.port
        val effectiveName = savedMatch?.displayName ?: host.serviceName
        val effectiveFallback = host.fallbackHost.ifBlank { savedMatch?.fallbackHost.orEmpty() }
        val authLabel =
          when {
            effectiveUseGuest -> "Guest"
            effectiveUser.isNotBlank() -> effectiveUser
            else -> "Sign in"
          }
        val subtitle = "${host.hostAddress}:$effectivePort • $authLabel"
        val isCardEditMode = isTv && activeCardKey == cardKey
        HostRowCard(
          title = effectiveName,
          subtitle = subtitle,
          isTv = isTv,
          isCardEditMode = isCardEditMode,
          canDelete = savedMatch != null,
          onClick = {
            onSelectHost(
              host.hostAddress,
              effectiveName,
              effectivePort,
              effectiveUseGuest,
              effectiveUser,
              savedMatch?.let(decryptHostPassword).orEmpty(),
              effectiveFallback,
            )
          },
          onEdit = {
            onEditHost(
              EditingHostTarget(
                originalHostAddress = savedMatch?.hostAddress,
                hostAddress = savedMatch?.hostAddress ?: host.hostAddress,
                displayName = effectiveName,
                port = effectivePort,
                useGuest = effectiveUseGuest,
                username = effectiveUser,
                password = savedMatch?.let(decryptHostPassword).orEmpty(),
                fallbackHost = effectiveFallback,
              )
            )
          },
          onDelete = savedMatch?.let { saved -> { onDeleteHost(saved) } },
          onEnterCardMode = { onEnterCardMode(cardKey) },
          onExitCardMode = onExitCardMode,
          onCardFocusChange = { focused -> onCardFocusChange(cardKey, focused) },
          onMoveLeftFromCard = moveLeftEdgeModifier,
          modifier =
            if (index == 0) {
              Modifier.focusRequester(firstHostFocusRequester)
                .onPreviewKeyEvent { ev ->
                  if (!isCardEditMode && ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                    onMoveUpFromFirstHost()
                  } else false
                }
            } else Modifier,
          testTagPrefix = "discovered_host_${host.hostAddress}",
        )
      }
    } else {
      item(key = "empty_discovery") {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              text = stringResource(R.string.empty_nas_title),
              style = MaterialTheme.typography.titleMedium,
            )
            Text(
              text = stringResource(R.string.empty_nas_subtitle),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (nasState.isDiscovering) {
              LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
          }
        }
      }
    }

    if (nasState.savedHosts.isNotEmpty()) {
      item(key = "header_recent") {
        Text(
          text = "Recent file shares",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        )
      }
      itemsIndexed(
        nasState.savedHosts,
        key = { _, it -> "saved_${it.hostAddress}" },
      ) { index, saved ->
        val cardKey = "saved_${saved.hostAddress}"
        val authLabel =
          when {
            saved.useGuest -> "Guest"
            saved.username.isNotBlank() -> saved.username
            else -> "Sign in"
          }
        val subtitle = "${saved.hostAddress}:${saved.port} • $authLabel"
        val isFirstSelectableHost = nasState.discoveredHosts.isEmpty() && index == 0
        val isCardEditMode = isTv && activeCardKey == cardKey
        HostRowCard(
          title = saved.displayName,
          subtitle = subtitle,
          isTv = isTv,
          isCardEditMode = isCardEditMode,
          canDelete = true,
          onClick = {
            onSelectHost(
              saved.hostAddress,
              saved.displayName,
              saved.port,
              saved.useGuest,
              saved.username,
              decryptHostPassword(saved),
              saved.fallbackHost,
            )
          },
          onEdit = {
            onEditHost(
              EditingHostTarget(
                originalHostAddress = saved.hostAddress,
                hostAddress = saved.hostAddress,
                displayName = saved.displayName,
                port = saved.port,
                useGuest = saved.useGuest,
                username = saved.username,
                password = decryptHostPassword(saved),
                fallbackHost = saved.fallbackHost,
              )
            )
          },
          onDelete = { onDeleteHost(saved) },
          onEnterCardMode = { onEnterCardMode(cardKey) },
          onExitCardMode = onExitCardMode,
          onCardFocusChange = { focused -> onCardFocusChange(cardKey, focused) },
          onMoveLeftFromCard = moveLeftEdgeModifier,
          modifier =
            if (isFirstSelectableHost) {
              Modifier.focusRequester(firstHostFocusRequester)
                .onPreviewKeyEvent { ev ->
                  if (!isCardEditMode && ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                    onMoveUpFromFirstHost()
                  } else false
                }
            } else Modifier,
          testTagPrefix = "saved_host_${saved.hostAddress}",
        )
      }
    }
  }
}

@Composable
private fun HostRowCard(
  title: String,
  subtitle: String,
  isTv: Boolean,
  isCardEditMode: Boolean,
  canDelete: Boolean,
  onClick: () -> Unit,
  onEdit: () -> Unit,
  onDelete: (() -> Unit)?,
  onEnterCardMode: () -> Unit,
  onExitCardMode: () -> Unit,
  onCardFocusChange: (Boolean) -> Unit,
  onMoveLeftFromCard: Modifier,
  modifier: Modifier = Modifier,
  testTagPrefix: String = "host_card",
) {
  val canFocusActions = !isTv || isCardEditMode
  val scope = rememberCoroutineScope()
  val cardFocusRequester = remember { FocusRequester() }
  val editFocusRequester = remember { FocusRequester() }
  val deleteFocusRequester = remember { FocusRequester() }
  var isCardFocused by remember { mutableStateOf(false) }
  var wasCardEditMode by remember { mutableStateOf(false) }
  var isEnterHeld by remember { mutableStateOf(false) }
  var longPressTriggered by remember { mutableStateOf(false) }
  var swallowEnterUp by remember { mutableStateOf(false) }
  var holdJob by remember { mutableStateOf<Job?>(null) }

  LaunchedEffect(isCardEditMode) {
    if (isCardEditMode) {
      wasCardEditMode = true
      delay(16L)
      runCatching { editFocusRequester.requestFocus() }
    } else if (wasCardEditMode) {
      wasCardEditMode = false
      swallowEnterUp = false
      delay(16L)
      runCatching { cardFocusRequester.requestFocus() }
    }
  }

  val isEnterKey: (Key) -> Boolean = { key ->
    key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter
  }
  val editBorderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)

  Surface(
    onClick = {
      if (!isTv) onClick()
      else if (!isCardEditMode && !swallowEnterUp) onClick()
    },
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier =
      modifier
        .fillMaxWidth()
        .heightIn(min = 60.dp)
        .focusRequester(cardFocusRequester)
        .onFocusChanged { state ->
          isCardFocused = state.isFocused
          onCardFocusChange(state.isFocused)
          if (!state.isFocused && !state.hasFocus) {
            holdJob?.cancel()
            holdJob = null
            isEnterHeld = false
            longPressTriggered = false
          }
        }
        .then(
          if (isTv && !isCardEditMode) onMoveLeftFromCard else Modifier
        )
        .onPreviewKeyEvent { ev ->
          if (!isTv) return@onPreviewKeyEvent false
          if (isCardEditMode) {
            if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
              onExitCardMode()
              return@onPreviewKeyEvent true
            }
            if (isEnterKey(ev.key) && swallowEnterUp) {
              if (ev.type == KeyEventType.KeyUp) {
                swallowEnterUp = false
                isEnterHeld = false
                longPressTriggered = false
              }
              return@onPreviewKeyEvent true
            }
            return@onPreviewKeyEvent false
          }

          if (isCardFocused && isEnterKey(ev.key)) {
            when (ev.type) {
              KeyEventType.KeyDown -> {
                if (ev.nativeKeyEvent.repeatCount == 0 && !isEnterHeld) {
                  isEnterHeld = true
                  longPressTriggered = false
                  holdJob?.cancel()
                  holdJob =
                    scope.launch {
                      delay(450L)
                      if (isEnterHeld) {
                        longPressTriggered = true
                        swallowEnterUp = true
                        onEnterCardMode()
                      }
                    }
                }
                true
              }
              KeyEventType.KeyUp -> {
                holdJob?.cancel()
                holdJob = null
                val wasLong = longPressTriggered
                isEnterHeld = false
                longPressTriggered = false
                if (!wasLong && !ev.nativeKeyEvent.isCanceled) {
                  onClick()
                }
                true
              }
              else -> false
            }
          } else {
            false
          }
        }
        .then(
          if (isCardEditMode) {
            Modifier.border(width = 1.dp, color = editBorderColor, shape = RoundedCornerShape(12.dp))
          } else Modifier
        )
        .tvFocusRing(RoundedCornerShape(12.dp))
        .testTag(testTagPrefix),
  ) {
    Row(
      modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(painterResource(R.drawable.ic_dns), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
          onClick = onEdit,
          modifier =
            Modifier.focusRequester(editFocusRequester)
              .focusProperties { canFocus = canFocusActions }
              .onPreviewKeyEvent { ev ->
                if (isCardEditMode && ev.type == KeyEventType.KeyDown) {
                  when (ev.key) {
                    Key.DirectionLeft, Key.DirectionUp, Key.DirectionDown -> true
                    Key.DirectionRight ->
                      if (canDelete && onDelete != null) {
                        runCatching { deleteFocusRequester.requestFocus() }.isSuccess
                      } else true
                    else -> false
                  }
                } else false
              }
              .tvFocusRing(RoundedCornerShape(24.dp))
              .testTag("${testTagPrefix}_edit"),
        ) {
          Icon(Icons.Outlined.Edit, contentDescription = "Edit share settings")
        }
        if (canDelete && onDelete != null) {
          IconButton(
            onClick = onDelete,
            modifier =
              Modifier.focusRequester(deleteFocusRequester)
                .focusProperties { canFocus = canFocusActions }
                .onPreviewKeyEvent { ev ->
                  if (isCardEditMode && ev.type == KeyEventType.KeyDown) {
                    when (ev.key) {
                      Key.DirectionRight, Key.DirectionUp, Key.DirectionDown -> true
                      Key.DirectionLeft ->
                        runCatching { editFocusRequester.requestFocus() }.isSuccess
                      else -> false
                    }
                  } else false
                }
                .tvFocusRing(RoundedCornerShape(24.dp))
                .testTag("${testTagPrefix}_delete"),
          ) {
            Icon(Icons.Outlined.Delete, contentDescription = "Remove saved share")
          }
        }
        Icon(
          Icons.AutoMirrored.Rounded.KeyboardArrowRight,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(end = 6.dp),
        )
      }
    }
  }
}

@Composable
private fun HostAuthDialog(
  title: String,
  confirmLabel: String,
  initialHost: String,
  initialDisplayName: String,
  initialPort: Int,
  initialUseGuest: Boolean,
  initialUsername: String,
  initialPassword: String,
  showDisplayNameField: Boolean,
  showConnectionFields: Boolean,
  helperMessage: String?,
  onDismiss: () -> Unit,
  onConfirm: (host: String, displayName: String, port: Int, useGuest: Boolean, user: String, pass: String) -> Unit,
) {
  var host by remember(initialHost) { mutableStateOf(initialHost) }
  var displayName by remember(initialDisplayName) { mutableStateOf(initialDisplayName) }
  var portText by remember(initialPort) { mutableStateOf(initialPort.toString()) }
  var useGuest by remember(initialUseGuest) { mutableStateOf(initialUseGuest) }
  var username by remember(initialUsername) { mutableStateOf(initialUsername) }
  var password by remember(initialPassword) { mutableStateOf(initialPassword) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!helperMessage.isNullOrBlank()) {
          Text(
            text = helperMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (showDisplayNameField) {
          OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it },
            singleLine = true,
            label = { Text("Display name") },
            colors = subtleOutlinedTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("host_display_name_input"),
          )
        }
        if (showConnectionFields) {
          OutlinedTextField(
            value = host,
            onValueChange = { host = it },
            singleLine = true,
            label = { Text("IP address or hostname") },
            colors = subtleOutlinedTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("host_address_input"),
          )
          OutlinedTextField(
            value = portText,
            onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
            singleLine = true,
            label = { Text("Port") },
            colors = subtleOutlinedTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("host_port_input"),
          )
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
            Modifier.fillMaxWidth()
              .clip(RoundedCornerShape(8.dp))
              .tvFocusRing(RoundedCornerShape(8.dp))
              .clickable { useGuest = !useGuest }
              .heightIn(min = 48.dp)
              .testTag("host_guest_toggle"),
        ) {
          Checkbox(checked = useGuest, onCheckedChange = { useGuest = it })
          Spacer(Modifier.width(8.dp))
          Text("Use guest authentication")
        }
        if (!useGuest) {
          OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            singleLine = true,
            label = { Text("Username") },
            colors = subtleOutlinedTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("host_username_input"),
          )
          OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            label = { Text("Password") },
            colors = subtleOutlinedTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("host_password_input"),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onConfirm(
            host.trim(),
            displayName.trim(),
            portText.toIntOrNull() ?: 445,
            useGuest,
            username.trim(),
            password,
          )
        },
        enabled = host.isNotBlank() && (useGuest || username.isNotBlank()),
        modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)).testTag("host_auth_confirm_button"),
      ) {
        Text(confirmLabel)
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
      ) {
        Text("Cancel")
      }
    },
  )
}
