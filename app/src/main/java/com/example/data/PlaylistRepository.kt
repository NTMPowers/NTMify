package com.example.data

import com.example.smb.FolderScanTarget
import com.example.smb.ScannedTrackCandidate
import com.example.smb.TrackDeduplicator
import java.io.File
import kotlinx.coroutines.flow.Flow

data class CreatedPlaylistReport(
  val playlistId: Long,
  val tracksAdded: Int,
  val duplicatesSkipped: Int,
)

data class DiffRescanApplyReport(
  val tracksAdded: Int,
  val tracksRemoved: Int,
  val tracksUpdated: Int = 0,
  val updatedQueue: List<TrackEntity>,
)

data class PruneApplyReport(
  val tracksRemoved: Int,
  val updatedQueue: List<TrackEntity>,
)

class PlaylistRepository(
  private val dao: PlaylistDao,
  private val artworkDir: File? = null,
) {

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
    droppedDuplicateKeys: Set<String> = emptySet(),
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
    if (droppedDuplicateKeys.isNotEmpty()) {
      dao.insertExcludedTracks(
        droppedDuplicateKeys.map {
          ExcludedTrackEntity(
            playlistId = playlistId,
            trackKey = it,
            reason = ExcludedTrackEntity.REASON_DUPLICATE,
          )
        }
      )
    }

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
    droppedDuplicateKeys: Set<String> = emptySet(),
  ): CreatedPlaylistReport {
    val playlist = dao.getPlaylist(playlistId)
      ?: error("Playlist not found")
    val existing = dao.getTracks(playlistId)

    val existingKeys = existing.mapTo(HashSet()) { TrackDeduplicator.buildDedupeKey(it) }
    val excludedDuplicateKeys = droppedDuplicateKeys.toMutableSet()

    var extraDuplicates = 0
    val filtered =
      scannedTracks.filter { candidate ->
        val key = TrackDeduplicator.buildDedupeKey(candidate)
        if (key in existingKeys) {
          extraDuplicates++
          excludedDuplicateKeys.add(buildTrackFileKey(candidate))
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

    if (excludedDuplicateKeys.isNotEmpty()) {
      dao.insertExcludedTracks(
        excludedDuplicateKeys.map {
          ExcludedTrackEntity(
            playlistId = playlistId,
            trackKey = it,
            reason = ExcludedTrackEntity.REASON_DUPLICATE,
          )
        }
      )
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
    if (removedFolderKeys.isNotEmpty()) {
      cleanupOrphanedArtwork()
    }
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
    cleanupOrphanedArtwork()
  }

  suspend fun cleanupOrphanedArtwork() {
    val dir = artworkDir ?: return
    if (!dir.exists() || !dir.isDirectory) return
    val referencedPaths = dao.getAllReferencedArtworkPaths().toHashSet()
    runCatching {
      dir.listFiles()?.forEach { file ->
        if (file.isFile && file.absolutePath !in referencedPaths) {
          file.delete()
        }
      }
    }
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
    dao.insertExcludedTrack(
      ExcludedTrackEntity(
        playlistId = track.playlistId,
        trackKey = buildTrackFileKey(track),
        reason = ExcludedTrackEntity.REASON_MANUAL,
      )
    )
  }

  suspend fun restoreTrack(track: TrackEntity): Long {
    dao.deleteExcludedTrack(track.playlistId, buildTrackFileKey(track))
    return dao.restoreTrackAtOrder(track)
  }

  suspend fun getExcludedTrackKeys(playlistId: Long): Set<String> =
    dao.getExcludedTrackKeys(playlistId).toHashSet()

  suspend fun getLegacyExcludedTrackKeys(playlistId: Long): Set<String> =
    dao.getLegacyExcludedTrackKeys(playlistId).toHashSet()

  suspend fun markPlaylistScanned(playlistId: Long, timestamp: Long = System.currentTimeMillis()) {
    dao.updatePlaylistLastScannedAt(playlistId, timestamp)
  }

  /**
   * Applies a directory-listing diff scan result safely:
   * - skips excluded tracks and duplicates already in the playlist
   * - removes confirmed missing tracks (except [activeTrackId] if currently playing)
   * - inserts newly discovered tracks randomly into the unplayed tail after [activeTrackId]
   *   so playback order and current track position never jump
   */
  suspend fun applyDiffRescan(
    playlistId: Long,
    newCandidates: List<ScannedTrackCandidate>,
    updatedCandidates: List<ScannedTrackCandidate> = emptyList(),
    missingTrackIds: Set<Long>,
    activeTrackId: Long?,
    skippedDuplicateKeys: Set<String> = emptySet(),
    confirmedManualExcludedKeys: Set<String> = emptySet(),
    scannedAt: Long = System.currentTimeMillis(),
  ): DiffRescanApplyReport {
    val playlist = dao.getPlaylist(playlistId)
      ?: return DiffRescanApplyReport(0, 0, 0, emptyList())
    val existing = dao.getTracks(playlistId)
    val excludedKeys = dao.getExcludedTrackKeys(playlistId).toHashSet()
    val legacyKeys = dao.getLegacyExcludedTrackKeys(playlistId).toHashSet()

    val safeMissingIds =
      missingTrackIds
        .filter { id -> id != activeTrackId }
        .toHashSet()
    val surviving = existing.filter { it.id !in safeMissingIds }

    val updatedByFileKey = updatedCandidates.associateBy { buildTrackFileKey(it) }
    val refreshedEntities = mutableListOf<TrackEntity>()
    if (updatedByFileKey.isNotEmpty()) {
      for (track in surviving) {
        val fresh = updatedByFileKey[buildTrackFileKey(track)] ?: continue
        val next =
          track.copy(
            smbUri = fresh.smbUri,
            fileName = fresh.fileName,
            title = fresh.title,
            artist = fresh.artist,
            album = fresh.album,
            hasTagTitle = fresh.hasTagTitle,
            hasTagArtist = fresh.hasTagArtist,
            durationMs = fresh.durationMs,
            fileSizeBytes = fresh.fileSizeBytes,
            artworkPath = fresh.artworkPath,
            lyricsPath = null,
            fallbackHost = fresh.fallbackHost,
          )
        if (next != track) {
          refreshedEntities.add(next)
        }
      }
      if (refreshedEntities.isNotEmpty()) {
        refreshedEntities.chunked(200).forEach { chunk -> dao.updateTracks(chunk) }
      }
    }

    val existingFileKeys = surviving.mapTo(HashSet()) { buildTrackFileKey(it) }
    val existingDedupeKeys = surviving.mapTo(HashSet()) { TrackDeduplicator.buildDedupeKey(it) }
    val newlyExcludedDuplicateKeys = skippedDuplicateKeys.toMutableSet()

    val filteredNew =
      newCandidates.filter { candidate ->
        val fileKey = buildTrackFileKey(candidate)
        if (fileKey in excludedKeys || fileKey in existingFileKeys) return@filter false
        val dedupeKey = TrackDeduplicator.buildDedupeKey(candidate)
        if (dedupeKey in existingDedupeKeys) {
          newlyExcludedDuplicateKeys.add(fileKey)
          return@filter false
        }
        existingFileKeys.add(fileKey)
        existingDedupeKeys.add(dedupeKey)
        true
      }

    if (newlyExcludedDuplicateKeys.isNotEmpty()) {
      val toInsert = newlyExcludedDuplicateKeys.filter { it !in excludedKeys }
      if (toInsert.isNotEmpty()) {
        dao.insertExcludedTracks(
          toInsert.map {
            ExcludedTrackEntity(
              playlistId = playlistId,
              trackKey = it,
              reason = ExcludedTrackEntity.REASON_DUPLICATE,
            )
          }
        )
      }
      val toUpgrade = newlyExcludedDuplicateKeys.filter { it in legacyKeys }
      for (key in toUpgrade) {
        dao.updateExcludedTrackReason(playlistId, key, ExcludedTrackEntity.REASON_DUPLICATE)
      }
    }

    if (confirmedManualExcludedKeys.isNotEmpty()) {
      for (key in confirmedManualExcludedKeys) {
        if (key in legacyKeys && key !in newlyExcludedDuplicateKeys) {
          dao.updateExcludedTrackReason(playlistId, key, ExcludedTrackEntity.REASON_MANUAL)
        }
      }
    }

    val actuallyRemovedIds = existing.filter { it.id in safeMissingIds }.map { it.id }
    if (actuallyRemovedIds.isNotEmpty()) {
      actuallyRemovedIds.chunked(400).forEach { chunk -> dao.deleteTracksByIds(chunk) }
    }

    var addedCount = 0
    if (filteredNew.isNotEmpty()) {
      val startOriginal = (surviving.maxOfOrNull { it.originalOrder } ?: -1) + 1
      val startPlay = (surviving.maxOfOrNull { it.playOrder } ?: -1) + 1
      val newEntities =
        filteredNew.mapIndexed { offset, c ->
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
      dao.insertTracks(newEntities)
      addedCount = newEntities.size
    }

    val updatedQueue =
      if (addedCount > 0 || actuallyRemovedIds.isNotEmpty() || refreshedEntities.isNotEmpty()) {
        val currentTracks = dao.getTracks(playlistId)
        if (addedCount > 0 || actuallyRemovedIds.isNotEmpty()) {
          val newlyInsertedIds =
            if (addedCount > 0) {
              val survivingIdSet = surviving.mapTo(HashSet()) { it.id }
              currentTracks.filter { it.id !in survivingIdSet }.mapTo(HashSet()) { it.id }
            } else emptySet()

          val reordered =
            if (playlist.isRandomMode && newlyInsertedIds.isNotEmpty()) {
              val anchorIdx =
                activeTrackId?.let { id -> currentTracks.indexOfFirst { it.id == id } } ?: -1
              val splitAt = if (anchorIdx >= 0) anchorIdx + 1 else 0
              val playedAndActive = currentTracks.take(splitAt).filter { it.id !in newlyInsertedIds }
              val existingTail = currentTracks.drop(splitAt).filter { it.id !in newlyInsertedIds }
              val newTracks = currentTracks.filter { it.id in newlyInsertedIds }
              val mixedTail = (existingTail + newTracks).shuffled()
              (playedAndActive + mixedTail).mapIndexed { idx, t -> t.copy(playOrder = idx) }
            } else {
              currentTracks.mapIndexed { idx, t -> t.copy(playOrder = idx) }
            }
          dao.updatePlayOrders(reordered.map { it.id to it.playOrder })
          reordered
        } else {
          currentTracks
        }
      } else {
        existing
      }

    if (actuallyRemovedIds.isNotEmpty() || refreshedEntities.isNotEmpty()) {
      cleanupOrphanedArtwork()
    }

    dao.updatePlaylistLastScannedAt(playlistId, scannedAt)
    return DiffRescanApplyReport(
      tracksAdded = addedCount,
      tracksRemoved = actuallyRemovedIds.size,
      tracksUpdated = refreshedEntities.size,
      updatedQueue = updatedQueue,
    )
  }

  /**
   * Permanently removes offline/missing/timed-out tracks from a playlist without adding them
   * to the exclusion list (so if a source ever returns later, a rescan can pick them up again).
   */
  suspend fun pruneTracks(playlistId: Long, unavailableTrackIds: Set<Long>): PruneApplyReport {
    val existing = dao.getTracks(playlistId)
    val toRemove = existing.filter { it.id in unavailableTrackIds }.map { it.id }
    if (toRemove.isEmpty()) {
      return PruneApplyReport(tracksRemoved = 0, updatedQueue = existing)
    }
    toRemove.chunked(400).forEach { chunk -> dao.deleteTracksByIds(chunk) }
    cleanupOrphanedArtwork()
    val remaining = dao.getTracks(playlistId).mapIndexed { idx, t -> t.copy(playOrder = idx) }
    if (remaining.isNotEmpty()) {
      dao.updatePlayOrders(remaining.map { it.id to it.playOrder })
    }
    return PruneApplyReport(
      tracksRemoved = toRemove.size,
      updatedQueue = remaining,
    )
  }

  suspend fun upsertSavedHost(host: SavedHostEntity) {
    dao.upsertSavedHost(host)
  }

  suspend fun deleteSavedHost(hostAddress: String) {
    dao.deleteSavedHost(hostAddress)
  }

  suspend fun getSavedHostsOnce(): List<SavedHostEntity> = dao.getSavedHostsOnce()

  private fun defaultSourceId(type: SourceType, host: String, port: Int): String =
    when (type) {
      SourceType.LOCAL -> "primary"
      SourceType.USB -> host.uppercase()
      SourceType.SMB -> "$host:$port".lowercase()
    }

  companion object {
    fun buildTrackFileKey(track: TrackEntity): String =
      buildFileKey(
        sourceType = track.parsedSourceType,
        sourceId = track.sourceId.ifBlank {
          when (track.parsedSourceType) {
            SourceType.LOCAL -> "primary"
            SourceType.USB -> track.host
            SourceType.SMB -> "${track.host}:${track.port}"
          }
        },
        host = track.host,
        port = track.port,
        shareName = track.shareName,
        relativePath = track.relativePath,
      )

    fun buildTrackFileKey(candidate: ScannedTrackCandidate): String =
      buildFileKey(
        sourceType = candidate.sourceType,
        sourceId = candidate.sourceId.ifBlank {
          when (candidate.sourceType) {
            SourceType.LOCAL -> "primary"
            SourceType.USB -> candidate.host
            SourceType.SMB -> "${candidate.host}:${candidate.port}"
          }
        },
        host = candidate.host,
        port = candidate.port,
        shareName = candidate.shareName,
        relativePath = candidate.relativePath,
      )

    fun buildFileKey(
      sourceType: SourceType,
      sourceId: String,
      host: String,
      port: Int,
      shareName: String,
      relativePath: String,
    ): String {
      val normRel = relativePath.replace('\\', '/').trim('/').lowercase()
      val normShare = shareName.replace('\\', '/').trim('/').lowercase()
      val normHost = host.trim().lowercase()
      val normSourceId = sourceId.trim().lowercase()
      return "${sourceType.name}|$normSourceId|$normHost|$port|$normShare|$normRel"
    }
  }
}
