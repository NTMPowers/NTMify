package com.example.ui.components

import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Size
import com.example.R
import java.util.Locale

@Composable
fun AlbumArtwork(
  artworkPath: String?,
  contentDescription: String,
  modifier: Modifier = Modifier,
  cornerRadius: Dp = 12.dp,
  iconSize: Dp = 36.dp,
) {
  val shape = RoundedCornerShape(cornerRadius)
  val context = LocalContext.current

  Box(
    modifier =
      modifier
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainer)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    contentAlignment = Alignment.Center,
  ) {
    if (!artworkPath.isNullOrBlank()) {
      val fallback = painterResource(R.drawable.ic_music_note)
      val request =
        remember(artworkPath) {
          ImageRequest.Builder(context)
            .data(artworkPath)
            .crossfade(220)
            .build()
        }
      AsyncImage(
        model = request,
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        alignment = Alignment.Center,
        error = fallback,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      Icon(
        painter = painterResource(R.drawable.ic_music_note),
        contentDescription = contentDescription,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier.size(iconSize),
      )
    }
  }
}

private data class DisplayedArtwork(
  val key: String,
  val drawable: Drawable?,
  val aspectRatio: Float,
)

private fun computeAspectRatio(drawable: Drawable?): Float {
  val w = drawable?.intrinsicWidth ?: 0
  val h = drawable?.intrinsicHeight ?: 0
  return if (w > 0 && h > 0) (w.toFloat() / h.toFloat()).coerceIn(0.25f, 4.0f) else 1f
}

/**
 * Hero artwork viewer that fills the maximum available space while strictly preserving
 * each artwork's intrinsic aspect ratio and never cropping or clipping.
 *
 * Retains the previous artwork while the next image decodes in memory, then crossfades
 * smoothly between them so uncached first-time plays never flicker or flash blank.
 */
@Composable
fun FittedHeroArtwork(
  artworkPath: String?,
  contentDescription: String,
  modifier: Modifier = Modifier,
  cornerRadius: Dp = 16.dp,
) {
  val shape = RoundedCornerShape(cornerRadius)
  val context = LocalContext.current

  val normalizedKey = artworkPath?.takeIf { it.isNotBlank() }
  var displayed by remember { mutableStateOf<DisplayedArtwork?>(null) }

  LaunchedEffect(normalizedKey) {
    if (normalizedKey == null) {
      displayed = DisplayedArtwork(key = "__empty__", drawable = null, aspectRatio = 1f)
      return@LaunchedEffect
    }
    if (displayed?.key == normalizedKey && displayed?.drawable != null) {
      return@LaunchedEffect
    }
    val request =
      ImageRequest.Builder(context)
        .data(normalizedKey)
        .size(Size.ORIGINAL)
        .allowHardware(false)
        .build()
    val result = runCatching { context.imageLoader.execute(request) }.getOrNull()
    when (result) {
      is SuccessResult -> {
        val dr = result.drawable
        displayed =
          DisplayedArtwork(
            key = normalizedKey,
            drawable = dr,
            aspectRatio = computeAspectRatio(dr),
          )
      }
      is ErrorResult, null -> {
        displayed = DisplayedArtwork(key = normalizedKey, drawable = null, aspectRatio = 1f)
      }
    }
  }

  val currentTarget =
    displayed ?: DisplayedArtwork(key = normalizedKey ?: "__empty__", drawable = null, aspectRatio = 1f)

  BoxWithConstraints(
    modifier = modifier,
    contentAlignment = Alignment.Center,
  ) {
    val availW = maxWidth
    val availH = maxHeight
    val minSide = minOf(availW, availH)

    Crossfade(
      targetState = currentTarget,
      animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
      label = "hero_artwork_crossfade",
    ) { art ->
      val ratio = art.aspectRatio
      val (boxW, boxH) =
        when {
          availW <= 0.dp || availH <= 0.dp -> 0.dp to 0.dp
          art.drawable == null -> minSide to minSide
          availW / availH > ratio -> (availH * ratio) to availH
          else -> availW to (availW / ratio)
        }

      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
          modifier =
            Modifier.size(width = boxW, height = boxH)
              .clip(shape)
              .background(MaterialTheme.colorScheme.surfaceContainer)
              .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
          contentAlignment = Alignment.Center,
        ) {
          val drawable = art.drawable
          when {
            drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled -> {
              Image(
                bitmap = drawable.bitmap.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                alignment = Alignment.Center,
                modifier = Modifier.fillMaxSize(),
              )
            }
            drawable != null -> {
              Canvas(
                modifier =
                  Modifier.fillMaxSize().semantics { this.contentDescription = contentDescription }
              ) {
                drawIntoCanvas { canvas ->
                  drawable.setBounds(0, 0, size.width.toInt(), size.height.toInt())
                  drawable.draw(canvas.nativeCanvas)
                }
              }
            }
            else -> {
              Icon(
                painter = painterResource(R.drawable.ic_music_note),
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size((minSide * 0.22f).coerceIn(36.dp, 120.dp)),
              )
            }
          }
        }
      }
    }
  }
}

fun formatDuration(durationMs: Long): String {
  if (durationMs <= 0L) return "0:00"
  val totalSeconds = durationMs / 1000L
  val hours = totalSeconds / 3600L
  val minutes = (totalSeconds % 3600L) / 60L
  val seconds = totalSeconds % 60L
  return if (hours > 0L) {
    String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
  } else {
    String.format(Locale.US, "%d:%02d", minutes, seconds)
  }
}
