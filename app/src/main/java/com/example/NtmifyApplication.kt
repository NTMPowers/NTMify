package com.example

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.example.data.NtmifyDatabase
import com.example.data.PlaylistRepository
import com.example.data.UserPreferencesRepository
import com.example.playback.PlaybackController
import com.example.playback.PlaybackProgress
import com.example.playback.PlaybackQueueCoordinator
import com.example.smb.CredentialCipher
import com.example.smb.SmbCredentials
import com.example.smb.SmbRepository
import com.example.smb.ZeroConfigDiscovery
import com.example.source.LocalAndUsbRepository
import com.example.source.SourceAvailabilityMonitor
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NtmifyApplication : Application(), ImageLoaderFactory {

  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val hostsLoaded = CompletableDeferred<Unit>()

  val database: NtmifyDatabase by lazy { NtmifyDatabase.getInstance(this) }
  val playlistRepository: PlaylistRepository by lazy {
    PlaylistRepository(database.playlistDao(), File(filesDir, "artwork"))
  }
  val preferencesRepository: UserPreferencesRepository by lazy { UserPreferencesRepository(this) }
  val smbRepository: SmbRepository by lazy { SmbRepository(this) }
  val localAndUsbRepository: LocalAndUsbRepository by lazy { LocalAndUsbRepository(this) }
  val sourceAvailabilityMonitor: SourceAvailabilityMonitor by lazy {
    SourceAvailabilityMonitor(this, localAndUsbRepository)
  }
  val zeroConfigDiscovery: ZeroConfigDiscovery by lazy { ZeroConfigDiscovery(this) }
  val queueCoordinator: PlaybackQueueCoordinator by lazy {
    PlaybackQueueCoordinator(uriResolver = { track -> localAndUsbRepository.resolvePlayableUri(track) })
  }
  val playbackController: PlaybackController by lazy { PlaybackController(this, queueCoordinator) }

  /** Prevents re-randomizing the active playlist when the Activity/ViewModel recreates after switching apps. */
  @Volatile var hasPerformedInitialRandomize: Boolean = false
  @Volatile var isPlaybackServiceRunning: Boolean = false
  @Volatile var isResumingPlayback: Boolean = false
  @Volatile var awaitingFirstPlayingAfterAutoStart: Boolean = false
  @Volatile var liveProgressProvider: (() -> PlaybackProgress?)? = null

  suspend fun awaitHostsLoaded() {
    hostsLoaded.await()
  }

  /** Launched on appScope so writes triggered from onTaskRemoved/onDestroy are not canceled. */
  fun persistPlaybackState(playlistId: Long?, trackId: Long?, positionMs: Long) {
    appScope.launch {
      runCatching { preferencesRepository.savePlaybackState(playlistId, trackId, positionMs) }
    }
  }

  override fun newImageLoader(): ImageLoader =
    ImageLoader.Builder(this)
      .diskCache(null)
      .build()

  override fun onCreate() {
    super.onCreate()
    sourceAvailabilityMonitor.start()
    appScope.launch {
      // Remove legacy permanent on-disk lyrics cache and redundant Coil disk cache.
      runCatching {
        val legacyLyricsDir = File(filesDir, "lyrics")
        if (legacyLyricsDir.exists()) legacyLyricsDir.deleteRecursively()
        val legacyCoilCache = File(cacheDir, "image_cache")
        if (legacyCoilCache.exists()) legacyCoilCache.deleteRecursively()
      }
      try {
        playlistRepository.getSavedHostsOnce().forEach { host ->
          if (host.fallbackHost.isNotBlank()) {
            smbRepository.registerHostFallback(host.hostAddress, host.fallbackHost)
          }
          val plainPassword = CredentialCipher.decrypt(host.password)
          if (host.password.isNotEmpty() && !CredentialCipher.isEncrypted(host.password)) {
            val encrypted = CredentialCipher.encrypt(host.password)
            if (encrypted.isNotEmpty()) {
              playlistRepository.upsertSavedHost(host.copy(password = encrypted))
            }
          }
          smbRepository.setCredentials(
            host.hostAddress,
            SmbCredentials(
              username = host.username,
              password = plainPassword,
              useGuest = host.useGuest,
            ),
          )
        }
      } finally {
        hostsLoaded.complete(Unit)
      }
    }
  }
}
