package com.example.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import androidx.media3.session.SessionCommand
import com.example.MainActivity
import com.example.NtmifyApplication
import com.example.R
import com.example.data.RepeatModePref
import com.example.source.SourceConfig
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.cancel

class NtmifyPlaybackService : MediaLibraryService() {

  private companion object {
    const val PLAYLIST_OVERLAY_DURATION_MS = 2_800L
    const val PERSIST_POSITION_INTERVAL_MS = 5_000L
    val AUDIO_FOCUS_RETRY_DELAYS_MS = longArrayOf(150L, 400L, 800L)
  }

  private var mediaSession: MediaLibrarySession? = null
  private var sessionPlayerRef: ForwardingPlayer? = null
  private var exoPlayerRef: ExoPlayer? = null
  private var openAppPendingIntent: PendingIntent? = null
  private val sessionListeners = CopyOnWriteArraySet<Player.Listener>()
  @Volatile private var playlistOverlayName: String? = null
  private var clearPlaylistOverlayRunnable: Runnable? = null
  private var retryRunnable: Runnable? = null
  private var advanceRunnable: Runnable? = null
  private var persistPositionRunnable: Runnable? = null
  private var audioFocusRetryRunnable: Runnable? = null
  private var audioFocusRetryCount = 0
  @Volatile private var isForegroundPromoted = false

  private var wifiLock: WifiManager.WifiLock? = null
  private val mainHandler = Handler(Looper.getMainLooper())
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var activeTrackRetryCount = 0
  private var lastFailedTrackId: Long? = null
  private var isMutatingWindow = false
  private var waitingForRecovery = false

  @OptIn(UnstableApi::class)
  override fun onCreate() {
    super.onCreate()
    val app = application as NtmifyApplication
    app.isPlaybackServiceRunning = true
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
    exoPlayerRef = player
    app.liveProgressProvider = {
      if (Looper.myLooper() == mainHandler.looper && exoPlayerRef === player) {
        val pos = player.currentPosition.coerceAtLeast(0L)
        val dur = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L
        PlaybackProgress(positionMs = pos, durationMs = dur)
      } else {
        null
      }
    }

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
            app.awaitingFirstPlayingAfterAutoStart = false
            cancelAudioFocusRetry(resetCount = true)
            cancelPlaybackErrorRunnables()
            activeTrackRetryCount = 0
            lastFailedTrackId = null
            waitingForRecovery = false
            // Mark current track's source healthy again
            coordinator.getCurrentTrack()?.let { track ->
              monitor.markSourceAvailable(track.availabilityKey)
            }
            startPersistingPosition(app, player, coordinator)
          } else {
            stopPersistingPosition()
            savePlaybackSnapshot(app, player, coordinator)
          }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
          val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
          Log.i(
            "NtmifyPlayback",
            "onPlayWhenReadyChanged playWhenReady=$playWhenReady reason=$reason state=${player.playbackState} items=${player.mediaItemCount} awaitingFirst=${app.awaitingFirstPlayingAfterAutoStart} retry=$audioFocusRetryCount mode=${audioManager?.mode} musicActive=${audioManager?.isMusicActive}",
          )
          if (playWhenReady) {
            cancelAudioFocusRetry(resetCount = false)
            return
          }
          if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
            app.awaitingFirstPlayingAfterAutoStart = false
            cancelAudioFocusRetry(resetCount = true)
            return
          }
          if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) {
            if (
              app.awaitingFirstPlayingAfterAutoStart &&
                player.mediaItemCount > 0 &&
                (audioManager == null || audioManager.mode == AudioManager.MODE_NORMAL) &&
                audioFocusRetryCount < AUDIO_FOCUS_RETRY_DELAYS_MS.size
            ) {
              scheduleAudioFocusRetry(app, player)
            } else {
              app.awaitingFirstPlayingAfterAutoStart = false
              cancelAudioFocusRetry(resetCount = true)
            }
          }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
          if (playbackState == Player.STATE_READY) {
            cancelPlaybackErrorRunnables()
            activeTrackRetryCount = 0
            lastFailedTrackId = null
            waitingForRecovery = false
          }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
          if (isMutatingWindow) return
          try {
            clearPlaylistTitleOverlay()
            cancelPlaybackErrorRunnables()
            val mediaId = mediaItem?.mediaId?.toLongOrNull()
            coordinator.onTrackTransition(mediaId)
            activeTrackRetryCount = 0
            savePlaybackSnapshot(app, player, coordinator)
            maintainRollingWindow(player, coordinator)
            notifyAutoQueueChanged()
          } catch (_: Throwable) {
          }
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
          if (playlistOverlayName != null) {
            emitSessionMetadataChanged()
          }
        }

        override fun onPlayerError(error: PlaybackException) {
          cancelPlaybackErrorRunnables()
          val failedId = player.currentMediaItem?.mediaId?.toLongOrNull() ?: coordinator.getCurrentTrackId()
          val failedTrack = coordinator.getTrackById(failedId)

          // First transient failure on this track: attempt one quick graceful recovery
          if (failedId != null && (failedId != lastFailedTrackId || activeTrackRetryCount < 1)) {
            lastFailedTrackId = failedId
            activeTrackRetryCount++
            val retry =
              Runnable {
                retryRunnable = null
                try {
                  if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
                    player.prepare()
                    player.playWhenReady = true
                  }
                } catch (_: Throwable) {
                }
              }
            retryRunnable = retry
            mainHandler.postDelayed(retry, SourceConfig.ACTIVE_TRACK_RETRY_DELAY_MS)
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
            val advance =
              Runnable {
                advanceRunnable = null
                try {
                  clearPlaylistTitleOverlay()
                  applyFreshWindow(player, coordinator, playWhenReady = true)
                } catch (_: Throwable) {
                }
              }
            advanceRunnable = advance
            mainHandler.postDelayed(advance, SourceConfig.SKIP_TO_NEXT_DELAY_MS)
          } else {
            waitingForRecovery = true
            app.awaitingFirstPlayingAfterAutoStart = false
            cancelAudioFocusRetry(resetCount = true)
            clearPlaylistTitleOverlay()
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
    openAppPendingIntent = openAppIntent

    val removeButton =
      CommandButton.Builder(CommandButton.ICON_UNDEFINED)
        .setCustomIconResId(R.drawable.ic_delete_auto)
        .setDisplayName(getString(R.string.action_remove_song))
        .setSessionCommand(SessionCommand(PlaybackCommands.ACTION_REMOVE_CURRENT_TRACK, Bundle.EMPTY))
        .setSlots(
          CommandButton.SLOT_FORWARD,
          CommandButton.SLOT_FORWARD_SECONDARY,
          CommandButton.SLOT_OVERFLOW,
        )
        .build()
    val switchPlaylistButton =
      CommandButton.Builder(CommandButton.ICON_UNDEFINED)
        .setCustomIconResId(R.drawable.ic_playlist_auto)
        .setDisplayName(getString(R.string.action_switch_playlist))
        .setSessionCommand(SessionCommand(PlaybackCommands.ACTION_CYCLE_PLAYLIST, Bundle.EMPTY))
        .setSlots(
          CommandButton.SLOT_BACK,
          CommandButton.SLOT_BACK_SECONDARY,
          CommandButton.SLOT_OVERFLOW,
        )
        .build()
    val autoActionButtons = listOf(removeButton, switchPlaylistButton)

    val autoSessionExtras =
      Bundle().apply {
        putInt(
          MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
          MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
        )
        putInt(
          MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
          MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
        )
        putBoolean(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_PREV, false)
        putBoolean(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_NEXT, false)
      }

    // Wrap ExoPlayer to hide seek-10s and skip buttons from Android Auto's transport row so
    // Remove from playlist and Switch playlist appear directly alongside Play/Pause on both the
    // small dashboard card and full player. In-app buttons and steering-wheel keys continue
    // skipping via ACTION_SKIP_NEXT / ACTION_SKIP_PREVIOUS custom commands.
    val sessionPlayer =
      object : ForwardingPlayer(player) {
        override fun addListener(listener: Player.Listener) {
          sessionListeners.add(listener)
          super.addListener(listener)
        }

        override fun removeListener(listener: Player.Listener) {
          sessionListeners.remove(listener)
          super.removeListener(listener)
        }

        override fun getMediaMetadata(): MediaMetadata {
          val base = super.getMediaMetadata()
          val overlay = playlistOverlayName ?: return base
          return buildOverlayMetadata(base, overlay)
        }

        override fun getCurrentMediaItem(): MediaItem? {
          val item = super.getCurrentMediaItem() ?: return null
          val overlay = playlistOverlayName ?: return item
          return item.buildUpon()
            .setMediaMetadata(buildOverlayMetadata(item.mediaMetadata, overlay))
            .build()
        }

        override fun getMediaItemAt(index: Int): MediaItem {
          val item = super.getMediaItemAt(index)
          val overlay = playlistOverlayName ?: return item
          return if (index == currentMediaItemIndex) {
            item.buildUpon()
              .setMediaMetadata(buildOverlayMetadata(item.mediaMetadata, overlay))
              .build()
          } else {
            item
          }
        }

        override fun getAvailableCommands(): Player.Commands =
          super.getAvailableCommands()
            .buildUpon()
            .remove(Player.COMMAND_SEEK_BACK)
            .remove(Player.COMMAND_SEEK_FORWARD)
            .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
            .remove(Player.COMMAND_SEEK_TO_NEXT)
            .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .build()

        override fun isCommandAvailable(command: Int): Boolean {
          if (
            command == Player.COMMAND_SEEK_BACK ||
              command == Player.COMMAND_SEEK_FORWARD ||
              command == Player.COMMAND_SEEK_TO_PREVIOUS ||
              command == Player.COMMAND_SEEK_TO_NEXT ||
              command == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM ||
              command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
          ) {
            return false
          }
          return super.isCommandAvailable(command)
        }
      }
    sessionPlayerRef = sessionPlayer

    val libraryCallback =
      NtmifyAutoLibraryCallback(
        app = app,
        scope = serviceScope,
        autoActionButtons = autoActionButtons,
        onCustomCommandAction = { action, args ->
          handleCustomCommand(app, player, coordinator, action, args)
        },
        onPrepareAutoPlayback = { startPlayback ->
          waitingForRecovery = false
          val runPrepare = {
            applyEffectiveRepeatMode(player, coordinator)
            if (startPlayback) {
              ensureForegroundForPlayback()
              if (!player.isPlaying) {
                app.awaitingFirstPlayingAfterAutoStart = true
              }
              if (player.mediaItemCount == 0 && coordinator.hasAnyAvailableTrack()) {
                applyFreshWindow(player, coordinator, playWhenReady = true)
              } else if (player.mediaItemCount > 0) {
                if (player.playbackState == Player.STATE_IDLE) {
                  player.prepare()
                }
                if (!player.playWhenReady) {
                  player.playWhenReady = true
                }
                if (!player.isPlaying) {
                  player.play()
                }
              }
            }
          }
          if (Looper.myLooper() == Looper.getMainLooper()) {
            runPrepare()
          } else {
            mainHandler.post(runPrepare)
          }
        },
        onEnsureForeground = {
          ensureForegroundForPlayback()
        },
      )

    mediaSession =
      MediaLibrarySession.Builder(this, sessionPlayer, libraryCallback)
        .setSessionActivity(openAppIntent)
        .setSessionExtras(autoSessionExtras)
        .setCustomLayout(autoActionButtons)
        .setMediaButtonPreferences(autoActionButtons)
        .build()
  }

  private fun handleCustomCommand(
    app: NtmifyApplication,
    player: ExoPlayer,
    coordinator: PlaybackQueueCoordinator,
    action: String,
    args: Bundle,
  ) {
    when (action) {
      PlaybackCommands.ACTION_LOAD_QUEUE -> {
        clearPlaylistTitleOverlay()
        cancelAudioFocusRetry(resetCount = true)
        cancelPlaybackErrorRunnables()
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
          ensureForegroundForPlayback()
          player.playWhenReady = true
          player.play()
        }
      }

      PlaybackCommands.ACTION_STOP_ALL_UNAVAILABLE -> {
        clearPlaylistTitleOverlay()
        cancelAudioFocusRetry(resetCount = true)
        cancelPlaybackErrorRunnables()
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
        notifyAutoQueueChanged()
      }

      PlaybackCommands.ACTION_PLAY_INDEX -> {
        clearPlaylistTitleOverlay()
        cancelPlaybackErrorRunnables()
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
          notifyAutoQueueChanged()
        } else {
          applyFreshWindow(player, coordinator, playWhenReady = true)
        }
      }

      PlaybackCommands.ACTION_REMOVE_TRACK -> {
        val trackId = args.getLong(PlaybackCommands.ARG_TRACK_ID, -1L)
        if (trackId < 0L) return
        removeTrackIdFromPlayer(player, coordinator, trackId)
        notifyAutoQueueChanged()
      }

      PlaybackCommands.ACTION_REMOVE_CURRENT_TRACK -> {
        val track = coordinator.getCurrentTrack() ?: return
        coordinator.removeTrack(track.id)
        removeTrackIdFromPlayer(player, coordinator, track.id)
        serviceScope.launch {
          runCatching { app.playlistRepository.removeTrack(track) }
        }
        notifyAutoQueueChanged()
        mediaSession?.notifyChildrenChanged(
          AutoLibraryIds.playlistNode(track.playlistId),
          Int.MAX_VALUE,
          null,
        )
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
          notifyAutoQueueChanged()
        }
      }

      PlaybackCommands.ACTION_SET_REPEAT_MODE -> {
        val ordinal = args.getInt(PlaybackCommands.ARG_REPEAT_MODE, RepeatModePref.ALL.ordinal)
        val mode = RepeatModePref.entries.getOrElse(ordinal) { RepeatModePref.ALL }
        coordinator.setRepeatMode(mode)
        applyEffectiveRepeatMode(player, coordinator)
        maintainRollingWindow(player, coordinator)
        notifyAutoQueueChanged()
      }

      PlaybackCommands.ACTION_SKIP_NEXT -> {
        if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
          player.prepare()
        }
        if (player.hasNextMediaItem()) {
          player.seekToNextMediaItem()
        }
      }

      PlaybackCommands.ACTION_SKIP_PREVIOUS -> {
        if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
          player.prepare()
        }
        if (player.currentPosition > 3500L) {
          player.seekTo(0L)
        } else if (player.hasPreviousMediaItem()) {
          player.seekToPreviousMediaItem()
        } else {
          player.seekTo(0L)
        }
      }

      PlaybackCommands.ACTION_CYCLE_PLAYLIST -> {
        serviceScope.launch {
          val playlists = runCatching { app.playlistRepository.getPlaylistsOnce() }.getOrDefault(emptyList())
          if (playlists.isEmpty()) return@launch
          val currentPlaylistId =
            coordinator.getCurrentTrack()?.playlistId
              ?: app.preferencesRepository.preferences.firstOrNull()?.activePlaylistId
          val currentIdx = playlists.indexOfFirst { it.id == currentPlaylistId }
          val nextPlaylist =
            if (currentIdx >= 0) playlists[(currentIdx + 1) % playlists.size]
            else playlists.first()
          val shuffled = runCatching {
            app.playlistRepository.randomizeOnPlaylistStart(nextPlaylist.id)
          }.getOrDefault(emptyList())
          app.preferencesRepository.setActivePlaylistId(nextPlaylist.id)
          app.hasPerformedInitialRandomize = true
          app.sourceAvailabilityMonitor.registerTracks(shuffled)
          mainHandler.post {
            cancelPlaybackErrorRunnables()
            waitingForRecovery = false
            coordinator.setPlaylistName(nextPlaylist.name)
            coordinator.setUnavailableSourceKeys(app.sourceAvailabilityMonitor.unavailableKeys.value)
            coordinator.setQueue(shuffled, startIndex = 0)
            applyFreshWindow(player, coordinator, playWhenReady = true)
            showPlaylistTitleOverlay(nextPlaylist.name)
            notifyChildrenChangedAll(AutoLibraryIds.PLAYLISTS_ID, playlists.size)
          }
        }
      }
    }
  }

  private fun notifyAutoQueueChanged() {
    val count =
      (application as NtmifyApplication)
        .queueCoordinator
        .getQueueFromCurrent()
        .size
        .coerceAtMost(AutoLibraryIds.MAX_QUEUE_CHILDREN)
    notifyChildrenChangedAll(AutoLibraryIds.QUEUE_ID, count)
  }

  private fun notifyChildrenChangedAll(parentId: String, itemCount: Int) {
    val session = mediaSession ?: return
    val send = {
      try {
        session.connectedControllers.forEach { controller ->
          session.notifyChildrenChanged(controller, parentId, itemCount, null)
        }
        session.notifyChildrenChanged(parentId, itemCount, null)
      } catch (_: Throwable) {
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      send()
    } else {
      mainHandler.post(send)
    }
  }

  private fun removeTrackIdFromPlayer(
    player: ExoPlayer,
    coordinator: PlaybackQueueCoordinator,
    trackId: Long,
  ) {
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
      val mediaItems =
        window.items.map { it.toLightweightMediaItem(coordinator::resolveUri) }
      player.setMediaItems(mediaItems, window.currentOffset, 0L)
      player.shuffleModeEnabled = false
      applyEffectiveRepeatMode(player, coordinator)
      player.prepare()
      player.playWhenReady = playWhenReady
      if (playWhenReady) {
        ensureForegroundForPlayback()
        player.play()
      }
    } finally {
      isMutatingWindow = false
    }
    notifyAutoQueueChanged()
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

  private fun cancelPlaybackErrorRunnables() {
    retryRunnable?.let { mainHandler.removeCallbacks(it) }
    retryRunnable = null
    advanceRunnable?.let { mainHandler.removeCallbacks(it) }
    advanceRunnable = null
  }

  private fun buildOverlayMetadata(base: MediaMetadata, playlistName: String): MediaMetadata =
    base.buildUpon()
      .setTitle(playlistName)
      .setDisplayTitle(playlistName)
      .setArtist("Playlist")
      .setSubtitle(null)
      .build()

  private fun showPlaylistTitleOverlay(playlistName: String) {
    val clean = playlistName.trim()
    if (clean.isEmpty()) return
    clearPlaylistOverlayRunnable?.let { mainHandler.removeCallbacks(it) }
    playlistOverlayName = clean
    emitSessionMetadataChanged()
    val clearTask = Runnable { clearPlaylistTitleOverlay() }
    clearPlaylistOverlayRunnable = clearTask
    mainHandler.postDelayed(clearTask, PLAYLIST_OVERLAY_DURATION_MS)
  }

  private fun clearPlaylistTitleOverlay() {
    clearPlaylistOverlayRunnable?.let { mainHandler.removeCallbacks(it) }
    clearPlaylistOverlayRunnable = null
    if (playlistOverlayName == null) return
    playlistOverlayName = null
    emitSessionMetadataChanged()
  }

  @OptIn(UnstableApi::class)
  private fun emitSessionMetadataChanged() {
    val send = {
      val sp = sessionPlayerRef
      if (sp != null) {
        val effectiveMeta = sp.mediaMetadata
        val events =
          Player.Events(FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build())
        for (listener in sessionListeners) {
          try {
            listener.onMediaMetadataChanged(effectiveMeta)
            listener.onEvents(sp, events)
          } catch (_: Throwable) {
          }
        }
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      send()
    } else {
      mainHandler.post(send)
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

  private fun startPersistingPosition(
    app: NtmifyApplication,
    player: ExoPlayer,
    coordinator: PlaybackQueueCoordinator,
  ) {
    stopPersistingPosition()
    val task =
      object : Runnable {
        override fun run() {
          if (!player.isPlaying) {
            persistPositionRunnable = null
            return
          }
          savePlaybackSnapshot(app, player, coordinator)
          mainHandler.postDelayed(this, PERSIST_POSITION_INTERVAL_MS)
        }
      }
    persistPositionRunnable = task
    savePlaybackSnapshot(app, player, coordinator)
    mainHandler.postDelayed(task, PERSIST_POSITION_INTERVAL_MS)
  }

  private fun stopPersistingPosition() {
    persistPositionRunnable?.let { mainHandler.removeCallbacks(it) }
    persistPositionRunnable = null
  }

  private fun savePlaybackSnapshot(
    app: NtmifyApplication,
    player: ExoPlayer,
    coordinator: PlaybackQueueCoordinator,
  ) {
    try {
      if (player.playbackState == Player.STATE_IDLE) return
      val track = coordinator.getCurrentTrack() ?: return
      val posMs = player.currentPosition.coerceAtLeast(0L)
      app.persistPlaybackState(track.playlistId, track.id, posMs)
    } catch (_: Throwable) {
    }
  }

  @OptIn(UnstableApi::class)
  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == Intent.ACTION_MEDIA_BUTTON) {
      val keyEvent =
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
      if (
        keyEvent?.action == KeyEvent.ACTION_DOWN &&
          (keyEvent.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY ||
            keyEvent.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
            keyEvent.keyCode == KeyEvent.KEYCODE_HEADSETHOOK)
      ) {
        // Promote synchronously BEFORE ExoPlayer.play() requests audio focus. On Android 15+
        // (and Samsung One UI), AudioManager rejects requestAudioFocus() with
        // AUDIOFOCUS_REQUEST_FAILED if the mediaPlayback foreground service has not started yet.
        ensureForegroundForPlayback()
      }
    }
    return super.onStartCommand(intent, flags, startId)
  }

  @OptIn(UnstableApi::class)
  private fun ensureForegroundForPlayback() {
    if (isForegroundPromoted) return
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (nm != null && nm.getNotificationChannel(DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID) == null) {
          nm.createNotificationChannel(
            NotificationChannel(
              DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID,
              getString(R.string.app_name),
              NotificationManager.IMPORTANCE_LOW,
            )
          )
        }
      }
      val notification =
        NotificationCompat.Builder(this, DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID)
          .setSmallIcon(R.drawable.ic_music_note)
          .setContentTitle(getString(R.string.app_name))
          .setOngoing(true)
          .setSilent(true)
          .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
          .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
          .apply {
            openAppPendingIntent?.let { setContentIntent(it) }
            mediaSession?.let { setStyle(MediaStyleNotificationHelper.MediaStyle(it)) }
          }
          .build()
      val fgsType =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
          0
        }
      ServiceCompat.startForeground(
        this,
        DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID,
        notification,
        fgsType,
      )
      isForegroundPromoted = true
      Log.i("NtmifyPlayback", "ensureForegroundForPlayback ok")
    } catch (t: Throwable) {
      Log.w("NtmifyPlayback", "ensureForegroundForPlayback failed: ${t.javaClass.simpleName}: ${t.message}")
    }
  }

  private fun scheduleAudioFocusRetry(app: NtmifyApplication, player: ExoPlayer) {
    cancelAudioFocusRetry(resetCount = false)
    val attempt = audioFocusRetryCount
    if (attempt >= AUDIO_FOCUS_RETRY_DELAYS_MS.size) return
    val delayMs = AUDIO_FOCUS_RETRY_DELAYS_MS[attempt]
    audioFocusRetryCount = attempt + 1
    val runnable =
      Runnable {
        audioFocusRetryRunnable = null
        if (!app.awaitingFirstPlayingAfterAutoStart || player.mediaItemCount == 0 || player.isPlaying || player.playWhenReady) {
          return@Runnable
        }
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audioManager != null && audioManager.mode != AudioManager.MODE_NORMAL) {
          app.awaitingFirstPlayingAfterAutoStart = false
          return@Runnable
        }
        Log.i("NtmifyPlayback", "Retrying audio focus after cold-start loss (attempt ${attempt + 1}/${AUDIO_FOCUS_RETRY_DELAYS_MS.size})")
        ensureForegroundForPlayback()
        if (player.playbackState == Player.STATE_IDLE) {
          player.prepare()
        }
        player.playWhenReady = true
        player.play()
      }
    audioFocusRetryRunnable = runnable
    mainHandler.postDelayed(runnable, delayMs)
  }

  private fun cancelAudioFocusRetry(resetCount: Boolean) {
    audioFocusRetryRunnable?.let { mainHandler.removeCallbacks(it) }
    audioFocusRetryRunnable = null
    if (resetCount) {
      audioFocusRetryCount = 0
    }
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
    mediaSession

  override fun onTaskRemoved(rootIntent: Intent?) {
    val app = application as NtmifyApplication
    stopPersistingPosition()
    exoPlayerRef?.let { player -> savePlaybackSnapshot(app, player, app.queueCoordinator) }
    cancelAudioFocusRetry(resetCount = true)
    cancelPlaybackErrorRunnables()
    clearPlaylistOverlayRunnable?.let { mainHandler.removeCallbacks(it) }
    clearPlaylistOverlayRunnable = null
    playlistOverlayName = null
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
    app.awaitingFirstPlayingAfterAutoStart = false
    app.hasPerformedInitialRandomize = false
    app.queueCoordinator.setQueue(emptyList(), startIndex = 0)
    isForegroundPromoted = false
    try {
      stopForeground(STOP_FOREGROUND_REMOVE)
    } catch (_: Throwable) {
    }
    stopSelf()
  }

  override fun onDestroy() {
    val app = application as NtmifyApplication
    stopPersistingPosition()
    exoPlayerRef?.let { player -> savePlaybackSnapshot(app, player, app.queueCoordinator) }
    cancelAudioFocusRetry(resetCount = true)
    cancelPlaybackErrorRunnables()
    clearPlaylistOverlayRunnable?.let { mainHandler.removeCallbacks(it) }
    clearPlaylistOverlayRunnable = null
    playlistOverlayName = null
    serviceScope.cancel()
    mainHandler.removeCallbacksAndMessages(null)
    sessionListeners.clear()
    sessionPlayerRef = null
    app.liveProgressProvider = null
    exoPlayerRef = null
    openAppPendingIntent = null
    isForegroundPromoted = false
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
    app.isPlaybackServiceRunning = false
    app.isResumingPlayback = false
    app.awaitingFirstPlayingAfterAutoStart = false
    app.hasPerformedInitialRandomize = false
    app.queueCoordinator.setQueue(emptyList(), startIndex = 0)
    super.onDestroy()
  }
}
