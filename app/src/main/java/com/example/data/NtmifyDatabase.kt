package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {

  @Query(
    """
    SELECT p.id, p.name, p.sourceLabel, p.isRandomMode, p.createdAt, p.lastScannedAt,
           COUNT(t.id) AS trackCount,
           (SELECT COUNT(*) FROM excluded_tracks e WHERE e.playlistId = p.id AND e.reason = 'duplicate') AS duplicateCount
    FROM playlists p
    LEFT JOIN tracks t ON p.id = t.playlistId
    GROUP BY p.id
    ORDER BY p.createdAt DESC
    """
  )
  fun observePlaylists(): Flow<List<PlaylistSummary>>

  @Query(
    """
    SELECT p.id, p.name, p.sourceLabel, p.isRandomMode, p.createdAt, p.lastScannedAt,
           COUNT(t.id) AS trackCount,
           (SELECT COUNT(*) FROM excluded_tracks e WHERE e.playlistId = p.id AND e.reason = 'duplicate') AS duplicateCount
    FROM playlists p
    LEFT JOIN tracks t ON p.id = t.playlistId
    GROUP BY p.id
    ORDER BY p.createdAt DESC
    """
  )
  suspend fun getPlaylistsOnce(): List<PlaylistSummary>

  @Query(
    """
    SELECT * FROM tracks
    WHERE title LIKE '%' || :query || '%'
       OR artist LIKE '%' || :query || '%'
       OR album LIKE '%' || :query || '%'
    ORDER BY title COLLATE NOCASE ASC
    LIMIT 100
    """
  )
  suspend fun searchTracks(query: String): List<TrackEntity>

  @Query("SELECT * FROM playlists WHERE id = :playlistId")
  fun observePlaylist(playlistId: Long): Flow<PlaylistEntity?>

  @Query("SELECT * FROM playlists WHERE id = :playlistId")
  suspend fun getPlaylist(playlistId: Long): PlaylistEntity?

  @Query("SELECT * FROM tracks WHERE playlistId = :playlistId ORDER BY playOrder ASC")
  fun observeTracks(playlistId: Long): Flow<List<TrackEntity>>

  @Query("SELECT * FROM tracks WHERE playlistId = :playlistId ORDER BY playOrder ASC")
  suspend fun getTracks(playlistId: Long): List<TrackEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertPlaylist(playlist: PlaylistEntity): Long

  @Query("UPDATE playlists SET name = :newName WHERE id = :playlistId")
  suspend fun renamePlaylist(playlistId: Long, newName: String)

  @Query("UPDATE playlists SET sourceLabel = :sourceLabel WHERE id = :playlistId")
  suspend fun updatePlaylistSourceLabel(playlistId: Long, sourceLabel: String)

  @Query("UPDATE playlists SET isRandomMode = :isRandom WHERE id = :playlistId")
  suspend fun setPlaylistRandomMode(playlistId: Long, isRandom: Boolean)

  @Query("UPDATE playlists SET lastScannedAt = :timestamp WHERE id = :playlistId")
  suspend fun updatePlaylistLastScannedAt(playlistId: Long, timestamp: Long)

  @Query("DELETE FROM playlists WHERE id = :playlistId")
  suspend fun deletePlaylist(playlistId: Long)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertTracks(tracks: List<TrackEntity>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertTrack(track: TrackEntity): Long

  @Update
  suspend fun updateTracks(tracks: List<TrackEntity>)

  @Query("UPDATE tracks SET playOrder = :playOrder WHERE id = :id")
  suspend fun updatePlayOrder(id: Long, playOrder: Int)

  @Transaction
  suspend fun updatePlayOrders(orders: List<Pair<Long, Int>>) {
    for ((id, order) in orders) {
      updatePlayOrder(id, order)
    }
  }

  @Query("UPDATE tracks SET lyricsPath = :lyricsPath WHERE id = :trackId")
  suspend fun updateTrackLyricsPath(trackId: Long, lyricsPath: String?)

  @Query("DELETE FROM tracks WHERE id = :trackId")
  suspend fun deleteTrackById(trackId: Long)

  @Query("DELETE FROM tracks WHERE id IN (:trackIds)")
  suspend fun deleteTracksByIds(trackIds: List<Long>)

  @Query("DELETE FROM tracks WHERE playlistId = :playlistId AND sourceFolderKey = :folderKey")
  suspend fun deleteTracksByFolderKey(playlistId: Long, folderKey: String)

  @Query("SELECT DISTINCT artworkPath FROM tracks WHERE artworkPath IS NOT NULL AND artworkPath != ''")
  suspend fun getAllReferencedArtworkPaths(): List<String>

  @Query("UPDATE tracks SET playOrder = playOrder + 1 WHERE playlistId = :playlistId AND playOrder >= :fromOrder")
  suspend fun shiftPlayOrderUpFrom(playlistId: Long, fromOrder: Int)

  @Query("UPDATE tracks SET playOrder = playOrder - 1 WHERE playlistId = :playlistId AND playOrder > :removedOrder")
  suspend fun shiftPlayOrderDownAfter(playlistId: Long, removedOrder: Int)

  @Transaction
  suspend fun removeTrackAndReindex(track: TrackEntity) {
    deleteTrackById(track.id)
    shiftPlayOrderDownAfter(track.playlistId, track.playOrder)
  }

  @Transaction
  suspend fun restoreTrackAtOrder(track: TrackEntity): Long {
    shiftPlayOrderUpFrom(track.playlistId, track.playOrder)
    return insertTrack(track.copy(id = 0L))
  }

  // Remembered sources (folders & single files) per playlist
  @Query("SELECT * FROM playlist_folders WHERE playlistId = :playlistId ORDER BY addedAt ASC")
  fun observePlaylistFolders(playlistId: Long): Flow<List<PlaylistFolderEntity>>

  @Query("SELECT * FROM playlist_folders WHERE playlistId = :playlistId ORDER BY addedAt ASC")
  suspend fun getPlaylistFolders(playlistId: Long): List<PlaylistFolderEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertPlaylistFolders(folders: List<PlaylistFolderEntity>)

  @Query("DELETE FROM playlist_folders WHERE playlistId = :playlistId AND folderKey = :folderKey")
  suspend fun deletePlaylistFolderByKey(playlistId: Long, folderKey: String)

  // Excluded tracks (remembered manual removals per playlist so rescans don't re-add them)
  @Query("SELECT trackKey FROM excluded_tracks WHERE playlistId = :playlistId")
  suspend fun getExcludedTrackKeys(playlistId: Long): List<String>

  @Query("SELECT trackKey FROM excluded_tracks WHERE playlistId = :playlistId AND reason = 'legacy'")
  suspend fun getLegacyExcludedTrackKeys(playlistId: Long): List<String>

  @Query("UPDATE excluded_tracks SET reason = :reason WHERE playlistId = :playlistId AND trackKey = :trackKey")
  suspend fun updateExcludedTrackReason(playlistId: Long, trackKey: String, reason: String)

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertExcludedTrack(excluded: ExcludedTrackEntity)

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertExcludedTracks(excluded: List<ExcludedTrackEntity>)

  @Query("DELETE FROM excluded_tracks WHERE playlistId = :playlistId AND trackKey = :trackKey")
  suspend fun deleteExcludedTrack(playlistId: Long, trackKey: String)

  @Query("SELECT * FROM saved_hosts ORDER BY lastConnectedAt DESC")
  fun observeSavedHosts(): Flow<List<SavedHostEntity>>

  @Query("SELECT * FROM saved_hosts")
  suspend fun getSavedHostsOnce(): List<SavedHostEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertSavedHost(host: SavedHostEntity)

  @Query("DELETE FROM saved_hosts WHERE hostAddress = :hostAddress")
  suspend fun deleteSavedHost(hostAddress: String)
}

@Database(
  entities = [
    PlaylistEntity::class,
    PlaylistFolderEntity::class,
    TrackEntity::class,
    ExcludedTrackEntity::class,
    SavedHostEntity::class,
  ],
  version = 5,
  exportSchema = false,
)
abstract class NtmifyDatabase : RoomDatabase() {
  abstract fun playlistDao(): PlaylistDao

  companion object {
    @Volatile private var instance: NtmifyDatabase? = null

    val MIGRATION_1_2 =
      object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `playlist_folders` (
              `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `playlistId` INTEGER NOT NULL,
              `host` TEXT NOT NULL,
              `displayName` TEXT NOT NULL,
              `port` INTEGER NOT NULL,
              `shareName` TEXT NOT NULL,
              `relativePath` TEXT NOT NULL,
              `folderKey` TEXT NOT NULL,
              `label` TEXT NOT NULL,
              `addedAt` INTEGER NOT NULL,
              FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
          )
          db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_playlist_folders_playlistId` ON `playlist_folders` (`playlistId`)"
          )
          db.execSQL(
            "ALTER TABLE `tracks` ADD COLUMN `sourceFolderKey` TEXT NOT NULL DEFAULT ''"
          )
          db.execSQL(
            "ALTER TABLE `tracks` ADD COLUMN `lyricsPath` TEXT"
          )
        }
      }

    val MIGRATION_2_3 =
      object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            "ALTER TABLE `tracks` ADD COLUMN `sourceType` TEXT NOT NULL DEFAULT 'SMB'"
          )
          db.execSQL(
            "ALTER TABLE `tracks` ADD COLUMN `sourceId` TEXT NOT NULL DEFAULT ''"
          )
          db.execSQL(
            "ALTER TABLE `tracks` ADD COLUMN `fallbackHost` TEXT NOT NULL DEFAULT ''"
          )
          db.execSQL(
            "ALTER TABLE `tracks` ADD COLUMN `isSingleFile` INTEGER NOT NULL DEFAULT 0"
          )
          db.execSQL(
            "ALTER TABLE `playlist_folders` ADD COLUMN `sourceType` TEXT NOT NULL DEFAULT 'SMB'"
          )
          db.execSQL(
            "ALTER TABLE `playlist_folders` ADD COLUMN `sourceId` TEXT NOT NULL DEFAULT ''"
          )
          db.execSQL(
            "ALTER TABLE `playlist_folders` ADD COLUMN `fallbackHost` TEXT NOT NULL DEFAULT ''"
          )
          db.execSQL(
            "ALTER TABLE `playlist_folders` ADD COLUMN `isSingleFile` INTEGER NOT NULL DEFAULT 0"
          )
          db.execSQL(
            "ALTER TABLE `saved_hosts` ADD COLUMN `fallbackHost` TEXT NOT NULL DEFAULT ''"
          )
        }
      }

    val MIGRATION_3_4 =
      object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            "ALTER TABLE `playlists` ADD COLUMN `lastScannedAt` INTEGER NOT NULL DEFAULT 0"
          )
          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `excluded_tracks` (
              `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `playlistId` INTEGER NOT NULL,
              `trackKey` TEXT NOT NULL,
              `excludedAt` INTEGER NOT NULL,
              FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
          )
          db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_excluded_tracks_playlistId` ON `excluded_tracks` (`playlistId`)"
          )
          db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_excluded_tracks_playlistId_trackKey` ON `excluded_tracks` (`playlistId`, `trackKey`)"
          )
        }
      }

    val MIGRATION_4_5 =
      object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            "ALTER TABLE `excluded_tracks` ADD COLUMN `reason` TEXT NOT NULL DEFAULT 'legacy'"
          )
        }
      }

    fun getInstance(context: Context): NtmifyDatabase {
      return instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(
              context.applicationContext,
              NtmifyDatabase::class.java,
              "ntmify_music.db",
            )
              .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
              .build()
              .also { instance = it }
        }
    }
  }
}
