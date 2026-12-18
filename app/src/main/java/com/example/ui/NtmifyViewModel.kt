package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.NtmifyApplication
import com.example.data.PlaylistEntity
import com.example.data.PlaylistFolderEntity
import com.example.data.PlaylistRepository
import com.example.data.PlaylistSummary
import com.example.data.RepeatModePref
import com.example.data.SavedHostEntity
import com.example.data.ThemeMode
import com.example.data.TrackEntity
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.lyrics.LyricsParser
import com.example.lyrics.ParsedLyrics
import com.example.playback.PlaybackController
import com.example.playback.PlaybackProgress
import com.example.playback.PlaybackState
import com.example.smb.DiscoveredNasHost
import com.example.smb.FolderScanTarget
import com.example.smb.ScanProgress
import com.example.smb.SmbCredentials
import com.example.smb.SmbDirectoryItem
import com.example.smb.SmbRepository
import com.example.smb.ZeroConfigDiscovery
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppDestination {
  PLAYER,
  PLAYLISTS,
  NAS,
}

data class HostTarget(
  val hostAddress: String,
  val displayName: String,
  val port: Int = 445,
  val useGuest: Boolean = true,
  val username: String = "",
)

data class NasBrowserState(
  val discoveredHosts: List<DiscoveredNasHost> = emptyList(),
  val savedHosts: List<SavedHostEntity> = emptyList(),
  val isDiscovering: Boolean = false,
  val selectedHost: HostTarget? = null,
  val shares: List<String> = emptyList(),
  val selectedShare: String? = null,
  val breadcrumbs: List<String> = emptyList(),
  val entries: List<SmbDirectoryItem> = emptyList(),
  val isLoadingEntries: Boolean = false,
  val isScanning: Boolean = false,
  val scanProgress: ScanProgress? = null,
  val errorMessage: String? = null,
  val targetPlaylistId: Long? = null,
  val selectedFolders: Map<String, FolderScanTarget> = emptyMap(),
  val savedPlaylistFolders: List<PlaylistFolderEntity> = emptyList(),
)

data class NtmifyUiState(
  val destination: AppDestination = AppDestination.PLAYER,
  val playlists: List<PlaylistSummary> = emptyList(),
  val activePlaylist: PlaylistEntity? = null,
  val queueTracks: List<TrackEntity> = emptyList(),
  val filteredQueueTracks: List<TrackEntity> = emptyList(),
  val currentTrack: TrackEntity? = null,
  val playback: PlaybackState = PlaybackState(),
  val preferences: UserPreferences = UserPreferences(),
  val queueSearchQuery: String = "",
  val appliedPlaybackFilter: String = "",
  val scrollToTopTrigger: Int = 0,
  val isFullscreen: Boolean = true,
  val isReady: Boolean = false,
) {
  val hasUnappliedFilter: Boolean
    get() = queueSearchQuery.trim() != appliedPlaybackFilter

  val shouldKeepScreenOn: Boolean
    get() = preferences.keepScreenOnWhilePlaying && playback.isPlaying
}

sealed interface UiEvent {
  data class TrackRemoved(val track: TrackEntity) : UiEvent
  data class Message(val text: String) : UiEvent
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class NtmifyViewModel(
  private val playlistRepository: PlaylistRepository,
  private val preferencesRepository: UserPreferencesRepository,
  private val smbRepository: SmbRepository,
  private val zeroConfigDiscovery: ZeroConfigDiscovery,
  private val playbackController: PlaybackController,
) : ViewModel() {

  private val destinationFlow = MutableStateFlow(AppDestination.PLAYER)
  private val queueSearchFlow = MutableStateFlow("")
  private val appliedFilterFlow = MutableStateFlow("")
  private val scrollTriggerFlow = MutableStateFlow(0)
  private val fullscreenFlow = MutableStateFlow(true)

  private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
  val events: SharedFlow<UiEvent> = _events.asSharedFlow()

  private val _nasState = MutableStateFlow(NasBrowserState())
  val nasState: StateFlow<NasBrowserState> = _nasState.asStateFlow()

  private val _currentLyrics = MutableStateFlow(ParsedLyrics(emptyList(), isSynced = false))
  val currentLyrics: StateFlow<ParsedLyrics> = _currentLyrics.asStateFlow()

  val playbackProgress: StateFlow<PlaybackProgress> = playbackController.progress

  private var discoveryJob: Job? = null
  private var discoveryTimeoutJob: Job? = null
  private var scanJob: Job? = null
  private var lyricsJob: Job? = null
  private var lastUndoTrack: TrackEntity? = null
  private var hasInitializedQueue = false
  private val lyricsCheckedTrackIds = HashSet<Long>()

  private val activePlaylistIdFlow =
    combine(playlistRepository.playlists, preferencesRepository.preferences) { lists, prefs ->
      val savedId = prefs.activePlaylistId
      when {
        savedId != null && lists.any { it.id == savedId } -> savedId
        lists.isNotEmpty() -> lists.first().id
        else -> null
      }
    }.distinctUntilChanged()

  private val activePlaylistFlow =
    activePlaylistIdFlow.flatMapLatest { id ->
      if (id == null) flowOf(null) else playlistRepository.observePlaylist(id)
    }

  private val activeTracksFlow =
    activePlaylistIdFlow.flatMapLatest { id ->
      if (id == null) flowOf(emptyList()) else playlistRepository.observeTracks(id)
    }

  private val filteredTracksFlow =
    combine(activeTracksFlow, queueSearchFlow) { tracks, search ->
      val q = search.trim().lowercase(Locale.ROOT)
      if (q.isEmpty()) {
        tracks
      } else {
        tracks.filter {
          it.title.contains(q, ignoreCase = true) ||
            it.artist.contains(q, ignoreCase = true) ||
            it.album.contains(q, ignoreCase = true)
        }
      }
    }.flowOn(Dispatchers.Default)

  private data class QueueSnapshot(
    val tracks: List<TrackEntity>,
    val filteredTracks: List<TrackEntity>,
    val searchQuery: String,
    val activePlaylist: PlaylistEntity?,
    val playlists: List<PlaylistSummary>,
  )

  private val queueSnapshotFlow =
    combine(
      playlistRepository.playlists,
      activePlaylistFlow,
      activeTracksFlow,
      filteredTracksFlow,
      queueSearchFlow,
    ) { playlists, activePlaylist, tracks, filteredTracks, search ->
      QueueSnapshot(
        tracks = tracks,
        filteredTracks = filteredTracks,
        searchQuery = search,
        activePlaylist = activePlaylist,
        playlists = playlists,
      )
    }

  val uiState: StateFlow<NtmifyUiState> =
    combine(
      destinationFlow,
      queueSnapshotFlow,
      playbackController.state,
      combine(preferencesRepository.preferences, scrollTriggerFlow, fullscreenFlow, ::Triple),
      appliedFilterFlow,
    ) { dest, queue, playback, (prefs, scrollTrigger, isFullscreen), appliedFilter ->
      val resolvedCurrentTrack =
        playback.currentTrackId?.let { id ->
          queue.filteredTracks.firstOrNull { it.id == id }
            ?: queue.tracks.firstOrNull { it.id == id }
        } ?: queue.filteredTracks.firstOrNull()

      NtmifyUiState(
        destination = dest,
        playlists = queue.playlists,
        activePlaylist = queue.activePlaylist,
        queueTracks = queue.tracks,
        filteredQueueTracks = queue.filteredTracks,
        currentTrack = resolvedCurrentTrack,
        playback = playback,
        preferences = prefs,
        queueSearchQuery = queue.searchQuery,
        appliedPlaybackFilter = appliedFilter,
        scrollToTopTrigger = scrollTrigger,
        isFullscreen = isFullscreen,
        isReady = true,
      )
    }
      .flowOn(Dispatchers.Default)
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NtmifyUiState(),
      )

  init {
    playbackController.connect()
    // Run bounded discovery briefly on startup so saved/LAN hosts are warm without running 24/7 mDNS
    startZeroConfigDiscovery(autoStopAfterMs = 12_000L)

    viewModelScope.launch {
      playlistRepository.savedHosts.collect { saved ->
        _nasState.update { it.copy(savedHosts = saved) }
      }
    }

    // Restore last playlist queue into MediaController and start playback automatically on launch
    viewModelScope.launch {
      combine(activeTracksFlow, preferencesRepository.preferences) { tracks, prefs ->
        tracks to prefs
      }.collect { (tracks, prefs) ->
        if (!hasInitializedQueue && tracks.isNotEmpty()) {
          hasInitializedQueue = true
          destinationFlow.value = AppDestination.PLAYER
          playbackController.setRepeatMode(prefs.repeatMode)
          val startIdx =
            prefs.lastTrackId?.let { lastId ->
              tracks.indexOfFirst { it.id == lastId }.takeIf { it >= 0 }
            } ?: 0
          if (playbackController.state.value.currentTrackId == null) {
            playbackController.loadQueue(tracks, startIndex = startIdx, playWhenReady = true)
          }
        }
      }
    }

    // Clear applied playback filter when active playlist changes
    viewModelScope.launch {
      activePlaylistIdFlow.collect {
        appliedFilterFlow.value = ""
      }
    }

    // Remember last played track & load timed lyrics on track changes
    viewModelScope.launch {
      uiState
        .map { it.currentTrack }
        .distinctUntilChanged { a, b -> a?.id == b?.id && a?.lyricsPath == b?.lyricsPath }
        .collect { track ->
          if (track != null) {
            preferencesRepository.setLastTrackId(track.id)
          }
          loadLyricsForTrack(track)
        }
    }
  }

  private fun loadLyricsForTrack(track: TrackEntity?) {
    lyricsJob?.cancel()
    if (track == null) {
      _currentLyrics.value = ParsedLyrics(emptyList(), isSynced = false)
      return
    }
    lyricsJob =
      viewModelScope.launch {
        val localPath = track.lyricsPath
        if (!localPath.isNullOrBlank()) {
          val parsed =
            withContext(Dispatchers.IO) {
              runCatching {
                val f = File(localPath)
                if (f.exists()) LyricsParser.parse(f.readText()) else null
              }.getOrNull()
            }
          if (parsed != null) {
            _currentLyrics.value = parsed
            return@launch
          }
        }

        _currentLyrics.value = ParsedLyrics(emptyList(), isSynced = false)
        if (track.id !in lyricsCheckedTrackIds) {
          lyricsCheckedTrackIds.add(track.id)
          val fetchedPath = smbRepository.fetchLyricsForTrack(track)
          if (!fetchedPath.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
              playlistRepository.updateTrackLyricsPath(track.id, fetchedPath)
            }
            val parsed =
              withContext(Dispatchers.IO) {
                runCatching { LyricsParser.parse(File(fetchedPath).readText()) }.getOrNull()
              }
            if (parsed != null) {
              _currentLyrics.value = parsed
            }
          }
        }
      }
  }

  fun setDestination(dest: AppDestination) {
    destinationFlow.value = dest
    if (dest == AppDestination.NAS) {
      startZeroConfigDiscovery(autoStopAfterMs = 25_000L)
    } else {
      stopZeroConfigDiscovery()
    }
  }

  fun setQueueSearchQuery(query: String) {
    queueSearchFlow.value = query
  }

  fun commitQueueFilter() {
    val query = queueSearchFlow.value.trim()
    applyPlaybackFilterInternal(query)
  }

  fun clearQueueFilter() {
    queueSearchFlow.value = ""
    if (appliedFilterFlow.value.isNotEmpty()) {
      applyPlaybackFilterInternal("")
    }
  }

  private fun applyPlaybackFilterInternal(query: String) {
    val allTracks = uiState.value.queueTracks
    if (allTracks.isEmpty()) return
    val filtered = filterTracks(allTracks, query)
    if (query.isNotEmpty() && filtered.isEmpty()) {
      _events.tryEmit(UiEvent.Message("No tracks match \"$query\""))
      return
    }
    appliedFilterFlow.value = query
    val currentId = playbackController.state.value.currentTrackId
    if (currentId != null && filtered.any { it.id == currentId }) {
      playbackController.syncReorderedQueue(filtered, anchorTrackId = currentId)
    } else if (filtered.isNotEmpty()) {
      hasInitializedQueue = true
      playbackController.loadQueue(filtered, startIndex = 0, playWhenReady = true)
      scrollTriggerFlow.update { it + 1 }
    }
  }

  // --- Playback & Playlist Queue Actions ---

  fun selectPlaylist(playlistId: Long, autoPlay: Boolean = true) {
    viewModelScope.launch {
      preferencesRepository.setActivePlaylistId(playlistId)
      queueSearchFlow.value = ""
      appliedFilterFlow.value = ""
      val tracks = withContext(Dispatchers.IO) { playlistRepository.getTracksOnce(playlistId) }
      hasInitializedQueue = true
      playbackController.loadQueue(tracks, startIndex = 0, playWhenReady = autoPlay)
      scrollTriggerFlow.update { it + 1 }
      destinationFlow.value = AppDestination.PLAYER
    }
  }

  fun playTrack(track: TrackEntity) {
    val pendingQuery = queueSearchFlow.value.trim()
    if (pendingQuery != appliedFilterFlow.value) {
      appliedFilterFlow.value = pendingQuery
    }
    val activeList = uiState.value.filteredQueueTracks
    val index = activeList.indexOfFirst { it.id == track.id }
    if (index >= 0) {
      hasInitializedQueue = true
      playbackController.playAtIndex(index, activeList)
    }
  }

  fun togglePlayPause() {
    val state = uiState.value
    if (state.playback.currentTrackId == null && state.filteredQueueTracks.isNotEmpty()) {
      playbackController.loadQueue(state.filteredQueueTracks, startIndex = 0, playWhenReady = true)
    } else {
      playbackController.togglePlayPause()
    }
  }

  fun skipNext() = playbackController.skipNext()

  fun skipPrevious() = playbackController.skipPrevious()

  fun seekTo(positionMs: Long) = playbackController.seekTo(positionMs)

  fun rerandomizeQueue() {
    val state = uiState.value
    val playlistId = state.activePlaylist?.id ?: return
    val activeId = if (state.playback.isPlaying) state.playback.currentTrackId else null
    val activeFilter = appliedFilterFlow.value
    viewModelScope.launch {
      val reorderedAll =
        withContext(Dispatchers.IO) {
          playlistRepository.rerandomizePlaylist(playlistId, activeId)
        }
      val activeQueue = filterTracks(reorderedAll, activeFilter)
      val anchor = activeId?.takeIf { id -> activeQueue.any { it.id == id } }
      playbackController.syncReorderedQueue(activeQueue, anchorTrackId = anchor)
      scrollTriggerFlow.update { it + 1 }
    }
  }

  fun toggleRandomMode() {
    val state = uiState.value
    val playlistId = state.activePlaylist?.id ?: return
    val activeId = state.playback.currentTrackId
    val activeFilter = appliedFilterFlow.value
    viewModelScope.launch {
      val reorderedAll =
        withContext(Dispatchers.IO) {
          playlistRepository.toggleRandomMode(playlistId, activeId)
        }
      val activeQueue = filterTracks(reorderedAll, activeFilter)
      val anchor = activeId?.takeIf { id -> activeQueue.any { it.id == id } }
      playbackController.syncReorderedQueue(activeQueue, anchorTrackId = anchor)
      scrollTriggerFlow.update { it + 1 }
    }
  }

  private fun filterTracks(tracks: List<TrackEntity>, query: String): List<TrackEntity> {
    if (query.isEmpty()) return tracks
    return tracks.filter {
      it.title.contains(query, ignoreCase = true) ||
        it.artist.contains(query, ignoreCase = true) ||
        it.album.contains(query, ignoreCase = true)
    }
  }

  fun cycleRepeatMode() {
    val current = uiState.value.preferences.repeatMode
    val next =
      when (current) {
        RepeatModePref.ALL -> RepeatModePref.ONE
        RepeatModePref.ONE -> RepeatModePref.OFF
        RepeatModePref.OFF -> RepeatModePref.ALL
      }
    viewModelScope.launch {
      preferencesRepository.setRepeatMode(next)
      playbackController.setRepeatMode(next)
    }
  }

  fun removeTrack(track: TrackEntity) {
    viewModelScope.launch {
      lastUndoTrack = track
      withContext(Dispatchers.IO) { playlistRepository.removeTrack(track) }
      playbackController.removeQueueItem(track.id)
      _events.tryEmit(UiEvent.TrackRemoved(track))
    }
  }

  fun removeCurrentTrack() {
    val track = uiState.value.currentTrack ?: return
    removeTrack(track)
  }

  fun undoLastRemove() {
    val track = lastUndoTrack ?: return
    lastUndoTrack = null
    viewModelScope.launch {
      val restoredId = withContext(Dispatchers.IO) { playlistRepository.restoreTrack(track) }
      val restoredTrack = track.copy(id = restoredId)
      if (uiState.value.activePlaylist?.id == track.playlistId) {
        playbackController.insertQueueItem(track.playOrder, restoredTrack)
      }
    }
  }

  fun createEmptyPlaylist(name: String) {
    viewModelScope.launch {
      val id = playlistRepository.createEmptyPlaylist(name)
      preferencesRepository.setActivePlaylistId(id)
      _events.tryEmit(UiEvent.Message("Created playlist \"$name\""))
    }
  }

  fun renamePlaylist(playlistId: Long, newName: String) {
    viewModelScope.launch {
      playlistRepository.renamePlaylist(playlistId, newName)
    }
  }

  fun deletePlaylist(playlistId: Long) {
    viewModelScope.launch {
      val wasActive = uiState.value.activePlaylist?.id == playlistId
      playlistRepository.deletePlaylist(playlistId)
      if (_nasState.value.targetPlaylistId == playlistId) {
        setNasTargetPlaylist(null)
      }
      if (wasActive) {
        playbackController.loadQueue(emptyList(), playWhenReady = false)
        preferencesRepository.setActivePlaylistId(null)
      }
    }
  }

  // --- Theme & Screen Preferences ---

  fun toggleTheme(currentlyDark: Boolean) {
    val next = if (currentlyDark) ThemeMode.LIGHT else ThemeMode.DARK
    viewModelScope.launch {
      preferencesRepository.setThemeMode(next)
    }
  }

  fun toggleKeepScreenOn() {
    val next = !uiState.value.preferences.keepScreenOnWhilePlaying
    viewModelScope.launch {
      preferencesRepository.setKeepScreenOn(next)
    }
  }

  fun toggleFullscreen() {
    fullscreenFlow.update { !it }
  }

  fun dismissPlaybackError() = playbackController.clearError()

  // --- ZeroConfig & SMB Browser Actions ---

  fun startZeroConfigDiscovery(autoStopAfterMs: Long = 20_000L) {
    discoveryJob?.cancel()
    discoveryTimeoutJob?.cancel()
    _nasState.update { it.copy(isDiscovering = true, errorMessage = null) }
    discoveryJob =
      viewModelScope.launch {
        zeroConfigDiscovery.discoverSmbServers().collect { hosts ->
          _nasState.update { it.copy(discoveredHosts = hosts) }
        }
      }
    discoveryTimeoutJob =
      viewModelScope.launch {
        delay(autoStopAfterMs)
        stopZeroConfigDiscovery()
      }
  }

  private fun stopZeroConfigDiscovery() {
    discoveryJob?.cancel()
    discoveryJob = null
    discoveryTimeoutJob?.cancel()
    discoveryTimeoutJob = null
    _nasState.update { it.copy(isDiscovering = false) }
  }

  fun connectToHost(
    hostAddress: String,
    displayName: String,
    port: Int = 445,
    useGuest: Boolean = true,
    username: String = "",
    password: String = "",
  ) {
    smbRepository.setCredentials(
      hostAddress,
      SmbCredentials(username = username, password = password, useGuest = useGuest),
    )
    val target =
      HostTarget(
        hostAddress = hostAddress,
        displayName = displayName,
        port = port,
        useGuest = useGuest,
        username = username,
      )
    _nasState.update {
      it.copy(
        selectedHost = target,
        selectedShare = null,
        breadcrumbs = emptyList(),
        shares = emptyList(),
        entries = emptyList(),
        isLoadingEntries = true,
        errorMessage = null,
      )
    }

    viewModelScope.launch {
      playlistRepository.upsertSavedHost(
        SavedHostEntity(
          hostAddress = hostAddress,
          displayName = displayName,
          port = port,
          useGuest = useGuest,
          username = username,
          password = password,
        )
      )
      smbRepository
        .listShares(hostAddress, port)
        .onSuccess { shareList ->
          _nasState.update {
            it.copy(shares = shareList, isLoadingEntries = false, errorMessage = null)
          }
        }
        .onFailure { err ->
          _nasState.update {
            it.copy(
              isLoadingEntries = false,
              errorMessage = err.localizedMessage ?: "Could not connect to $displayName",
            )
          }
        }
    }
  }

  fun openShare(shareName: String) {
    val host = _nasState.value.selectedHost ?: return
    _nasState.update {
      it.copy(
        selectedShare = shareName,
        breadcrumbs = emptyList(),
        entries = emptyList(),
        isLoadingEntries = true,
        errorMessage = null,
      )
    }
    loadFolder(host, shareName, emptyList())
  }

  fun openFolder(folderName: String) {
    val state = _nasState.value
    val host = state.selectedHost ?: return
    val share = state.selectedShare ?: return
    val nextBreadcrumbs = state.breadcrumbs + folderName
    loadFolder(host, share, nextBreadcrumbs)
  }

  fun navigateToBreadcrumb(index: Int) {
    val state = _nasState.value
    val host = state.selectedHost ?: return
    val share = state.selectedShare ?: return
    val nextBreadcrumbs =
      if (index < 0) emptyList() else state.breadcrumbs.take(index + 1)
    loadFolder(host, share, nextBreadcrumbs)
  }

  fun navigateUpNas(): Boolean {
    val state = _nasState.value
    if (state.selectedShare == null) {
      if (state.selectedHost != null) {
        _nasState.update {
          it.copy(
            selectedHost = null,
            shares = emptyList(),
            entries = emptyList(),
            errorMessage = null,
          )
        }
        return true
      }
      return false
    }
    if (state.breadcrumbs.isNotEmpty()) {
      navigateToBreadcrumb(state.breadcrumbs.lastIndex - 1)
      return true
    }
    _nasState.update {
      it.copy(selectedShare = null, entries = emptyList(), errorMessage = null)
    }
    return true
  }

  private fun loadFolder(host: HostTarget, share: String, breadcrumbs: List<String>) {
    _nasState.update {
      it.copy(
        breadcrumbs = breadcrumbs,
        isLoadingEntries = true,
        errorMessage = null,
      )
    }
    val relativePath = breadcrumbs.joinToString("\\")
    viewModelScope.launch {
      smbRepository
        .listDirectory(host.hostAddress, host.port, share, relativePath)
        .onSuccess { items ->
          _nasState.update {
            it.copy(entries = items, isLoadingEntries = false, errorMessage = null)
          }
        }
        .onFailure { err ->
          _nasState.update {
            it.copy(
              isLoadingEntries = false,
              errorMessage = err.localizedMessage ?: "Unable to open folder",
            )
          }
        }
    }
  }

  // --- Multi-Location Checkbox Folder Selection & Remembered Playlist Folders ---

  fun openPlaylistFoldersInNas(playlistId: Long) {
    setNasTargetPlaylist(playlistId)
    setDestination(AppDestination.NAS)
  }

  fun setNasTargetPlaylist(playlistId: Long?) {
    if (playlistId == null) {
      _nasState.update {
        it.copy(
          targetPlaylistId = null,
          savedPlaylistFolders = emptyList(),
          selectedFolders = emptyMap(),
        )
      }
      return
    }

    viewModelScope.launch {
      val remembered =
        withContext(Dispatchers.IO) { playlistRepository.getPlaylistFoldersOnce(playlistId) }
      val restoredMap =
        remembered.associate { folder ->
          folder.folderKey to
            FolderScanTarget(
              host = folder.host,
              displayName = folder.displayName,
              port = folder.port,
              shareName = folder.shareName,
              relativePath = folder.relativePath,
              label = folder.label,
            )
        }
      _nasState.update {
        it.copy(
          targetPlaylistId = playlistId,
          savedPlaylistFolders = remembered,
          selectedFolders = restoredMap,
        )
      }
    }
  }

  fun toggleFolderSelection(relativePath: String, displaySegment: String) {
    val state = _nasState.value
    val host = state.selectedHost ?: return
    val share = state.selectedShare ?: return
    val normalized = SmbRepository.normalizeSmbPath(relativePath)
    val label =
      if (normalized.isEmpty()) "${host.displayName} / $share"
      else "${host.displayName} / $share / ${normalized.replace('\\', '/')}"
    val target =
      FolderScanTarget(
        host = host.hostAddress,
        displayName = host.displayName,
        port = host.port,
        shareName = share,
        relativePath = normalized,
        label = label,
      )
    _nasState.update { cur ->
      val updated = cur.selectedFolders.toMutableMap()
      if (target.folderKey in updated) {
        updated.remove(target.folderKey)
      } else {
        updated[target.folderKey] = target
      }
      cur.copy(selectedFolders = updated)
    }
  }

  fun toggleCurrentFolderSelection() {
    val state = _nasState.value
    val share = state.selectedShare ?: return
    val relPath = state.breadcrumbs.joinToString("\\")
    val seg = state.breadcrumbs.lastOrNull() ?: share
    toggleFolderSelection(relPath, seg)
  }

  fun removeSelectedFolder(folderKey: String) {
    _nasState.update { cur ->
      val updated = cur.selectedFolders.toMutableMap()
      updated.remove(folderKey)
      cur.copy(selectedFolders = updated)
    }
  }

  fun currentFolderKey(): String? {
    val state = _nasState.value
    val host = state.selectedHost ?: return null
    val share = state.selectedShare ?: return null
    return SmbRepository.buildFolderKey(
      host.hostAddress,
      host.port,
      share,
      state.breadcrumbs.joinToString("\\"),
    )
  }

  fun suggestedPlaylistName(): String {
    val state = _nasState.value
    val checked = state.selectedFolders.values.toList()
    if (checked.size == 1) {
      return checked.first().label.substringAfterLast(" / ")
    } else if (checked.size > 1) {
      return "${checked.first().label.substringAfterLast(" / ")} + ${checked.size - 1}"
    }
    return state.breadcrumbs.lastOrNull()
      ?: state.selectedShare
      ?: state.selectedHost?.displayName
      ?: "NTMify"
  }

  fun applySelectedFoldersToNewPlaylist(playlistName: String) {
    val state = _nasState.value
    val targets =
      if (state.selectedFolders.isNotEmpty()) {
        state.selectedFolders.values.toList()
      } else {
        val host = state.selectedHost ?: return
        val share = state.selectedShare ?: return
        val rootPath = state.breadcrumbs.joinToString("\\")
        val label =
          (listOf(host.displayName, share) + state.breadcrumbs).joinToString(" / ")
        listOf(
          FolderScanTarget(
            host = host.hostAddress,
            displayName = host.displayName,
            port = host.port,
            shareName = share,
            relativePath = rootPath,
            label = label,
          )
        )
      }

    val sourceLabel =
      if (targets.size == 1) targets.first().label else "${targets.size} folders"

    scanJob?.cancel()
    _nasState.update {
      it.copy(isScanning = true, scanProgress = ScanProgress(), errorMessage = null)
    }
    scanJob =
      viewModelScope.launch {
        smbRepository
          .scanFoldersRecursively(targets) { progress ->
            _nasState.update { it.copy(scanProgress = progress) }
          }
          .onSuccess { dedupeResult ->
            if (dedupeResult.uniqueTracks.isEmpty()) {
              _nasState.update {
                it.copy(
                  isScanning = false,
                  scanProgress = null,
                  errorMessage = "No supported audio files found in selected folders.",
                )
              }
              return@onSuccess
            }
            val report =
              playlistRepository.createPlaylistFromScan(
                name = playlistName,
                sourceLabel = sourceLabel,
                scannedTracks = dedupeResult.uniqueTracks,
                duplicatesSkipped = dedupeResult.duplicatesSkipped,
                folders = targets,
              )
            _nasState.update {
              it.copy(
                isScanning = false,
                scanProgress = null,
                targetPlaylistId = null,
                selectedFolders = emptyMap(),
                savedPlaylistFolders = emptyList(),
              )
            }
            selectPlaylist(report.playlistId, autoPlay = true)

            val dupNote =
              if (report.duplicatesSkipped > 0) {
                " • ${report.duplicatesSkipped} duplicates skipped"
              } else {
                ""
              }
            _events.tryEmit(
              UiEvent.Message("Added ${report.tracksAdded} tracks to \"$playlistName\"$dupNote")
            )
          }
          .onFailure { err ->
            _nasState.update {
              it.copy(
                isScanning = false,
                scanProgress = null,
                errorMessage = err.localizedMessage ?: "Folder scan failed",
              )
            }
          }
      }
  }

  fun syncSelectedFoldersToExistingPlaylist(playlistId: Long) {
    val state = _nasState.value
    val selectedMap = state.selectedFolders
    val savedKeys = state.savedPlaylistFolders.mapTo(HashSet()) { it.folderKey }

    val removedKeys = savedKeys.filter { it !in selectedMap }
    val addedTargets =
      if (selectedMap.isEmpty() && state.savedPlaylistFolders.isEmpty()) {
        val host = state.selectedHost ?: return
        val share = state.selectedShare ?: return
        val rootPath = state.breadcrumbs.joinToString("\\")
        val label =
          (listOf(host.displayName, share) + state.breadcrumbs).joinToString(" / ")
        listOf(
          FolderScanTarget(
            host = host.hostAddress,
            displayName = host.displayName,
            port = host.port,
            shareName = share,
            relativePath = rootPath,
            label = label,
          )
        )
      } else {
        selectedMap.values.filter { it.folderKey !in savedKeys }
      }

    scanJob?.cancel()
    _nasState.update {
      it.copy(isScanning = true, scanProgress = ScanProgress(), errorMessage = null)
    }
    scanJob =
      viewModelScope.launch {
        try {
          if (removedKeys.isNotEmpty()) {
            withContext(Dispatchers.IO) {
              playlistRepository.removeFoldersFromPlaylist(playlistId, removedKeys)
            }
          }

          var addedCount = 0
          var skippedCount = 0
          if (addedTargets.isNotEmpty()) {
            val result =
              smbRepository.scanFoldersRecursively(addedTargets) { progress ->
                _nasState.update { it.copy(scanProgress = progress) }
              }
            val dedupeResult = result.getOrThrow()
            val report =
              playlistRepository.appendScanToPlaylist(
                playlistId = playlistId,
                scannedTracks = dedupeResult.uniqueTracks,
                scanDuplicatesSkipped = dedupeResult.duplicatesSkipped,
                addedFolders = addedTargets,
              )
            addedCount = report.tracksAdded
            skippedCount = report.duplicatesSkipped
          }

          val refreshedFolders =
            withContext(Dispatchers.IO) { playlistRepository.getPlaylistFoldersOnce(playlistId) }
          _nasState.update {
            it.copy(
              isScanning = false,
              scanProgress = null,
              savedPlaylistFolders = refreshedFolders,
            )
          }

          // Reload active playback queue and autostart so updated folders take effect immediately
          selectPlaylist(playlistId, autoPlay = true)

          val summaryParts = buildList {
            if (addedCount > 0) add("+$addedCount tracks")
            if (removedKeys.isNotEmpty()) add("-${removedKeys.size} folder(s)")
            if (skippedCount > 0) add("$skippedCount duplicates skipped")
          }
          val msg =
            if (summaryParts.isEmpty()) "Playlist folders up to date"
            else "Updated playlist: ${summaryParts.joinToString(" • ")}"
          _events.tryEmit(UiEvent.Message(msg))
        } catch (err: Exception) {
          _nasState.update {
            it.copy(
              isScanning = false,
              scanProgress = null,
              errorMessage = err.localizedMessage ?: "Failed to update playlist folders",
            )
          }
        }
      }
  }

  fun cancelScan() {
    scanJob?.cancel()
    _nasState.update { it.copy(isScanning = false, scanProgress = null) }
  }

  override fun onCleared() {
    stopZeroConfigDiscovery()
    scanJob?.cancel()
    lyricsJob?.cancel()
    super.onCleared()
  }

  companion object {
    fun factory(app: NtmifyApplication): ViewModelProvider.Factory =
      object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
          return NtmifyViewModel(
            playlistRepository = app.playlistRepository,
            preferencesRepository = app.preferencesRepository,
            smbRepository = app.smbRepository,
            zeroConfigDiscovery = app.zeroConfigDiscovery,
            playbackController = app.playbackController,
          ) as T
        }
      }
  }
}
