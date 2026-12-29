package com.example

import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import com.example.data.PlaylistEntity
import com.example.data.SourceType
import com.example.data.TrackEntity
import com.example.playback.NtmifyPlaybackService
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaButtonResumptionRobolectricTest {

  private fun seedSingleTrackPlaylist(app: NtmifyApplication) = runBlocking {
    val dao = app.database.playlistDao()
    val playlistId =
      dao.insertPlaylist(
        PlaylistEntity(
          name = "Test Mix",
          sourceLabel = "Local",
          isRandomMode = true,
        )
      )
    dao.insertTracks(
      listOf(
        TrackEntity(
          playlistId = playlistId,
          smbUri = "file:///tmp/test_track_1.mp3",
          host = "primary",
          port = 0,
          shareName = "Internal storage",
          relativePath = "Music/test_track_1.mp3",
          fileName = "test_track_1.mp3",
          title = "Track One",
          artist = "Artist One",
          album = "Album One",
          hasTagTitle = true,
          hasTagArtist = true,
          durationMs = 180_000L,
          fileSizeBytes = 3_000_000L,
          artworkPath = null,
          originalOrder = 0,
          playOrder = 0,
          sourceType = SourceType.LOCAL.name,
          sourceId = "primary",
        )
      )
    )
    app.preferencesRepository.setActivePlaylistId(playlistId)
  }

  private fun waitForCondition(timeoutMs: Long = 3_000L, condition: () -> Boolean) {
    val mainLooper = shadowOf(Looper.getMainLooper())
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
      mainLooper.idleFor(Duration.ofMillis(50))
      if (condition()) return
      Thread.sleep(20)
    }
    mainLooper.idle()
  }

  private fun sendMediaButton(service: NtmifyPlaybackService, keyCode: Int) {
    val down =
      Intent(Intent.ACTION_MEDIA_BUTTON).apply {
        setPackage(service.packageName)
        putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
      }
    service.onStartCommand(down, 0, 1)
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
  }

  private fun assertColdStartResumesAndPlays(keyCode: Int) {
    val controller = Robolectric.buildService(NtmifyPlaybackService::class.java).create()
    try {
      val service = controller.get()
      val app = service.application as NtmifyApplication
      seedSingleTrackPlaylist(app)
      app.queueCoordinator.setQueue(emptyList(), startIndex = 0)
      app.hasPerformedInitialRandomize = false

      sendMediaButton(service, keyCode)
      val session = service.sessions.first()
      // Also advance past ViewConfiguration.getDoubleTapTimeout() (300ms)
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
      waitForCondition(timeoutMs = 3_000L) {
        session.player.mediaItemCount > 0 && session.player.playWhenReady
      }

      assertTrue(
        "Expected cold-start keyCode=$keyCode to load media items (was ${session.player.mediaItemCount}, playWhenReady=${session.player.playWhenReady}, hasRandomized=${app.hasPerformedInitialRandomize})",
        session.player.mediaItemCount > 0,
      )
      assertTrue(
        "Expected cold-start keyCode=$keyCode to set playWhenReady=true",
        session.player.playWhenReady,
      )
      assertEquals(true, app.hasPerformedInitialRandomize)
    } finally {
      controller.destroy()
    }
  }

  @Test
  fun `cold start with KEYCODE_MEDIA_PLAY_PAUSE loads queue and sets playWhenReady`() {
    assertColdStartResumesAndPlays(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
  }

  @Test
  fun `cold start with KEYCODE_MEDIA_PLAY loads queue and sets playWhenReady`() {
    assertColdStartResumesAndPlays(KeyEvent.KEYCODE_MEDIA_PLAY)
  }

  @Test
  fun `cold start with KEYCODE_HEADSETHOOK loads queue and sets playWhenReady`() {
    assertColdStartResumesAndPlays(KeyEvent.KEYCODE_HEADSETHOOK)
  }

  @Test
  fun `duplicate KEYCODE_MEDIA_PLAY_PAUSE after 3500ms while still buffering stays playing`() {
    val controller = Robolectric.buildService(NtmifyPlaybackService::class.java).create()
    try {
      val service = controller.get()
      val app = service.application as NtmifyApplication
      seedSingleTrackPlaylist(app)
      app.queueCoordinator.setQueue(emptyList(), startIndex = 0)
      app.hasPerformedInitialRandomize = false

      sendMediaButton(service, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
      val session = service.sessions.first()
      waitForCondition(timeoutMs = 3_000L) {
        session.player.mediaItemCount > 0 && session.player.playWhenReady
      }
      assertTrue("Expected initial auto-start to stay awaiting first playing state", app.awaitingFirstPlayingAfterAutoStart)

      // Simulate a slow share taking >3.5s before first audio frame plays, then a duplicate PLAY_PAUSE arrives.
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(3_500))
      sendMediaButton(service, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))

      assertTrue(
        "Expected duplicate KEYCODE_MEDIA_PLAY_PAUSE during slow buffering (>3.5s) not to pause playback",
        session.player.playWhenReady,
      )

      // Explicit PAUSE must clear the flag and pause immediately.
      sendMediaButton(service, KeyEvent.KEYCODE_MEDIA_PAUSE)
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
      assertEquals(false, app.awaitingFirstPlayingAfterAutoStart)
    } finally {
      controller.destroy()
    }
  }

  @Test
  fun `legacy sessionCompat PLAY_PAUSE dispatch on empty player resumes and plays`() {
    val controller = Robolectric.buildService(NtmifyPlaybackService::class.java).create()
    try {
      val service = controller.get()
      val app = service.application as NtmifyApplication
      seedSingleTrackPlaylist(app)
      app.queueCoordinator.setQueue(emptyList(), startIndex = 0)
      app.hasPerformedInitialRandomize = false

      val session = service.onGetSession(
        androidx.media3.session.MediaSession.ControllerInfo::class.java.declaredMethods
          .first { it.name == "createLegacyControllerInfo" }
          .apply { isAccessible = true }
          .invoke(null) as androidx.media3.session.MediaSession.ControllerInfo
      )!!
      val impl =
        androidx.media3.session.MediaSession::class.java
          .getDeclaredMethod("getImpl")
          .apply { isAccessible = true }
          .invoke(session)!!
      val legacyController =
        androidx.media3.session.MediaSession.ControllerInfo::class.java
          .declaredConstructors
          .first { it.parameterCount == 7 }
          .apply { isAccessible = true }
          .newInstance(
            androidx.media3.session.legacy.MediaSessionManager.RemoteUserInfo(
              service.packageName,
              -1,
              -1,
            ),
            0, // controllerVersion == 0 (exact MediaSessionLegacyStub caller)
            0,
            false,
            null,
            android.os.Bundle.EMPTY,
            0,
          )
      val intent =
        Intent(Intent.ACTION_MEDIA_BUTTON).apply {
          setPackage(service.packageName)
          putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        }
      val handled =
        Class.forName("androidx.media3.session.MediaSessionImpl")
          .getDeclaredMethod(
            "onMediaButtonEvent",
            androidx.media3.session.MediaSession.ControllerInfo::class.java,
            Intent::class.java,
          )
          .apply { isAccessible = true }
          .invoke(impl, legacyController, intent) as Boolean
      assertTrue("Expected legacy controllerVersion==0 onMediaButtonEvent to handle PLAY_PAUSE", handled)

      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
      waitForCondition(timeoutMs = 3_000L) {
        session.player.mediaItemCount > 0 && session.player.playWhenReady
      }

      assertTrue(
        "Expected legacy sessionCompat PLAY_PAUSE to load items (was ${session.player.mediaItemCount})",
        session.player.mediaItemCount > 0,
      )
      assertTrue("Expected legacy sessionCompat PLAY_PAUSE to set playWhenReady=true", session.player.playWhenReady)
    } finally {
      controller.destroy()
    }
  }

  @Test
  fun `cold start media button promotes service to foreground immediately before playback`() {
    val controller = Robolectric.buildService(NtmifyPlaybackService::class.java).create()
    try {
      val service = controller.get()
      val app = service.application as NtmifyApplication
      seedSingleTrackPlaylist(app)
      app.queueCoordinator.setQueue(emptyList(), startIndex = 0)
      app.hasPerformedInitialRandomize = false

      val down =
        Intent(Intent.ACTION_MEDIA_BUTTON).apply {
          setPackage(service.packageName)
          putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
        }
      service.onStartCommand(down, 0, 1)

      // Must be foreground synchronously right out of onStartCommand, BEFORE onPlaybackResumption completes
      // and BEFORE ExoPlayer calls AudioManager.requestAudioFocus().
      val notif = shadowOf(service).lastForegroundNotification
      assertTrue("Expected service to enter foreground synchronously on KEYCODE_MEDIA_PLAY", notif != null)
      assertEquals(
        androidx.media3.session.DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID,
        shadowOf(service).lastForegroundNotificationId,
      )
    } finally {
      controller.destroy()
    }
  }

  @Test
  fun `transient audio focus loss during cold start retries and restores playWhenReady`() {
    val controller = Robolectric.buildService(NtmifyPlaybackService::class.java).create()
    try {
      val service = controller.get()
      val app = service.application as NtmifyApplication
      seedSingleTrackPlaylist(app)
      app.queueCoordinator.setQueue(emptyList(), startIndex = 0)
      app.hasPerformedInitialRandomize = false

      sendMediaButton(service, KeyEvent.KEYCODE_MEDIA_PLAY)
      val session = service.sessions.first()
      waitForCondition(timeoutMs = 3_000L) {
        session.player.mediaItemCount > 0 && session.player.playWhenReady
      }
      assertTrue(app.awaitingFirstPlayingAfterAutoStart)

      val exoPlayerField =
        NtmifyPlaybackService::class.java.getDeclaredField("exoPlayerRef").apply { isAccessible = true }
      val exoPlayer = exoPlayerField.get(service) as androidx.media3.exoplayer.ExoPlayer
      // Simulate the exact Android 15 / Samsung race seen in logcat: playWhenReady=false, reason=2
      exoPlayer.pause()
      shadowOf(Looper.getMainLooper()).idle()
      app.awaitingFirstPlayingAfterAutoStart = true
      val scheduleRetryMethod =
        NtmifyPlaybackService::class.java
          .getDeclaredMethod("scheduleAudioFocusRetry", NtmifyApplication::class.java, androidx.media3.exoplayer.ExoPlayer::class.java)
          .apply { isAccessible = true }
      scheduleRetryMethod.invoke(service, app, exoPlayer)

      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250))
      assertTrue(
        "Expected cold-start audio focus loss retry to restore playWhenReady=true",
        session.player.playWhenReady,
      )
    } finally {
      controller.destroy()
    }
  }
}
