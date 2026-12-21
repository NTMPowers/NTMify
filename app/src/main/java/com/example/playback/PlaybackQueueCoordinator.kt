package com.example.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.SessionCommand
import com.example.data.RepeatModePref
import com.example.data.SourceType
import com.example.data.TrackEntity
import java.io.File
import kotlin.math.min

object PlaybackCommands {
  const val ACTION_LOAD_QUEUE = "com.example.playback.LOAD_QUEUE"
  const val ACTION_SYNC_REORDERED = "com.example.playback.SYNC_REORDERED"
  const val ACTION_PLAY_INDEX = "com.example.playback.PLAY_INDEX"
  const val ACTION_REMOVE_TRACK = "com.example.playback.REMOVE_TRACK"
  const val ACTION_INSERT_TRACK = "com.example.playback.INSERT_TRACK"
  const val ACTION_SET_REPEAT_MODE = "com.example.playback.SET_REPEAT_MODE"
  const val ACTION_RESUME_AFTER_RECOVERY = "com.example.playback.RESUME_AFTER_RECOVERY"
  const val ACTION_STOP_ALL_UNAVAILABLE = "com.example.playback.STOP_ALL_UNAVAILABLE"
  const val ACTION_REMOVE_CURRENT_TRACK = "com.example.playback.REMOVE_CURRENT_TRACK"
  const val ACTION_CYCLE_PLAYLIST = "com.example.playback.CYCLE_PLAYLIST"
  const val ACTION_SKIP_NEXT = "com.example.playback.SKIP_NEXT"
  const val ACTION_SKIP_PREVIOUS = "com.example.playback.SKIP_PREVIOUS"

  const val ARG_START_INDEX = "start_index"
  const val ARG_PLAY_WHEN_READY = "play_when_ready"
  const val ARG_ANCHOR_TRACK_ID = "anchor_track_id"
  const val ARG_TRACK_ID = "track_id"
  const val ARG_REPEAT_MODE = "repeat_mode"

  val ALL_CUSTOM_COMMANDS =
    listOf(
      SessionCommand(ACTION_LOAD_QUEUE, Bundle.EMPTY),
      SessionCommand(ACTION_SYNC_REORDERED, Bundle.EMPTY),
      SessionCommand(ACTION_PLAY_INDEX, Bundle.EMPTY),
      SessionCommand(ACTION_REMOVE_TRACK, Bundle.EMPTY),
      SessionCommand(ACTION_INSERT_TRACK, Bundle.EMPTY),
      SessionCommand(ACTION_SET_REPEAT_MODE, Bundle.EMPTY),
      SessionCommand(ACTION_RESUME_AFTER_RECOVERY, Bundle.EMPTY),
      SessionCommand(ACTION_STOP_ALL_UNAVAILABLE, Bundle.EMPTY),
      SessionCommand(ACTION_REMOVE_CURRENT_TRACK, Bundle.EMPTY),
      SessionCommand(ACTION_CYCLE_PLAYLIST, Bundle.EMPTY),
      SessionCommand(ACTION_SKIP_NEXT, Bundle.EMPTY),
      SessionCommand(ACTION_SKIP_PREVIOUS, Bundle.EMPTY),
    )
}

data class RollingWindow(
  val items: List<TrackEntity>,
  val currentOffset: Int,
  val useNativeLoopAll: Boolean,
)

/**
 * In-process thread-safe queue coordinator shared between [com.example.ui.NtmifyViewModel],
 * [PlaybackController], and [NtmifyPlaybackService].
 *
 * Keeps multi-thousand-track mixed-source playlists in memory while feeding ExoPlayer only a
 * bounded rolling window of *available* [MediaItem]s so unavailable SMB shares or disconnected
 * USB drives are skipped instantaneously without blocking or crashing playback.
 */
class PlaybackQueueCoordinator(
  private val uriResolver: ((TrackEntity) -> Uri?)? = null,
) {

  companion object {
    const val WINDOW_PREV_COUNT = 2
    const val WINDOW_NEXT_COUNT = 12
    const val FULL_TIMELINE_THRESHOLD = 15
  }

  private val lock = Any()
  private var tracks: List<TrackEntity> = emptyList()
  private var currentIndex: Int = 0
  private var repeatMode: RepeatModePref = RepeatModePref.ALL
  private var unavailableKeys: Set<String> = emptySet()
  private var activePlaylistName: String = ""

  fun setPlaylistName(name: String) {
    synchronized(lock) {
      activePlaylistName = name.trim()
    }
  }

  fun getPlaylistName(): String = synchronized(lock) { activePlaylistName }

  fun setUnavailableSourceKeys(keys: Set<String>) {
    synchronized(lock) {
      unavailableKeys = keys.toSet()
    }
  }

  fun getUnavailableSourceKeys(): Set<String> = synchronized(lock) { unavailableKeys }

  fun isTrackAvailable(track: TrackEntity): Boolean =
    synchronized(lock) { track.availabilityKey !in unavailableKeys }

  fun hasAnyAvailableTrack(): Boolean =
    synchronized(lock) { tracks.any { it.availabilityKey !in unavailableKeys } }

  fun getTrackById(trackId: Long?): TrackEntity? =
    synchronized(lock) {
      if (trackId == null) null else tracks.firstOrNull { it.id == trackId }
    }

  fun setQueue(newTracks: List<TrackEntity>, startIndex: Int) {
    synchronized(lock) {
      tracks = newTracks.toList()
      if (tracks.isEmpty()) {
        currentIndex = 0
        return
      }
      val desired = startIndex.coerceIn(0, tracks.lastIndex)
      currentIndex = findNearestAvailableFromLocked(desired) ?: desired
    }
  }

  fun syncReordered(reorderedTracks: List<TrackEntity>, anchorTrackId: Long?) {
    synchronized(lock) {
      tracks = reorderedTracks.toList()
      if (tracks.isEmpty()) {
        currentIndex = 0
        return
      }
      val desired =
        if (anchorTrackId != null) {
          tracks.indexOfFirst { it.id == anchorTrackId }.takeIf { it >= 0 } ?: 0
        } else {
          0
        }
      currentIndex = findNearestAvailableFromLocked(desired) ?: desired
    }
  }

  fun setCurrentIndex(index: Int): TrackEntity? {
    synchronized(lock) {
      if (tracks.isEmpty()) return null
      currentIndex = index.coerceIn(0, tracks.lastIndex)
      return tracks[currentIndex]
    }
  }

  fun advanceToNextAvailable(afterTrackId: Long? = null): TrackEntity? {
    synchronized(lock) {
      val total = tracks.size
      if (total == 0) return null
      val startIdx =
        if (afterTrackId != null) {
          tracks.indexOfFirst { it.id == afterTrackId }.takeIf { it >= 0 } ?: currentIndex
        } else {
          currentIndex
        }
      for (offset in 1..total) {
        val candidateIdx =
          if (repeatMode == RepeatModePref.ALL) {
            (startIdx + offset) % total
          } else {
            val next = startIdx + offset
            if (next >= total) return null
            next
          }
        val candidate = tracks[candidateIdx]
        if (candidate.availabilityKey !in unavailableKeys) {
          currentIndex = candidateIdx
          return candidate
        }
      }
      return null
    }
  }

  fun onTrackTransition(mediaId: Long?): Boolean {
    synchronized(lock) {
      if (mediaId == null || tracks.isEmpty()) return false
      val idx = tracks.indexOfFirst { it.id == mediaId }
      if (idx >= 0) {
        currentIndex = idx
        return true
      }
      return false
    }
  }

  fun setRepeatMode(mode: RepeatModePref) {
    synchronized(lock) { repeatMode = mode }
  }

  fun getRepeatMode(): RepeatModePref = synchronized(lock) { repeatMode }

  fun getSize(): Int = synchronized(lock) { tracks.size }

  fun getAvailableCount(): Int =
    synchronized(lock) { tracks.count { it.availabilityKey !in unavailableKeys } }

  fun getCurrentTrackId(): Long? =
    synchronized(lock) { tracks.getOrNull(currentIndex)?.id }

  fun getCurrentTrack(): TrackEntity? =
    synchronized(lock) { tracks.getOrNull(currentIndex) }

  fun getQueueSnapshot(): List<TrackEntity> =
    synchronized(lock) { tracks.toList() }

  /**
   * Returns the queue ordered starting from the currently playing track so Android Auto's
   * Now playing queue view always lands on and follows the active track without requiring
   * manual scrolling past already-played songs.
   */
  fun getQueueFromCurrent(): List<TrackEntity> =
    synchronized(lock) {
      if (tracks.isEmpty()) return emptyList()
      val safeIdx = currentIndex.coerceIn(0, tracks.lastIndex)
      if (repeatMode == RepeatModePref.ALL) {
        tracks.subList(safeIdx, tracks.size) + tracks.subList(0, safeIdx)
      } else {
        tracks.subList(safeIdx, tracks.size).toList()
      }
    }

  fun removeTrack(trackId: Long): Int? {
    synchronized(lock) {
      val idx = tracks.indexOfFirst { it.id == trackId }
      if (idx < 0) return null
      val mutable = tracks.toMutableList()
      mutable.removeAt(idx)
      tracks = mutable
      if (tracks.isEmpty()) {
        currentIndex = 0
      } else if (idx < currentIndex) {
        currentIndex--
      } else if (currentIndex >= tracks.size) {
        currentIndex = tracks.lastIndex
      }
      return idx
    }
  }

  fun insertTrack(index: Int, track: TrackEntity) {
    synchronized(lock) {
      val mutable = tracks.toMutableList()
      val safeIdx = index.coerceIn(0, mutable.size)
      mutable.add(safeIdx, track)
      tracks = mutable
      if (mutable.size > 1 && safeIdx <= currentIndex) {
        currentIndex++
      }
    }
  }

  fun resolveUri(track: TrackEntity): Uri? = uriResolver?.invoke(track)

  fun buildRollingWindow(): RollingWindow {
    synchronized(lock) {
      val available = tracks.filter { it.availabilityKey !in unavailableKeys }
      val total = available.size
      if (total == 0) {
        return RollingWindow(emptyList(), 0, useNativeLoopAll = false)
      }

      val activeTrack = tracks.getOrNull(currentIndex)
      val cur =
        if (activeTrack != null) {
          available.indexOfFirst { it.id == activeTrack.id }.takeIf { it >= 0 } ?: 0
        } else {
          0
        }
      // Keep currentIndex synced with the actual active playable track
      tracks.indexOfFirst { it.id == available[cur].id }.takeIf { it >= 0 }?.let {
        currentIndex = it
      }

      if (total <= FULL_TIMELINE_THRESHOLD) {
        return RollingWindow(
          items = available,
          currentOffset = cur,
          useNativeLoopAll = (repeatMode == RepeatModePref.ALL),
        )
      }

      val window = ArrayList<TrackEntity>(WINDOW_PREV_COUNT + 1 + WINDOW_NEXT_COUNT)

      val prevIndices =
        if (repeatMode == RepeatModePref.ALL) {
          (WINDOW_PREV_COUNT downTo 1).map { offset -> (cur - offset + total) % total }
        } else {
          ((cur - WINDOW_PREV_COUNT).coerceAtLeast(0) until cur).toList()
        }

      prevIndices.forEach { window.add(available[it]) }
      val currentOffset = window.size
      window.add(available[cur])

      val nextCount = min(WINDOW_NEXT_COUNT, total - 1 - prevIndices.size)
      if (repeatMode == RepeatModePref.ALL) {
        for (offset in 1..nextCount) {
          window.add(available[(cur + offset) % total])
        }
      } else {
        val end = min(total - 1, cur + nextCount)
        for (idx in (cur + 1)..end) {
          window.add(available[idx])
        }
      }

      return RollingWindow(
        items = window,
        currentOffset = currentOffset,
        useNativeLoopAll = false,
      )
    }
  }

  fun getSmallQueueSlices(anchorTrackId: Long): Pair<List<TrackEntity>, List<TrackEntity>>? {
    synchronized(lock) {
      val available = tracks.filter { it.availabilityKey !in unavailableKeys }
      if (available.size > FULL_TIMELINE_THRESHOLD) return null
      val idx = available.indexOfFirst { it.id == anchorTrackId }
      if (idx < 0) return null
      return available.subList(0, idx).toList() to available.subList(idx + 1, available.size).toList()
    }
  }

  fun nextAfterTrackId(lastTrackId: Long?): TrackEntity? {
    synchronized(lock) {
      val available = tracks.filter { it.availabilityKey !in unavailableKeys }
      val total = available.size
      if (total <= FULL_TIMELINE_THRESHOLD || lastTrackId == null) return null
      val idx = available.indexOfFirst { it.id == lastTrackId }
      if (idx < 0) return null
      return when {
        idx + 1 < total -> available[idx + 1]
        repeatMode == RepeatModePref.ALL -> available[0]
        else -> null
      }
    }
  }

  fun previousBeforeTrackId(firstTrackId: Long?): TrackEntity? {
    synchronized(lock) {
      val available = tracks.filter { it.availabilityKey !in unavailableKeys }
      val total = available.size
      if (total <= FULL_TIMELINE_THRESHOLD || firstTrackId == null) return null
      val idx = available.indexOfFirst { it.id == firstTrackId }
      if (idx < 0) return null
      return when {
        idx - 1 >= 0 -> available[idx - 1]
        repeatMode == RepeatModePref.ALL -> available[total - 1]
        else -> null
      }
    }
  }

  private fun findNearestAvailableFromLocked(startIdx: Int): Int? {
    if (tracks.isEmpty()) return null
    for (offset in tracks.indices) {
      val idx = (startIdx + offset) % tracks.size
      if (tracks[idx].availabilityKey !in unavailableKeys) {
        return idx
      }
    }
    return null
  }
}

/**
 * Builds a compact [MediaItem] without embedding raw bitmap byte arrays so Binder IPC
 * transactions stay tiny (< 1 KB) and never cause [android.os.TransactionTooLargeException].
 *
 * Also appends `?fallback=<host>` to SMB URIs when a ZeroConfig fallback hostname exists,
 * and allows dynamic USB/local URI re-resolution via [uriResolver].
 */
fun TrackEntity.toLightweightMediaItem(
  uriResolver: ((TrackEntity) -> Uri?)? = null,
  playlistName: String = "",
): MediaItem {
  val cleanPlaylist = playlistName.trim()
  val displayArtist =
    if (cleanPlaylist.isNotBlank()) {
      listOfNotNull(artist.takeIf { it.isNotBlank() }, cleanPlaylist).joinToString(" • ")
    } else {
      artist
    }
  val displayAlbum =
    if (cleanPlaylist.isNotBlank()) {
      if (album.isNotBlank()) "$album • $cleanPlaylist" else cleanPlaylist
    } else {
      album
    }
  val metadataBuilder =
    MediaMetadata.Builder()
      .setTitle(title)
      .setArtist(displayArtist)
      .setAlbumTitle(displayAlbum)
      .apply {
        if (cleanPlaylist.isNotBlank()) setSubtitle(cleanPlaylist)
      }

  if (!artworkPath.isNullOrBlank()) {
    metadataBuilder.setArtworkUri(Uri.fromFile(File(artworkPath)))
  }

  val baseUri: Uri =
    uriResolver?.invoke(this)
      ?: run {
        val parsed = Uri.parse(smbUri)
        if (parsedSourceType == SourceType.SMB && fallbackHost.isNotBlank() && parsed.getQueryParameter("fallback").isNullOrBlank()) {
          parsed.buildUpon().appendQueryParameter("fallback", fallbackHost).build()
        } else {
          parsed
        }
      }

  val finalUri =
    if (parsedSourceType == SourceType.SMB && fallbackHost.isNotBlank() && baseUri.getQueryParameter("fallback").isNullOrBlank()) {
      baseUri.buildUpon().appendQueryParameter("fallback", fallbackHost).build()
    } else {
      baseUri
    }

  return MediaItem.Builder()
    .setMediaId(id.toString())
    .setUri(finalUri)
    .setMediaMetadata(metadataBuilder.build())
    .build()
}
