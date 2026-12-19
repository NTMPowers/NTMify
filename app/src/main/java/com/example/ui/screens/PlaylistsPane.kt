package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.PlaylistSummary
import com.example.ui.components.tvFocusRing

@Composable
fun PlaylistsPane(
  playlists: List<PlaylistSummary>,
  activePlaylistId: Long?,
  onSelectPlaylist: (Long) -> Unit,
  onManageFolders: (Long) -> Unit,
  onCreatePlaylist: (String) -> Unit,
  onRenamePlaylist: (Long, String) -> Unit,
  onDeletePlaylist: (Long) -> Unit,
  onBrowseNasClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var showCreateDialog by remember { mutableStateOf(false) }
  var renamingPlaylist by remember { mutableStateOf<PlaylistSummary?>(null) }
  var deletingPlaylist by remember { mutableStateOf<PlaylistSummary?>(null) }

  Column(modifier = modifier.fillMaxSize().padding(24.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "Playlists",
          style = MaterialTheme.typography.headlineMedium,
        )
        Text(
          text = "${playlists.size} saved ${if (playlists.size == 1) "playlist" else "playlists"}",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
          onClick = onBrowseNasClick,
          modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
        ) {
          Icon(painterResource(R.drawable.ic_folder_open), contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text("Browse files")
        }
        Button(
          onClick = { showCreateDialog = true },
          modifier =
            Modifier.heightIn(min = 48.dp)
              .tvFocusRing(RoundedCornerShape(24.dp))
              .testTag("new_playlist_button"),
        ) {
          Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text("New playlist")
        }
      }
    }

    if (playlists.isEmpty()) {
      Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Text(
          text = "No playlists created yet",
          style = MaterialTheme.typography.titleLarge,
        )
        Text(
          text = "Open Files to add music from this device, USB drives, or network file shares.",
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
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
      BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columns = if (maxWidth >= 700.dp) 2 else 1
        LazyVerticalGrid(
          columns = GridCells.Fixed(columns),
          contentPadding = PaddingValues(bottom = 24.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
          horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          items(playlists, key = { it.id }) { playlist ->
            val isActive = playlist.id == activePlaylistId
            PlaylistCard(
              playlist = playlist,
              isActive = isActive,
              onPlay = { onSelectPlaylist(playlist.id) },
              onManageFolders = { onManageFolders(playlist.id) },
              onRename = { renamingPlaylist = playlist },
              onDelete = { deletingPlaylist = playlist },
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
}

@Composable
private fun PlaylistCard(
  playlist: PlaylistSummary,
  isActive: Boolean,
  onPlay: () -> Unit,
  onManageFolders: () -> Unit,
  onRename: () -> Unit,
  onDelete: () -> Unit,
) {
  Card(
    onClick = onPlay,
    colors =
      CardDefaults.cardColors(
        containerColor =
          if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
          else MaterialTheme.colorScheme.surfaceContainerLow,
      ),
    modifier =
      Modifier.fillMaxWidth()
        .tvFocusRing(RoundedCornerShape(12.dp))
        .testTag("playlist_card_${playlist.id}"),
  ) {
    Column(
      modifier = Modifier.padding(18.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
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
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_shuffle),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "${playlist.trackCount} ${if (playlist.trackCount == 1) "track" else "tracks"}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        FilledTonalButton(
          onClick = onPlay,
          modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(RoundedCornerShape(24.dp)),
        ) {
          Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(if (isActive) "Now playing" else "Play")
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
