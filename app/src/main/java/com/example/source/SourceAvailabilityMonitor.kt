package com.example.source

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import com.example.data.SourceType
import com.example.data.TrackEntity
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MonitoredSource(
  val key: String,
  val sourceType: SourceType,
  val primaryHost: String,
  val fallbackHost: String = "",
  val port: Int = 445,
  val sourceId: String = "",
  val sampleUri: String? = null,
)

data class SourceStatus(
  val isAvailable: Boolean = true,
  val consecutiveFailures: Int = 0,
  val nextRetryAtMs: Long = 0L,
  val lastCheckedAtMs: Long = 0L,
)

/**
 * Monitors network and storage source availability off the main thread.
 *
 * - Reacts immediately to [ConnectivityManager.NetworkCallback] and USB/media mount broadcasts
 *   by resetting retry backoff and re-probing affected sources.
 * - Uses controlled exponential backoff ([SourceConfig]) when a source is down; never loops tightly.
 * - Emits [sourceRestoredEvents] when a previously unavailable source becomes reachable again so
 *   playback can automatically resume.
 */
class SourceAvailabilityMonitor(
  private val context: Context,
  private val localAndUsbRepository: LocalAndUsbRepository,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val registeredSources = ConcurrentHashMap<String, MonitoredSource>()
  private val statusByKey = ConcurrentHashMap<String, SourceStatus>()

  private val _unavailableKeys = MutableStateFlow<Set<String>>(emptySet())
  val unavailableKeys: StateFlow<Set<String>> = _unavailableKeys.asStateFlow()

  private val _sourceRestoredEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
  val sourceRestoredEvents: SharedFlow<String> = _sourceRestoredEvents.asSharedFlow()

  private val _storageChangedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
  val storageChangedEvents: SharedFlow<Unit> = _storageChangedEvents.asSharedFlow()

  @Volatile private var started = false
  private var monitorJob: Job? = null
  private var registerProbeJob: Job? = null
  private val recheckJobs = ConcurrentHashMap<String, Job>()
  @Volatile private var lastNetworkCapSignature: String? = null
  @Volatile private var lastCapRecheckAtMs: Long = 0L
  private var networkCallback: ConnectivityManager.NetworkCallback? = null
  private var mediaReceiver: BroadcastReceiver? = null
  private var usbReceiver: BroadcastReceiver? = null

  private companion object {
    const val CAPABILITIES_RECHECK_COOLDOWN_MS = 15_000L
  }

  fun start() {
    if (started) return
    started = true
    registerNetworkCallback()
    registerStorageReceivers()
    startLowFrequencyLoop()
  }

  fun registerTracks(tracks: List<TrackEntity>) {
    val activeKeys = HashSet<String>()
    for (track in tracks) {
      val key = track.availabilityKey
      if (activeKeys.add(key)) {
        registeredSources[key] =
          MonitoredSource(
            key = key,
            sourceType = track.parsedSourceType,
            primaryHost = track.host,
            fallbackHost = track.fallbackHost,
            port = if (track.port > 0) track.port else 445,
            sourceId = track.sourceId,
            sampleUri = track.smbUri,
          )
        statusByKey.putIfAbsent(key, SourceStatus(isAvailable = true))
      }
    }
    // Clean up obsolete statuses not in current playlist while preserving active ones
    registeredSources.keys.retainAll(activeKeys)
    statusByKey.keys.retainAll(activeKeys)
    publishUnavailableSet()

    // Perform an asynchronous off-main-thread health check for newly registered USB/SMB sources
    registerProbeJob?.cancel()
    registerProbeJob =
      scope.launch {
        activeKeys.forEach { key ->
          val src = registeredSources[key] ?: return@forEach
          if (src.sourceType != SourceType.LOCAL) {
            checkSourceNow(src, resetBackoffOnRestore = true)
          }
        }
      }
  }

  fun isSourceAvailable(key: String): Boolean = statusByKey[key]?.isAvailable ?: true

  fun markSourceUnavailable(key: String, sourceType: SourceType? = null) {
    val now = clockMs()
    val prev = statusByKey[key] ?: SourceStatus()
    val failures = (prev.consecutiveFailures + 1).coerceAtMost(20)
    val backoff = SourceConfig.computeBackoffMs(failures)
    statusByKey[key] =
      SourceStatus(
        isAvailable = false,
        consecutiveFailures = failures,
        nextRetryAtMs = now + backoff,
        lastCheckedAtMs = now,
      )
    publishUnavailableSet()

    // If a network source failed, don't wait to verify local sources; local playback keeps going
    if (sourceType == SourceType.SMB) {
      // Ensure the low-frequency loop is running
      startLowFrequencyLoop()
    }
  }

  fun markSourceAvailable(key: String) {
    val prev = statusByKey[key]
    val wasUnavailable = prev != null && !prev.isAvailable
    statusByKey[key] =
      SourceStatus(
        isAvailable = true,
        consecutiveFailures = 0,
        nextRetryAtMs = 0L,
        lastCheckedAtMs = clockMs(),
      )
    publishUnavailableSet()
    if (wasUnavailable) {
      _sourceRestoredEvents.tryEmit(key)
    }
  }

  /** Resets backoff and immediately re-probes sources matching [filterType] on a background thread. */
  fun triggerImmediateRecheck(filterType: SourceType? = null) {
    val jobKey = filterType?.name ?: "ALL"
    if (recheckJobs[jobKey]?.isActive == true) return
    val job =
      scope.launch {
        registeredSources.values
          .filter { filterType == null || it.sourceType == filterType }
          .forEach { src ->
            val prev = statusByKey[src.key]
            if (prev != null && !prev.isAvailable) {
              statusByKey[src.key] = prev.copy(nextRetryAtMs = 0L, consecutiveFailures = 0)
            }
            checkSourceNow(src, resetBackoffOnRestore = true)
          }
      }
    recheckJobs[jobKey] = job
    job.invokeOnCompletion { recheckJobs.remove(jobKey, job) }
  }

  private suspend fun checkSourceNow(source: MonitoredSource, resetBackoffOnRestore: Boolean) {
    val reachable =
      withContext(Dispatchers.IO) {
        when (source.sourceType) {
          SourceType.LOCAL -> true
          SourceType.USB ->
            localAndUsbRepository.isVolumeAvailable(source.sourceId, source.sampleUri)
          SourceType.SMB -> {
            probeTcp(source.primaryHost, source.port) ||
              (source.fallbackHost.isNotBlank() &&
                !source.fallbackHost.equals(source.primaryHost, ignoreCase = true) &&
                probeTcp(source.fallbackHost, source.port))
          }
        }
      }

    if (reachable) {
      if (resetBackoffOnRestore) {
        markSourceAvailable(source.key)
      }
    } else {
      markSourceUnavailable(source.key, source.sourceType)
    }
  }

  private fun probeTcp(host: String, port: Int): Boolean {
    if (host.isBlank()) return false
    return try {
      Socket().use { socket ->
        socket.connect(InetSocketAddress(host, port), SourceConfig.TCP_PROBE_TIMEOUT_MS)
        true
      }
    } catch (_: Throwable) {
      false
    }
  }

  private fun publishUnavailableSet() {
    val unavailable =
      statusByKey.entries
        .filter { !it.value.isAvailable }
        .mapTo(HashSet()) { it.key }
    _unavailableKeys.value = unavailable
  }

  private fun startLowFrequencyLoop() {
    if (monitorJob?.isActive == true) return
    monitorJob =
      scope.launch {
        while (isActive) {
          delay(SourceConfig.MONITOR_CHECK_INTERVAL_MS)
          val now = clockMs()
          for ((key, src) in registeredSources) {
            val status = statusByKey[key] ?: continue
            if (!status.isAvailable && now >= status.nextRetryAtMs) {
              checkSourceNow(src, resetBackoffOnRestore = true)
            }
          }
        }
      }
  }

  private fun registerNetworkCallback() {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
    val callback =
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          lastCapRecheckAtMs = clockMs()
          triggerImmediateRecheck(filterType = SourceType.SMB)
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
          val validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
          val wifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
          val eth = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
          val vpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
          if (!(validated || wifi || eth || vpn)) return
          val sig = "$network|v=$validated|w=$wifi|e=$eth|p=$vpn"
          val now = clockMs()
          if (sig == lastNetworkCapSignature && now - lastCapRecheckAtMs < CAPABILITIES_RECHECK_COOLDOWN_MS) {
            return
          }
          lastNetworkCapSignature = sig
          lastCapRecheckAtMs = now
          triggerImmediateRecheck(filterType = SourceType.SMB)
        }

        override fun onLost(network: Network) {
          lastNetworkCapSignature = null
          // Only re-check SMB sources — local and USB playback must NEVER be interrupted!
          triggerImmediateRecheck(filterType = SourceType.SMB)
        }
      }
    networkCallback = callback
    try {
      val request =
        NetworkRequest.Builder()
          .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
          .build()
      cm.registerNetworkCallback(request, callback)
    } catch (_: Throwable) {
      try {
        cm.registerDefaultNetworkCallback(callback)
      } catch (_: Throwable) {
      }
    }
  }

  private fun registerStorageReceivers() {
    val mediaFilter =
      IntentFilter().apply {
        addAction(Intent.ACTION_MEDIA_MOUNTED)
        addAction(Intent.ACTION_MEDIA_UNMOUNTED)
        addAction(Intent.ACTION_MEDIA_REMOVED)
        addAction(Intent.ACTION_MEDIA_EJECT)
        addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
        addDataScheme("file")
      }
    val mReceiver =
      object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
          _storageChangedEvents.tryEmit(Unit)
          triggerImmediateRecheck(filterType = SourceType.USB)
        }
      }
    mediaReceiver = mReceiver
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.registerReceiver(mReceiver, mediaFilter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        context.registerReceiver(mReceiver, mediaFilter)
      }
    } catch (_: Throwable) {
    }

    val usbFilter =
      IntentFilter().apply {
        addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
      }
    val uReceiver =
      object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
          _storageChangedEvents.tryEmit(Unit)
          // Short delay lets Android finish mounting the USB filesystem before probing
          scope.launch {
            delay(1_200L)
            triggerImmediateRecheck(filterType = SourceType.USB)
          }
        }
      }
    usbReceiver = uReceiver
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.registerReceiver(uReceiver, usbFilter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        context.registerReceiver(uReceiver, usbFilter)
      }
    } catch (_: Throwable) {
    }
  }

  fun stop() {
    started = false
    monitorJob?.cancel()
    monitorJob = null
    registerProbeJob?.cancel()
    registerProbeJob = null
    recheckJobs.values.forEach { it.cancel() }
    recheckJobs.clear()
    lastNetworkCapSignature = null
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    networkCallback?.let { runCatching { cm?.unregisterNetworkCallback(it) } }
    networkCallback = null
    mediaReceiver?.let { runCatching { context.unregisterReceiver(it) } }
    mediaReceiver = null
    usbReceiver?.let { runCatching { context.unregisterReceiver(it) } }
    usbReceiver = null
  }
}
