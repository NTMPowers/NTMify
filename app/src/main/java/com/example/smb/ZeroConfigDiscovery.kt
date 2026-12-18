package com.example.smb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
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
  val hostAddress: String,
  val port: Int = 445,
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
              withTimeoutOrNull(5000L) {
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
            if (serviceInfo.serviceType.contains("_smb", ignoreCase = true)) {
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

  @Suppress("DEPRECATION")
  private suspend fun resolveServiceCompat(
    nsdManager: NsdManager,
    serviceInfo: NsdServiceInfo,
  ): DiscoveredNasHost? = suspendCancellableCoroutine { continuation ->
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val executor = context.mainExecutor
      val callback =
        object : NsdManager.ServiceInfoCallback {
          override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
            if (continuation.isActive) continuation.resume(null)
          }

          override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
            try {
              val host = updatedInfo.hostAddresses.firstOrNull()?.hostAddress
              if (!host.isNullOrBlank()) {
                try {
                  nsdManager.unregisterServiceInfoCallback(this)
                } catch (_: Throwable) {
                }
                if (continuation.isActive) {
                  continuation.resume(
                    DiscoveredNasHost(
                      serviceName = updatedInfo.serviceName,
                      hostAddress = host,
                      port = if (updatedInfo.port > 0) updatedInfo.port else 445,
                    )
                  )
                }
              }
            } catch (_: Throwable) {
              if (continuation.isActive) continuation.resume(null)
            }
          }

          override fun onServiceLost() {}

          override fun onServiceInfoCallbackUnregistered() {}
        }

      try {
        nsdManager.registerServiceInfoCallback(serviceInfo, executor, callback)
        continuation.invokeOnCancellation {
          try {
            nsdManager.unregisterServiceInfoCallback(callback)
          } catch (_: Throwable) {
          }
        }
      } catch (_: Throwable) {
        if (continuation.isActive) continuation.resume(null)
      }
    } else {
      try {
        nsdManager.resolveService(
          serviceInfo,
          object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
              if (continuation.isActive) continuation.resume(null)
            }

            override fun onServiceResolved(resolved: NsdServiceInfo) {
              try {
                val host = resolved.host?.hostAddress
                if (!host.isNullOrBlank() && continuation.isActive) {
                  continuation.resume(
                    DiscoveredNasHost(
                      serviceName = resolved.serviceName,
                      hostAddress = host,
                      port = if (resolved.port > 0) resolved.port else 445,
                    )
                  )
                } else if (continuation.isActive) {
                  continuation.resume(null)
                }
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
  }
}
