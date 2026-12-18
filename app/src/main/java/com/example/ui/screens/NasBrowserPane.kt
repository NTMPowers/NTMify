package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.PlaylistSummary
import com.example.smb.FolderScanTarget
import com.example.smb.SmbRepository
import com.example.ui.NasBrowserState

@Composable
fun NasBrowserPane(
  nasState: NasBrowserState,
  playlists: List<PlaylistSummary>,
  suggestedPlaylistName: String,
  currentFolderKey: String?,
  onRescanLan: () -> Unit,
  onConnectHost: (host: String, displayName: String, port: Int, useGuest: Boolean, user: String, pass: String) -> Unit,
  onOpenShare: (String) -> Unit,
  onOpenFolder: (String) -> Unit,
  onNavigateToBreadcrumb: (Int) -> Unit,
  onNavigateUp: () -> Boolean,
  onSelectTargetPlaylist: (Long?) -> Unit,
  onToggleFolderSelection: (relativePath: String, displaySegment: String) -> Unit,
  onToggleCurrentFolderSelection: () -> Unit,
  onRemoveSelectedFolder: (String) -> Unit,
  onApplyNewPlaylist: (String) -> Unit,
  onSyncExistingPlaylist: (Long) -> Unit,
  onCancelScan: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var showManualConnectDialog by remember { mutableStateOf(false) }
  var showCreatePlaylistDialog by remember { mutableStateOf(false) }

  BackHandler(enabled = nasState.selectedHost != null) {
    onNavigateUp()
  }

  Column(modifier = modifier.fillMaxSize().padding(24.dp)) {
    // Header
    Row(
      modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f),
      ) {
        if (nasState.selectedHost != null) {
          IconButton(onClick = { onNavigateUp() }, modifier = Modifier.testTag("nas_back_button")) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
          }
        }
        Column {
          Text(
            text = nasState.selectedHost?.displayName ?: "NAS Servers (ZeroConfig)",
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text =
              when {
                nasState.selectedHost == null -> "Automatic mDNS discovery • Check folders across any locations"
                nasState.selectedShare == null -> "Select an SMB share on ${nasState.selectedHost.hostAddress}"
                else -> "Check any folders (even across shares/servers), then create or update playlist"
              },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (nasState.selectedHost == null) {
          OutlinedButton(
            onClick = onRescanLan,
            modifier = Modifier.heightIn(min = 48.dp).testTag("rescan_lan_button"),
          ) {
            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_rescan))
          }
          FilledTonalButton(
            onClick = { showManualConnectDialog = true },
            modifier = Modifier.heightIn(min = 48.dp).testTag("manual_host_button"),
          ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_manual_host))
          }
        }
      }
    }

    // Target Playlist & Apply Bar (visible whenever folders are checked, editing a playlist, or inside a share)
    val selectedList = nasState.selectedFolders.values.toList()
    val targetPlaylist = playlists.firstOrNull { it.id == nasState.targetPlaylistId }
    if (nasState.selectedShare != null || selectedList.isNotEmpty() || targetPlaylist != null) {
      TargetPlaylistActionBar(
        playlists = playlists,
        targetPlaylist = targetPlaylist,
        selectedFolders = selectedList,
        canCreateOrSync =
          !nasState.isScanning &&
            (targetPlaylist != null || selectedList.isNotEmpty() || nasState.selectedShare != null),
        isScanning = nasState.isScanning,
        onSelectTargetPlaylist = onSelectTargetPlaylist,
        onRemoveSelectedFolder = onRemoveSelectedFolder,
        onCreateClick = { showCreatePlaylistDialog = true },
        onSyncClick = {
          val id = targetPlaylist?.id ?: return@TargetPlaylistActionBar
          onSyncExistingPlaylist(id)
        },
      )
    }

    // Active Scan Progress Card
    if (nasState.isScanning) {
      val progress = nasState.scanProgress
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text =
                if (progress?.isFinalizing == true) "Deduplicating & randomizing playlist…"
                else "Scanning folders (${progress?.audioFilesFound ?: 0} audio files found)…",
              style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = onCancelScan, modifier = Modifier.heightIn(min = 48.dp)) {
              Text("Cancel")
            }
          }
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          if (!progress?.currentFolder.isNullOrBlank()) {
            Text(
              text = progress?.currentFolder ?: "",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }

    // Error Notice
    if (nasState.errorMessage != null) {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
      ) {
        Text(
          text = nasState.errorMessage,
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onErrorContainer,
          modifier = Modifier.padding(14.dp),
        )
      }
    }

    // Content Area: 1) Host list, 2) Share list, or 3) Folder browser
    when {
      nasState.selectedHost == null -> {
        HostDiscoveryList(
          nasState = nasState,
          onSelectHost = { host, name, port, guest, user, pass ->
            onConnectHost(host, name, port, guest, user, pass)
          },
        )
      }

      nasState.selectedShare == null -> {
        if (nasState.isLoadingEntries) {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp))
        }
        LazyColumn(
          contentPadding = PaddingValues(vertical = 6.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(nasState.shares) { shareName ->
            Surface(
              onClick = { onOpenShare(shareName) },
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.surfaceContainerLow,
              modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
              ) {
                Icon(painterResource(R.drawable.ic_storage), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(shareName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
              }
            }
          }
        }
      }

      else -> {
        val currentChecked = currentFolderKey != null && currentFolderKey in nasState.selectedFolders
        // Breadcrumbs + Include Current Folder Checkbox
        Row(
          modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            TextButton(
              onClick = { onNavigateToBreadcrumb(-1) },
              modifier = Modifier.heightIn(min = 48.dp),
            ) {
              Text(nasState.selectedShare)
            }
            nasState.breadcrumbs.forEachIndexed { idx, segment ->
              Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(18.dp))
              TextButton(
                onClick = { onNavigateToBreadcrumb(idx) },
                modifier = Modifier.heightIn(min = 48.dp),
              ) {
                Text(segment)
              }
            }
          }

          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
              Modifier.clip(RoundedCornerShape(10.dp))
                .clickable { onToggleCurrentFolderSelection() }
                .heightIn(min = 48.dp)
                .padding(end = 10.dp)
                .testTag("include_current_folder_toggle"),
          ) {
            Checkbox(
              checked = currentChecked,
              onCheckedChange = { onToggleCurrentFolderSelection() },
            )
            Text(
              text = "Include this folder",
              style = MaterialTheme.typography.labelLarge,
            )
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        if (nasState.isLoadingEntries) {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        val host = nasState.selectedHost
        val share = nasState.selectedShare

        LazyColumn(
          contentPadding = PaddingValues(vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
          modifier = Modifier.fillMaxSize(),
        ) {
          items(nasState.entries, key = { it.relativePath }) { entry ->
            val entryKey =
              if (entry.isDirectory) {
                SmbRepository.buildFolderKey(host.hostAddress, host.port, share, entry.relativePath)
              } else {
                ""
              }
            val isChecked = entry.isDirectory && entryKey in nasState.selectedFolders

            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .clip(RoundedCornerShape(10.dp))
                  .clickable(enabled = entry.isDirectory) { onOpenFolder(entry.name) }
                  .heightIn(min = 52.dp)
                  .padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              if (entry.isDirectory) {
                Checkbox(
                  checked = isChecked,
                  onCheckedChange = { onToggleFolderSelection(entry.relativePath, entry.name) },
                  modifier = Modifier.testTag("folder_checkbox_${entry.name}"),
                )
              } else {
                Spacer(Modifier.width(48.dp))
              }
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
    }
  }

  if (showCreatePlaylistDialog) {
    PlaylistNameDialog(
      title = "Create Randomized Playlist",
      initialName = suggestedPlaylistName,
      confirmLabel = "Scan & Create",
      onDismiss = { showCreatePlaylistDialog = false },
      onConfirm = { name ->
        showCreatePlaylistDialog = false
        onApplyNewPlaylist(name)
      },
    )
  }

  if (showManualConnectDialog) {
    ManualHostDialog(
      onDismiss = { showManualConnectDialog = false },
      onConnect = { host, port, useGuest, user, pass ->
        showManualConnectDialog = false
        onConnectHost(host, host, port, useGuest, user, pass)
      },
    )
  }
}

@Composable
private fun TargetPlaylistActionBar(
  playlists: List<PlaylistSummary>,
  targetPlaylist: PlaylistSummary?,
  selectedFolders: List<FolderScanTarget>,
  canCreateOrSync: Boolean,
  isScanning: Boolean,
  onSelectTargetPlaylist: (Long?) -> Unit,
  onRemoveSelectedFolder: (String) -> Unit,
  onCreateClick: () -> Unit,
  onSyncClick: () -> Unit,
) {
  var targetMenuExpanded by remember { mutableStateOf(false) }

  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Box {
          OutlinedButton(
            onClick = { targetMenuExpanded = true },
            enabled = !isScanning,
            modifier = Modifier.heightIn(min = 48.dp).testTag("nas_target_playlist_button"),
          ) {
            Text(
              text =
                if (targetPlaylist == null) "Target: New Playlist"
                else "Editing: ${targetPlaylist.name}",
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Choose target playlist")
          }

          DropdownMenu(
            expanded = targetMenuExpanded,
            onDismissRequest = { targetMenuExpanded = false },
          ) {
            DropdownMenuItem(
              text = { Text("New Playlist") },
              onClick = {
                targetMenuExpanded = false
                onSelectTargetPlaylist(null)
              },
            )
            playlists.forEach { playlist ->
              DropdownMenuItem(
                text = { Text("Update \"${playlist.name}\"") },
                onClick = {
                  targetMenuExpanded = false
                  onSelectTargetPlaylist(playlist.id)
                },
              )
            }
          }
        }

        if (targetPlaylist == null) {
          val countLabel =
            if (selectedFolders.isNotEmpty()) " (${selectedFolders.size})"
            else ""
          Button(
            onClick = onCreateClick,
            enabled = canCreateOrSync,
            modifier = Modifier.heightIn(min = 48.dp).testTag("scan_folder_button"),
          ) {
            Icon(painterResource(R.drawable.ic_playlist_add), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_scan_folder) + countLabel)
          }
        } else {
          Button(
            onClick = onSyncClick,
            enabled = canCreateOrSync,
            modifier = Modifier.heightIn(min = 48.dp).testTag("sync_playlist_folders_button"),
          ) {
            Icon(painterResource(R.drawable.ic_playlist_add), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Save Folders (${selectedFolders.size})")
          }
        }
      }

      if (selectedFolders.isNotEmpty()) {
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          selectedFolders.forEach { folder ->
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 12.dp, end = 2.dp),
              ) {
                Text(
                  text = folder.label,
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                  maxLines = 1,
                )
                IconButton(
                  onClick = { onRemoveSelectedFolder(folder.folderKey) },
                  modifier = Modifier.testTag("remove_folder_chip_${folder.folderKey}"),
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
  onSelectHost: (host: String, displayName: String, port: Int, useGuest: Boolean, user: String, pass: String) -> Unit,
) {
  LazyColumn(
    contentPadding = PaddingValues(vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    modifier = Modifier.fillMaxSize(),
  ) {
    if (nasState.discoveredHosts.isNotEmpty()) {
      item {
        Text(
          text = "Discovered on LAN",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(bottom = 4.dp),
        )
      }
      items(nasState.discoveredHosts, key = { "mdns_${it.serviceName}_${it.hostAddress}" }) { host ->
        HostRowCard(
          title = host.serviceName,
          subtitle = "${host.hostAddress}:${host.port} • Guest authentication",
          onClick = { onSelectHost(host.hostAddress, host.serviceName, host.port, true, "", "") },
        )
      }
    } else {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
      item {
        Text(
          text = "Recent Servers",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        )
      }
      items(nasState.savedHosts, key = { "saved_${it.hostAddress}" }) { saved ->
        HostRowCard(
          title = saved.displayName,
          subtitle =
            "${saved.hostAddress}:${saved.port} • " +
              if (saved.useGuest) "Guest" else saved.username,
          onClick = {
            onSelectHost(
              saved.hostAddress,
              saved.displayName,
              saved.port,
              saved.useGuest,
              saved.username,
              saved.password,
            )
          },
        )
      }
    }
  }
}

@Composable
private fun HostRowCard(
  title: String,
  subtitle: String,
  onClick: () -> Unit,
) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Icon(painterResource(R.drawable.ic_dns), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      Column(modifier = Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
    }
  }
}

@Composable
private fun ManualHostDialog(
  onDismiss: () -> Unit,
  onConnect: (host: String, port: Int, useGuest: Boolean, user: String, pass: String) -> Unit,
) {
  var host by remember { mutableStateOf("") }
  var portText by remember { mutableStateOf("445") }
  var useGuest by remember { mutableStateOf(true) }
  var username by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Connect to SMB Server") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = host,
          onValueChange = { host = it },
          singleLine = true,
          label = { Text("Host IP or hostname (e.g. truenas.local)") },
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = portText,
          onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
          singleLine = true,
          label = { Text("Port") },
          modifier = Modifier.fillMaxWidth(),
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
            Modifier.fillMaxWidth()
              .clickable { useGuest = !useGuest }
              .heightIn(min = 48.dp),
        ) {
          Checkbox(checked = useGuest, onCheckedChange = { useGuest = it })
          Spacer(Modifier.width(8.dp))
          Text("Use Guest authentication")
        }
        if (!useGuest) {
          OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            singleLine = true,
            label = { Text("Username") },
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            label = { Text("Password") },
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onConnect(host.trim(), portText.toIntOrNull() ?: 445, useGuest, username.trim(), password) },
        enabled = host.isNotBlank(),
        modifier = Modifier.heightIn(min = 48.dp),
      ) {
        Text("Connect")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
        Text("Cancel")
      }
    },
  )
}
