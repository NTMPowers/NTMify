package com.example.ui.components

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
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
      AsyncImage(
        model = artworkPath,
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

/**
 * Hero artwork viewer that fills the maximum available space while strictly preserving
 * the artwork's intrinsic aspect ratio, keeping it centered and never cropping or clipping.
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

  BoxWithConstraints(
    modifier = modifier,
    contentAlignment = Alignment.Center,
  ) {
    val availW = maxWidth
    val availH = maxHeight
    val minSide = minOf(availW, availH)

    if (!artworkPath.isNullOrBlank()) {
      val painter =
        rememberAsyncImagePainter(
          model =
            ImageRequest.Builder(context)
              .data(artworkPath)
              .size(Size.ORIGINAL)
              .crossfade(false)
              .build()
        )
      val intrinsic = painter.intrinsicSize
      val aspectRatio =
        if (intrinsic.isSpecified && intrinsic.width > 0f && intrinsic.height > 0f) {
          (intrinsic.width / intrinsic.height).coerceIn(0.25f, 4.0f)
        } else {
          1f
        }

      val (boxW, boxH) =
        if (availW <= 0.dp || availH <= 0.dp) {
          0.dp to 0.dp
        } else if (availW / availH > aspectRatio) {
          (availH * aspectRatio) to availH
        } else {
          availW to (availW / aspectRatio)
        }

      Box(
        modifier =
          Modifier.size(width = boxW, height = boxH)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        contentAlignment = Alignment.Center,
      ) {
        if (painter.state is AsyncImagePainter.State.Error) {
          Icon(
            painter = painterResource(R.drawable.ic_music_note),
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.size((minSide * 0.22f).coerceIn(36.dp, 120.dp)),
          )
        } else {
          Image(
            painter = painter,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            alignment = Alignment.Center,
            modifier = Modifier.fillMaxSize(),
          )
        }
      }
    } else {
      Box(
        modifier =
          Modifier.size(minSide)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        contentAlignment = Alignment.Center,
      ) {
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
