package com.example.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class SourceType {
  SMB,
  LOCAL,
  USB;

  companion object {
    fun fromString(raw: String?): SourceType =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SMB
  }
}

@Entity(tableName = "playlists")
data class PlaylistEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val name: String,
  val sourceLabel: String,
  val isRandomMode: Boolean = true,
  val createdAt: Long = System.currentTimeMillis(),
  val lastScannedAt: Long = 0L,
)

@Entity(
  tableName = "playlist_folders",
  foreignKeys = [
    ForeignKey(
      entity = PlaylistEntity::class,
      parentColumns = ["id"],
      childColumns = ["playlistId"],
      onDelete = ForeignKey.CASCADE,
    )
  ],
  indices = [Index(value = ["playlistId"])],
)
data class PlaylistFolderEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val playlistId: Long,
  val host: String,
  val displayName: String,
  val port: Int,
  val shareName: String,
  val relativePath: String,
  val folderKey: String,
  val label: String,
  val addedAt: Long = System.currentTimeMillis(),
  val sourceType: String = SourceType.SMB.name,
  val sourceId: String = "",
  val fallbackHost: String = "",
  val isSingleFile: Boolean = false,
)

@Entity(
  tableName = "tracks",
  foreignKeys = [
    ForeignKey(
      entity = PlaylistEntity::class,
      parentColumns = ["id"],
      childColumns = ["playlistId"],
      onDelete = ForeignKey.CASCADE,
    )
  ],
  indices = [Index(value = ["playlistId", "playOrder"])],
)
data class TrackEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val playlistId: Long,
  val smbUri: String,
  val host: String,
  val port: Int,
  val shareName: String,
  val relativePath: String,
  val fileName: String,
  val title: String,
  val artist: String,
  val album: String,
  val hasTagTitle: Boolean,
  val hasTagArtist: Boolean,
  val durationMs: Long,
  val fileSizeBytes: Long,
  val artworkPath: String?,
  val originalOrder: Int,
  val playOrder: Int,
  val sourceFolderKey: String = "",
  val lyricsPath: String? = null,
  val sourceType: String = SourceType.SMB.name,
  val sourceId: String = "",
  val fallbackHost: String = "",
  val isSingleFile: Boolean = false,
) {
  val parsedSourceType: SourceType
    get() = SourceType.fromString(sourceType)

  val availabilityKey: String
    get() =
      when (parsedSourceType) {
        SourceType.LOCAL -> "local:primary"
        SourceType.USB -> "usb:${sourceId.ifBlank { host }.uppercase()}"
        SourceType.SMB -> "smb:${sourceId.ifBlank { "$host:$port" }.lowercase()}"
      }
}

@Entity(tableName = "saved_hosts")
data class SavedHostEntity(
  @PrimaryKey val hostAddress: String,
  val displayName: String,
  val port: Int = 445,
  val useGuest: Boolean = true,
  val username: String = "",
  val password: String = "",
  val lastConnectedAt: Long = System.currentTimeMillis(),
  val fallbackHost: String = "",
)

@Entity(
  tableName = "excluded_tracks",
  foreignKeys = [
    ForeignKey(
      entity = PlaylistEntity::class,
      parentColumns = ["id"],
      childColumns = ["playlistId"],
      onDelete = ForeignKey.CASCADE,
    )
  ],
  indices = [
    Index(value = ["playlistId"]),
    Index(value = ["playlistId", "trackKey"], unique = true),
  ],
)
data class ExcludedTrackEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val playlistId: Long,
  val trackKey: String,
  val excludedAt: Long = System.currentTimeMillis(),
  val reason: String = REASON_MANUAL,
) {
  companion object {
    const val REASON_MANUAL = "manual"
    const val REASON_DUPLICATE = "duplicate"
    const val REASON_LEGACY = "legacy"
  }
}

data class PlaylistSummary(
  val id: Long,
  val name: String,
  val sourceLabel: String,
  val isRandomMode: Boolean,
  val createdAt: Long,
  val trackCount: Int,
  val lastScannedAt: Long = 0L,
  val duplicateCount: Int = 0,
)
