package com.example.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.PlaylistSummary
import com.example.ui.components.tvFocusRing
import kotlinx.coroutines.delay

@Composable
fun PlaylistsPane(
  playlists: List<PlaylistSummary>,
  activePlaylistId: Long?,
  busyPlaylistActions: Map<Long, String> = emptyMap(),
  onSelectPlaylist: (Long) -> Unit,
  onManageFolders: (Long) -> Unit,
  onRescanPlaylist: (Long) -> Unit = {},
  onPrunePlaylist: (Long) -> Unit = {},
  onCreatePlaylist: (String) -> Unit,
  onRenamePlaylist: (Long, String) -> Unit,
  onDeletePlaylist: (Long) -> Unit,
  onBrowseNasClick: () -> Unit,
  focusFirstPlaylistTrigger: Int = 0,
  modifier: Modifier = Modifier,
) {
  var showCreateDialog by remember { mutableStateOf(false) }
  var renamingPlaylist by remember { mutableStateOf<PlaylistSummary?>(null) }
  var deletingPlaylist by remember { mutableStateOf<PlaylistSummary?>(null) }
  var pruningPlaylist by remember { mutableStateOf<PlaylistSummary?>(null) }
  val firstPlaylistFocusRequester = remember { FocusRequester() }
  val newPlaylistFocusRequester = remember { FocusRequester() }

  LaunchedEffect(focusFirstPlaylistTrigger, playlists.isNotEmpty()) {
    if (focusFirstPlaylistTrigger > 0) {
      delay(50L)
      if (playlists.isNotEmpty()) {
        runCatching { firstPlaylistFocusRequester.requestFocus() }
      } else {
        runCatching { newPlaylistFocusRequester.requestFocus() }
      }
    }
  }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val paneMaxWidth = maxWidth
    val isCompact = paneMaxWidth < 600.dp
    val screenPadding = if (isCompact) 16.dp else 24.dp
    Column(modifier = Modifier.fillMaxSize().padding(screenPadding)) {
      if (paneMaxWidth < 380.dp) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Column {
            Text(text = "Playlists", style = MaterialTheme.typography.headlineSmall)
            Text(
              text = "${playlists.size} saved ${if (playlists.size == 1) "playlist" else "playlists"}",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Button(
            onClick = { showCreateDialog = true },
            modifier =
              Modifier.heightIn(min = 48.dp)
                .focusRequester(newPlaylistFocusRequester)
                .onPreviewKeyEvent { ev ->
                  if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown && playlists.isNotEmpty()) {
                    runCatching { firstPlaylistFocusRequester.requestFocus() }.isSuccess
                  } else false
                }
                .tvFocusRing(RoundedCornerShape(24.dp))
                .testTag("new_playlist_button"),
          ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("New playlist", maxLines = 1)
          }
        }
      } else {
        Row(
          modifier = Modifier.fillMaxWidth().padding(bottom = if (isCompact) 16.dp else 20.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
              text = "Playlists",
              style = if (isCompact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
            )
            Text(
              text = "${playlists.size} saved ${if (playlists.size == 1) "playlist" else "playlists"}",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Button(
            onClick = { showCreateDialog = true },
            modifier =
              Modifier.heightIn(min = 48.dp)
                .focusRequester(newPlaylistFocusRequester)
                .onPreviewKeyEvent { ev ->
                  if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown && playlists.isNotEmpty()) {
                    runCatching { firstPlaylistFocusRequester.requestFocus() }.isSuccess
                  } else false
                }
                .tvFocusRing(RoundedCornerShape(24.dp))
                .testTag("new_playlist_button"),
          ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("New playlist", maxLines = 1)
          }
        }
      }

      if (playlists.isEmpty()) {
        Column(
          modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          Text(
            text = "No playlists created yet",
            style = MaterialTheme.typography.titleLarge,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
          )
          Text(
            text = "Open Files to add music from this device, USB drives, or network file shares.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp, bottom = 16.dp),
          )
          Button(
            onClick = onBrowseNasClick,
            modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
          ) {
            Text("Browse files")
          }
        }
      } else {
        val columns = if (paneMaxWidth >= 700.dp) 2 else 1
        LazyVerticalGrid(
          columns = GridCells.Fixed(columns),
          contentPadding = PaddingValues(bottom = 24.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
          horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          itemsIndexed(playlists, key = { _, item -> item.id }) { index, playlist ->
            val isActive = playlist.id == activePlaylistId
            val cardModifier =
              Modifier
                .then(if (index == 0) Modifier.focusRequester(firstPlaylistFocusRequester) else Modifier)
                .then(
                  if (index < columns) {
                    Modifier.onPreviewKeyEvent { ev ->
                      if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                        runCatching { newPlaylistFocusRequester.requestFocus() }.isSuccess
                      } else false
                    }
                  } else Modifier
                )
            PlaylistCard(
              playlist = playlist,
              isActive = isActive,
              busyLabel = busyPlaylistActions[playlist.id],
              onPlay = { onSelectPlaylist(playlist.id) },
              onManageFolders = { onManageFolders(playlist.id) },
              onRescan = { onRescanPlaylist(playlist.id) },
              onPrune = { pruningPlaylist = playlist },
              onRename = { renamingPlaylist = playlist },
              onDelete = { deletingPlaylist = playlist },
              modifier = cardModifier,
            )
          }
        }
      }
    }
  }

  if (showCreateDialog) {
    PlaylistNameDialog(
      title = "New playlist",
      initialName = "",
      confirmLabel = "Create",
      onDismiss = { showCreateDialog = false },
      onConfirm = { name ->
        showCreateDialog = false
        onCreatePlaylist(name)
      },
    )
  }

  renamingPlaylist?.let { target ->
    PlaylistNameDialog(
      title = "Rename playlist",
      initialName = target.name,
      confirmLabel = "Save",
      onDismiss = { renamingPlaylist = null },
      onConfirm = { newName ->
        renamingPlaylist = null
        onRenamePlaylist(target.id, newName)
      },
    )
  }

  deletingPlaylist?.let { target ->
    AlertDialog(
      onDismissRequest = { deletingPlaylist = null },
      title = { Text("Delete playlist?") },
      text = {
        Text("Remove \"${target.name}\" (${target.trackCount} tracks) from this device? Your music files will not be deleted.")
      },
      confirmButton = {
        TextButton(
          onClick = {
            deletingPlaylist = null
            onDeletePlaylist(target.id)
          },
          modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
        ) {
          Text("Delete", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(
          onClick = { deletingPlaylist = null },
          modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
        ) {
          Text("Cancel")
        }
      },
    )
  }

  pruningPlaylist?.let { target ->
    AlertDialog(
      onDismissRequest = { pruningPlaylist = null },
      title = { Text("Prune offline tracks?") },
      text = {
        Text(
          "Checks all tracks in \"${target.name}\" and deletes entries that are offline, missing, or time out. Your music files are never deleted."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            pruningPlaylist = null
            onPrunePlaylist(target.id)
          },
          modifier =
            Modifier.heightIn(min = 48.dp)
              .tvFocusRing(RoundedCornerShape(24.dp))
              .testTag("confirm_prune_playlist_button"),
        ) {
          Text("Prune", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(
          onClick = { pruningPlaylist = null },
          modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
        ) {
          Text("Cancel")
        }
      },
    )
  }
}

@Composable
private fun PlaylistCard(
  playlist: PlaylistSummary,
  isActive: Boolean,
  busyLabel: String?,
  onPlay: () -> Unit,
  onManageFolders: () -> Unit,
  onRescan: () -> Unit,
  onPrune: () -> Unit,
  onRename: () -> Unit,
  onDelete: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isBusy = busyLabel != null
  Card(
    onClick = onPlay,
    colors =
      CardDefaults.cardColors(
        containerColor =
          if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
          else MaterialTheme.colorScheme.surfaceContainerLow,
      ),
    modifier =
      modifier
        .fillMaxWidth()
        .tvFocusRing(RoundedCornerShape(12.dp))
        .testTag("playlist_card_${playlist.id}"),
  ) {
    Column(
      modifier = Modifier.padding(18.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = playlist.name,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = playlist.sourceLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Row {
          IconButton(
            onClick = onManageFolders,
            modifier = Modifier.tvFocusRing(RoundedCornerShape(24.dp)).testTag("manage_folders_${playlist.id}"),
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_folder_open),
              contentDescription = stringResource(R.string.action_manage_folders),
            )
          }
          IconButton(
            onClick = onRename,
            modifier = Modifier.tvFocusRing(RoundedCornerShape(24.dp)).testTag("rename_playlist_${playlist.id}"),
          ) {
            Icon(Icons.Outlined.Edit, contentDescription = "Rename playlist")
          }
          IconButton(
            onClick = onDelete,
            modifier = Modifier.tvFocusRing(RoundedCornerShape(24.dp)).testTag("delete_playlist_${playlist.id}"),
          ) {
            Icon(Icons.Outlined.Delete, contentDescription = "Delete playlist")
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          modifier = Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_shuffle),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
          )
          val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
          val trackLabel =
            remember(playlist.trackCount, playlist.duplicateCount, mutedColor) {
              buildAnnotatedString {
                append("${playlist.trackCount} ${if (playlist.trackCount == 1) "track" else "tracks"}")
                if (playlist.duplicateCount > 0) {
                  val dupNoun = if (playlist.duplicateCount == 1) "duplicate" else "duplicates"
                  withStyle(SpanStyle(color = mutedColor)) {
                    append(" (${playlist.duplicateCount} $dupNoun)")
                  }
                }
              }
            }
          Text(
            text = trackLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        if (isActive) {
          Spacer(Modifier.width(8.dp))
          Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.testTag("playlist_now_playing_${playlist.id}"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(16.dp),
              )
              Text(
                text = "Now playing",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
              )
            }
          }
        }
      }

      // Fixed 48.dp slot so the card height never jumps when switching between actions and progress.
      Box(
        modifier = Modifier.fillMaxWidth().height(48.dp),
        contentAlignment = Alignment.Center,
      ) {
        Crossfade(
          targetState = isBusy,
          animationSpec = tween(durationMillis = 180),
          label = "playlist_card_action_slot",
        ) { busy ->
          if (busy) {
            Box(
              modifier =
                Modifier
                  .fillMaxSize()
                  .clip(RoundedCornerShape(12.dp))
                  .testTag("playlist_busy_status_${playlist.id}"),
            ) {
              Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxSize(),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(12.dp),
                  modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                ) {
                  CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                  )
                  Text(
                    text = busyLabel.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
              LinearProgressIndicator(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                modifier =
                  Modifier.fillMaxWidth().height(2.dp).align(Alignment.BottomCenter),
              )
            }
          } else {
            Row(
              modifier = Modifier.fillMaxSize(),
              horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              TextButton(
                onClick = onRescan,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier =
                  Modifier.height(48.dp)
                    .tvFocusRing(RoundedCornerShape(24.dp))
                    .testTag("rescan_playlist_${playlist.id}"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.Refresh,
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Rescan", maxLines = 1)
              }
              TextButton(
                onClick = onPrune,
                enabled = playlist.trackCount > 0,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier =
                  Modifier.height(48.dp)
                    .tvFocusRing(RoundedCornerShape(24.dp))
                    .testTag("prune_playlist_${playlist.id}"),
              ) {
                Icon(
                  painter = painterResource(R.drawable.ic_prune),
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Prune", maxLines = 1)
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun PlaylistNameDialog(
  title: String,
  initialName: String,
  confirmLabel: String,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
) {
  var text by remember(initialName) { mutableStateOf(initialName) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        label = { Text("Playlist name") },
        modifier = Modifier.fillMaxWidth().testTag("playlist_name_input"),
      )
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(text) },
        enabled = text.isNotBlank(),
        modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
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
