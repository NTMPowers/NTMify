package com.example.ui.components

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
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
 * Adds a subtle translucent surface highlight when navigated with a D-pad / TV remote or keyboard.
 * Leaves touch UI completely clean when unfocused and avoids jarring colored border rings.
 * Set [highContrast] on saturated filled primary buttons (like Play/Pause) so focus remains easy
 * to spot without introducing a clashing accent color.
 */
fun Modifier.tvFocusRing(
  shape: Shape = RoundedCornerShape(12.dp),
  @Suppress("UNUSED_PARAMETER") strokeWidth: Dp = 1.25.dp,
  highContrast: Boolean = false,
  forceFocused: Boolean = false,
): Modifier = composed {
  var isFocused by remember { mutableStateOf(false) }
  val effectivelyFocused = isFocused || forceFocused
  val isTv = rememberIsTelevision()
  val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val highlightColor =
    if (isDark) {
      Color.White.copy(alpha = if (highContrast) 0.18f else if (isTv) 0.12f else 0.10f)
    } else {
      Color.Black.copy(alpha = if (highContrast) 0.14f else if (isTv) 0.09f else 0.07f)
    }
  val haloColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.62f else 0.48f)
  val focusScale by
    animateFloatAsState(
      targetValue = if (effectivelyFocused && highContrast) 1.07f else 1.0f,
      animationSpec = tween(durationMillis = 120),
      label = "tv_focus_scale",
    )
  this
    .onFocusChanged { isFocused = it.isFocused }
    .graphicsLayer {
      scaleX = focusScale
      scaleY = focusScale
    }
    .drawWithContent {
      drawContent()
      if (effectivelyFocused) {
        val outline = shape.createOutline(size, layoutDirection, this)
        drawOutline(outline = outline, color = highlightColor)
        if (highContrast) {
          val outerScaleX = if (size.width > 0f) (size.width + 10.dp.toPx()) / size.width else 1f
          val outerScaleY = if (size.height > 0f) (size.height + 10.dp.toPx()) / size.height else 1f
          scale(scaleX = outerScaleX, scaleY = outerScaleY) {
            drawOutline(outline = outline, color = haloColor, style = Stroke(width = 2.dp.toPx()))
          }
        }
      }
    }
}

/**
 * Neutral, low-glare OutlinedTextField colors so focused text boxes match the subtle translucent
 * focus style instead of showing Material 3's bright primary-colored focus border ring.
 */
@Composable
fun subtleOutlinedTextFieldColors(): TextFieldColors =
  OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f),
    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
    focusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    cursorColor = MaterialTheme.colorScheme.onSurface,
  )
