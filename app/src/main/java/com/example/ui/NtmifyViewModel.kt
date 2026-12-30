package com.example.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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
import com.example.data.SourceType
import com.example.data.ThemeMode
import com.example.data.TrackEntity
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.lyrics.LyricsParser
import com.example.lyrics.LyricsSyncLevel
import com.example.lyrics.ParsedLyrics
import com.example.playback.PlaybackController
import com.example.playback.PlaybackProgress
import com.example.playback.PlaybackQueueCoordinator
import com.example.playback.PlaybackState
import com.example.smb.CredentialCipher
import com.example.smb.DiscoveredNasHost
import com.example.smb.FolderScanTarget
import com.example.smb.ScanProgress
import com.example.smb.SmbCredentials
import com.example.smb.SmbDirectoryItem
import com.example.smb.SmbRepository
import com.example.smb.ZeroConfigDiscovery
import com.example.source.LocalAndUsbRepository
import com.example.source.SourceAvailabilityMonitor
import com.example.source.StorageVolumeInfo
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
  val fallbackHost: String = "",
)

data class PendingAuthPrompt(
  val hostAddress: String,
  val displayName: String,
  val port: Int = 445,
  val useGuest: Boolean = false,
  val username: String = "",
  val password: String = "",
  val fallbackHost: String = "",
  val message: String = "",
  val pendingShareName: String? = null,
  val pendingBreadcrumbs: List<String> = emptyList(),
)

data class NasBrowserState(
  val activeSourceTab: SourceType = SourceType.SMB,
  val storageVolumes: List<StorageVolumeInfo> = emptyList(),
  val selectedVolume: StorageVolumeInfo? = null,
  val discoveredHosts: List<DiscoveredNasHost> = emptyList(),
  val savedHosts: List<SavedHostEntity> = emptyList(),
  val isDiscovering: Boolean = false,
  val selectedHost: HostTarget? = null,
  val shares: List<String> = emptyList(),
  val selectedShare: String? = null,
  val breadcrumbs: List<String> = emptyList(),
  val entries: List<SmbDirectoryItem> = emptyList(),
  val isLoadingEntries: Boolean = false,
  val completedLoadKey: String = "",
  val isScanning: Boolean = false,
  val scanProgress: ScanProgress? = null,
  val errorMessage: String? = null,
  val authPrompt: PendingAuthPrompt? = null,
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
  val unavailableTrackIds: Set<Long> = emptySet(),
  val allSourcesUnavailable: Boolean = false,
  val busyPlaylistActions: Map<Long, String> = emptyMap(),
  val lyricsEnabled: Boolean = true,
) {
  val hasUnappliedFilter: Boolean
    get() = queueSearchQuery.trim() != appliedPlaybackFilter

  val shouldKeepScreenOn: Boolean
    get() =
      preferences.keepScreenOnWhilePlaying &&
        (playback.isPlaying || playback.showPauseControl || playback.playWhenReady || playback.isBuffering)
}

sealed interface UiEvent {
  data class TrackRemoved(val track: TrackEntity) : UiEvent
  data class Message(val text: String) : UiEvent
  data class OsdNotice(val text: String) : UiEvent
  data object RemoteMenuTap : UiEvent
  data object RemoteMenuHold : UiEvent
  data object DismissUndoOsd : UiEvent
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class NtmifyViewModel(
  private val appContext: Context,
  private val playlistRepository: PlaylistRepository,
  private val preferencesRepository: UserPreferencesRepository,
  private val smbRepository: SmbRepository,
  private val localAndUsbRepository: LocalAndUsbRepository,
  private val sourceAvailabilityMonitor: SourceAvailabilityMonitor,
  private val queueCoordinator: PlaybackQueueCoordinator,
  private val zeroConfigDiscovery: ZeroConfigDiscovery,
  private val playbackController: PlaybackController,
) : ViewModel() {

  private val destinationFlow = MutableStateFlow(AppDestination.PLAYER)
  private val queueSearchFlow = MutableStateFlow("")
  private val appliedFilterFlow = MutableStateFlow("")
  private val scrollTriggerFlow = MutableStateFlow(0)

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
  private var backgroundRescanJob: Job? = null
  private var lyricsJob: Job? = null
  private var lastUndoTrack: TrackEntity? = null
  private var hasInitializedQueue = false
  private var hasNotifiedAllUnavailable = false
  private data class PendingQueueOrder(
    val playlistId: Long,
    val tracks: List<TrackEntity>,
    val clearSearch: Boolean,
  )

  private fun matchesQueueOrder(roomTracks: List<TrackEntity>, expected: List<TrackEntity>): Boolean {
    if (roomTracks.size != expected.size) return false
    if (expected.isEmpty()) return true
    if (roomTracks.first().id != expected.first().id) return false
    if (roomTracks.last().id != expected.last().id) return false
    val mid = expected.size / 2
    return roomTracks[mid].id == expected[mid].id
  }

  private val busyPlaylistActionsFlow = MutableStateFlow<Map<Long, String>>(emptyMap())
  private val pendingOrderFlow = MutableStateFlow<PendingQueueOrder?>(null)
  private val lyricsEnabledFlow = MutableStateFlow(true)
  private val isPreparingInitialQueueFlow =
    MutableStateFlow(
      ((appContext.applicationContext as? NtmifyApplication)?.hasPerformedInitialRandomize != true) &&
        queueCoordinator.getSize() == 0
    )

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

  private data class AuxUiTuple(
    val prefs: UserPreferences,
    val scrollTrigger: Int,
    val unavailableKeys: Set<String>,
    val busyPlaylistActions: Map<Long, String>,
  )

  private val auxTupleFlow =
    combine(
      preferencesRepository.preferences,
      scrollTriggerFlow,
      sourceAvailabilityMonitor.unavailableKeys,
      busyPlaylistActionsFlow,
    ) { prefs, scrollTrigger, unavailableKeys, busyActions ->
      AuxUiTuple(prefs, scrollTrigger, unavailableKeys, busyActions)
    }

  private data class FilterAndPrepTuple(
    val appliedFilter: String,
    val isPreparingInitialQueue: Boolean,
    val pendingOrder: PendingQueueOrder?,
    val lyricsEnabled: Boolean,
  )

  private val filterAndPrepFlow =
    combine(
      appliedFilterFlow,
      isPreparingInitialQueueFlow,
      pendingOrderFlow,
      lyricsEnabledFlow,
    ) { appliedFilter, isPreparing, pendingOrder, lyricsEnabled ->
      FilterAndPrepTuple(appliedFilter, isPreparing, pendingOrder, lyricsEnabled)
    }

  val uiState: StateFlow<NtmifyUiState> =
    combine(
      destinationFlow,
      queueSnapshotFlow,
      playbackController.state,
      auxTupleFlow,
      filterAndPrepFlow,
    ) { dest, queue, playback, aux, filterAndPrep ->
      val (appliedFilter, isPreparingInitialQueue, pendingOrder, lyricsEnabled) =
        filterAndPrep
      // Keep the unrandomized previous session order out of Now Playing and the queue until cold-launch shuffle finishes.
      val suppressUnrandomized = isPreparingInitialQueue
      val usePendingOrder =
        !suppressUnrandomized &&
          pendingOrder != null &&
          (queue.activePlaylist?.id != pendingOrder.playlistId ||
            !matchesQueueOrder(queue.tracks, pendingOrder.tracks))

      val effectiveActivePlaylist =
        if (usePendingOrder && queue.activePlaylist?.id != pendingOrder.playlistId) {
          queue.playlists
            .firstOrNull { it.id == pendingOrder.playlistId }
            ?.let { summary ->
              PlaylistEntity(
                id = summary.id,
                name = summary.name,
                sourceLabel = summary.sourceLabel,
                isRandomMode = summary.isRandomMode,
                createdAt = summary.createdAt,
                lastScannedAt = summary.lastScannedAt,
              )
            } ?: queue.activePlaylist
        } else {
          queue.activePlaylist
        }

      val effectiveSearchQuery =
        if (usePendingOrder && pendingOrder.clearSearch) "" else queue.searchQuery

      val effectiveTracks =
        when {
          suppressUnrandomized -> emptyList()
          usePendingOrder -> pendingOrder.tracks
          else -> queue.tracks
        }

      val effectiveFilteredTracks =
        when {
          suppressUnrandomized -> emptyList()
          usePendingOrder -> {
            val q = effectiveSearchQuery.trim()
            if (q.isEmpty()) pendingOrder.tracks else filterTracks(pendingOrder.tracks, q)
          }
          else -> queue.filteredTracks
        }

      val unavailableIds =
        if (aux.unavailableKeys.isEmpty() || effectiveTracks.isEmpty()) {
          emptySet()
        } else {
          effectiveTracks
            .filter { it.availabilityKey in aux.unavailableKeys }
            .mapTo(HashSet()) { it.id }
        }
      val allUnavailable =
        effectiveFilteredTracks.isNotEmpty() &&
          effectiveFilteredTracks.all { it.id in unavailableIds }

      val resolvedCurrentTrack =
        if (suppressUnrandomized) {
          null
        } else {
          playback.currentTrackId?.let { id ->
            effectiveFilteredTracks.firstOrNull { it.id == id }
              ?: effectiveTracks.firstOrNull { it.id == id }
          } ?: effectiveFilteredTracks.firstOrNull()
        }

      NtmifyUiState(
        destination = dest,
        playlists = queue.playlists,
        activePlaylist = effectiveActivePlaylist,
        queueTracks = effectiveTracks,
        filteredQueueTracks = effectiveFilteredTracks,
        currentTrack = resolvedCurrentTrack,
        playback =
          playback.copy(
            waitingForSources = !playback.isPlaying && (playback.waitingForSources || allUnavailable)
          ),
        preferences = aux.prefs,
        queueSearchQuery = effectiveSearchQuery,
        appliedPlaybackFilter = appliedFilter,
        scrollToTopTrigger = aux.scrollTrigger,
        isFullscreen = aux.prefs.isFullscreen,
        isReady = !suppressUnrandomized,
        unavailableTrackIds = unavailableIds,
        allSourcesUnavailable = allUnavailable,
        busyPlaylistActions = aux.busyPlaylistActions,
        lyricsEnabled = lyricsEnabled,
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
    refreshStorageVolumes()

    viewModelScope.launch {
      playlistRepository.savedHosts.collect { saved ->
        saved.forEach { host ->
          if (host.fallbackHost.isNotBlank()) {
            smbRepository.registerHostFallback(host.hostAddress, host.fallbackHost)
          }
        }
        _nasState.update { it.copy(savedHosts = saved) }
      }
    }

    // Refresh local/USB volume list automatically when drives are mounted or detached
    viewModelScope.launch {
      sourceAvailabilityMonitor.storageChangedEvents.collect {
        refreshStorageVolumes()
      }
    }

    // Keep active playlist name synced to PlaybackQueueCoordinator for Android Auto metadata
    viewModelScope.launch {
      activePlaylistFlow.collect { playlist ->
        queueCoordinator.setPlaylistName(playlist?.name.orEmpty())
      }
    }

    // Track active playlist sources in monitor & keep coordinator in sync
    viewModelScope.launch {
      activeTracksFlow.collect { tracks ->
        if (tracks.isNotEmpty()) {
          sourceAvailabilityMonitor.registerTracks(tracks)
        }
      }
    }

    // React to source availability changes: notify ONCE when all unavailable, auto-resume on return
    viewModelScope.launch {
      combine(sourceAvailabilityMonitor.unavailableKeys, activeTracksFlow) { keys, tracks ->
        keys to tracks
      }.collect { (keys, tracks) ->
        queueCoordinator.setUnavailableSourceKeys(keys)
        if (tracks.isEmpty()) return@collect
        val anyAvailable = tracks.any { it.availabilityKey !in keys }
        if (!anyAvailable) {
          if (!hasNotifiedAllUnavailable) {
            hasNotifiedAllUnavailable = true
            playbackController.stopForAllUnavailable()
            _events.tryEmit(
              UiEvent.Message("All sources are unavailable. Playback will resume automatically when a source returns.")
            )
          }
        } else {
          val wasWaiting = hasNotifiedAllUnavailable
          hasNotifiedAllUnavailable = false
          if (wasWaiting) {
            playbackController.resumeAfterRecovery()
          }
        }
      }
    }

    viewModelScope.launch {
      sourceAvailabilityMonitor.sourceRestoredEvents.collect {
        queueCoordinator.setUnavailableSourceKeys(sourceAvailabilityMonitor.unavailableKeys.value)
        if (hasNotifiedAllUnavailable && queueCoordinator.hasAnyAvailableTrack()) {
          hasNotifiedAllUnavailable = false
          playbackController.resumeAfterRecovery()
        }
      }
    }

    // Launch directly into last playlist, freshly randomize on cold launch only, and auto-start playback.
    // Never re-randomize if the queue is already loaded (e.g. returning from another app).
    viewModelScope.launch {
      combine(activePlaylistIdFlow, activeTracksFlow, preferencesRepository.preferences) { id, tracks, prefs ->
        Triple(id, tracks, prefs)
      }.collect { (playlistId, tracks, prefs) ->
        if (hasInitializedQueue) return@collect
        if (playlistId == null) {
          isPreparingInitialQueueFlow.value = false
          return@collect
        }
        if (tracks.isEmpty()) {
          val persistedCount =
            withContext(Dispatchers.IO) { playlistRepository.getTracksOnce(playlistId).size }
          if (persistedCount == 0) {
            isPreparingInitialQueueFlow.value = false
          }
          return@collect
        }
        hasInitializedQueue = true
        try {
          val app = appContext.applicationContext as? com.example.NtmifyApplication
          destinationFlow.value = AppDestination.PLAYER
          playbackController.setRepeatMode(prefs.repeatMode)
          if (app?.isResumingPlayback == true) {
            sourceAvailabilityMonitor.registerTracks(tracks)
            queueCoordinator.setUnavailableSourceKeys(sourceAvailabilityMonitor.unavailableKeys.value)
            return@collect
          }
          val serviceActive = app?.isPlaybackServiceRunning == true
          val alreadyLoaded =
            serviceActive &&
              ((app.hasPerformedInitialRandomize) || queueCoordinator.getSize() > 0)
          if (alreadyLoaded) {
            // Preserve the active playback order and currently playing track
            sourceAvailabilityMonitor.registerTracks(tracks)
            queueCoordinator.setUnavailableSourceKeys(sourceAvailabilityMonitor.unavailableKeys.value)
            return@collect
          }
          app?.hasPerformedInitialRandomize = true
          val randomized =
            withContext(Dispatchers.IO) {
              val name = playlistRepository.getPlaylistOnce(playlistId)?.name.orEmpty()
              queueCoordinator.setPlaylistName(name)
              playlistRepository.randomizeOnPlaylistStart(playlistId)
            }
          sourceAvailabilityMonitor.registerTracks(randomized)
          queueCoordinator.setUnavailableSourceKeys(sourceAvailabilityMonitor.unavailableKeys.value)
          pendingOrderFlow.value =
            PendingQueueOrder(playlistId = playlistId, tracks = randomized, clearSearch = true)
          val playbackState = playbackController.state.value
          if (
            app?.isResumingPlayback != true &&
              !playbackState.isPlaying &&
              (!playbackState.playWhenReady || playbackState.currentTrackId == null)
          ) {
            app?.awaitingFirstPlayingAfterAutoStart = true
            playbackController.loadQueue(randomized, startIndex = 0, playWhenReady = true)
          }
          scrollTriggerFlow.update { it + 1 }
          scheduleBackgroundRescan(playlistId)
        } finally {
          isPreparingInitialQueueFlow.value = false
        }
      }
    }

    // Clear the atomic pending queue order once Room emits the matching playlist & shuffled order.
    viewModelScope.launch {
      combine(activePlaylistIdFlow, activeTracksFlow) { id, tracks -> id to tracks }
        .collect { (id, tracks) ->
          val pending = pendingOrderFlow.value ?: return@collect
          if (id == pending.playlistId && matchesQueueOrder(tracks, pending.tracks)) {
            pendingOrderFlow.value = null
          }
        }
    }

    // Clear applied playback filter when active playlist changes
    viewModelScope.launch {
      activePlaylistIdFlow.collect {
        appliedFilterFlow.value = ""
      }
    }

    // Remember last played track & load timed lyrics fresh in memory on track changes
    // (always loaded regardless of the display toggle so Track Info always reflects the song's facts)
    viewModelScope.launch {
      uiState
        .map { it.currentTrack }
        .distinctUntilChanged { a, b -> a?.id == b?.id }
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
    _currentLyrics.value = ParsedLyrics(emptyList(), isSynced = false)
    if (track == null) return
    lyricsJob =
      viewModelScope.launch {
        val rawText =
          when (track.parsedSourceType) {
            SourceType.SMB -> {
              if (sourceAvailabilityMonitor.isSourceAvailable(track.availabilityKey)) {
                smbRepository.loadLyricsTextForTrack(track)
              } else {
                null
              }
            }
            SourceType.LOCAL, SourceType.USB -> localAndUsbRepository.loadLyricsTextForTrack(track)
          }
        if (!rawText.isNullOrBlank()) {
          val parsed = withContext(Dispatchers.Default) { LyricsParser.parse(rawText) }
          _currentLyrics.value = parsed
        }
      }
  }

  @Volatile
  var isUndoOsdActive: Boolean = false

  fun confirmUndoFromOsd() {
    if (!isUndoOsdActive) return
    isUndoOsdActive = false
    undoLastRemove()
    _events.tryEmit(UiEvent.DismissUndoOsd)
  }

  val currentDestination: AppDestination
    get() = destinationFlow.value

  fun onRemoteMenuTap() {
    _events.tryEmit(UiEvent.RemoteMenuTap)
  }

  fun onRemoteMenuHold() {
    _events.tryEmit(UiEvent.RemoteMenuHold)
  }

  fun setDestination(dest: AppDestination) {
    destinationFlow.value = dest
    if (dest == AppDestination.NAS) {
      refreshStorageVolumes()
      if (_nasState.value.activeSourceTab == SourceType.SMB) {
        startZeroConfigDiscovery(autoStopAfterMs = 60_000L)
      }
    } else {
      stopZeroConfigDiscovery()
    }
  }

  fun refreshStorageVolumes() {
    viewModelScope.launch {
      val vols = withContext(Dispatchers.IO) { localAndUsbRepository.listStorageVolumes() }
      _nasState.update { state ->
        val updatedSelected =
          state.selectedVolume?.let { sel ->
            vols.firstOrNull { it.sourceId.equals(sel.sourceId, ignoreCase = true) }
          }
        state.copy(storageVolumes = vols, selectedVolume = updatedSelected)
      }
    }
  }

  fun setSourceTab(tab: SourceType) {
    _nasState.update {
      it.copy(
        activeSourceTab = tab,
        selectedHost = null,
        selectedShare = null,
        selectedVolume = null,
        breadcrumbs = emptyList(),
        entries = emptyList(),
        errorMessage = null,
      )
    }
    if (tab == SourceType.SMB) {
      startZeroConfigDiscovery(autoStopAfterMs = 60_000L)
    } else {
      stopZeroConfigDiscovery()
      refreshStorageVolumes()
    }
  }

  fun setQueueSearchQuery(query: String) {
    queueSearchFlow.value = query
  }

  fun commitQueueFilter() {
    applyPlaybackFilterInternal(queueSearchFlow.value.trim())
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
      hasNotifiedAllUnavailable = false
      // Randomize before switching activePlaylistId so the old order never flashes briefly in Now Playing.
      val tracks =
        withContext(Dispatchers.IO) {
          val name = playlistRepository.getPlaylistOnce(playlistId)?.name.orEmpty()
          queueCoordinator.setPlaylistName(name)
          if (autoPlay) playlistRepository.randomizeOnPlaylistStart(playlistId)
          else playlistRepository.getTracksOnce(playlistId)
        }
      sourceAvailabilityMonitor.registerTracks(tracks)
      queueCoordinator.setUnavailableSourceKeys(sourceAvailabilityMonitor.unavailableKeys.value)
      hasInitializedQueue = true
      isPreparingInitialQueueFlow.value = false
      pendingOrderFlow.value =
        PendingQueueOrder(playlistId = playlistId, tracks = tracks, clearSearch = true)
      queueSearchFlow.value = ""
      appliedFilterFlow.value = ""
      playbackController.loadQueue(tracks, startIndex = 0, playWhenReady = autoPlay)
      preferencesRepository.setActivePlaylistId(playlistId)
      scrollTriggerFlow.update { it + 1 }
      destinationFlow.value = AppDestination.PLAYER
      if (autoPlay) {
        scheduleBackgroundRescan(playlistId)
      }
    }
  }

  fun playTrack(track: TrackEntity) {
    if (track.id in uiState.value.unavailableTrackIds) {
      _events.tryEmit(UiEvent.Message("This source is currently unavailable"))
      return
    }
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

  fun playIfPaused() {
    val state = uiState.value
    if (state.allSourcesUnavailable) {
      sourceAvailabilityMonitor.triggerImmediateRecheck()
      return
    }
    if (state.playback.isPlaying || state.playback.showPauseControl) return
    if (state.playback.currentTrackId == null && state.filteredQueueTracks.isNotEmpty()) {
      playbackController.loadQueue(state.filteredQueueTracks, startIndex = 0, playWhenReady = true)
    } else if (state.filteredQueueTracks.isNotEmpty()) {
      playbackController.play()
    }
  }

  fun togglePlayPause() {
    val state = uiState.value
    if (state.allSourcesUnavailable) {
      sourceAvailabilityMonitor.triggerImmediateRecheck()
      return
    }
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
    val activeId =
      if (state.playback.isPlaying || state.playback.showPauseControl) state.playback.currentTrackId
      else null
    val activeFilter = appliedFilterFlow.value
    viewModelScope.launch {
      val reorderedAll =
        withContext(Dispatchers.IO) {
          playlistRepository.rerandomizePlaylist(playlistId, activeId)
        }
      val activeQueue = filterTracks(reorderedAll, activeFilter)
      val anchor = activeId?.takeIf { id -> activeQueue.any { it.id == id } }
      pendingOrderFlow.value =
        PendingQueueOrder(playlistId = playlistId, tracks = reorderedAll, clearSearch = false)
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
      pendingOrderFlow.value =
        PendingQueueOrder(playlistId = playlistId, tracks = reorderedAll, clearSearch = false)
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
      if (pendingOrderFlow.value?.playlistId == track.playlistId) {
        pendingOrderFlow.value = null
      }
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
      if (pendingOrderFlow.value?.playlistId == track.playlistId) {
        pendingOrderFlow.value = null
      }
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
        pendingOrderFlow.value = null
        backgroundRescanJob?.cancel()
        hasNotifiedAllUnavailable = false
        playbackController.loadQueue(emptyList(), playWhenReady = false)
        preferencesRepository.setActivePlaylistId(null)
      }
    }
  }

  // --- Background Diff Rescan, Manual Rescan & Offline Prune ---

  private fun folderEntityToTarget(entity: PlaylistFolderEntity): FolderScanTarget =
    FolderScanTarget(
      host = entity.host,
      displayName = entity.displayName,
      port = entity.port,
      shareName = entity.shareName,
      relativePath = entity.relativePath,
      label = entity.label,
      sourceType = SourceType.fromString(entity.sourceType),
      sourceId = entity.sourceId,
      fallbackHost = entity.fallbackHost,
      isSingleFile = entity.isSingleFile,
    )

  /**
   * Starts a low-priority directory-listing diff scan a few seconds after playlist playback begins
   * so initial startup and buffering are never delayed. Skips if scanned within the cooldown window.
   */
  private fun scheduleBackgroundRescan(playlistId: Long) {
    backgroundRescanJob?.cancel()
    backgroundRescanJob =
      viewModelScope.launch {
        delay(BACKGROUND_RESCAN_DELAY_MS)
        val playlist =
          withContext(Dispatchers.IO) { playlistRepository.getPlaylistOnce(playlistId) }
            ?: return@launch
        val ageMs = System.currentTimeMillis() - playlist.lastScannedAt
        if (playlist.lastScannedAt > 0L && ageMs < RESCAN_COOLDOWN_MS) {
          return@launch
        }
        runDiffRescan(playlistId = playlistId, isManual = false)
      }
  }

  fun rescanPlaylist(playlistId: Long) {
    if (playlistId in busyPlaylistActionsFlow.value) return
    backgroundRescanJob?.cancel()
    viewModelScope.launch {
      runDiffRescan(playlistId = playlistId, isManual = true)
    }
  }

  private fun formatScanProgress(isManual: Boolean, added: Int, missing: Int): String {
    val verb = if (isManual) "Rescanning" else "Checking playlist"
    return when {
      added > 0 && missing > 0 -> "$verb · $added new, $missing removed"
      added > 0 -> "$verb · $added ${if (added == 1) "new track" else "new tracks"}"
      missing > 0 -> "$verb · $missing removed"
      else -> "$verb…"
    }
  }

  private fun formatPruneProgress(checked: Int, total: Int, offline: Int): String =
    when {
      total == 0 -> "Pruning…"
      offline > 0 -> "Pruning · $checked of $total checked ($offline offline)"
      else -> "Pruning · $checked of $total checked"
    }

  private suspend fun runDiffRescan(playlistId: Long, isManual: Boolean) {
    busyPlaylistActionsFlow.update {
      it + (playlistId to formatScanProgress(isManual, 0, 0))
    }
    var lastProgressUpdateMs = 0L
    var smbNew = 0
    var smbMissing = 0
    var localNew = 0
    var localMissing = 0

    fun publishScanProgress(force: Boolean = false) {
      val now = System.currentTimeMillis()
      if (!force && now - lastProgressUpdateMs < 120L) return
      lastProgressUpdateMs = now
      val label = formatScanProgress(isManual, smbNew + localNew, smbMissing + localMissing)
      busyPlaylistActionsFlow.update { current ->
        if (current[playlistId] == label) current else current + (playlistId to label)
      }
    }

    try {
      val folders =
        withContext(Dispatchers.IO) { playlistRepository.getPlaylistFoldersOnce(playlistId) }
      if (folders.isEmpty()) {
        if (isManual) {
          _events.tryEmit(UiEvent.OsdNotice("No folders to rescan"))
        }
        return
      }
      val existingTracks =
        withContext(Dispatchers.IO) { playlistRepository.getTracksOnce(playlistId) }
      val excludedKeys =
        withContext(Dispatchers.IO) { playlistRepository.getExcludedTrackKeys(playlistId) }
      val legacyExcludedKeys =
        withContext(Dispatchers.IO) { playlistRepository.getLegacyExcludedTrackKeys(playlistId) }

      val targets = folders.map(::folderEntityToTarget)
      val smbTargets = targets.filter { it.sourceType == SourceType.SMB }
      val localTargets = targets.filter { it.sourceType != SourceType.SMB }

      val newCandidates = mutableListOf<com.example.smb.ScannedTrackCandidate>()
      val updatedCandidates = mutableListOf<com.example.smb.ScannedTrackCandidate>()
      val missingIds = HashSet<Long>()
      val skippedDuplicateKeys = HashSet<String>()
      val confirmedManualExcludedKeys = HashSet<String>()
      var listedAnySource = false

      if (smbTargets.isNotEmpty()) {
        val smbRes =
          smbRepository.diffScanSmbTargets(
            targets = smbTargets,
            existingTracks = existingTracks,
            excludedFileKeys = excludedKeys,
            maxConcurrency = if (isManual) 2 else 1,
            legacyExcludedKeysToClassify = legacyExcludedKeys,
            refreshExisting = isManual,
            onProgress = { added, missing ->
              smbNew = added
              smbMissing = missing
              publishScanProgress()
            },
          )
        smbNew = smbRes.newCandidates.size
        smbMissing = smbRes.missingTrackIds.size
        publishScanProgress(force = true)
        newCandidates.addAll(smbRes.newCandidates)
        updatedCandidates.addAll(smbRes.updatedCandidates)
        missingIds.addAll(smbRes.missingTrackIds)
        skippedDuplicateKeys.addAll(smbRes.skippedDuplicateKeys)
        confirmedManualExcludedKeys.addAll(smbRes.confirmedManualExcludedKeys)
        if (smbRes.listedFolderKeys.isNotEmpty()) listedAnySource = true
      }

      if (localTargets.isNotEmpty()) {
        val localRes =
          localAndUsbRepository.diffScanLocalTargets(
            targets = localTargets,
            existingTracks = existingTracks,
            excludedFileKeys = excludedKeys,
            legacyExcludedKeysToClassify = legacyExcludedKeys,
            refreshExisting = isManual,
            onProgress = { added, missing ->
              localNew = added
              localMissing = missing
              publishScanProgress()
            },
          )
        localNew = localRes.newCandidates.size
        localMissing = localRes.missingTrackIds.size
        publishScanProgress(force = true)
        newCandidates.addAll(localRes.newCandidates)
        updatedCandidates.addAll(localRes.updatedCandidates)
        missingIds.addAll(localRes.missingTrackIds)
        skippedDuplicateKeys.addAll(localRes.skippedDuplicateKeys)
        confirmedManualExcludedKeys.addAll(localRes.confirmedManualExcludedKeys)
        if (localRes.listedFolderKeys.isNotEmpty()) listedAnySource = true
      }

      if (!listedAnySource) {
        if (isManual) {
          _events.tryEmit(UiEvent.OsdNotice("Sources are offline"))
        }
        return
      }

      val isActivePlaylist = uiState.value.activePlaylist?.id == playlistId
      val activeTrackId =
        if (isActivePlaylist) playbackController.state.value.currentTrackId else null

      val report =
        withContext(Dispatchers.IO) {
          playlistRepository.applyDiffRescan(
            playlistId = playlistId,
            newCandidates = newCandidates,
            updatedCandidates = updatedCandidates,
            missingTrackIds = missingIds,
            activeTrackId = activeTrackId,
            skippedDuplicateKeys = skippedDuplicateKeys,
            confirmedManualExcludedKeys = confirmedManualExcludedKeys,
          )
        }

      if (isManual) {
        runCatching { coil.Coil.imageLoader(appContext).memoryCache?.clear() }
        if (isActivePlaylist) {
          val refreshedActive = report.updatedQueue.firstOrNull { it.id == activeTrackId } ?: uiState.value.currentTrack
          loadLyricsForTrack(refreshedActive)
        }
      }

      if ((report.tracksAdded > 0 || report.tracksRemoved > 0 || report.tracksUpdated > 0) && isActivePlaylist) {
        if (pendingOrderFlow.value?.playlistId == playlistId) {
          pendingOrderFlow.value = null
        }
        val activeFilter = appliedFilterFlow.value
        val activeQueue = filterTracks(report.updatedQueue, activeFilter)
        val anchor = activeTrackId?.takeIf { id -> activeQueue.any { it.id == id } }
        sourceAvailabilityMonitor.registerTracks(report.updatedQueue)
        playbackController.syncReorderedQueue(activeQueue, anchorTrackId = anchor)
      }

      if (report.tracksAdded > 0 || report.tracksUpdated > 0) {
        val parts = mutableListOf<String>()
        if (report.tracksAdded > 0) {
          val noun = if (report.tracksAdded == 1) "track" else "tracks"
          parts.add("Added ${report.tracksAdded} new $noun")
        }
        if (report.tracksUpdated > 0) {
          parts.add("updated ${report.tracksUpdated}")
        }
        if (report.tracksRemoved > 0) {
          parts.add("removed ${report.tracksRemoved}")
        }
        _events.tryEmit(UiEvent.OsdNotice(parts.joinToString(", ").replaceFirstChar { it.uppercase() }))
      } else if (isManual) {
        if (report.tracksRemoved > 0) {
          val noun = if (report.tracksRemoved == 1) "track" else "tracks"
          _events.tryEmit(UiEvent.OsdNotice("Removed ${report.tracksRemoved} missing $noun"))
        } else {
          _events.tryEmit(UiEvent.OsdNotice("Playlist is up to date"))
        }
      }
    } finally {
      busyPlaylistActionsFlow.update { it - playlistId }
    }
  }

  /**
   * Actively probes every track's source and deletes tracks that are offline, missing, or time out.
   */
  fun prunePlaylist(playlistId: Long) {
    if (playlistId in busyPlaylistActionsFlow.value) return
    backgroundRescanJob?.cancel()
    viewModelScope.launch {
      busyPlaylistActionsFlow.update { it + (playlistId to "Pruning…") }
      var lastProgressUpdateMs = 0L
      try {
        val tracks = withContext(Dispatchers.IO) { playlistRepository.getTracksOnce(playlistId) }
        if (tracks.isEmpty()) {
          _events.tryEmit(UiEvent.OsdNotice("No tracks to prune"))
          return@launch
        }
        val totalTracks = tracks.size
        val smbTrackCount = tracks.count { it.parsedSourceType == SourceType.SMB }
        var checkedSmb = 0
        var checkedLocal = 0
        var offlineSmb = 0
        var offlineLocal = 0

        fun publishPruneProgress(force: Boolean = false) {
          val now = System.currentTimeMillis()
          if (!force && now - lastProgressUpdateMs < 120L) return
          lastProgressUpdateMs = now
          val label =
            formatPruneProgress(
              checked = (checkedSmb + checkedLocal).coerceAtMost(totalTracks),
              total = totalTracks,
              offline = offlineSmb + offlineLocal,
            )
          busyPlaylistActionsFlow.update { current ->
            if (current[playlistId] == label) current else current + (playlistId to label)
          }
        }

        val offlineIds = HashSet<Long>()
        if (smbTrackCount > 0) {
          offlineIds.addAll(
            smbRepository.findOfflineOrMissingSmbTrackIds(tracks) { checked, _, offline ->
              checkedSmb = checked
              offlineSmb = offline
              publishPruneProgress()
            }
          )
          checkedSmb = smbTrackCount
          offlineSmb = offlineIds.size
          publishPruneProgress(force = true)
        }

        val localTrackCount = totalTracks - smbTrackCount
        if (localTrackCount > 0) {
          val localOffline =
            localAndUsbRepository.findOfflineOrMissingLocalTrackIds(tracks) { checked, _, offline ->
              checkedLocal = checked
              offlineLocal = offline
              publishPruneProgress()
            }
          offlineIds.addAll(localOffline)
          checkedLocal = localTrackCount
          offlineLocal = localOffline.size
          publishPruneProgress(force = true)
        }

        if (offlineIds.isEmpty()) {
          _events.tryEmit(UiEvent.OsdNotice("No offline tracks found"))
          return@launch
        }

        val report =
          withContext(Dispatchers.IO) {
            playlistRepository.pruneTracks(playlistId, offlineIds)
          }

        if (uiState.value.activePlaylist?.id == playlistId) {
          if (pendingOrderFlow.value?.playlistId == playlistId) {
            pendingOrderFlow.value = null
          }
          val activeFilter = appliedFilterFlow.value
          val activeQueue = filterTracks(report.updatedQueue, activeFilter)
          val curId = playbackController.state.value.currentTrackId
          val anchor = curId?.takeIf { id -> activeQueue.any { it.id == id } }
          sourceAvailabilityMonitor.registerTracks(report.updatedQueue)
          if (activeQueue.isEmpty()) {
            playbackController.loadQueue(emptyList(), playWhenReady = false)
          } else {
            playbackController.syncReorderedQueue(activeQueue, anchorTrackId = anchor)
          }
        }

        val noun = if (report.tracksRemoved == 1) "track" else "tracks"
        _events.tryEmit(UiEvent.OsdNotice("Pruned ${report.tracksRemoved} offline $noun"))
      } finally {
        busyPlaylistActionsFlow.update { it - playlistId }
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

  fun toggleLyricsEnabled() {
    lyricsEnabledFlow.update { !it }
  }

  fun toggleFullscreen() {
    val next = !uiState.value.isFullscreen
    viewModelScope.launch {
      preferencesRepository.setFullscreen(next)
    }
  }

  fun dismissPlaybackError() = playbackController.clearError()

  // --- Local & USB Storage Browsing + SAF Permissions ---

  fun openStorageVolume(volume: StorageVolumeInfo) {
    _nasState.update {
      it.copy(
        activeSourceTab = volume.sourceType,
        selectedHost = null,
        selectedShare = null,
        selectedVolume = volume,
        breadcrumbs = emptyList(),
        entries = emptyList(),
        isLoadingEntries = true,
        errorMessage = null,
      )
    }
    loadLocalDirectory(volume, emptyList())
  }

  fun onSafTreeGranted(treeUri: Uri) {
    localAndUsbRepository.takePersistableReadPermission(treeUri)
    viewModelScope.launch {
      val volId = LocalAndUsbRepository.extractStableVolumeIdFromUri(treeUri, appContext)
      val sourceType =
        if (volId.equals("primary", ignoreCase = true)) SourceType.LOCAL else SourceType.USB
      val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrDefault("")
      val relativePath = docId.substringAfter(':', "").trim('/')
      val displayVol =
        if (sourceType == SourceType.LOCAL) "Internal storage" else "USB drive ($volId)"
      val label =
        if (relativePath.isBlank()) displayVol else "$displayVol / $relativePath"
      val target =
        FolderScanTarget(
          host = volId.ifBlank { "primary" },
          displayName = displayVol,
          port = 0,
          shareName = treeUri.toString(),
          relativePath = relativePath,
          label = label,
          sourceType = sourceType,
          sourceId = volId.ifBlank { "primary" },
          fallbackHost = "",
          isSingleFile = false,
        )
      refreshStorageVolumes()
      _nasState.update { cur ->
        val updated = cur.selectedFolders.toMutableMap()
        updated[target.folderKey] = target
        cur.copy(selectedFolders = updated, errorMessage = null)
      }
      _events.tryEmit(UiEvent.Message("Added folder \"$label\""))
    }
  }

  fun onSafFilesSelected(uris: List<Uri>) {
    if (uris.isEmpty()) return
    uris.forEach { localAndUsbRepository.takePersistableReadPermission(it) }
    viewModelScope.launch {
      var added = 0
      val updated = _nasState.value.selectedFolders.toMutableMap()
      for (uri in uris) {
        val volId = LocalAndUsbRepository.extractStableVolumeIdFromUri(uri, appContext)
          .ifBlank { "primary" }
        val sourceType =
          if (volId.equals("primary", ignoreCase = true)) SourceType.LOCAL else SourceType.USB
        val displayName =
          withContext(Dispatchers.IO) {
            runCatching {
              appContext.contentResolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
              )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
          } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Audio file"
        val volLabel =
          if (sourceType == SourceType.LOCAL) "Device" else "USB ($volId)"
        val target =
          FolderScanTarget(
            host = volId,
            displayName = volLabel,
            port = 0,
            shareName = volLabel,
            relativePath = uri.toString(),
            label = "$volLabel / $displayName",
            sourceType = sourceType,
            sourceId = volId,
            fallbackHost = "",
            isSingleFile = true,
          )
        updated[target.folderKey] = target
        added++
      }
      _nasState.update { it.copy(selectedFolders = updated, errorMessage = null) }
      _events.tryEmit(UiEvent.Message("Selected $added file(s)"))
    }
  }

  private var activeBrowseJob: Job? = null

  private fun loadLocalDirectory(volume: StorageVolumeInfo, breadcrumbs: List<String>) {
    activeBrowseJob?.cancel()
    val loadKey = "vol:${volume.sourceId}:${breadcrumbs.joinToString("/")}"
    _nasState.update {
      it.copy(
        breadcrumbs = breadcrumbs,
        isLoadingEntries = true,
        errorMessage = null,
      )
    }
    val relativePath = breadcrumbs.joinToString("/")
    activeBrowseJob =
      viewModelScope.launch {
        localAndUsbRepository
          .listDirectory(volume, relativePath)
          .onSuccess { items ->
            _nasState.update {
              it.copy(
                entries = items,
                isLoadingEntries = false,
                completedLoadKey = loadKey,
                errorMessage = null,
              )
            }
          }
          .onFailure { err ->
            _nasState.update {
              it.copy(
                entries = emptyList(),
                isLoadingEntries = false,
                completedLoadKey = loadKey,
                errorMessage = err.localizedMessage ?: "Unable to open folder",
              )
            }
          }
      }
  }

  // --- Network Discovery (IP-first + hostname fallback) & SMB Browser Actions ---

  private fun hasLocalNetworkPermission(): Boolean {
    if (android.os.Build.VERSION.SDK_INT < 37) return true
    return androidx.core.content.ContextCompat.checkSelfPermission(
      appContext,
      "android.permission.ACCESS_LOCAL_NETWORK",
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
  }

  fun startZeroConfigDiscovery(autoStopAfterMs: Long = 60_000L) {
    discoveryJob?.cancel()
    discoveryTimeoutJob?.cancel()
    // On Android 17+ without ACCESS_LOCAL_NETWORK, calling discoverServices pops the system
    // device picker where passive discovery isn't supported reliably. Let the user explicitly
    // grant permission or tap Rescan to open the picker and immediately connect.
    if (!hasLocalNetworkPermission()) {
      _nasState.update { it.copy(isDiscovering = false) }
      return
    }
    _nasState.update { it.copy(isDiscovering = true, errorMessage = null) }
    discoveryJob =
      viewModelScope.launch {
        zeroConfigDiscovery.discoverSmbServers().collect { hosts ->
          hosts.forEach { host ->
            if (host.fallbackHost.isNotBlank()) {
              smbRepository.registerHostFallback(host.hostAddress, host.fallbackHost)
            }
          }
          _nasState.update { it.copy(discoveredHosts = hosts) }
        }
      }
    discoveryTimeoutJob =
      viewModelScope.launch {
        delay(autoStopAfterMs)
        stopZeroConfigDiscovery()
      }
  }

  fun pickServerWithSystemPicker() {
    discoveryJob?.cancel()
    discoveryTimeoutJob?.cancel()
    if (hasLocalNetworkPermission()) {
      startZeroConfigDiscovery(autoStopAfterMs = 60_000L)
      return
    }
    if (android.os.Build.VERSION.SDK_INT < 37) return
    _nasState.update { it.copy(isDiscovering = true, errorMessage = null) }
    discoveryJob =
      viewModelScope.launch {
        val picked = zeroConfigDiscovery.pickSmbServerWithSystemPicker()
        _nasState.update { it.copy(isDiscovering = false) }
        if (picked != null) {
          if (picked.fallbackHost.isNotBlank()) {
            smbRepository.registerHostFallback(picked.hostAddress, picked.fallbackHost)
          }
          _nasState.update { state ->
            val merged =
              (state.discoveredHosts.filterNot { it.serviceName == picked.serviceName && it.hostAddress == picked.hostAddress } + picked)
                .sortedBy { it.serviceName.lowercase(Locale.ROOT) }
            state.copy(discoveredHosts = merged)
          }
          val savedMatch = findSavedHost(picked.hostAddress, picked.fallbackHost)
          connectToHost(
            hostAddress = picked.hostAddress,
            displayName = savedMatch?.displayName ?: picked.serviceName,
            port = savedMatch?.port ?: picked.port,
            useGuest = savedMatch?.useGuest ?: true,
            username = savedMatch?.username.orEmpty(),
            password = savedMatch?.let { decryptHostPassword(it) }.orEmpty(),
            fallbackHost = picked.fallbackHost.ifBlank { savedMatch?.fallbackHost.orEmpty() },
          )
        }
      }
  }

  private fun stopZeroConfigDiscovery() {
    discoveryJob?.cancel()
    discoveryJob = null
    discoveryTimeoutJob?.cancel()
    discoveryTimeoutJob = null
    _nasState.update { it.copy(isDiscovering = false) }
  }

  private fun findSavedHost(hostAddress: String, fallbackHost: String = ""): SavedHostEntity? =
    _nasState.value.savedHosts.firstOrNull { saved ->
      saved.hostAddress.equals(hostAddress, ignoreCase = true) ||
        (fallbackHost.isNotBlank() && saved.hostAddress.equals(fallbackHost, ignoreCase = true)) ||
        (saved.fallbackHost.isNotBlank() && saved.fallbackHost.equals(hostAddress, ignoreCase = true))
    }

  fun decryptHostPassword(saved: SavedHostEntity): String =
    CredentialCipher.decrypt(saved.password)

  fun dismissAuthPrompt() {
    _nasState.update { it.copy(authPrompt = null) }
  }

  fun submitAuthPrompt(
    hostAddress: String,
    displayName: String,
    port: Int,
    useGuest: Boolean,
    username: String,
    password: String,
    fallbackHost: String,
  ) {
    val prompt = _nasState.value.authPrompt
    _nasState.update { it.copy(authPrompt = null) }
    val pendingShare = prompt?.pendingShareName
    val pendingCrumbs = prompt?.pendingBreadcrumbs.orEmpty()
    if (!pendingShare.isNullOrBlank()) {
      if (fallbackHost.isNotBlank()) {
        smbRepository.registerHostFallback(hostAddress, fallbackHost)
      }
      val effectiveUser = if (useGuest) "" else username.trim()
      val effectivePass = if (useGuest) "" else password
      smbRepository.setCredentials(
        hostAddress,
        SmbCredentials(username = effectiveUser, password = effectivePass, useGuest = useGuest),
      )
      val target =
        HostTarget(
          hostAddress = hostAddress,
          displayName = displayName,
          port = port,
          useGuest = useGuest,
          username = effectiveUser,
          fallbackHost = fallbackHost,
        )
      _nasState.update { it.copy(selectedHost = target, selectedShare = pendingShare) }
      loadSmbFolder(target, pendingShare, pendingCrumbs, persistHostOnSuccess = true, pendingPassword = effectivePass)
    } else {
      connectToHost(
        hostAddress = hostAddress,
        displayName = displayName,
        port = port,
        useGuest = useGuest,
        username = if (useGuest) "" else username.trim(),
        password = if (useGuest) "" else password,
        fallbackHost = fallbackHost,
      )
    }
  }

  fun saveHostConfig(
    originalHostAddress: String?,
    hostAddress: String,
    displayName: String,
    port: Int,
    useGuest: Boolean,
    username: String,
    password: String,
    fallbackHost: String,
  ) {
    val cleanHost = hostAddress.trim()
    if (cleanHost.isEmpty()) return
    val cleanName = displayName.trim().ifEmpty { cleanHost }
    val effectiveUser = if (useGuest) "" else username.trim()
    val effectivePass = if (useGuest) "" else password
    val encryptedPassword = CredentialCipher.encrypt(effectivePass)
    val effectiveFallback = fallbackHost.trim()

    if (effectiveFallback.isNotBlank()) {
      smbRepository.registerHostFallback(cleanHost, effectiveFallback)
    }
    if (!originalHostAddress.isNullOrBlank() && !originalHostAddress.equals(cleanHost, ignoreCase = true)) {
      smbRepository.clearCredentials(originalHostAddress)
    }
    smbRepository.setCredentials(
      cleanHost,
      SmbCredentials(username = effectiveUser, password = effectivePass, useGuest = useGuest),
    )

    viewModelScope.launch {
      if (!originalHostAddress.isNullOrBlank() && !originalHostAddress.equals(cleanHost, ignoreCase = true)) {
        playlistRepository.deleteSavedHost(originalHostAddress)
      }
      playlistRepository.upsertSavedHost(
        SavedHostEntity(
          hostAddress = cleanHost,
          displayName = cleanName,
          port = port,
          useGuest = useGuest,
          username = effectiveUser,
          password = encryptedPassword,
          fallbackHost = effectiveFallback,
        )
      )
    }

    _nasState.update { state ->
      val updatedSelected =
        state.selectedHost?.takeIf {
          it.hostAddress.equals(originalHostAddress ?: cleanHost, ignoreCase = true)
        }?.copy(
          hostAddress = cleanHost,
          displayName = cleanName,
          port = port,
          useGuest = useGuest,
          username = effectiveUser,
          fallbackHost = effectiveFallback,
        ) ?: state.selectedHost
      state.copy(selectedHost = updatedSelected, errorMessage = null)
    }
    _events.tryEmit(UiEvent.Message("Saved settings for $cleanName"))
  }

  fun deleteSavedHost(hostAddress: String) {
    smbRepository.clearCredentials(hostAddress)
    viewModelScope.launch {
      playlistRepository.deleteSavedHost(hostAddress)
    }
    _nasState.update { state ->
      if (state.selectedHost?.hostAddress.equals(hostAddress, ignoreCase = true)) {
        state.copy(selectedHost = null, selectedShare = null, shares = emptyList(), entries = emptyList())
      } else {
        state
      }
    }
    _events.tryEmit(UiEvent.Message("Removed saved file share"))
  }

  fun connectToHost(
    hostAddress: String,
    displayName: String,
    port: Int = 445,
    useGuest: Boolean = true,
    username: String = "",
    password: String = "",
    fallbackHost: String = "",
  ) {
    val cleanHost = hostAddress.trim()
    if (cleanHost.isEmpty()) return
    val cleanName = displayName.trim().ifEmpty { cleanHost }
    val effectiveUser = if (useGuest) "" else username.trim()
    val effectivePass = if (useGuest) "" else password
    if (fallbackHost.isNotBlank()) {
      smbRepository.registerHostFallback(cleanHost, fallbackHost)
    }
    smbRepository.setCredentials(
      cleanHost,
      SmbCredentials(username = effectiveUser, password = effectivePass, useGuest = useGuest),
    )
    val target =
      HostTarget(
        hostAddress = cleanHost,
        displayName = cleanName,
        port = port,
        useGuest = useGuest,
        username = effectiveUser,
        fallbackHost = fallbackHost,
      )
    _nasState.update {
      it.copy(
        activeSourceTab = SourceType.SMB,
        selectedVolume = null,
        selectedHost = target,
        selectedShare = null,
        breadcrumbs = emptyList(),
        shares = emptyList(),
        entries = emptyList(),
        isLoadingEntries = true,
        errorMessage = null,
        authPrompt = null,
      )
    }

    activeBrowseJob?.cancel()
    val loadKey = "host:$cleanHost"
    activeBrowseJob =
      viewModelScope.launch {
        smbRepository
          .listShares(cleanHost, port, fallbackHost)
          .onSuccess { shareList ->
            val encryptedPassword = CredentialCipher.encrypt(effectivePass)
            playlistRepository.upsertSavedHost(
              SavedHostEntity(
                hostAddress = cleanHost,
                displayName = cleanName,
                port = port,
                useGuest = useGuest,
                username = effectiveUser,
                password = encryptedPassword,
                fallbackHost = fallbackHost,
              )
            )
            _nasState.update {
              it.copy(
                shares = shareList,
                isLoadingEntries = false,
                completedLoadKey = loadKey,
                errorMessage = null,
                authPrompt = null,
              )
            }
          }
          .onFailure { err ->
            if (SmbRepository.isSmbAuthFailure(err)) {
              val promptMessage =
                if (useGuest) {
                  "Guest access was declined for $cleanName. Enter a username and password to connect."
                } else {
                  "Sign-in failed for $cleanName. Check your username and password."
                }
              _nasState.update {
                it.copy(
                  selectedHost = null,
                  shares = emptyList(),
                  isLoadingEntries = false,
                  completedLoadKey = "root:${SourceType.SMB.name}",
                  errorMessage = null,
                  authPrompt =
                    PendingAuthPrompt(
                      hostAddress = cleanHost,
                      displayName = cleanName,
                      port = port,
                      useGuest = false,
                      username = effectiveUser,
                      password = "",
                      fallbackHost = fallbackHost,
                      message = promptMessage,
                    ),
                )
              }
            } else {
              _nasState.update {
                it.copy(
                  shares = emptyList(),
                  isLoadingEntries = false,
                  completedLoadKey = loadKey,
                  errorMessage = err.localizedMessage ?: "Could not connect to $cleanName",
                )
              }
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
    loadSmbFolder(host, shareName, emptyList())
  }

  fun openFolder(folderName: String) {
    val state = _nasState.value
    val vol = state.selectedVolume
    if (vol != null) {
      loadLocalDirectory(vol, state.breadcrumbs + folderName)
      return
    }
    val host = state.selectedHost ?: return
    val share = state.selectedShare ?: return
    loadSmbFolder(host, share, state.breadcrumbs + folderName)
  }

  fun navigateToBreadcrumb(index: Int) {
    val state = _nasState.value
    val nextBreadcrumbs = if (index < 0) emptyList() else state.breadcrumbs.take(index + 1)
    val vol = state.selectedVolume
    if (vol != null) {
      loadLocalDirectory(vol, nextBreadcrumbs)
      return
    }
    val host = state.selectedHost ?: return
    val share = state.selectedShare ?: return
    loadSmbFolder(host, share, nextBreadcrumbs)
  }

  fun navigateUpNas(): Boolean {
    val state = _nasState.value
    if (state.selectedVolume != null) {
      if (state.breadcrumbs.isNotEmpty()) {
        navigateToBreadcrumb(state.breadcrumbs.lastIndex - 1)
        return true
      }
      _nasState.update { it.copy(selectedVolume = null, entries = emptyList(), errorMessage = null) }
      return true
    }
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
      it.copy(
        selectedShare = null,
        breadcrumbs = emptyList(),
        entries = emptyList(),
        completedLoadKey = state.selectedHost?.let { h -> "host:${h.hostAddress}" }.orEmpty(),
        errorMessage = null,
      )
    }
    return true
  }

  private fun loadSmbFolder(
    host: HostTarget,
    share: String,
    breadcrumbs: List<String>,
    persistHostOnSuccess: Boolean = false,
    pendingPassword: String = "",
  ) {
    activeBrowseJob?.cancel()
    val loadKey = "smb:${host.hostAddress}:$share:${breadcrumbs.joinToString("/")}"
    _nasState.update {
      it.copy(
        breadcrumbs = breadcrumbs,
        isLoadingEntries = true,
        errorMessage = null,
      )
    }
    val relativePath = breadcrumbs.joinToString("\\")
    activeBrowseJob =
      viewModelScope.launch {
        smbRepository
          .listDirectory(host.hostAddress, host.port, share, relativePath, host.fallbackHost)
          .onSuccess { items ->
            if (persistHostOnSuccess) {
              val encryptedPassword =
                CredentialCipher.encrypt(if (host.useGuest) "" else pendingPassword)
              playlistRepository.upsertSavedHost(
                SavedHostEntity(
                  hostAddress = host.hostAddress,
                  displayName = host.displayName,
                  port = host.port,
                  useGuest = host.useGuest,
                  username = if (host.useGuest) "" else host.username,
                  password = encryptedPassword,
                  fallbackHost = host.fallbackHost,
                )
              )
            }
            _nasState.update {
              it.copy(
                entries = items,
                isLoadingEntries = false,
                completedLoadKey = loadKey,
                errorMessage = null,
                authPrompt = null,
              )
            }
          }
          .onFailure { err ->
            if (SmbRepository.isSmbAuthFailure(err)) {
              val promptMessage =
                if (host.useGuest) {
                  "Guest access was declined for $share on ${host.displayName}. Enter a username and password to continue."
                } else {
                  "Sign-in failed for $share on ${host.displayName}. Check your username and password."
                }
              _nasState.update {
                it.copy(
                  entries = emptyList(),
                  isLoadingEntries = false,
                  completedLoadKey = loadKey,
                  errorMessage = null,
                  authPrompt =
                    PendingAuthPrompt(
                      hostAddress = host.hostAddress,
                      displayName = host.displayName,
                      port = host.port,
                      useGuest = false,
                      username = host.username,
                      password = "",
                      fallbackHost = host.fallbackHost,
                      message = promptMessage,
                      pendingShareName = share,
                      pendingBreadcrumbs = breadcrumbs,
                    ),
                )
              }
            } else {
              _nasState.update {
                it.copy(
                  entries = emptyList(),
                  isLoadingEntries = false,
                  completedLoadKey = loadKey,
                  errorMessage = err.localizedMessage ?: "Unable to open folder",
                )
              }
            }
          }
      }
  }

  // --- Multi-Location Checkbox Selection (Folders & Individual Files across Local, USB, SMB) ---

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
              sourceType = SourceType.fromString(folder.sourceType),
              sourceId = folder.sourceId,
              fallbackHost = folder.fallbackHost,
              isSingleFile = folder.isSingleFile,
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

  fun toggleEntrySelection(item: SmbDirectoryItem) {
    toggleSourceSelection(item.relativePath, item.name, isSingleFile = !item.isDirectory)
  }

  fun toggleFolderSelection(relativePath: String, displaySegment: String) {
    toggleSourceSelection(relativePath, displaySegment, isSingleFile = false)
  }

  private fun toggleSourceSelection(
    relativePath: String,
    displaySegment: String,
    isSingleFile: Boolean,
  ) {
    val state = _nasState.value
    val vol = state.selectedVolume
    val target =
      if (vol != null) {
        val clean = relativePath.replace('\\', '/').trim('/')
        val label = if (clean.isEmpty()) vol.label else "${vol.label} / $clean"
        FolderScanTarget(
          host = vol.sourceId,
          displayName = vol.label,
          port = 0,
          shareName = vol.persistedTreeUri ?: vol.label,
          relativePath = clean,
          label = label,
          sourceType = vol.sourceType,
          sourceId = vol.sourceId,
          fallbackHost = "",
          isSingleFile = isSingleFile,
        )
      } else {
        val host = state.selectedHost ?: return
        val share = state.selectedShare ?: return
        val normalized = SmbRepository.normalizeSmbPath(relativePath)
        val label =
          if (normalized.isEmpty()) "${host.displayName} / $share"
          else "${host.displayName} / $share / ${normalized.replace('\\', '/')}"
        FolderScanTarget(
          host = host.hostAddress,
          displayName = host.displayName,
          port = host.port,
          shareName = share,
          relativePath = normalized,
          label = label,
          sourceType = SourceType.SMB,
          sourceId = "${host.hostAddress}:${host.port}".lowercase(Locale.ROOT),
          fallbackHost = host.fallbackHost,
          isSingleFile = isSingleFile,
        )
      }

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
    val vol = state.selectedVolume
    if (vol != null) {
      val rel = state.breadcrumbs.joinToString("/")
      toggleSourceSelection(rel, state.breadcrumbs.lastOrNull() ?: vol.label, isSingleFile = false)
      return
    }
    val share = state.selectedShare ?: return
    val relPath = state.breadcrumbs.joinToString("\\")
    toggleSourceSelection(relPath, state.breadcrumbs.lastOrNull() ?: share, isSingleFile = false)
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
    val vol = state.selectedVolume
    if (vol != null) {
      return LocalAndUsbRepository.buildLocalOrUsbFolderKey(
        vol.sourceType,
        vol.sourceId,
        state.breadcrumbs.joinToString("/"),
      )
    }
    val host = state.selectedHost ?: return null
    val share = state.selectedShare ?: return null
    return SmbRepository.buildFolderKey(
      host.hostAddress,
      host.port,
      share,
      state.breadcrumbs.joinToString("\\"),
    )
  }

  fun buildEntryKey(item: SmbDirectoryItem): String {
    val state = _nasState.value
    val prefix = if (item.isDirectory) "" else "file:"
    val vol = state.selectedVolume
    if (vol != null) {
      return prefix + LocalAndUsbRepository.buildLocalOrUsbFolderKey(
        vol.sourceType,
        vol.sourceId,
        item.relativePath,
      )
    }
    val host = state.selectedHost ?: return ""
    val share = state.selectedShare ?: return ""
    return prefix + SmbRepository.buildFolderKey(
      host.hostAddress,
      host.port,
      share,
      item.relativePath,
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
      ?: state.selectedVolume?.label
      ?: state.selectedShare
      ?: state.selectedHost?.displayName
      ?: "NTMify"
  }

  private fun currentSelectionOrFallbackTargets(): List<FolderScanTarget> {
    val state = _nasState.value
    if (state.selectedFolders.isNotEmpty()) {
      return state.selectedFolders.values.toList()
    }
    val vol = state.selectedVolume
    if (vol != null) {
      val rel = state.breadcrumbs.joinToString("/")
      val label = if (rel.isEmpty()) vol.label else "${vol.label} / $rel"
      return listOf(
        FolderScanTarget(
          host = vol.sourceId,
          displayName = vol.label,
          port = 0,
          shareName = vol.persistedTreeUri ?: vol.label,
          relativePath = rel,
          label = label,
          sourceType = vol.sourceType,
          sourceId = vol.sourceId,
          fallbackHost = "",
          isSingleFile = false,
        )
      )
    }
    val host = state.selectedHost ?: return emptyList()
    val share = state.selectedShare ?: return emptyList()
    val rootPath = state.breadcrumbs.joinToString("\\")
    val label = (listOf(host.displayName, share) + state.breadcrumbs).joinToString(" / ")
    return listOf(
      FolderScanTarget(
        host = host.hostAddress,
        displayName = host.displayName,
        port = host.port,
        shareName = share,
        relativePath = rootPath,
        label = label,
        sourceType = SourceType.SMB,
        sourceId = "${host.hostAddress}:${host.port}".lowercase(Locale.ROOT),
        fallbackHost = host.fallbackHost,
        isSingleFile = false,
      )
    )
  }

  private suspend fun scanMixedTargets(
    targets: List<FolderScanTarget>,
    onProgress: (ScanProgress) -> Unit,
  ): Result<com.example.smb.DeduplicationResult> {
    val smbTargets = targets.filter { it.sourceType == SourceType.SMB }
    val localTargets = targets.filter { it.sourceType != SourceType.SMB }
    val combined = mutableListOf<com.example.smb.ScannedTrackCandidate>()
    val allDropped = mutableListOf<com.example.smb.ScannedTrackCandidate>()

    if (smbTargets.isNotEmpty()) {
      val res = smbRepository.scanFoldersRecursively(smbTargets, onProgress)
      if (res.isFailure) {
        if (localTargets.isEmpty()) return res
      } else {
        val value = res.getOrThrow()
        combined.addAll(value.uniqueTracks)
        allDropped.addAll(value.droppedDuplicates)
      }
    }
    if (localTargets.isNotEmpty()) {
      val res = localAndUsbRepository.scanTargets(localTargets, onProgress)
      if (res.isFailure) {
        if (combined.isEmpty()) return res
      } else {
        val value = res.getOrThrow()
        combined.addAll(value.uniqueTracks)
        allDropped.addAll(value.droppedDuplicates)
      }
    }
    val finalDedupe = com.example.smb.TrackDeduplicator.deduplicate(combined)
    allDropped.addAll(finalDedupe.droppedDuplicates)
    return Result.success(
      finalDedupe.copy(
        duplicatesSkipped = allDropped.size,
        droppedDuplicates = allDropped,
      )
    )
  }

  fun applySelectedFoldersToNewPlaylist(playlistName: String) {
    val targets = currentSelectionOrFallbackTargets()
    if (targets.isEmpty()) return
    val sourceLabel =
      if (targets.size == 1) targets.first().label else "${targets.size} sources"

    scanJob?.cancel()
    _nasState.update {
      it.copy(isScanning = true, scanProgress = ScanProgress(), errorMessage = null)
    }
    scanJob =
      viewModelScope.launch {
        scanMixedTargets(targets) { progress ->
          _nasState.update { it.copy(scanProgress = progress) }
        }
          .onSuccess { dedupeResult ->
            if (dedupeResult.uniqueTracks.isEmpty()) {
              _nasState.update {
                it.copy(
                  isScanning = false,
                  scanProgress = null,
                  errorMessage = "No supported audio files found in the selected sources.",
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
                droppedDuplicateKeys =
                  dedupeResult.droppedDuplicates.mapTo(HashSet()) {
                    PlaylistRepository.buildTrackFileKey(it)
                  },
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
                errorMessage = err.localizedMessage ?: "Scan failed",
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
        currentSelectionOrFallbackTargets()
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
              scanMixedTargets(addedTargets) { progress ->
                _nasState.update { it.copy(scanProgress = progress) }
              }
            val dedupeResult = result.getOrThrow()
            val report =
              playlistRepository.appendScanToPlaylist(
                playlistId = playlistId,
                scannedTracks = dedupeResult.uniqueTracks,
                scanDuplicatesSkipped = dedupeResult.duplicatesSkipped,
                addedFolders = addedTargets,
                droppedDuplicateKeys =
                  dedupeResult.droppedDuplicates.mapTo(HashSet()) {
                    PlaylistRepository.buildTrackFileKey(it)
                  },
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

          selectPlaylist(playlistId, autoPlay = true)

          val summaryParts = buildList {
            if (addedCount > 0) add("+$addedCount tracks")
            if (removedKeys.isNotEmpty()) add("-${removedKeys.size} source(s)")
            if (skippedCount > 0) add("$skippedCount duplicates skipped")
          }
          val msg =
            if (summaryParts.isEmpty()) "Playlist sources are up to date"
            else "Updated playlist: ${summaryParts.joinToString(" • ")}"
          _events.tryEmit(UiEvent.Message(msg))
        } catch (err: Exception) {
          _nasState.update {
            it.copy(
              isScanning = false,
              scanProgress = null,
              errorMessage = err.localizedMessage ?: "Failed to update playlist sources",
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
    backgroundRescanJob?.cancel()
    lyricsJob?.cancel()
    super.onCleared()
  }

  companion object {
    const val BACKGROUND_RESCAN_DELAY_MS: Long = 4_000L
    const val RESCAN_COOLDOWN_MS: Long = 2L * 60L * 60L * 1000L

    fun factory(app: NtmifyApplication): ViewModelProvider.Factory =
      object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
          return NtmifyViewModel(
            appContext = app.applicationContext,
            playlistRepository = app.playlistRepository,
            preferencesRepository = app.preferencesRepository,
            smbRepository = app.smbRepository,
            localAndUsbRepository = app.localAndUsbRepository,
            sourceAvailabilityMonitor = app.sourceAvailabilityMonitor,
            queueCoordinator = app.queueCoordinator,
            zeroConfigDiscovery = app.zeroConfigDiscovery,
            playbackController = app.playbackController,
          ) as T
        }
      }
  }
}
