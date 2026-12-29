package com.example.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.example.data.RepeatModePref
import com.example.data.TrackEntity
import java.util.Locale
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

data class AudioFormatInfo(
  val trackId: Long? = null,
  val mimeType: String = "",
  val codec: String = "",
  val sampleRateHz: Int = 0,
  val channelCount: Int = 0,
  val bitrateBps: Int = 0,
)

fun formatAudioCodec(fileName: String, formatInfo: AudioFormatInfo? = null): String {
  val codecName =
    resolveCodecName(
      mimeType = formatInfo?.mimeType.orEmpty(),
      codecs = formatInfo?.codec.orEmpty(),
      fileName = fileName,
    )
  val parts = mutableListOf(codecName)
  if (formatInfo != null) {
    if (formatInfo.bitrateBps > 0) {
      parts.add("${formatInfo.bitrateBps / 1000} kbps")
    }
    if (formatInfo.sampleRateHz > 0) {
      val khz = formatInfo.sampleRateHz / 1000.0
      val formattedRate =
        if (formatInfo.sampleRateHz % 1000 == 0) "${formatInfo.sampleRateHz / 1000} kHz"
        else "%.1f kHz".format(Locale.US, khz)
      parts.add(formattedRate)
    }
    when (formatInfo.channelCount) {
      1 -> parts.add("Mono")
      2 -> parts.add("Stereo")
      6 -> parts.add("5.1")
      8 -> parts.add("7.1")
      in 3..32 -> parts.add("${formatInfo.channelCount} ch")
    }
  }
  return parts.joinToString(" • ")
}

private fun resolveCodecName(mimeType: String, codecs: String, fileName: String): String {
  val mime = mimeType.lowercase(Locale.ROOT)
  val codec = codecs.lowercase(Locale.ROOT)
  val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
  return when {
    mime == "audio/flac" || codec.contains("flac") -> "FLAC"
    mime == "audio/alac" || codec.contains("alac") -> "ALAC"
    mime == "audio/mpeg" || mime == "audio/mp3" || codec.contains("mp3") -> "MP3"
    mime == "audio/opus" || codec.contains("opus") -> "Opus"
    mime == "audio/vorbis" || codec.contains("vorbis") -> "Vorbis"
    mime == "audio/mp4a-latm" || codec.contains("mp4a") -> "AAC"
    mime == "audio/wav" || mime == "audio/x-wav" -> "WAV"
    mime == "audio/raw" || mime.startsWith("audio/pcm") -> if (ext == "wav") "WAV (PCM)" else "PCM"
    mime == "audio/x-ms-wma" || codec.contains("wma") -> "WMA"
    mime == "audio/ac3" -> "AC-3"
    mime == "audio/eac3" -> "E-AC-3"
    mime == "audio/x-ape" -> "APE"
    mime == "audio/x-wavpack" -> "WavPack"
    mime == "audio/dsf" || mime == "audio/x-dsf" -> "DSD"
    ext == "flac" -> "FLAC"
    ext == "mp3" -> "MP3"
    ext == "m4a" -> "M4A"
    ext == "aac" -> "AAC"
    ext == "ogg" -> "Ogg Vorbis"
    ext == "opus" -> "Opus"
    ext == "wav" -> "WAV"
    ext == "wma" -> "WMA"
    ext == "alac" -> "ALAC"
    ext == "aiff" || ext == "aif" -> "AIFF"
    ext == "ape" -> "APE"
    ext == "wv" -> "WavPack"
    ext == "dsf" || ext == "dff" -> "DSD"
    mime.isNotBlank() -> mime.substringAfter('/').uppercase(Locale.ROOT)
    ext.isNotBlank() -> ext.uppercase(Locale.ROOT)
    else -> "Unknown"
  }
}

data class PlaybackState(
  val isConnected: Boolean = false,
  val isPlaying: Boolean = false,
  val playWhenReady: Boolean = false,
  val playbackEnded: Boolean = false,
  val isBuffering: Boolean = false,
  val currentTrackId: Long? = null,
  val durationMs: Long = 0L,
  val repeatMode: RepeatModePref = RepeatModePref.ALL,
  val errorMessage: String? = null,
  val waitingForSources: Boolean = false,
  val audioFormat: AudioFormatInfo? = null,
) {
  /**
   * True whenever playback is intended to run (stays true across track transitions, scans,
   * and buffering; only flips false when actually paused, stopped, ended, or all sources are unavailable).
   */
  val showPauseControl: Boolean
    get() =
      isPlaying ||
        (playWhenReady && !waitingForSources && !playbackEnded && currentTrackId != null)
}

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
  private var playerListener: Player.Listener? = null
  private var positionJob: Job? = null

  private val _state = MutableStateFlow(PlaybackState())
  val state: StateFlow<PlaybackState> = _state.asStateFlow()

  private val _progress = MutableStateFlow(PlaybackProgress())
  val progress: StateFlow<PlaybackProgress> = _progress.asStateFlow()

  private val app: com.example.NtmifyApplication?
    get() = context.applicationContext as? com.example.NtmifyApplication

  private val pendingActions = ArrayList<(MediaController) -> Unit>()

  private fun readCurrentProgress(mc: MediaController): PlaybackProgress {
    app?.liveProgressProvider?.invoke()?.let { return it }
    return PlaybackProgress(
      positionMs = mc.currentPosition.coerceAtLeast(0L),
      durationMs = mc.duration.coerceAtLeast(0L),
    )
  }

  fun connect() {
    if (controller != null || controllerFuture != null) return
    val token = SessionToken(context, ComponentName(context, NtmifyPlaybackService::class.java))
    val future =
      MediaController.Builder(context, token)
        .setListener(
          object : MediaController.Listener {
            override fun onDisconnected(mc: MediaController) {
              stopPositionPolling()
              if (controller === mc) {
                controller = null
                controllerFuture = null
              }
              _state.update {
                it.copy(
                  isConnected = false,
                  isPlaying = false,
                  playWhenReady = false,
                  isBuffering = false,
                  playbackEnded = false,
                  currentTrackId = null,
                )
              }
            }
          }
        )
        .buildAsync()
    controllerFuture = future
    future.addListener(
      {
        if (controllerFuture !== future) {
          MediaController.releaseFuture(future)
          return@addListener
        }
        try {
          val mc = future.get()
          if (controllerFuture !== future) {
            mc.release()
            return@addListener
          }
          controller = mc
          attachListener(mc)
          syncStateFromPlayer(mc)
          val queued = pendingActions.toList()
          pendingActions.clear()
          queued.forEach { it.invoke(mc) }
        } catch (e: Exception) {
          if (controllerFuture === future) controllerFuture = null
          _state.update { it.copy(errorMessage = e.message) }
        }
      },
      MoreExecutors.directExecutor(),
    )
  }

  fun reconnectIfNeeded() {
    val mc = controller
    if (mc == null || !mc.isConnected) {
      controller = null
      controllerFuture = null
      connect()
    } else {
      syncStateFromPlayer(mc)
    }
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
    playerListener?.let { old -> runCatching { mc.removeListener(old) } }
    val listener =
      object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
          _state.update {
            it.copy(
              isPlaying = isPlaying,
              playWhenReady = mc.playWhenReady,
              playbackEnded = if (isPlaying) false else it.playbackEnded,
              waitingForSources = if (isPlaying) false else it.waitingForSources,
              currentTrackId =
                mc.currentMediaItem?.mediaId?.toLongOrNull()
                  ?: it.currentTrackId
                  ?: queueCoordinator.getCurrentTrackId(),
            )
          }
          if (isPlaying) startPositionPolling(mc) else stopPositionPolling()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
          _state.update {
            it.copy(
              playWhenReady = playWhenReady,
              isPlaying = mc.isPlaying,
              playbackEnded = if (playWhenReady) false else it.playbackEnded,
              waitingForSources = if (playWhenReady && mc.isPlaying) false else it.waitingForSources,
            )
          }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
          val dur = mc.duration.coerceAtLeast(0L)
          val audioFmt = if (playbackState == Player.STATE_READY) extractAudioFormat(mc) else null
          val playingNow = mc.isPlaying
          _state.update {
            it.copy(
              isPlaying = playingNow,
              isBuffering = playbackState == Player.STATE_BUFFERING,
              playbackEnded = playbackState == Player.STATE_ENDED,
              playWhenReady = mc.playWhenReady,
              waitingForSources =
                if (playingNow || (playbackState == Player.STATE_READY && mc.playWhenReady)) false
                else it.waitingForSources,
              durationMs = dur,
              errorMessage = if (playbackState == Player.STATE_READY) null else it.errorMessage,
              audioFormat = audioFmt ?: it.audioFormat,
            )
          }
          _progress.update { it.copy(durationMs = dur) }
        }

        override fun onTracksChanged(tracks: Tracks) {
          val audioFmt = extractAudioFormat(mc, tracks)
          if (audioFmt != null) {
            _state.update { it.copy(audioFormat = audioFmt) }
          }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
          syncStateFromPlayer(mc)
        }

        override fun onPlayerError(error: PlaybackException) {
          // Do not spam UI error banners; NtmifyPlaybackService handles retry, skipping,
          // and the single waiting state when all sources become unavailable.
          _state.update { it.copy(isBuffering = false) }
        }
      }
    playerListener = listener
    mc.addListener(listener)
    if (mc.isPlaying) startPositionPolling(mc)
  }

  private fun extractAudioFormat(
    mc: MediaController,
    tracks: Tracks = mc.currentTracks,
  ): AudioFormatInfo? {
    val trackId = mc.currentMediaItem?.mediaId?.toLongOrNull() ?: queueCoordinator.getCurrentTrackId()
    for (group in tracks.groups) {
      if (group.type != C.TRACK_TYPE_AUDIO) continue
      for (i in 0 until group.length) {
        if (group.isTrackSelected(i) || group.isSelected) {
          val fmt = group.getTrackFormat(i)
          return AudioFormatInfo(
            trackId = trackId,
            mimeType = fmt.sampleMimeType.orEmpty(),
            codec = fmt.codecs.orEmpty(),
            sampleRateHz = fmt.sampleRate.coerceAtLeast(0),
            channelCount = fmt.channelCount.coerceAtLeast(0),
            bitrateBps = fmt.bitrate.coerceAtLeast(0),
          )
        }
      }
    }
    return null
  }

  private fun syncStateFromPlayer(mc: MediaController) {
    val currentId = mc.currentMediaItem?.mediaId?.toLongOrNull() ?: queueCoordinator.getCurrentTrackId()
    val currentProgress = readCurrentProgress(mc)
    val dur = currentProgress.durationMs
    val audioFmt = extractAudioFormat(mc)
    val playingNow = mc.isPlaying
    _state.update {
      it.copy(
        isConnected = true,
        isPlaying = playingNow,
        playWhenReady = mc.playWhenReady,
        playbackEnded = mc.playbackState == Player.STATE_ENDED,
        isBuffering = mc.playbackState == Player.STATE_BUFFERING,
        waitingForSources = if (playingNow) false else it.waitingForSources,
        currentTrackId = currentId,
        durationMs = dur,
        repeatMode = queueCoordinator.getRepeatMode(),
        audioFormat = audioFmt ?: it.audioFormat?.takeIf { fmt -> fmt.trackId == currentId },
      )
    }
    _progress.value = currentProgress
    if (playingNow) {
      if (positionJob?.isActive != true) startPositionPolling(mc)
    } else {
      stopPositionPolling()
    }
  }

  private fun startPositionPolling(mc: MediaController) {
    positionJob?.cancel()
    positionJob =
      scope.launch {
        while (isActive && mc.isPlaying) {
          val next = readCurrentProgress(mc)
          if (next != _progress.value) {
            _progress.value = next
          }
          delay(16L)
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
        playWhenReady = if (activeTrack != null) playWhenReady else false,
        playbackEnded = false,
        waitingForSources = if (activeTrack != null && playWhenReady) false else it.waitingForSources,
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
        playWhenReady = chosen != null,
        playbackEnded = false,
        waitingForSources = if (chosen != null) false else it.waitingForSources,
        errorMessage = null,
      )
    }
    _progress.value = PlaybackProgress(positionMs = 0L, durationMs = chosen?.durationMs ?: 0L)

    withController { mc ->
      val args = Bundle().apply { putInt(PlaybackCommands.ARG_START_INDEX, index) }
      mc.sendCustomCommand(SessionCommand(PlaybackCommands.ACTION_PLAY_INDEX, Bundle.EMPTY), args)
    }
  }

  fun play() {
    _state.update { it.copy(playWhenReady = true, playbackEnded = false, waitingForSources = false) }
    withController { mc ->
      startPlaybackOnController(mc)
    }
  }

  fun pause() {
    (context.applicationContext as? com.example.NtmifyApplication)?.awaitingFirstPlayingAfterAutoStart = false
    _state.update { it.copy(playWhenReady = false) }
    withController { mc ->
      mc.pause()
    }
  }

  fun togglePlayPause() {
    withController { mc ->
      val shouldPause =
        mc.isPlaying ||
          (mc.playWhenReady && mc.playbackState != Player.STATE_ENDED && !_state.value.waitingForSources)
      if (shouldPause) {
        (context.applicationContext as? com.example.NtmifyApplication)?.awaitingFirstPlayingAfterAutoStart = false
        _state.update { it.copy(playWhenReady = false) }
        mc.pause()
      } else {
        _state.update { it.copy(playWhenReady = true, playbackEnded = false, waitingForSources = false) }
        startPlaybackOnController(mc)
      }
    }
  }

  private fun startPlaybackOnController(mc: MediaController) {
    if (mc.mediaItemCount == 0 && queueCoordinator.hasAnyAvailableTrack()) {
      mc.sendCustomCommand(
        SessionCommand(PlaybackCommands.ACTION_RESUME_AFTER_RECOVERY, Bundle.EMPTY),
        Bundle.EMPTY,
      )
      return
    }
    if (mc.playbackState == Player.STATE_ENDED) {
      mc.seekTo(0L)
    }
    if (mc.playbackState == Player.STATE_IDLE && mc.mediaItemCount > 0) {
      mc.prepare()
    }
    mc.playWhenReady = true
    mc.play()
  }

  fun skipNext() {
    withController { mc ->
      mc.sendCustomCommand(
        SessionCommand(PlaybackCommands.ACTION_SKIP_NEXT, Bundle.EMPTY),
        Bundle.EMPTY,
      )
    }
  }

  fun skipPrevious() {
    withController { mc ->
      mc.sendCustomCommand(
        SessionCommand(PlaybackCommands.ACTION_SKIP_PREVIOUS, Bundle.EMPTY),
        Bundle.EMPTY,
      )
    }
  }

  fun seekTo(positionMs: Long) {
    val safePos = positionMs.coerceAtLeast(0L)
    withController { mc ->
      mc.seekTo(safePos)
      _progress.update { it.copy(positionMs = safePos) }
    }
  }

  fun seekBy(deltaMs: Long) {
    withController { mc ->
      val current = readCurrentProgress(mc)
      val duration = current.durationMs.takeIf { it > 0L } ?: _progress.value.durationMs
      val rawTarget = (current.positionMs + deltaMs).coerceAtLeast(0L)
      val target = if (duration > 0L) rawTarget.coerceAtMost(duration) else rawTarget
      mc.seekTo(target)
      _progress.update { it.copy(positionMs = target, durationMs = duration.coerceAtLeast(it.durationMs)) }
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

  fun resumeAfterRecovery() {
    _state.update { it.copy(waitingForSources = false, errorMessage = null) }
    withController { mc ->
      mc.sendCustomCommand(
        SessionCommand(PlaybackCommands.ACTION_RESUME_AFTER_RECOVERY, Bundle.EMPTY),
        Bundle.EMPTY,
      )
    }
  }

  fun stopForAllUnavailable() {
    _state.update {
      it.copy(
        isPlaying = false,
        playWhenReady = false,
        isBuffering = false,
        waitingForSources = true,
        errorMessage = null,
      )
    }
    withController { mc ->
      mc.sendCustomCommand(
        SessionCommand(PlaybackCommands.ACTION_STOP_ALL_UNAVAILABLE, Bundle.EMPTY),
        Bundle.EMPTY,
      )
    }
  }

  fun clearError() {
    _state.update { it.copy(errorMessage = null) }
  }

  fun release() {
    stopPositionPolling()
    pendingActions.clear()
    val mc = controller
    playerListener?.let { listener ->
      runCatching { mc?.removeListener(listener) }
    }
    playerListener = null
    controller = null
    val future = controllerFuture
    controllerFuture = null
    future?.let { MediaController.releaseFuture(it) }
  }
}
