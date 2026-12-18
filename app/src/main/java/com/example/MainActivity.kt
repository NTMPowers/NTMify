package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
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
import com.example.ui.NtmifyApp
import com.example.ui.NtmifyViewModel
import com.example.ui.theme.NtmifyTheme

class MainActivity : ComponentActivity() {

  private var fullscreenActive: Boolean = true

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
    window.decorView.post { applyFullscreen(fullscreenActive) }

    val app = application as NtmifyApplication

    setContent {
      val vm: NtmifyViewModel = viewModel(factory = NtmifyViewModel.factory(app))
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
        window.decorView.post { applyFullscreen(fullscreenActive) }
      }

      // Keep screen awake whenever Keep Screen On is enabled AND music is playing
      val keepScreenOn = uiState.shouldKeepScreenOn
      LaunchedEffect(keepScreenOn) {
        if (keepScreenOn) {
          window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
          window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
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
    applyFullscreen(fullscreenActive)
    window.decorView.post { applyFullscreen(fullscreenActive) }
  }

  override fun onWindowFocusChanged(hasFocus: Boolean) {
    super.onWindowFocusChanged(hasFocus)
    if (hasFocus) {
      applyFullscreen(fullscreenActive)
    }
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
