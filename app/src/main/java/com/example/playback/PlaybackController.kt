package com.example.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.example.data.RepeatModePref
import com.example.data.TrackEntity
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlaybackState(
  val isConnected: Boolean = false,
  val isPlaying: Boolean = false,
  val isBuffering: Boolean = false,
  val currentTrackId: Long? = null,
  val durationMs: Long = 0L,
  val repeatMode: RepeatModePref = RepeatModePref.ALL,
  val errorMessage: String? = null,
)

data class PlaybackProgress(
  val positionMs: Long = 0L,
  val durationMs: Long = 0L,
)

class PlaybackController(
  private val context: Context,
  private val queueCoordinator: PlaybackQueueCoordinator,
) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var controllerFuture: ListenableFuture<MediaController>? = null
  private var controller: MediaController? = null
  private var positionJob: Job? = null

  private val _state = MutableStateFlow(PlaybackState())
  val state: StateFlow<PlaybackState> = _state.asStateFlow()

  private val _progress = MutableStateFlow(PlaybackProgress())
  val progress: StateFlow<PlaybackProgress> = _progress.asStateFlow()

  private val pendingActions = ArrayList<(MediaController) -> Unit>()

  fun connect() {
    if (controller != null || controllerFuture != null) return
    val token = SessionToken(context, ComponentName(context, NtmifyPlaybackService::class.java))
    val future = MediaController.Builder(context, token).buildAsync()
    controllerFuture = future
    future.addListener(
      {
        try {
          val mc = future.get()
          controller = mc
          attachListener(mc)
          syncStateFromPlayer(mc)
          val queued = pendingActions.toList()
          pendingActions.clear()
          queued.forEach { it.invoke(mc) }
        } catch (e: Exception) {
          _state.update { it.copy(errorMessage = e.message) }
        }
      },
      MoreExecutors.directExecutor(),
    )
  }

  private fun withController(block: (MediaController) -> Unit) {
    val mc = controller
    if (mc != null) {
      block(mc)
    } else {
      pendingActions.add(block)
      connect()
    }
  }

  private fun attachListener(mc: MediaController) {
    mc.addListener(
      object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
          _state.update { it.copy(isPlaying = isPlaying) }
          if (isPlaying) startPositionPolling(mc) else stopPositionPolling()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
          val dur = mc.duration.coerceAtLeast(0L)
          _state.update {
            it.copy(
              isBuffering = playbackState == Player.STATE_BUFFERING,
              durationMs = dur,
              errorMessage = if (playbackState == Player.STATE_READY) null else it.errorMessage,
            )
          }
          _progress.update { it.copy(durationMs = dur) }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
          syncStateFromPlayer(mc)
        }

        override fun onPlayerError(error: PlaybackException) {
          _state.update {
            it.copy(
              isBuffering = false,
              errorMessage = error.localizedMessage ?: "Playback failed",
            )
          }
        }
      }
    )
    if (mc.isPlaying) startPositionPolling(mc)
  }

  private fun syncStateFromPlayer(mc: MediaController) {
    val currentId = mc.currentMediaItem?.mediaId?.toLongOrNull() ?: queueCoordinator.getCurrentTrackId()
    val dur = mc.duration.coerceAtLeast(0L)
    val pos = mc.currentPosition.coerceAtLeast(0L)
    _state.update {
      it.copy(
        isConnected = true,
        isPlaying = mc.isPlaying,
        isBuffering = mc.playbackState == Player.STATE_BUFFERING,
        currentTrackId = currentId,
        durationMs = dur,
        repeatMode = queueCoordinator.getRepeatMode(),
      )
    }
    _progress.value = PlaybackProgress(positionMs = pos, durationMs = dur)
  }

  private fun startPositionPolling(mc: MediaController) {
    positionJob?.cancel()
    positionJob =
      scope.launch {
        while (isActive && mc.isPlaying) {
          _progress.value =
            PlaybackProgress(
              positionMs = mc.currentPosition.coerceAtLeast(0L),
              durationMs = mc.duration.coerceAtLeast(0L),
            )
          delay(250L)
        }
      }
  }

  private fun stopPositionPolling() {
    positionJob?.cancel()
    positionJob = null
  }

  fun loadQueue(tracks: List<TrackEntity>, startIndex: Int = 0, playWhenReady: Boolean = true) {
    queueCoordinator.setQueue(tracks, startIndex)
    val activeTrack = tracks.getOrNull(startIndex.coerceIn(0, maxOf(0, tracks.lastIndex)))
    _state.update {
      it.copy(
        currentTrackId = activeTrack?.id,
        durationMs = activeTrack?.durationMs ?: 0L,
        errorMessage = null,
      )
    }
    _progress.value = PlaybackProgress(positionMs = 0L, durationMs = activeTrack?.durationMs ?: 0L)

    withController { mc ->
      val args =
        Bundle().apply {
          putInt(PlaybackCommands.ARG_START_INDEX, startIndex)
          putBoolean(PlaybackCommands.ARG_PLAY_WHEN_READY, playWhenReady)
        }
      mc.sendCustomCommand(SessionCommand(PlaybackCommands.ACTION_LOAD_QUEUE, Bundle.EMPTY), args)
    }
  }

  fun syncReorderedQueue(reorderedTracks: List<TrackEntity>, anchorTrackId: Long?) {
    queueCoordinator.syncReordered(reorderedTracks, anchorTrackId)
    val activeId = anchorTrackId ?: reorderedTracks.firstOrNull()?.id
    _state.update { it.copy(currentTrackId = activeId, errorMessage = null) }

    withController { mc ->
      val args =
        Bundle().apply {
          putLong(PlaybackCommands.ARG_ANCHOR_TRACK_ID, anchorTrackId ?: -1L)
        }
      mc.sendCustomCommand(
        SessionCommand(PlaybackCommands.ACTION_SYNC_REORDERED, Bundle.EMPTY),
        args,
      )
    }
  }

  fun playAtIndex(index: Int, tracks: List<TrackEntity>) {
    if (queueCoordinator.getSize() != tracks.size) {
      queueCoordinator.setQueue(tracks, index)
    } else {
      queueCoordinator.setCurrentIndex(index)
    }
    val chosen = tracks.getOrNull(index)
    _state.update {
      it.copy(
        currentTrackId = chosen?.id,
        durationMs = chosen?.durationMs ?: 0L,
        errorMessage = null,
      )
    }
    _progress.value = PlaybackProgress(positionMs = 0L, durationMs = chosen?.durationMs ?: 0L)

    withController { mc ->
      val args = Bundle().apply { putInt(PlaybackCommands.ARG_START_INDEX, index) }
      mc.sendCustomCommand(SessionCommand(PlaybackCommands.ACTION_PLAY_INDEX, Bundle.EMPTY), args)
    }
  }

  fun togglePlayPause() {
    withController { mc ->
      if (mc.isPlaying) mc.pause() else mc.play()
    }
  }

  fun skipNext() {
    withController { mc ->
      if (mc.playbackState == Player.STATE_IDLE && mc.mediaItemCount > 0) {
        mc.prepare()
      }
      if (mc.hasNextMediaItem()) {
        mc.seekToNextMediaItem()
      }
    }
  }

  fun skipPrevious() {
    withController { mc ->
      if (mc.playbackState == Player.STATE_IDLE && mc.mediaItemCount > 0) {
        mc.prepare()
      }
      if (mc.currentPosition > 3500L) {
        mc.seekTo(0L)
      } else if (mc.hasPreviousMediaItem()) {
        mc.seekToPreviousMediaItem()
      } else {
        mc.seekTo(0L)
      }
    }
  }

  fun seekTo(positionMs: Long) {
    val safePos = positionMs.coerceAtLeast(0L)
    withController { mc ->
      mc.seekTo(safePos)
      _progress.update { it.copy(positionMs = safePos) }
    }
  }

  fun setRepeatMode(mode: RepeatModePref) {
    queueCoordinator.setRepeatMode(mode)
    _state.update { it.copy(repeatMode = mode) }
    withController { mc ->
      val args = Bundle().apply { putInt(PlaybackCommands.ARG_REPEAT_MODE, mode.ordinal) }
      mc.sendCustomCommand(
        SessionCommand(PlaybackCommands.ACTION_SET_REPEAT_MODE, Bundle.EMPTY),
        args,
      )
    }
  }

  fun removeQueueItem(trackId: Long) {
    queueCoordinator.removeTrack(trackId)
    withController { mc ->
      val args = Bundle().apply { putLong(PlaybackCommands.ARG_TRACK_ID, trackId) }
      mc.sendCustomCommand(
        SessionCommand(PlaybackCommands.ACTION_REMOVE_TRACK, Bundle.EMPTY),
        args,
      )
    }
  }

  fun insertQueueItem(index: Int, track: TrackEntity) {
    queueCoordinator.insertTrack(index, track)
    withController { mc ->
      val args = Bundle().apply { putInt(PlaybackCommands.ARG_START_INDEX, index) }
      mc.sendCustomCommand(
        SessionCommand(PlaybackCommands.ACTION_INSERT_TRACK, Bundle.EMPTY),
        args,
      )
    }
  }

  fun clearError() {
    _state.update { it.copy(errorMessage = null) }
  }

  fun release() {
    stopPositionPolling()
    controllerFuture?.let { MediaController.releaseFuture(it) }
    controllerFuture = null
    controller = null
  }
}
