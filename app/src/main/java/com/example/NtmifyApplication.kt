package com.example

import android.app.Application
import com.example.data.NtmifyDatabase
import com.example.data.PlaylistRepository
import com.example.data.UserPreferencesRepository
import com.example.playback.PlaybackController
import com.example.playback.PlaybackQueueCoordinator
import com.example.smb.CredentialCipher
import com.example.smb.SmbCredentials
import com.example.smb.SmbRepository
import com.example.smb.ZeroConfigDiscovery
import com.example.source.LocalAndUsbRepository
import com.example.source.SourceAvailabilityMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NtmifyApplication : Application() {

  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  val database: NtmifyDatabase by lazy { NtmifyDatabase.getInstance(this) }
  val playlistRepository: PlaylistRepository by lazy { PlaylistRepository(database.playlistDao()) }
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

  override fun onCreate() {
    super.onCreate()
    sourceAvailabilityMonitor.start()
    appScope.launch {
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
    }
  }
}
