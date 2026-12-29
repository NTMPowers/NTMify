package com.example

import android.Manifest
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.ThemeMode
import com.example.ui.AppDestination
import com.example.ui.NtmifyApp
import com.example.ui.NtmifyViewModel
import com.example.ui.theme.NtmifyTheme

class MainActivity : ComponentActivity() {

  private var fullscreenActive: Boolean = true
  private var keepScreenOnActive: Boolean = false
  private var activityResumed: Boolean = false
  private var screenWakeLock: PowerManager.WakeLock? = null
  private lateinit var app: NtmifyApplication
  private var activeViewModel: NtmifyViewModel? = null

  private val remoteScanHandler = Handler(Looper.getMainLooper())
  private var pendingScanKeyCode: Int? = null
  private var isHoldingScanKey = false
  private var scanHoldRunnable: Runnable? = null
  private var isMenuKeyDown = false
  private var isHoldingMenuKey = false
  private var menuHoldRunnable: Runnable? = null
  private var swallowUndoKeyCode: Int? = null

  private companion object {
    const val SCAN_HOLD_THRESHOLD_MS = 450L
    const val SCAN_REPEAT_INTERVAL_MS = 250L
    const val SCAN_STEP_MS = 10_000L
    const val MENU_HOLD_THRESHOLD_MS = 450L
    const val SCREEN_WAKELOCK_TIMEOUT_MS = 6L * 60L * 60L * 1000L
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    WindowCompat.setDecorFitsSystemWindows(window, false)
    @Suppress("DEPRECATION")
    window.statusBarColor = Color.TRANSPARENT
    @Suppress("DEPRECATION")
    window.navigationBarColor = Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      window.isStatusBarContrastEnforced = false
      window.isNavigationBarContrastEnforced = false
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      window.attributes =
        window.attributes.apply {
          layoutInDisplayCutoutMode =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
              WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
              WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }
    applyFullscreen(true)
    window.decorView.post {
      if (!isDestroyed && !isFinishing) applyFullscreen(fullscreenActive)
    }

    app = application as NtmifyApplication

    setContent {
      val vm: NtmifyViewModel = viewModel(factory = NtmifyViewModel.factory(app))
      activeViewModel = vm
      val uiState by vm.uiState.collectAsStateWithLifecycle()
      val nasState by vm.nasState.collectAsStateWithLifecycle()

      val notificationPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

      LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          val granted =
            ContextCompat.checkSelfPermission(
              this@MainActivity,
              Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
          if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
          }
        }
      }

      // Sync true game/video-style immersive fullscreen with ViewModel state
      LaunchedEffect(uiState.isFullscreen) {
        fullscreenActive = uiState.isFullscreen
        applyFullscreen(uiState.isFullscreen)
        window.decorView.post {
          if (!isDestroyed && !isFinishing) applyFullscreen(fullscreenActive)
        }
      }

      // Keep screen awake whenever Keep Screen On is enabled AND music is playing
      val keepScreenOn = uiState.shouldKeepScreenOn
      val currentTrackId = uiState.currentTrack?.id
      LaunchedEffect(keepScreenOn, currentTrackId) {
        keepScreenOnActive = keepScreenOn
        applyKeepScreenOn(keepScreenOn, renewWakeLock = true)
      }

      val isSystemDark = isSystemInDarkTheme()
      val darkTheme =
        when (uiState.preferences.themeMode) {
          ThemeMode.DARK -> true
          ThemeMode.LIGHT -> false
          ThemeMode.SYSTEM -> isSystemDark
        }

      NtmifyTheme(darkTheme = darkTheme) {
        NtmifyApp(
          uiState = uiState,
          nasState = nasState,
          playbackProgress = vm.playbackProgress,
          currentLyrics = vm.currentLyrics,
          events = vm.events,
          viewModel = vm,
        )
      }
    }
  }

  override fun onResume() {
    super.onResume()
    activityResumed = true
    if (::app.isInitialized) {
      app.playbackController.reconnectIfNeeded()
    }
    applyKeepScreenOn(keepScreenOnActive, renewWakeLock = true)
    applyFullscreen(fullscreenActive)
    window.decorView.post {
      if (!isDestroyed && !isFinishing) applyFullscreen(fullscreenActive)
    }
  }

  override fun onPause() {
    activityResumed = false
    releaseScreenWakeLock()
    cancelPendingScanKey()
    cancelPendingMenuKey()
    swallowUndoKeyCode = null
    super.onPause()
  }

  override fun onDestroy() {
    activityResumed = false
    activeViewModel = null
    releaseScreenWakeLock()
    cancelPendingScanKey()
    cancelPendingMenuKey()
    swallowUndoKeyCode = null
    super.onDestroy()
  }

  private fun isTelevisionDevice(): Boolean {
    val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    val isTvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    val hasLeanback = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    return isTvMode || hasLeanback
  }

  private fun cancelPendingScanKey() {
    scanHoldRunnable?.let { remoteScanHandler.removeCallbacks(it) }
    scanHoldRunnable = null
    pendingScanKeyCode = null
    isHoldingScanKey = false
  }

  private fun cancelPendingMenuKey() {
    menuHoldRunnable?.let { remoteScanHandler.removeCallbacks(it) }
    menuHoldRunnable = null
    isMenuKeyDown = false
    isHoldingMenuKey = false
  }

  override fun onWindowFocusChanged(hasFocus: Boolean) {
    super.onWindowFocusChanged(hasFocus)
    if (hasFocus) {
      applyKeepScreenOn(keepScreenOnActive, renewWakeLock = false)
      applyFullscreen(fullscreenActive)
    }
  }

  @Suppress("DEPRECATION")
  private fun applyKeepScreenOn(enabled: Boolean, renewWakeLock: Boolean) {
    if (enabled) {
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      window.decorView.keepScreenOn = true
      if (activityResumed) {
        runCatching {
          val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
          if (pm != null) {
            val wl =
              screenWakeLock
                ?: pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE,
                    "ntmify:keep_screen_on",
                  )
                  .apply { setReferenceCounted(false) }
                  .also { screenWakeLock = it }
            if (renewWakeLock || !wl.isHeld) {
              wl.acquire(SCREEN_WAKELOCK_TIMEOUT_MS)
            }
          }
        }
      }
    } else {
      window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      window.decorView.keepScreenOn = false
      releaseScreenWakeLock()
    }
  }

  private fun releaseScreenWakeLock() {
    runCatching {
      screenWakeLock?.let { if (it.isHeld) it.release() }
    }
  }

  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    val keyCode = event.keyCode
    val isUndoKey =
      keyCode == KeyEvent.KEYCODE_BACK ||
        keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == KeyEvent.KEYCODE_ENTER ||
        keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
    if (isUndoKey && swallowUndoKeyCode == keyCode) {
      if (event.action == KeyEvent.ACTION_UP) {
        swallowUndoKeyCode = null
      }
      return true
    }
    if (isUndoKey && isTelevisionDevice()) {
      val vm = activeViewModel
      if (vm != null && vm.isUndoOsdActive) {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
          swallowUndoKeyCode = keyCode
          vm.confirmUndoFromOsd()
        }
        return true
      }
    }

    // Scan (Fast-Forward / Rewind) buttons default to skipping tracks on a short press
    // and only scan (seek +/-10s repeatedly) while held down.
    if (
      (keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ||
        keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) && ::app.isInitialized
    ) {
      val isForward = keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
      val stepMs = if (isForward) SCAN_STEP_MS else -SCAN_STEP_MS
      when (event.action) {
        KeyEvent.ACTION_DOWN -> {
          if (event.repeatCount == 0 && pendingScanKeyCode != keyCode) {
            cancelPendingScanKey()
            pendingScanKeyCode = keyCode
            isHoldingScanKey = false
            val runnable =
              object : Runnable {
                override fun run() {
                  if (pendingScanKeyCode != keyCode) return
                  isHoldingScanKey = true
                  app.playbackController.seekBy(stepMs)
                  remoteScanHandler.postDelayed(this, SCAN_REPEAT_INTERVAL_MS)
                }
              }
            scanHoldRunnable = runnable
            remoteScanHandler.postDelayed(runnable, SCAN_HOLD_THRESHOLD_MS)
          }
          return true
        }
        KeyEvent.ACTION_UP -> {
          val wasHolding = isHoldingScanKey
          val wasThisKey = pendingScanKeyCode == keyCode
          cancelPendingScanKey()
          if (wasThisKey && !wasHolding && !event.isCanceled) {
            if (isForward) app.playbackController.skipNext()
            else app.playbackController.skipPrevious()
          }
          return true
        }
      }
      return true
    }

    if (keyCode == KeyEvent.KEYCODE_MENU) {
      val vm = activeViewModel
      val dest = vm?.currentDestination
      if (vm != null && (dest == AppDestination.PLAYER || dest == AppDestination.PLAYLISTS || dest == AppDestination.NAS)) {
        if (dest == AppDestination.PLAYLISTS || dest == AppDestination.NAS) {
          if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            vm.onRemoteMenuTap()
          }
          return true
        }
        when (event.action) {
          KeyEvent.ACTION_DOWN -> {
            if (event.repeatCount == 0 && !isMenuKeyDown) {
              cancelPendingMenuKey()
              isMenuKeyDown = true
              isHoldingMenuKey = false
              val runnable =
                Runnable {
                  if (!isMenuKeyDown) return@Runnable
                  isHoldingMenuKey = true
                  vm.onRemoteMenuHold()
                }
              menuHoldRunnable = runnable
              remoteScanHandler.postDelayed(runnable, MENU_HOLD_THRESHOLD_MS)
            }
            return true
          }
          KeyEvent.ACTION_UP -> {
            val wasDown = isMenuKeyDown
            val wasHolding = isHoldingMenuKey
            cancelPendingMenuKey()
            if (wasDown && !wasHolding && !event.isCanceled) {
              vm.onRemoteMenuTap()
            }
            return true
          }
        }
        return true
      }
    }

    val isMediaKey =
      keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
        keyCode == KeyEvent.KEYCODE_MEDIA_PLAY ||
        keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE ||
        keyCode == KeyEvent.KEYCODE_MEDIA_NEXT ||
        keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS ||
        keyCode == KeyEvent.KEYCODE_MEDIA_STEP_FORWARD ||
        keyCode == KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD ||
        keyCode == KeyEvent.KEYCODE_MEDIA_STOP
    if (isMediaKey && ::app.isInitialized) {
      if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
        when (keyCode) {
          KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
            val state = app.playbackController.state.value
            if (
              !state.isPlaying &&
                (app.isResumingPlayback ||
                  (state.playWhenReady && app.awaitingFirstPlayingAfterAutoStart))
            ) {
              activeViewModel?.playIfPaused() ?: app.playbackController.play()
            } else {
              activeViewModel?.togglePlayPause() ?: app.playbackController.togglePlayPause()
            }
          }
          KeyEvent.KEYCODE_MEDIA_PLAY ->
            activeViewModel?.playIfPaused() ?: app.playbackController.play()
          KeyEvent.KEYCODE_MEDIA_PAUSE,
          KeyEvent.KEYCODE_MEDIA_STOP -> {
            app.awaitingFirstPlayingAfterAutoStart = false
            app.playbackController.pause()
          }
          KeyEvent.KEYCODE_MEDIA_NEXT,
          KeyEvent.KEYCODE_MEDIA_STEP_FORWARD -> app.playbackController.skipNext()
          KeyEvent.KEYCODE_MEDIA_PREVIOUS,
          KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> app.playbackController.skipPrevious()
        }
      }
      return true
    }
    return super.dispatchKeyEvent(event)
  }

  private fun applyFullscreen(enabled: Boolean) {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    val controller = WindowInsetsControllerCompat(window, window.decorView)
    if (enabled) {
      window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
      controller.systemBarsBehavior =
        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      controller.hide(WindowInsetsCompat.Type.systemBars())
      @Suppress("DEPRECATION")
      window.decorView.systemUiVisibility =
        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
          View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
          View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
          View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
          View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
          View.SYSTEM_UI_FLAG_FULLSCREEN
    } else {
      window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
      @Suppress("DEPRECATION")
      window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
      controller.show(WindowInsetsCompat.Type.systemBars())
    }
  }
}
