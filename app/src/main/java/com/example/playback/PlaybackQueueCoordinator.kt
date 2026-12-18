package com.example.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.SessionCommand
import com.example.data.RepeatModePref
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
 * Keeps multi-thousand-track playlists in memory while feeding [androidx.media3.exoplayer.ExoPlayer]
 * only a small rolling window of lightweight [MediaItem]s (avoiding Binder IPC crashes and
 * keeping track transitions instantaneous).
 */
class PlaybackQueueCoordinator {

  companion object {
    const val WINDOW_PREV_COUNT = 2
    const val WINDOW_NEXT_COUNT = 12
    const val FULL_TIMELINE_THRESHOLD = 15
  }

  private val lock = Any()
  private var tracks: List<TrackEntity> = emptyList()
  private var currentIndex: Int = 0
  private var repeatMode: RepeatModePref = RepeatModePref.ALL

  fun setQueue(newTracks: List<TrackEntity>, startIndex: Int) {
    synchronized(lock) {
      tracks = newTracks.toList()
      currentIndex =
        if (tracks.isEmpty()) 0 else startIndex.coerceIn(0, tracks.lastIndex)
    }
  }

  fun syncReordered(reorderedTracks: List<TrackEntity>, anchorTrackId: Long?) {
    synchronized(lock) {
      tracks = reorderedTracks.toList()
      currentIndex =
        if (tracks.isEmpty()) {
          0
        } else if (anchorTrackId != null) {
          tracks.indexOfFirst { it.id == anchorTrackId }.takeIf { it >= 0 } ?: 0
        } else {
          0
        }
    }
  }

  fun setCurrentIndex(index: Int): TrackEntity? {
    synchronized(lock) {
      if (tracks.isEmpty()) return null
      currentIndex = index.coerceIn(0, tracks.lastIndex)
      return tracks[currentIndex]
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

  fun getCurrentTrackId(): Long? =
    synchronized(lock) { tracks.getOrNull(currentIndex)?.id }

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

  fun buildRollingWindow(): RollingWindow {
    synchronized(lock) {
      val total = tracks.size
      if (total == 0) {
        return RollingWindow(emptyList(), 0, useNativeLoopAll = false)
      }
      if (total <= FULL_TIMELINE_THRESHOLD) {
        return RollingWindow(
          items = tracks.toList(),
          currentOffset = currentIndex.coerceIn(0, total - 1),
          useNativeLoopAll = (repeatMode == RepeatModePref.ALL),
        )
      }

      val cur = currentIndex.coerceIn(0, total - 1)
      val window = ArrayList<TrackEntity>(WINDOW_PREV_COUNT + 1 + WINDOW_NEXT_COUNT)

      val prevIndices =
        if (repeatMode == RepeatModePref.ALL) {
          (WINDOW_PREV_COUNT downTo 1).map { offset -> (cur - offset + total) % total }
        } else {
          ((cur - WINDOW_PREV_COUNT).coerceAtLeast(0) until cur).toList()
        }

      prevIndices.forEach { window.add(tracks[it]) }
      val currentOffset = window.size
      window.add(tracks[cur])

      val nextCount = min(WINDOW_NEXT_COUNT, total - 1 - prevIndices.size)
      if (repeatMode == RepeatModePref.ALL) {
        for (offset in 1..nextCount) {
          window.add(tracks[(cur + offset) % total])
        }
      } else {
        val end = min(total - 1, cur + nextCount)
        for (idx in (cur + 1)..end) {
          window.add(tracks[idx])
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
      if (tracks.size > FULL_TIMELINE_THRESHOLD) return null
      val idx = tracks.indexOfFirst { it.id == anchorTrackId }
      if (idx < 0) return null
      return tracks.subList(0, idx).toList() to tracks.subList(idx + 1, tracks.size).toList()
    }
  }

  fun nextAfterTrackId(lastTrackId: Long?): TrackEntity? {
    synchronized(lock) {
      val total = tracks.size
      if (total <= FULL_TIMELINE_THRESHOLD || lastTrackId == null) return null
      val idx = tracks.indexOfFirst { it.id == lastTrackId }
      if (idx < 0) return null
      return when {
        idx + 1 < total -> tracks[idx + 1]
        repeatMode == RepeatModePref.ALL -> tracks[0]
        else -> null
      }
    }
  }

  fun previousBeforeTrackId(firstTrackId: Long?): TrackEntity? {
    synchronized(lock) {
      val total = tracks.size
      if (total <= FULL_TIMELINE_THRESHOLD || firstTrackId == null) return null
      val idx = tracks.indexOfFirst { it.id == firstTrackId }
      if (idx < 0) return null
      return when {
        idx - 1 >= 0 -> tracks[idx - 1]
        repeatMode == RepeatModePref.ALL -> tracks[total - 1]
        else -> null
      }
    }
  }
}

/**
 * Builds a compact [MediaItem] without embedding raw bitmap byte arrays so Binder IPC
 * transactions stay tiny (< 1 KB) and never cause [android.os.TransactionTooLargeException].
 */
fun TrackEntity.toLightweightMediaItem(): MediaItem {
  val metadataBuilder =
    MediaMetadata.Builder()
      .setTitle(title)
      .setArtist(artist)
      .setAlbumTitle(album)

  if (!artworkPath.isNullOrBlank()) {
    metadataBuilder.setArtworkUri(Uri.fromFile(File(artworkPath)))
  }

  return MediaItem.Builder()
    .setMediaId(id.toString())
    .setUri(smbUri)
    .setMediaMetadata(metadataBuilder.build())
    .build()
}
