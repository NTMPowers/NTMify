package com.example.smb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.source.SourceConfig
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

data class DiscoveredNasHost(
  val serviceName: String,
  /** Primary connection target: discovered IP address (IPv4 preferred) for VPN-safe connectivity without DNS. */
  val hostAddress: String,
  val port: Int = 445,
  /** Preserved original hostname (e.g. "truenas.local") used as fallback if IP connection fails. */
  val fallbackHost: String = "",
)

class ZeroConfigDiscovery(private val context: Context) {

  fun discoverSmbServers(): Flow<List<DiscoveredNasHost>> = callbackFlow {
    val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    val wifiManager =
      context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    if (nsdManager == null) {
      trySend(emptyList())
      close()
      return@callbackFlow
    }

    val multicastLock =
      try {
        wifiManager?.createMulticastLock("ntmify_mdns_lock")?.apply {
          setReferenceCounted(false)
          acquire()
        }
      } catch (_: Throwable) {
        null
      }

    val discovered = ConcurrentHashMap<String, DiscoveredNasHost>()
    val resolveQueue = Channel<NsdServiceInfo>(Channel.UNLIMITED)
    val resolveMutex = Mutex()

    val resolverJob = launch {
      for (info in resolveQueue) {
        try {
          resolveMutex.withLock {
            val resolved =
              withTimeoutOrNull(SourceConfig.ZEROCONFIG_RESOLVE_TIMEOUT_MS) {
                resolveServiceCompat(nsdManager, info)
              }
            if (resolved != null) {
              discovered[resolved.serviceName] = resolved
              trySend(discovered.values.sortedBy { it.serviceName.lowercase() })
            }
          }
        } catch (_: Throwable) {
        }
      }
    }

    val discoveryListener =
      object : NsdManager.DiscoveryListener {
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
          trySend(discovered.values.toList())
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

        override fun onDiscoveryStarted(serviceType: String) {}

        override fun onDiscoveryStopped(serviceType: String) {}

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
          try {
            val type = serviceInfo.serviceType
            if (type.isNullOrBlank() || type.contains("_smb", ignoreCase = true)) {
              // On Android 17+ device picker results may already carry resolved host addresses.
              extractDiscoveredHost(serviceInfo)?.let { immediate ->
                discovered[immediate.serviceName] = immediate
                trySend(discovered.values.sortedBy { it.serviceName.lowercase() })
              }
              resolveQueue.trySend(serviceInfo)
            }
          } catch (_: Throwable) {
          }
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
          try {
            discovered.remove(serviceInfo.serviceName)
            trySend(discovered.values.sortedBy { it.serviceName.lowercase() })
          } catch (_: Throwable) {
          }
        }
      }

    try {
      nsdManager.discoverServices("_smb._tcp.", NsdManager.PROTOCOL_DNS_SD, discoveryListener)
    } catch (_: Throwable) {
      trySend(emptyList())
    }

    awaitClose {
      resolverJob.cancel()
      resolveQueue.close()
      try {
        nsdManager.stopServiceDiscovery(discoveryListener)
      } catch (_: Throwable) {
      }
      try {
        if (multicastLock?.isHeld == true) {
          multicastLock.release()
        }
      } catch (_: Throwable) {
      }
    }
  }

  /**
   * Launches the Android 17+ (API 37+) system-mediated NSD device picker for SMB servers.
   * When the user selects a device (e.g. TrueNAS), emits the resolved [DiscoveredNasHost]
   * without requiring broad ACCESS_LOCAL_NETWORK permission.
   */
  suspend fun pickSmbServerWithSystemPicker(): DiscoveredNasHost? {
    if (Build.VERSION.SDK_INT < 37) return null
    val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return null
    val ioExecutor = Dispatchers.IO.asExecutor()
    return withTimeoutOrNull(60_000L) {
      suspendCancellableCoroutine { continuation ->
        val callback =
          object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
              if (continuation.isActive) continuation.resume(null)
            }

            override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
              try {
                val host = extractDiscoveredHost(updatedInfo)
                if (host != null) {
                  try {
                    nsdManager.unregisterServiceInfoCallback(this)
                  } catch (_: Throwable) {
                  }
                  if (continuation.isActive) continuation.resume(host)
                }
              } catch (_: Throwable) {
                if (continuation.isActive) continuation.resume(null)
              }
            }

            override fun onServiceLost() {}

            override fun onServiceInfoCallbackUnregistered() {
              if (continuation.isActive) continuation.resume(null)
            }
          }

        try {
          val request =
            android.net.nsd.DiscoveryRequest.Builder("_smb._tcp.")
              .setFlags(android.net.nsd.DiscoveryRequest.FLAG_SHOW_PICKER)
              .build()
          nsdManager.registerServiceInfoCallback(request, ioExecutor, callback)
          continuation.invokeOnCancellation {
            try {
              nsdManager.unregisterServiceInfoCallback(callback)
            } catch (_: Throwable) {
            }
          }
        } catch (_: Throwable) {
          if (continuation.isActive) continuation.resume(null)
        }
      }
    }
  }

  /**
   * Extracts a [DiscoveredNasHost] without ever calling [InetAddress.getHostName], which triggers
   * a blocking reverse-DNS network call and throws [android.os.NetworkOnMainThreadException] on
   * Android's UI thread.
   */
  @Suppress("DEPRECATION")
  private fun extractDiscoveredHost(info: NsdServiceInfo): DiscoveredNasHost? {
    val serviceName = info.serviceName?.takeIf { it.isNotBlank() } ?: return null
    val port = if (info.port > 0) info.port else 445
    val rawHostname =
      if (Build.VERSION.SDK_INT >= 36) {
        try {
          info.hostname
            ?.trim()
            ?.trimEnd('.')
            ?.takeIf { it.isNotBlank() && !isNumericIp(it) }
            ?.let { if ('.' in it) it else "$it.local" }
        } catch (_: Throwable) {
          null
        }
      } else {
        null
      }
    val fallbackHost = rawHostname ?: buildLocalHostnameFallback(serviceName)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val addresses = try { info.hostAddresses } catch (_: Throwable) { emptyList() }
      val preferred = pickPreferredIp(addresses)
      val ipString = preferred?.hostAddress?.substringBefore('%')
      if (!ipString.isNullOrBlank()) {
        return DiscoveredNasHost(
          serviceName = serviceName,
          hostAddress = ipString,
          port = port,
          fallbackHost = fallbackHost,
        )
      }
    }
    val inetHost = try { info.host } catch (_: Throwable) { null }
    val ipString = inetHost?.hostAddress?.substringBefore('%')
    if (!ipString.isNullOrBlank()) {
      return DiscoveredNasHost(
        serviceName = serviceName,
        hostAddress = ipString,
        port = port,
        fallbackHost = fallbackHost,
      )
    }
    return null
  }

  @Suppress("DEPRECATION")
  private suspend fun resolveServiceCompat(
    nsdManager: NsdManager,
    serviceInfo: NsdServiceInfo,
  ): DiscoveredNasHost? = suspendCancellableCoroutine { continuation ->
    extractDiscoveredHost(serviceInfo)?.let { immediate ->
      if (continuation.isActive) continuation.resume(immediate)
      return@suspendCancellableCoroutine
    }

    val startLegacyResolve: () -> Unit = {
      try {
        nsdManager.resolveService(
          serviceInfo,
          object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
              if (continuation.isActive) continuation.resume(null)
            }

            override fun onServiceResolved(resolved: NsdServiceInfo) {
              try {
                val host = extractDiscoveredHost(resolved)
                if (continuation.isActive) continuation.resume(host)
              } catch (_: Throwable) {
                if (continuation.isActive) continuation.resume(null)
              }
            }
          },
        )
      } catch (_: Throwable) {
        if (continuation.isActive) continuation.resume(null)
      }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val ioExecutor = Dispatchers.IO.asExecutor()
      val callback =
        object : NsdManager.ServiceInfoCallback {
          override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
            startLegacyResolve()
          }

          override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
            try {
              val host = extractDiscoveredHost(updatedInfo)
              if (host != null) {
                try {
                  nsdManager.unregisterServiceInfoCallback(this)
                } catch (_: Throwable) {
                }
                if (continuation.isActive) continuation.resume(host)
              }
            } catch (_: Throwable) {
              if (continuation.isActive) continuation.resume(null)
            }
          }

          override fun onServiceLost() {}

          override fun onServiceInfoCallbackUnregistered() {}
        }

      try {
        nsdManager.registerServiceInfoCallback(serviceInfo, ioExecutor, callback)
        continuation.invokeOnCancellation {
          try {
            nsdManager.unregisterServiceInfoCallback(callback)
          } catch (_: Throwable) {
          }
        }
      } catch (_: Throwable) {
        startLegacyResolve()
      }
    } else {
      startLegacyResolve()
    }
  }

  companion object {
    /** Prefers non-loopback IPv4 addresses (most reliable over VPN/LAN), then non-link-local IPv6, then first address. */
    fun pickPreferredIp(addresses: List<InetAddress>): InetAddress? {
      if (addresses.isEmpty()) return null
      return addresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
        ?: addresses.firstOrNull { !it.isLinkLocalAddress && !it.isLoopbackAddress }
        ?: addresses.firstOrNull()
    }

    /**
     * Returns connection targets ordered IP-first, then fallback hostname, deduplicated.
     * Ensures DNS resolution is never required when a usable IP address is already available.
     */
    fun orderConnectionTargets(primaryHost: String, fallbackHost: String): List<String> {
      val ordered = ArrayList<String>(2)
      val p = primaryHost.trim()
      val f = fallbackHost.trim()
      if (isNumericIp(p)) {
        ordered.add(p)
        if (f.isNotEmpty() && !f.equals(p, ignoreCase = true)) ordered.add(f)
      } else if (isNumericIp(f)) {
        ordered.add(f)
        if (p.isNotEmpty() && !p.equals(f, ignoreCase = true)) ordered.add(p)
      } else {
        if (p.isNotEmpty()) ordered.add(p)
        if (f.isNotEmpty() && !f.equals(p, ignoreCase = true)) ordered.add(f)
      }
      return ordered
    }

    fun isNumericIp(value: String): Boolean {
      val v = value.trim()
      if (v.isEmpty()) return false
      val ipv4Regex = Regex("^(\\d{1,3}\\.){3}\\d{1,3}$")
      if (ipv4Regex.matches(v)) return true
      return v.contains(':') && v.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
    }

    private fun buildLocalHostnameFallback(serviceName: String): String {
      val clean = serviceName.trim().replace(Regex("\\s+"), "-").replace(Regex("[^A-Za-z0-9._-]"), "")
      return if (clean.isEmpty()) "" else if (clean.endsWith(".local", ignoreCase = true)) clean else "$clean.local"
    }
  }
}
