package com.example.data

import com.example.smb.FolderScanTarget
import com.example.smb.ScannedTrackCandidate
import com.example.smb.TrackDeduplicator
import kotlinx.coroutines.flow.Flow

data class CreatedPlaylistReport(
  val playlistId: Long,
  val tracksAdded: Int,
  val duplicatesSkipped: Int,
)

class PlaylistRepository(private val dao: PlaylistDao) {

  val playlists: Flow<List<PlaylistSummary>> = dao.observePlaylists()
  val savedHosts: Flow<List<SavedHostEntity>> = dao.observeSavedHosts()

  fun observePlaylist(playlistId: Long): Flow<PlaylistEntity?> = dao.observePlaylist(playlistId)

  fun observeTracks(playlistId: Long): Flow<List<TrackEntity>> = dao.observeTracks(playlistId)

  fun observePlaylistFolders(playlistId: Long): Flow<List<PlaylistFolderEntity>> =
    dao.observePlaylistFolders(playlistId)

  suspend fun getPlaylistFoldersOnce(playlistId: Long): List<PlaylistFolderEntity> =
    dao.getPlaylistFolders(playlistId)

  suspend fun getPlaylistsOnce(): List<PlaylistSummary> = dao.getPlaylistsOnce()

  suspend fun getPlaylistOnce(playlistId: Long): PlaylistEntity? = dao.getPlaylist(playlistId)

  suspend fun getTracksOnce(playlistId: Long): List<TrackEntity> = dao.getTracks(playlistId)

  suspend fun searchTracks(query: String): List<TrackEntity> = dao.searchTracks(query)

  suspend fun updateTrackLyricsPath(trackId: Long, lyricsPath: String?) {
    dao.updateTrackLyricsPath(trackId, lyricsPath)
  }

  suspend fun createPlaylistFromScan(
    name: String,
    sourceLabel: String,
    scannedTracks: List<ScannedTrackCandidate>,
    duplicatesSkipped: Int,
    folders: List<FolderScanTarget> = emptyList(),
  ): CreatedPlaylistReport {
    val playlistId =
      dao.insertPlaylist(
        PlaylistEntity(
          name = name.trim().ifBlank { "NTMify" },
          sourceLabel = sourceLabel,
          isRandomMode = true,
        )
      )

    if (folders.isNotEmpty()) {
      dao.insertPlaylistFolders(
        folders.map { target ->
          PlaylistFolderEntity(
            playlistId = playlistId,
            host = target.host,
            displayName = target.displayName,
            port = target.port,
            shareName = target.shareName,
            relativePath = target.relativePath,
            folderKey = target.folderKey,
            label = target.label,
            sourceType = target.sourceType.name,
            sourceId = target.sourceId,
            fallbackHost = target.fallbackHost,
            isSingleFile = target.isSingleFile,
          )
        }
      )
    }

    val initialEntities =
      scannedTracks.mapIndexed { index, c ->
        TrackEntity(
          playlistId = playlistId,
          smbUri = c.smbUri,
          host = c.host,
          port = c.port,
          shareName = c.shareName,
          relativePath = c.relativePath,
          fileName = c.fileName,
          title = c.title,
          artist = c.artist,
          album = c.album,
          hasTagTitle = c.hasTagTitle,
          hasTagArtist = c.hasTagArtist,
          durationMs = c.durationMs,
          fileSizeBytes = c.fileSizeBytes,
          artworkPath = c.artworkPath,
          originalOrder = index,
          playOrder = index,
          sourceFolderKey = c.sourceFolderKey,
          lyricsPath = c.lyricsPath,
          sourceType = c.sourceType.name,
          sourceId = c.sourceId.ifBlank { defaultSourceId(c.sourceType, c.host, c.port) },
          fallbackHost = c.fallbackHost,
          isSingleFile = c.isSingleFile,
        )
      }

    val shuffled = QueueRandomizer.shuffleAll(initialEntities)
    dao.insertTracks(shuffled)

    return CreatedPlaylistReport(
      playlistId = playlistId,
      tracksAdded = shuffled.size,
      duplicatesSkipped = duplicatesSkipped,
    )
  }

  suspend fun appendScanToPlaylist(
    playlistId: Long,
    scannedTracks: List<ScannedTrackCandidate>,
    scanDuplicatesSkipped: Int,
    addedFolders: List<FolderScanTarget> = emptyList(),
  ): CreatedPlaylistReport {
    val playlist = dao.getPlaylist(playlistId)
      ?: error("Playlist not found")
    val existing = dao.getTracks(playlistId)

    val existingKeys =
      existing.mapTo(HashSet()) { track ->
        TrackDeduplicator.buildDedupeKey(
          ScannedTrackCandidate(
            smbUri = track.smbUri,
            host = track.host,
            port = track.port,
            shareName = track.shareName,
            relativePath = track.relativePath,
            fileName = track.fileName,
            title = track.title,
            artist = track.artist,
            album = track.album,
            hasTagTitle = track.hasTagTitle,
            hasTagArtist = track.hasTagArtist,
            durationMs = track.durationMs,
            fileSizeBytes = track.fileSizeBytes,
            artworkPath = track.artworkPath,
            sourceFolderKey = track.sourceFolderKey,
            lyricsPath = track.lyricsPath,
            sourceType = track.parsedSourceType,
            sourceId = track.sourceId,
            fallbackHost = track.fallbackHost,
            isSingleFile = track.isSingleFile,
          )
        )
      }

    var extraDuplicates = 0
    val filtered =
      scannedTracks.filter { candidate ->
        val key = TrackDeduplicator.buildDedupeKey(candidate)
        if (key in existingKeys) {
          extraDuplicates++
          false
        } else {
          existingKeys.add(key)
          true
        }
      }

    if (addedFolders.isNotEmpty()) {
      val currentFolders = dao.getPlaylistFolders(playlistId)
      val existingFolderKeys = currentFolders.mapTo(HashSet()) { it.folderKey }
      val newFolderEntities =
        addedFolders
          .filter { it.folderKey !in existingFolderKeys }
          .map { target ->
            PlaylistFolderEntity(
              playlistId = playlistId,
              host = target.host,
              displayName = target.displayName,
              port = target.port,
              shareName = target.shareName,
              relativePath = target.relativePath,
              folderKey = target.folderKey,
              label = target.label,
              sourceType = target.sourceType.name,
              sourceId = target.sourceId,
              fallbackHost = target.fallbackHost,
              isSingleFile = target.isSingleFile,
            )
          }
      if (newFolderEntities.isNotEmpty()) {
        dao.insertPlaylistFolders(newFolderEntities)
        val totalSources = currentFolders.size + newFolderEntities.size
        dao.updatePlaylistSourceLabel(
          playlistId,
          if (totalSources == 1) newFolderEntities.first().label else "$totalSources sources",
        )
      }
    }

    val startOriginal = (existing.maxOfOrNull { it.originalOrder } ?: -1) + 1
    val startPlay = (existing.maxOfOrNull { it.playOrder } ?: -1) + 1
    val newEntities =
      filtered.mapIndexed { offset, c ->
        TrackEntity(
          playlistId = playlistId,
          smbUri = c.smbUri,
          host = c.host,
          port = c.port,
          shareName = c.shareName,
          relativePath = c.relativePath,
          fileName = c.fileName,
          title = c.title,
          artist = c.artist,
          album = c.album,
          hasTagTitle = c.hasTagTitle,
          hasTagArtist = c.hasTagArtist,
          durationMs = c.durationMs,
          fileSizeBytes = c.fileSizeBytes,
          artworkPath = c.artworkPath,
          originalOrder = startOriginal + offset,
          playOrder = startPlay + offset,
          sourceFolderKey = c.sourceFolderKey,
          lyricsPath = c.lyricsPath,
          sourceType = c.sourceType.name,
          sourceId = c.sourceId.ifBlank { defaultSourceId(c.sourceType, c.host, c.port) },
          fallbackHost = c.fallbackHost,
          isSingleFile = c.isSingleFile,
        )
      }

    if (newEntities.isNotEmpty()) {
      dao.insertTracks(newEntities)
      if (playlist.isRandomMode) {
        val all = dao.getTracks(playlistId)
        val shuffled = QueueRandomizer.shuffleAll(all)
        dao.updatePlayOrders(shuffled.map { it.id to it.playOrder })
      }
    }

    return CreatedPlaylistReport(
      playlistId = playlistId,
      tracksAdded = newEntities.size,
      duplicatesSkipped = scanDuplicatesSkipped + extraDuplicates,
    )
  }

  suspend fun removeFoldersFromPlaylist(playlistId: Long, removedFolderKeys: List<String>) {
    for (folderKey in removedFolderKeys) {
      dao.deleteTracksByFolderKey(playlistId, folderKey)
      dao.deletePlaylistFolderByKey(playlistId, folderKey)
    }
    val remainingFolders = dao.getPlaylistFolders(playlistId)
    val label =
      when (remainingFolders.size) {
        0 -> "Custom"
        1 -> remainingFolders.first().label
        else -> "${remainingFolders.size} sources"
      }
    dao.updatePlaylistSourceLabel(playlistId, label)
  }

  suspend fun createEmptyPlaylist(name: String): Long {
    return dao.insertPlaylist(
      PlaylistEntity(
        name = name.trim().ifBlank { "Untitled playlist" },
        sourceLabel = "Custom",
        isRandomMode = true,
      )
    )
  }

  suspend fun renamePlaylist(playlistId: Long, newName: String) {
    val clean = newName.trim()
    if (clean.isNotEmpty()) {
      dao.renamePlaylist(playlistId, clean)
    }
  }

  suspend fun deletePlaylist(playlistId: Long) {
    dao.deletePlaylist(playlistId)
  }

  suspend fun rerandomizePlaylist(playlistId: Long, activeTrackId: Long?): List<TrackEntity> {
    val tracks = dao.getTracks(playlistId)
    val shuffled = QueueRandomizer.rerandomize(tracks, anchorTrackId = activeTrackId)
    dao.setPlaylistRandomMode(playlistId, true)
    dao.updatePlayOrders(shuffled.map { it.id to it.playOrder })
    return shuffled
  }

  /**
   * Freshly randomizes the entire playlist when playback of the playlist starts.
   * Respects the playlist's mode only when explicitly turned off; otherwise always shuffles.
   */
  suspend fun randomizeOnPlaylistStart(playlistId: Long): List<TrackEntity> {
    val tracks = dao.getTracks(playlistId)
    if (tracks.isEmpty()) return emptyList()
    val shuffled = QueueRandomizer.shuffleAll(tracks)
    dao.setPlaylistRandomMode(playlistId, true)
    dao.updatePlayOrders(shuffled.map { it.id to it.playOrder })
    return shuffled
  }

  suspend fun toggleRandomMode(playlistId: Long, activeTrackId: Long?): List<TrackEntity> {
    val playlist = dao.getPlaylist(playlistId) ?: return emptyList()
    val tracks = dao.getTracks(playlistId)
    val nextRandom = !playlist.isRandomMode
    dao.setPlaylistRandomMode(playlistId, nextRandom)
    val reordered =
      if (nextRandom) {
        QueueRandomizer.rerandomize(tracks, anchorTrackId = activeTrackId)
      } else {
        QueueRandomizer.sequentialOrder(tracks)
      }
    dao.updatePlayOrders(reordered.map { it.id to it.playOrder })
    return reordered
  }

  suspend fun removeTrack(track: TrackEntity) {
    dao.removeTrackAndReindex(track)
  }

  suspend fun restoreTrack(track: TrackEntity): Long {
    return dao.restoreTrackAtOrder(track)
  }

  suspend fun upsertSavedHost(host: SavedHostEntity) {
    dao.upsertSavedHost(host)
  }

  suspend fun getSavedHostsOnce(): List<SavedHostEntity> = dao.getSavedHostsOnce()

  private fun defaultSourceId(type: SourceType, host: String, port: Int): String =
    when (type) {
      SourceType.LOCAL -> "primary"
      SourceType.USB -> host.uppercase()
      SourceType.SMB -> "$host:$port".lowercase()
    }
}
