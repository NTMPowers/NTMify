package com.example.playback

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.IntentCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.example.NtmifyApplication
import com.example.data.PlaylistSummary
import com.example.data.TrackEntity
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

/**
 * Pure media ID parsing and formatting helpers for the simplified Android Auto library tree.
 *
 * Hierarchy:
 * - [ROOT_ID]
 *   - [PLAYLISTS_ID] ("Playlists") -> `playlist:<id>` -> `play_playlist:<id>` ("Shuffle play") + tracks
 *   - [QUEUE_ID] ("Now playing") -> current queue tracks
 */
object AutoLibraryIds {
  const val ROOT_ID = "ntmify_root"
  const val PLAYLISTS_ID = "ntmify_playlists"
  const val QUEUE_ID = "ntmify_queue"
  const val MAX_QUEUE_CHILDREN = 100

  private const val PREFIX_PLAYLIST = "playlist:"
  private const val PREFIX_PLAY_PLAYLIST = "play_playlist:"
  private const val PREFIX_TRACK = "track:"

  fun playlistNode(playlistId: Long): String = "$PREFIX_PLAYLIST$playlistId"
  fun playPlaylistAction(playlistId: Long): String = "$PREFIX_PLAY_PLAYLIST$playlistId"
  fun trackNode(playlistId: Long, trackId: Long): String = "$PREFIX_TRACK$playlistId:$trackId"

  fun parsePlaylistNode(mediaId: String): Long? =
    mediaId.removePrefix(PREFIX_PLAYLIST)
      .takeIf { mediaId.startsWith(PREFIX_PLAYLIST) }
      ?.toLongOrNull()

  fun parsePlayPlaylistAction(mediaId: String): Long? =
    mediaId.removePrefix(PREFIX_PLAY_PLAYLIST)
      .takeIf { mediaId.startsWith(PREFIX_PLAY_PLAYLIST) }
      ?.toLongOrNull()

  fun parseTrackNode(mediaId: String): Pair<Long, Long>? {
    if (!mediaId.startsWith(PREFIX_TRACK)) return null
    val parts = mediaId.removePrefix(PREFIX_TRACK).split(':')
    if (parts.size != 2) return null
    val playlistId = parts[0].toLongOrNull() ?: return null
    val trackId = parts[1].toLongOrNull() ?: return null
    return playlistId to trackId
  }

  fun <T> paginate(items: List<T>, page: Int, pageSize: Int): List<T> {
    if (pageSize <= 0 || page < 0) return items
    val from = page * pageSize
    if (from >= items.size) return emptyList()
    val to = (from + pageSize).coerceAtMost(items.size)
    return items.subList(from, to)
  }
}

/**
 * Simplified Media3 [MediaLibrarySession.Callback] powering Android Auto views
 * (Playlists, Shuffle play, Now playing, search, and playback resumption)
 * while preserving all custom commands used by the phone/DeX/TV app.
 */
@OptIn(UnstableApi::class)
class NtmifyAutoLibraryCallback(
  private val app: NtmifyApplication,
  private val scope: CoroutineScope,
  private val autoActionButtons: List<CommandButton>,
  private val onCustomCommandAction: (action: String, args: Bundle) -> Unit,
  private val onPrepareAutoPlayback: (startPlayback: Boolean) -> Unit,
  private val onEnsureForeground: () -> Unit = {},
) : MediaLibrarySession.Callback {

  private val mainHandler = Handler(Looper.getMainLooper())
  private val resumptionLock = Any()
  private var activeResumptionFuture: SettableFuture<MediaSession.MediaItemsWithStartPosition>? = null

  private fun defaultListParams(): LibraryParams {
    val extras =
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
    return LibraryParams.Builder().setExtras(extras).build()
  }

  override fun onConnect(
    session: MediaSession,
    controller: MediaSession.ControllerInfo,
  ): MediaSession.ConnectionResult {
    val availableSessionCommands =
      MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
        .apply { PlaybackCommands.ALL_CUSTOM_COMMANDS.forEach { add(it) } }
        .build()
    // Remove seek and skip commands from the Android Auto transport row so both the small
    // dashboard card and full player surface Remove from playlist and Switch playlist alongside
    // Play/Pause (while steering-wheel keys and in-app buttons continue skipping via custom actions).
    val availablePlayerCommands =
      MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
        .remove(Player.COMMAND_SEEK_BACK)
        .remove(Player.COMMAND_SEEK_FORWARD)
        .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
        .remove(Player.COMMAND_SEEK_TO_NEXT)
        .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        .build()
    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
      .setAvailableSessionCommands(availableSessionCommands)
      .setAvailablePlayerCommands(availablePlayerCommands)
      .setCustomLayout(autoActionButtons)
      .setMediaButtonPreferences(autoActionButtons)
      .build()
  }

  override fun onMediaButtonEvent(
    session: MediaSession,
    controllerInfo: MediaSession.ControllerInfo,
    intent: Intent,
  ): Boolean {
    val keyEvent = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
    if (keyEvent?.action == KeyEvent.ACTION_DOWN) {
      when (keyEvent.keyCode) {
        KeyEvent.KEYCODE_MEDIA_NEXT -> {
          onCustomCommandAction(PlaybackCommands.ACTION_SKIP_NEXT, Bundle.EMPTY)
          return true
        }
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
          onCustomCommandAction(PlaybackCommands.ACTION_SKIP_PREVIOUS, Bundle.EMPTY)
          return true
        }
        KeyEvent.KEYCODE_MEDIA_PAUSE,
        KeyEvent.KEYCODE_MEDIA_STOP -> {
          app.awaitingFirstPlayingAfterAutoStart = false
        }
        KeyEvent.KEYCODE_MEDIA_PLAY,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_HEADSETHOOK -> {
          if (keyEvent.repeatCount > 0) return true
          val player = session.player
          Log.i(
            "NtmifyPlayback",
            "onMediaButtonEvent key=${keyEvent.keyCode} ctrlVer=${controllerInfo.controllerVersion} items=${player.mediaItemCount} isPlaying=${player.isPlaying} playWhenReady=${player.playWhenReady} resuming=${app.isResumingPlayback} awaitingFirst=${app.awaitingFirstPlayingAfterAutoStart}",
          )
          // 1. Resumption already in flight (local or slow network share): swallow duplicate presses.
          if (app.isResumingPlayback) {
            return true
          }
          // 2. Empty player (cold start / after exit): trigger onPlaybackResumption directly so we
          // bypass Media3 1.6.1's cold-start bug where PLAY_PAUSE/HEADSETHOOK routes through
          // Util.handlePlayPauseButtonAction() (never calling onPlaybackResumption and setting
          // playWhenReady=true with 0 items) and PLAY/HEADSETHOOK gets dropped before the
          // MediaNotificationManager controller finishes connecting asynchronously.
          if (player.mediaItemCount == 0) {
            app.awaitingFirstPlayingAfterAutoStart = true
            onPlaybackResumption(session, controllerInfo)
            return true
          }
          // 3. Initial auto-start is still loading/buffering (works for local AND 3s+ shares):
          // do not toggle it to paused on a duplicate PLAY_PAUSE/HEADSETHOOK event.
          if (!player.isPlaying && player.playWhenReady && app.awaitingFirstPlayingAfterAutoStart) {
            if (player.playbackState == Player.STATE_IDLE) {
              player.prepare()
            }
            player.play()
            return true
          }
          // 4. Player has items loaded and is paused/ended: start playback immediately.
          if (
            !player.isPlaying &&
              (!player.playWhenReady || keyEvent.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY)
          ) {
            if (player.playbackState == Player.STATE_ENDED) {
              player.seekToDefaultPosition()
            }
            if (player.playbackState == Player.STATE_IDLE) {
              player.prepare()
            }
            player.playWhenReady = true
            player.play()
            return true
          }
          // 5. Already playing + explicit PLAY: no-op.
          if (keyEvent.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) {
            return true
          }
        }
      }
    }
    return super.onMediaButtonEvent(session, controllerInfo, intent)
  }

  override fun onCustomCommand(
    session: MediaSession,
    controller: MediaSession.ControllerInfo,
    customCommand: SessionCommand,
    args: Bundle,
  ): ListenableFuture<SessionResult> {
    try {
      onCustomCommandAction(customCommand.customAction, args)
    } catch (_: Throwable) {
    }
    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
  }

  override fun onGetLibraryRoot(
    session: MediaLibrarySession,
    browser: MediaSession.ControllerInfo,
    params: LibraryParams?,
  ): ListenableFuture<LibraryResult<MediaItem>> {
    val root =
      buildBrowsableFolder(
        mediaId = AutoLibraryIds.ROOT_ID,
        title = "NTMify",
        subtitle = "Music",
        mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
      )
    return Futures.immediateFuture(LibraryResult.ofItem(root, defaultListParams()))
  }

  override fun onGetChildren(
    session: MediaLibrarySession,
    browser: MediaSession.ControllerInfo,
    parentId: String,
    page: Int,
    pageSize: Int,
    params: LibraryParams?,
  ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
    val future = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
    val listParams = defaultListParams()

    when {
      parentId == AutoLibraryIds.ROOT_ID -> {
        val items =
          listOf(
            buildBrowsableFolder(
              mediaId = AutoLibraryIds.PLAYLISTS_ID,
              title = "Playlists",
              subtitle = "Shuffled playback",
              mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
            ),
            buildBrowsableFolder(
              mediaId = AutoLibraryIds.QUEUE_ID,
              title = "Now playing",
              subtitle = "Current queue",
              mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
            ),
          )
        future.set(
          LibraryResult.ofItemList(
            ImmutableList.copyOf(AutoLibraryIds.paginate(items, page, pageSize)),
            listParams,
          )
        )
      }

      parentId == AutoLibraryIds.PLAYLISTS_ID -> {
        scope.launch(Dispatchers.IO) {
          val playlists = runCatching { app.playlistRepository.getPlaylistsOnce() }.getOrDefault(emptyList())
          val items = playlists.map { it.toAutoPlaylistFolder() }
          future.set(
            LibraryResult.ofItemList(
              ImmutableList.copyOf(AutoLibraryIds.paginate(items, page, pageSize)),
              listParams,
            )
          )
        }
      }

      parentId == AutoLibraryIds.QUEUE_ID -> {
        val unavailable = app.queueCoordinator.getUnavailableSourceKeys()
        val currentTrackId = app.queueCoordinator.getCurrentTrackId()
        val ordered =
          app.queueCoordinator.getQueueFromCurrent().take(AutoLibraryIds.MAX_QUEUE_CHILDREN)
        val paged = AutoLibraryIds.paginate(ordered, page, pageSize)
        val items = paged.map { it.toAutoPlayableItem(unavailable, isCurrent = it.id == currentTrackId) }
        future.set(LibraryResult.ofItemList(ImmutableList.copyOf(items), listParams))
      }

      else -> {
        val playlistId = AutoLibraryIds.parsePlaylistNode(parentId)
        if (playlistId == null) {
          future.set(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
        } else {
          scope.launch(Dispatchers.IO) {
            val playlist = runCatching { app.playlistRepository.getPlaylistOnce(playlistId) }.getOrNull()
            if (playlist == null) {
              future.set(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
              return@launch
            }
            val tracks = runCatching { app.playlistRepository.getTracksOnce(playlistId) }.getOrDefault(emptyList())
            val unavailable = app.sourceAvailabilityMonitor.unavailableKeys.value
            val combined = ArrayList<MediaItem>(tracks.size + 1)
            if (tracks.isNotEmpty()) {
              combined.add(
                MediaItem.Builder()
                  .setMediaId(AutoLibraryIds.playPlaylistAction(playlist.id))
                  .setMediaMetadata(
                    MediaMetadata.Builder()
                      .setTitle("Shuffle play")
                      .setSubtitle("${playlist.name} • ${tracks.size} ${if (tracks.size == 1) "track" else "tracks"}")
                      .setIsBrowsable(false)
                      .setIsPlayable(true)
                      .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
                      .build()
                  )
                  .build()
              )
            }
            tracks.forEach { combined.add(it.toAutoPlayableItem(unavailable)) }
            future.set(
              LibraryResult.ofItemList(
                ImmutableList.copyOf(AutoLibraryIds.paginate(combined, page, pageSize)),
                listParams,
              )
            )
          }
        }
      }
    }
    return future
  }

  override fun onGetItem(
    session: MediaLibrarySession,
    browser: MediaSession.ControllerInfo,
    mediaId: String,
  ): ListenableFuture<LibraryResult<MediaItem>> {
    val future = SettableFuture.create<LibraryResult<MediaItem>>()
    when (mediaId) {
      AutoLibraryIds.ROOT_ID ->
        future.set(
          LibraryResult.ofItem(
            buildBrowsableFolder(AutoLibraryIds.ROOT_ID, "NTMify", "Music", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
            null,
          )
        )
      AutoLibraryIds.PLAYLISTS_ID ->
        future.set(
          LibraryResult.ofItem(
            buildBrowsableFolder(AutoLibraryIds.PLAYLISTS_ID, "Playlists", "Shuffled playback", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
            null,
          )
        )
      AutoLibraryIds.QUEUE_ID ->
        future.set(
          LibraryResult.ofItem(
            buildBrowsableFolder(AutoLibraryIds.QUEUE_ID, "Now playing", "Current queue", MediaMetadata.MEDIA_TYPE_PLAYLIST),
            null,
          )
        )
      else -> {
        val playlistId = AutoLibraryIds.parsePlaylistNode(mediaId) ?: AutoLibraryIds.parsePlayPlaylistAction(mediaId)
        val trackRef = AutoLibraryIds.parseTrackNode(mediaId)
        scope.launch(Dispatchers.IO) {
          when {
            playlistId != null -> {
              val summary = app.playlistRepository.getPlaylistsOnce().firstOrNull { it.id == playlistId }
              if (summary == null) {
                future.set(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
              } else {
                val item =
                  if (AutoLibraryIds.parsePlayPlaylistAction(mediaId) != null) {
                    MediaItem.Builder()
                      .setMediaId(AutoLibraryIds.playPlaylistAction(summary.id))
                      .setMediaMetadata(
                        MediaMetadata.Builder()
                          .setTitle("Shuffle play")
                          .setSubtitle(summary.name)
                          .setIsBrowsable(false)
                          .setIsPlayable(true)
                          .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
                          .build()
                      )
                      .build()
                  } else {
                    summary.toAutoPlaylistFolder()
                  }
                future.set(LibraryResult.ofItem(item, null))
              }
            }
            trackRef != null -> {
              val track = app.playlistRepository.getTracksOnce(trackRef.first).firstOrNull { it.id == trackRef.second }
              if (track == null) {
                future.set(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
              } else {
                future.set(
                  LibraryResult.ofItem(
                    track.toAutoPlayableItem(app.sourceAvailabilityMonitor.unavailableKeys.value),
                    null,
                  )
                )
              }
            }
            else -> future.set(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
          }
        }
      }
    }
    return future
  }

  override fun onSearch(
    session: MediaLibrarySession,
    browser: MediaSession.ControllerInfo,
    query: String,
    params: LibraryParams?,
  ): ListenableFuture<LibraryResult<Void>> {
    val cleanQuery = query.trim()
    val future = SettableFuture.create<LibraryResult<Void>>()
    scope.launch(Dispatchers.IO) {
      val count =
        if (cleanQuery.isEmpty()) 0
        else runCatching { app.playlistRepository.searchTracks(cleanQuery).size }.getOrDefault(0)
      session.notifySearchResultChanged(browser, query, count, params)
      future.set(LibraryResult.ofVoid(params))
    }
    return future
  }

  override fun onGetSearchResult(
    session: MediaLibrarySession,
    browser: MediaSession.ControllerInfo,
    query: String,
    page: Int,
    pageSize: Int,
    params: LibraryParams?,
  ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
    val cleanQuery = query.trim()
    if (cleanQuery.isEmpty()) {
      return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.of(), params))
    }
    val future = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
    scope.launch(Dispatchers.IO) {
      val matches = runCatching { app.playlistRepository.searchTracks(cleanQuery) }.getOrDefault(emptyList())
      val unavailable = app.sourceAvailabilityMonitor.unavailableKeys.value
      val items = AutoLibraryIds.paginate(matches, page, pageSize).map { it.toAutoPlayableItem(unavailable) }
      future.set(LibraryResult.ofItemList(ImmutableList.copyOf(items), params))
    }
    return future
  }

  override fun onSetMediaItems(
    mediaSession: MediaSession,
    controller: MediaSession.ControllerInfo,
    mediaItems: List<MediaItem>,
    startIndex: Int,
    startPositionMs: Long,
  ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
    val requested = mediaItems.getOrNull(startIndex.coerceIn(0, maxOf(0, mediaItems.lastIndex)))
      ?: mediaItems.firstOrNull()
      ?: return Futures.immediateFuture(
        MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L)
      )

    val requestedId = requested.mediaId
    val shufflePlaylistId = AutoLibraryIds.parsePlayPlaylistAction(requestedId)
    val browsePlaylistId = AutoLibraryIds.parsePlaylistNode(requestedId)
    val trackRef = AutoLibraryIds.parseTrackNode(requestedId)
    val plainTrackId = requestedId.toLongOrNull()

    val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
    scope.launch(Dispatchers.IO) {
      val windowItems: List<MediaItem>
      var targetOffset = 0

      when {
        shufflePlaylistId != null || browsePlaylistId != null -> {
          val targetPlaylistId = shufflePlaylistId ?: browsePlaylistId!!
          val playlistName = app.playlistRepository.getPlaylistOnce(targetPlaylistId)?.name.orEmpty()
          val shuffled = app.playlistRepository.randomizeOnPlaylistStart(targetPlaylistId)
          app.preferencesRepository.setActivePlaylistId(targetPlaylistId)
          app.hasPerformedInitialRandomize = true
          app.sourceAvailabilityMonitor.registerTracks(shuffled)
          app.queueCoordinator.setPlaylistName(playlistName)
          app.queueCoordinator.setUnavailableSourceKeys(app.sourceAvailabilityMonitor.unavailableKeys.value)
          app.queueCoordinator.setQueue(shuffled, startIndex = 0)
          onPrepareAutoPlayback(false)
          val window = app.queueCoordinator.buildRollingWindow()
          windowItems =
            window.items.map { it.toLightweightMediaItem(app.queueCoordinator::resolveUri) }
          targetOffset = window.currentOffset
        }

        trackRef != null -> {
          val (playlistId, trackId) = trackRef
          val currentQueue = app.queueCoordinator.getQueueSnapshot()
          val queueIdx = currentQueue.indexOfFirst { it.id == trackId }
          val playlistName: String
          if (queueIdx >= 0) {
            playlistName = app.queueCoordinator.getPlaylistName()
            app.queueCoordinator.setCurrentIndex(queueIdx)
          } else {
            playlistName = app.playlistRepository.getPlaylistOnce(playlistId)?.name.orEmpty()
            val tracks = app.playlistRepository.getTracksOnce(playlistId)
            val idx = tracks.indexOfFirst { it.id == trackId }.coerceAtLeast(0)
            app.preferencesRepository.setActivePlaylistId(playlistId)
            app.hasPerformedInitialRandomize = true
            app.sourceAvailabilityMonitor.registerTracks(tracks)
            app.queueCoordinator.setPlaylistName(playlistName)
            app.queueCoordinator.setUnavailableSourceKeys(app.sourceAvailabilityMonitor.unavailableKeys.value)
            app.queueCoordinator.setQueue(tracks, startIndex = idx)
          }
          onPrepareAutoPlayback(false)
          val window = app.queueCoordinator.buildRollingWindow()
          windowItems =
            window.items.map { it.toLightweightMediaItem(app.queueCoordinator::resolveUri) }
          targetOffset = window.currentOffset
        }

        plainTrackId != null -> {
          val currentQueue = app.queueCoordinator.getQueueSnapshot()
          val queueIdx = currentQueue.indexOfFirst { it.id == plainTrackId }
          if (queueIdx >= 0) {
            app.queueCoordinator.setCurrentIndex(queueIdx)
          }
          onPrepareAutoPlayback(false)
          val window = app.queueCoordinator.buildRollingWindow()
          windowItems =
            window.items.map { it.toLightweightMediaItem(app.queueCoordinator::resolveUri) }
          targetOffset = window.currentOffset
        }

        else -> {
          windowItems = mediaItems
          targetOffset = startIndex.coerceIn(0, maxOf(0, mediaItems.lastIndex))
        }
      }

      future.set(MediaSession.MediaItemsWithStartPosition(windowItems, targetOffset, 0L))
      notifyQueueChildrenChanged(mediaSession)
    }
    return future
  }

  override fun onAddMediaItems(
    mediaSession: MediaSession,
    controller: MediaSession.ControllerInfo,
    mediaItems: List<MediaItem>,
  ): ListenableFuture<List<MediaItem>> {
    val resolved =
      mediaItems.map { item ->
        val trackRef = AutoLibraryIds.parseTrackNode(item.mediaId)
        val trackId = trackRef?.second ?: item.mediaId.toLongOrNull()
        val track = app.queueCoordinator.getTrackById(trackId)
        track?.toLightweightMediaItem(app.queueCoordinator::resolveUri) ?: item
      }
    return Futures.immediateFuture(resolved)
  }

  override fun onPlaybackResumption(
    mediaSession: MediaSession,
    controller: MediaSession.ControllerInfo,
  ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
    synchronized(resumptionLock) {
      val existing = activeResumptionFuture
      if (existing != null && !existing.isDone) {
        return existing
      }
      val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
      activeResumptionFuture = future
      app.isResumingPlayback = true
      app.awaitingFirstPlayingAfterAutoStart = true
      Log.i("NtmifyPlayback", "onPlaybackResumption started")
      scope.launch(Dispatchers.IO) {
        try {
          app.awaitHostsLoaded()
          val prefs = app.preferencesRepository.preferences.firstOrNull()
          val playlists = app.playlistRepository.getPlaylistsOnce()
          val targetPlaylist =
            prefs?.activePlaylistId?.let { savedId -> playlists.firstOrNull { it.id == savedId } }
              ?: playlists.firstOrNull()

          if (targetPlaylist == null) {
            mainHandler.post {
              app.awaitingFirstPlayingAfterAutoStart = false
              completeResumption(future) {
                future.setException(IllegalStateException("No playlist available to play."))
              }
            }
            return@launch
          }

          // Freshly re-randomize on playback resumption so headphone/cold start starts a new shuffle.
          val shuffled = app.playlistRepository.randomizeOnPlaylistStart(targetPlaylist.id)
          if (shuffled.isEmpty()) {
            mainHandler.post {
              app.awaitingFirstPlayingAfterAutoStart = false
              completeResumption(future) {
                future.setException(IllegalStateException("Active playlist has no playable tracks."))
              }
            }
            return@launch
          }

          app.hasPerformedInitialRandomize = true
          app.sourceAvailabilityMonitor.registerTracks(shuffled)
          app.queueCoordinator.setPlaylistName(targetPlaylist.name)
          app.queueCoordinator.setUnavailableSourceKeys(app.sourceAvailabilityMonitor.unavailableKeys.value)
          app.queueCoordinator.setQueue(shuffled, startIndex = 0)
          val window = app.queueCoordinator.buildRollingWindow()
          val result =
            MediaSession.MediaItemsWithStartPosition(
              window.items.map { it.toLightweightMediaItem(app.queueCoordinator::resolveUri) },
              window.currentOffset,
              0L,
            )
          mainHandler.post {
            Log.i("NtmifyPlayback", "onPlaybackResumption delivering ${result.mediaItems.size} items")
            onEnsureForeground()
            app.awaitingFirstPlayingAfterAutoStart = true
            completeResumption(future) {
              future.set(result)
            }
            onPrepareAutoPlayback(true)
          }
          notifyQueueChildrenChanged(mediaSession)
        } catch (t: Throwable) {
          mainHandler.post {
            app.awaitingFirstPlayingAfterAutoStart = false
            completeResumption(future) {
              future.setException(t)
            }
          }
        }
      }
      return future
    }
  }

  private fun completeResumption(
    future: SettableFuture<MediaSession.MediaItemsWithStartPosition>,
    deliver: () -> Unit,
  ) {
    synchronized(resumptionLock) {
      if (activeResumptionFuture === future) {
        activeResumptionFuture = null
      }
      app.isResumingPlayback = false
    }
    deliver()
  }

  private fun notifyQueueChildrenChanged(mediaSession: MediaSession) {
    if (mediaSession !is MediaLibrarySession) return
    mainHandler.post {
      try {
        val count =
          app.queueCoordinator.getQueueFromCurrent().size.coerceAtMost(AutoLibraryIds.MAX_QUEUE_CHILDREN)
        mediaSession.connectedControllers.forEach { controller ->
          mediaSession.notifyChildrenChanged(controller, AutoLibraryIds.QUEUE_ID, count, null)
        }
        mediaSession.notifyChildrenChanged(AutoLibraryIds.QUEUE_ID, count, null)
      } catch (_: Throwable) {
      }
    }
  }

  private fun buildBrowsableFolder(
    mediaId: String,
    title: String,
    subtitle: String,
    mediaType: Int,
  ): MediaItem =
    MediaItem.Builder()
      .setMediaId(mediaId)
      .setMediaMetadata(
        MediaMetadata.Builder()
          .setTitle(title)
          .setSubtitle(subtitle)
          .setIsBrowsable(true)
          .setIsPlayable(false)
          .setMediaType(mediaType)
          .build()
      )
      .build()

  private fun PlaylistSummary.toAutoPlaylistFolder(): MediaItem {
    val trackLabel = "$trackCount ${if (trackCount == 1) "track" else "tracks"}"
    return MediaItem.Builder()
      .setMediaId(AutoLibraryIds.playlistNode(id))
      .setMediaMetadata(
        MediaMetadata.Builder()
          .setTitle(name)
          .setSubtitle(trackLabel)
          .setIsBrowsable(false)
          .setIsPlayable(true)
          .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
          .build()
      )
      .build()
  }

  private fun TrackEntity.toAutoPlayableItem(
    unavailableKeys: Set<String>,
    isCurrent: Boolean = false,
  ): MediaItem {
    val isUnavailable = availabilityKey in unavailableKeys
    val subtitle =
      buildList {
        if (isCurrent) add("Now playing")
        if (artist.isNotBlank()) add(artist)
        if (isUnavailable) add("Unavailable")
      }.joinToString(" • ")
    val metadata =
      MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        .setSubtitle(subtitle)
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        .apply {
          if (!artworkPath.isNullOrBlank()) {
            val file = File(artworkPath)
            if (file.exists()) {
              setArtworkUri(Uri.fromFile(file))
            }
          }
        }
        .build()
    return MediaItem.Builder()
      .setMediaId(AutoLibraryIds.trackNode(playlistId, id))
      .setMediaMetadata(metadata)
      .build()
  }
}
