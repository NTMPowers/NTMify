package com.example.ui.components

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Target logical layout size on TV so 1080p/4K TVs match DeX 1200p proportions cleanly. */
const val TV_TARGET_WIDTH_DP = 1760f
const val TV_TARGET_HEIGHT_DP = 990f

/**
 * Pure scale multiplier for Android TV / Google TV / Fire TV.
 * Standard 1080p/4K TVs report 960x540 dp (density 2.0 or 4.0), which looks 300-400% oversized
 * compared to DeX 1200p (~1600-1920 dp wide). Scaling density down produces crisp DeX-like proportions.
 */
fun computeTvScaleFactor(rawWidthDp: Float, rawHeightDp: Float): Float {
  if (rawWidthDp <= 0f || rawHeightDp <= 0f) return 1f
  return minOf(rawWidthDp / TV_TARGET_WIDTH_DP, rawHeightDp / TV_TARGET_HEIGHT_DP)
    .coerceIn(0.45f, 1.0f)
}

/** Returns true when running on Google TV, Android TV, or Fire TV. */
@Composable
fun rememberIsTelevision(): Boolean {
  val context = LocalContext.current
  return remember(context) {
    val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    val isTvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    val hasLeanback = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    isTvMode || hasLeanback
  }
}

/**
 * Adds a clearly visible focus outline when navigated with a D-pad / TV remote or keyboard.
 * Leaves touch UI visually clean when unfocused.
 */
fun Modifier.tvFocusRing(
  shape: Shape = RoundedCornerShape(12.dp),
  strokeWidth: Dp = 1.25.dp,
): Modifier = composed {
  var isFocused by remember { mutableStateOf(false) }
  val isTv = rememberIsTelevision()
  val effectiveStroke = if (isTv) maxOf(strokeWidth, 1.5.dp) else strokeWidth
  val borderColor = MaterialTheme.colorScheme.primary
  this
    .onFocusChanged { isFocused = it.isFocused }
    .then(
      if (isFocused) Modifier.border(width = effectiveStroke, color = borderColor, shape = shape)
      else Modifier
    )
}
