package com.example

import android.app.Application
import com.example.data.NtmifyDatabase
import com.example.data.PlaylistRepository
import com.example.data.UserPreferencesRepository
import com.example.playback.PlaybackController
import com.example.playback.PlaybackQueueCoordinator
import com.example.smb.SmbCredentials
import com.example.smb.SmbRepository
import com.example.smb.ZeroConfigDiscovery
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
  val zeroConfigDiscovery: ZeroConfigDiscovery by lazy { ZeroConfigDiscovery(this) }
  val queueCoordinator: PlaybackQueueCoordinator by lazy { PlaybackQueueCoordinator() }
  val playbackController: PlaybackController by lazy { PlaybackController(this, queueCoordinator) }

  override fun onCreate() {
    super.onCreate()
    appScope.launch {
      playlistRepository.getSavedHostsOnce().forEach { host ->
        smbRepository.setCredentials(
          host.hostAddress,
          SmbCredentials(
            username = host.username,
            password = host.password,
            useGuest = host.useGuest,
          ),
        )
      }
    }
  }
}
