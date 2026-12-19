package com.example.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.example.MainActivity
import com.example.NtmifyApplication
import com.example.data.RepeatModePref
import com.example.source.SourceConfig
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

class NtmifyPlaybackService : MediaSessionService() {

  private var mediaSession: MediaSession? = null
  private var wifiLock: WifiManager.WifiLock? = null
  private val mainHandler = Handler(Looper.getMainLooper())
  private var activeTrackRetryCount = 0
  private var lastFailedTrackId: Long? = null
  private var isMutatingWindow = false
  private var waitingForRecovery = false

  @OptIn(UnstableApi::class)
  override fun onCreate() {
    super.onCreate()
    val app = application as NtmifyApplication
    val coordinator = app.queueCoordinator
    val monitor = app.sourceAvailabilityMonitor
    val dataSourceFactory = SchemeAwareSmbDataSourceFactory(this, app.smbRepository)

    val audioAttributes =
      AudioAttributes.Builder()
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .setUsage(C.USAGE_MEDIA)
        .build()

    val loadControl =
      DefaultLoadControl.Builder()
        .setBufferDurationsMs(
          /* minBufferMs = */ 15_000,
          /* maxBufferMs = */ 60_000,
          /* bufferForPlaybackMs = */ 250,
          /* bufferForPlaybackAfterRebufferMs = */ 1_000,
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    val player =
      ExoPlayer.Builder(this)
        .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
        .setLoadControl(loadControl)
        .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()

    val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    @Suppress("DEPRECATION")
    val wifiMode =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
      } else {
        WifiManager.WIFI_MODE_FULL_HIGH_PERF
      }
    wifiLock =
      wifiManager?.createWifiLock(wifiMode, "NTMify:SmbStream")?.apply {
        setReferenceCounted(false)
      }

    player.addListener(
      object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
          updateWifiLock(isPlaying)
          if (isPlaying) {
            activeTrackRetryCount = 0
            lastFailedTrackId = null
            waitingForRecovery = false
            // Mark current track's source healthy again
            coordinator.getCurrentTrack()?.let { track ->
              monitor.markSourceAvailable(track.availabilityKey)
            }
          }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
          if (playbackState == Player.STATE_READY) {
            activeTrackRetryCount = 0
            lastFailedTrackId = null
            waitingForRecovery = false
          }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
          if (isMutatingWindow) return
          try {
            val mediaId = mediaItem?.mediaId?.toLongOrNull()
            coordinator.onTrackTransition(mediaId)
            activeTrackRetryCount = 0
            maintainRollingWindow(player, coordinator)
          } catch (_: Throwable) {
          }
        }

        override fun onPlayerError(error: PlaybackException) {
          mainHandler.removeCallbacksAndMessages(null)
          val failedId = player.currentMediaItem?.mediaId?.toLongOrNull() ?: coordinator.getCurrentTrackId()
          val failedTrack = coordinator.getTrackById(failedId)

          // First transient failure on this track: attempt one quick graceful recovery
          if (failedId != null && (failedId != lastFailedTrackId || activeTrackRetryCount < 1)) {
            lastFailedTrackId = failedId
            activeTrackRetryCount++
            mainHandler.postDelayed(
              {
                try {
                  if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
                    player.prepare()
                    player.playWhenReady = true
                  }
                } catch (_: Throwable) {
                }
              },
              SourceConfig.ACTIVE_TRACK_RETRY_DELAY_MS,
            )
            return
          }

          // Recovery failed: mark this source unavailable so we skip all tracks from it
          // during this playback sequence instead of retrying each one repeatedly.
          activeTrackRetryCount = 0
          lastFailedTrackId = null
          if (failedTrack != null) {
            monitor.markSourceUnavailable(failedTrack.availabilityKey, failedTrack.parsedSourceType)
            coordinator.setUnavailableSourceKeys(monitor.unavailableKeys.value)
          }

          // Advance to next available track; if none remain, stop cleanly and wait for recovery
          val nextAvailable = coordinator.advanceToNextAvailable(afterTrackId = failedId)
          if (nextAvailable != null && coordinator.hasAnyAvailableTrack()) {
            waitingForRecovery = false
            mainHandler.postDelayed(
              {
                try {
                  applyFreshWindow(player, coordinator, playWhenReady = true)
                } catch (_: Throwable) {
                }
              },
              SourceConfig.SKIP_TO_NEXT_DELAY_MS,
            )
          } else {
            waitingForRecovery = true
            isMutatingWindow = true
            try {
              player.stop()
              player.clearMediaItems()
            } finally {
              isMutatingWindow = false
            }
          }
        }
      }
    )

    val openAppIntent =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val sessionCallback =
      object : MediaSession.Callback {
        override fun onConnect(
          session: MediaSession,
          controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
          val available =
            MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
              .apply { PlaybackCommands.ALL_CUSTOM_COMMANDS.forEach { add(it) } }
              .build()
          return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(available)
            .build()
        }

        override fun onCustomCommand(
          session: MediaSession,
          controller: MediaSession.ControllerInfo,
          customCommand: SessionCommand,
          args: Bundle,
        ): ListenableFuture<SessionResult> {
          try {
            handleCustomCommand(player, coordinator, customCommand.customAction, args)
          } catch (_: Throwable) {
          }
          return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
      }

    mediaSession =
      MediaSession.Builder(this, player)
        .setSessionActivity(openAppIntent)
        .setCallback(sessionCallback)
        .build()
  }

  private fun handleCustomCommand(
    player: ExoPlayer,
    coordinator: PlaybackQueueCoordinator,
    action: String,
    args: Bundle,
  ) {
    when (action) {
      PlaybackCommands.ACTION_LOAD_QUEUE -> {
        waitingForRecovery = false
        val playWhenReady = args.getBoolean(PlaybackCommands.ARG_PLAY_WHEN_READY, true)
        applyFreshWindow(player, coordinator, playWhenReady = playWhenReady)
      }

      PlaybackCommands.ACTION_RESUME_AFTER_RECOVERY -> {
        if (waitingForRecovery || player.mediaItemCount == 0 || player.playbackState == Player.STATE_IDLE) {
          waitingForRecovery = false
          applyFreshWindow(player, coordinator, playWhenReady = true)
        } else {
          maintainRollingWindow(player, coordinator)
          if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
          }
          player.playWhenReady = true
          player.play()
        }
      }

      PlaybackCommands.ACTION_STOP_ALL_UNAVAILABLE -> {
        waitingForRecovery = true
        isMutatingWindow = true
        try {
          player.stop()
          player.clearMediaItems()
        } finally {
          isMutatingWindow = false
        }
      }

      PlaybackCommands.ACTION_SYNC_REORDERED -> {
        val anchorId =
          args.getLong(PlaybackCommands.ARG_ANCHOR_TRACK_ID, -1L).takeIf { it >= 0L }
        val activeId = player.currentMediaItem?.mediaId?.toLongOrNull()
        val curIdx = player.currentMediaItemIndex
        if (anchorId != null && activeId == anchorId && curIdx in 0 until player.mediaItemCount) {
          isMutatingWindow = true
          try {
            if (curIdx + 1 < player.mediaItemCount) {
              player.removeMediaItems(curIdx + 1, player.mediaItemCount)
            }
            if (curIdx > 0) {
              player.removeMediaItems(0, curIdx)
            }
            applyEffectiveRepeatMode(player, coordinator)
            maintainRollingWindowInternal(player, coordinator)
          } finally {
            isMutatingWindow = false
          }
        } else {
          applyFreshWindow(player, coordinator, playWhenReady = player.playWhenReady)
        }
      }

      PlaybackCommands.ACTION_PLAY_INDEX -> {
        waitingForRecovery = false
        val targetTrackId = coordinator.getCurrentTrackId()
        var foundWindowIdx = -1
        if (targetTrackId != null) {
          val idStr = targetTrackId.toString()
          for (i in 0 until player.mediaItemCount) {
            if (player.getMediaItemAt(i).mediaId == idStr) {
              foundWindowIdx = i
              break
            }
          }
        }
        if (foundWindowIdx >= 0) {
          player.seekTo(foundWindowIdx, 0L)
          player.prepare()
          player.playWhenReady = true
          player.play()
          maintainRollingWindow(player, coordinator)
        } else {
          applyFreshWindow(player, coordinator, playWhenReady = true)
        }
      }

      PlaybackCommands.ACTION_REMOVE_TRACK -> {
        val trackId = args.getLong(PlaybackCommands.ARG_TRACK_ID, -1L)
        if (trackId < 0L) return
        val idStr = trackId.toString()
        val wasCurrent = player.currentMediaItem?.mediaId == idStr
        isMutatingWindow = true
        try {
          for (i in 0 until player.mediaItemCount) {
            if (player.getMediaItemAt(i).mediaId == idStr) {
              player.removeMediaItem(i)
              break
            }
          }
          if (coordinator.getAvailableCount() == 0) {
            player.stop()
            player.clearMediaItems()
          } else {
            if (wasCurrent) {
              val newCurId = player.currentMediaItem?.mediaId?.toLongOrNull()
              if (newCurId != null) {
                coordinator.onTrackTransition(newCurId)
              } else {
                applyFreshWindow(player, coordinator, playWhenReady = player.playWhenReady)
                return
              }
            }
            applyEffectiveRepeatMode(player, coordinator)
            maintainRollingWindowInternal(player, coordinator)
          }
        } finally {
          isMutatingWindow = false
        }
      }

      PlaybackCommands.ACTION_INSERT_TRACK -> {
        val wasPlaying = player.playWhenReady
        val curId = player.currentMediaItem?.mediaId?.toLongOrNull()
        if (curId == null) {
          applyFreshWindow(player, coordinator, playWhenReady = wasPlaying)
        } else {
          val activeIdx = player.currentMediaItemIndex
          if (activeIdx in 0 until player.mediaItemCount) {
            isMutatingWindow = true
            try {
              if (activeIdx + 1 < player.mediaItemCount) {
                player.removeMediaItems(activeIdx + 1, player.mediaItemCount)
              }
              if (activeIdx > 0) {
                player.removeMediaItems(0, activeIdx)
              }
              applyEffectiveRepeatMode(player, coordinator)
              maintainRollingWindowInternal(player, coordinator)
            } finally {
              isMutatingWindow = false
            }
          }
        }
      }

      PlaybackCommands.ACTION_SET_REPEAT_MODE -> {
        val ordinal = args.getInt(PlaybackCommands.ARG_REPEAT_MODE, RepeatModePref.ALL.ordinal)
        val mode = RepeatModePref.entries.getOrElse(ordinal) { RepeatModePref.ALL }
        coordinator.setRepeatMode(mode)
        applyEffectiveRepeatMode(player, coordinator)
        maintainRollingWindow(player, coordinator)
      }
    }
  }

  private fun applyFreshWindow(
    player: ExoPlayer,
    coordinator: PlaybackQueueCoordinator,
    playWhenReady: Boolean,
  ) {
    val window = coordinator.buildRollingWindow()
    isMutatingWindow = true
    try {
      if (window.items.isEmpty()) {
        player.stop()
        player.clearMediaItems()
        return
      }
      val mediaItems = window.items.map { it.toLightweightMediaItem(coordinator::resolveUri) }
      player.setMediaItems(mediaItems, window.currentOffset, 0L)
      player.shuffleModeEnabled = false
      applyEffectiveRepeatMode(player, coordinator)
      player.prepare()
      player.playWhenReady = playWhenReady
      if (playWhenReady) {
        player.play()
      }
    } finally {
      isMutatingWindow = false
    }
  }

  private fun applyEffectiveRepeatMode(player: ExoPlayer, coordinator: PlaybackQueueCoordinator) {
    val pref = coordinator.getRepeatMode()
    val total = coordinator.getAvailableCount()
    player.repeatMode =
      when (pref) {
        RepeatModePref.ONE -> Player.REPEAT_MODE_ONE
        RepeatModePref.ALL ->
          if (total <= PlaybackQueueCoordinator.FULL_TIMELINE_THRESHOLD) {
            Player.REPEAT_MODE_ALL
          } else {
            Player.REPEAT_MODE_OFF
          }
        RepeatModePref.OFF -> Player.REPEAT_MODE_OFF
      }
  }

  private fun maintainRollingWindow(player: ExoPlayer, coordinator: PlaybackQueueCoordinator) {
    if (isMutatingWindow) return
    isMutatingWindow = true
    try {
      maintainRollingWindowInternal(player, coordinator)
    } finally {
      isMutatingWindow = false
    }
  }

  private fun maintainRollingWindowInternal(player: ExoPlayer, coordinator: PlaybackQueueCoordinator) {
    val total = coordinator.getAvailableCount()
    if (total == 0 || player.mediaItemCount == 0) {
      return
    }

    val curIdx = player.currentMediaItemIndex
    if (curIdx < 0) return

    if (total <= PlaybackQueueCoordinator.FULL_TIMELINE_THRESHOLD) {
      val activeId = player.getMediaItemAt(curIdx).mediaId.toLongOrNull() ?: return
      if (player.mediaItemCount != total) {
        val (before, after) = coordinator.getSmallQueueSlices(activeId) ?: return
        if (curIdx + 1 < player.mediaItemCount) {
          player.removeMediaItems(curIdx + 1, player.mediaItemCount)
        }
        if (curIdx > 0) {
          player.removeMediaItems(0, curIdx)
        }
        if (before.isNotEmpty()) {
          player.addMediaItems(0, before.map { it.toLightweightMediaItem(coordinator::resolveUri) })
        }
        if (after.isNotEmpty()) {
          player.addMediaItems(after.map { it.toLightweightMediaItem(coordinator::resolveUri) })
        }
      }
      return
    }

    if (curIdx > PlaybackQueueCoordinator.WINDOW_PREV_COUNT + 1) {
      val removeCount = curIdx - PlaybackQueueCoordinator.WINDOW_PREV_COUNT
      player.removeMediaItems(0, removeCount)
    }

    var currentIdxNow = player.currentMediaItemIndex
    if (currentIdxNow < PlaybackQueueCoordinator.WINDOW_PREV_COUNT) {
      val toPrepend = mutableListOf<MediaItem>()
      var firstId = player.getMediaItemAt(0).mediaId.toLongOrNull()
      while (currentIdxNow + toPrepend.size < PlaybackQueueCoordinator.WINDOW_PREV_COUNT) {
        val prev = coordinator.previousBeforeTrackId(firstId) ?: break
        if (prev.id == player.currentMediaItem?.mediaId?.toLongOrNull()) break
        toPrepend.add(0, prev.toLightweightMediaItem(coordinator::resolveUri))
        firstId = prev.id
      }
      if (toPrepend.isNotEmpty()) {
        player.addMediaItems(0, toPrepend)
      }
    }

    currentIdxNow = player.currentMediaItemIndex
    val upcomingCount = (player.mediaItemCount - 1) - currentIdxNow
    if (upcomingCount < PlaybackQueueCoordinator.WINDOW_NEXT_COUNT) {
      val toAppend = mutableListOf<MediaItem>()
      var lastId = player.getMediaItemAt(player.mediaItemCount - 1).mediaId.toLongOrNull()
      val needed = PlaybackQueueCoordinator.WINDOW_NEXT_COUNT - upcomingCount
      val activeId = player.currentMediaItem?.mediaId?.toLongOrNull()
      for (i in 0 until needed) {
        val next = coordinator.nextAfterTrackId(lastId) ?: break
        if (next.id == activeId) break
        toAppend.add(next.toLightweightMediaItem(coordinator::resolveUri))
        lastId = next.id
      }
      if (toAppend.isNotEmpty()) {
        player.addMediaItems(toAppend)
      }
    }
  }

  private fun updateWifiLock(acquire: Boolean) {
    try {
      val lock = wifiLock ?: return
      if (acquire && !lock.isHeld) {
        lock.acquire()
      } else if (!acquire && lock.isHeld) {
        lock.release()
      }
    } catch (_: Throwable) {
    }
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
    mediaSession

  override fun onTaskRemoved(rootIntent: Intent?) {
    mainHandler.removeCallbacksAndMessages(null)
    updateWifiLock(false)
    mediaSession?.player?.run {
      try {
        playWhenReady = false
        pause()
        stop()
      } catch (_: Throwable) {
      }
    }
    try {
      stopForeground(STOP_FOREGROUND_REMOVE)
    } catch (_: Throwable) {
    }
    stopSelf()
    mainHandler.postDelayed(
      { android.os.Process.killProcess(android.os.Process.myPid()) },
      150L,
    )
  }

  override fun onDestroy() {
    mainHandler.removeCallbacksAndMessages(null)
    updateWifiLock(false)
    mediaSession?.run {
      try {
        player.release()
      } catch (_: Throwable) {
      }
      try {
        release()
      } catch (_: Throwable) {
      }
      mediaSession = null
    }
    super.onDestroy()
  }
}
