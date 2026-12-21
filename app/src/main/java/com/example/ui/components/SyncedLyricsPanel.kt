package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.lyrics.ParsedLyrics
import com.example.playback.PlaybackProgress
import kotlinx.coroutines.flow.StateFlow

@Composable
fun SyncedLyricsPanel(
  lyricsFlow: StateFlow<ParsedLyrics>,
  progressFlow: StateFlow<PlaybackProgress>,
  onSeekTo: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val lyrics by lyricsFlow.collectAsStateWithLifecycle()
  val progress by progressFlow.collectAsStateWithLifecycle()
  val listState = rememberLazyListState()

  val activeIndex = lyrics.activeLineIndexAt(progress.positionMs)

  LaunchedEffect(activeIndex, lyrics.lines.size) {
    if (activeIndex >= 0 && lyrics.lines.isNotEmpty()) {
      listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
    }
  }

  Surface(
    shape = RoundedCornerShape(18.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = modifier.testTag("synced_lyrics_panel"),
  ) {
    if (lyrics.lines.isEmpty()) {
      Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_lyrics),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(36.dp),
          )
          Text(
            text = "No timed lyrics found",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "Supports .lrc sidecar files next to your music or embedded lyrics tags.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
        }
      }
    } else {
      Column(modifier = Modifier.fillMaxSize()) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = if (lyrics.isSynced) "Synced lyrics (select a line to seek)" else "Lyrics (unsynced)",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        LazyColumn(
          state = listState,
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.fillMaxSize().testTag("lyrics_list"),
        ) {
          itemsIndexed(
            items = lyrics.lines,
            key = { idx, line -> "${idx}_${line.timeMs}" },
          ) { index, line ->
            val isActive = lyrics.isSynced && index == activeIndex
            val isPast = lyrics.isSynced && activeIndex >= 0 && index < activeIndex
            val textColor =
              when {
                isActive -> MaterialTheme.colorScheme.primary
                isPast -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
              }

            Box(
              modifier =
                Modifier.fillMaxWidth()
                  .clip(RoundedCornerShape(10.dp))
                  .tvFocusRing(RoundedCornerShape(10.dp))
                  .clickable(enabled = line.isTimed) { onSeekTo(line.timeMs) }
                  .heightIn(min = 48.dp)
                  .padding(horizontal = 10.dp, vertical = 8.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = line.text,
                style =
                  if (isActive) MaterialTheme.typography.titleLarge
                  else MaterialTheme.typography.bodyLarge,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                color = textColor,
                textAlign = TextAlign.Center,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
fun LiveLyricCaption(
  lyricsFlow: StateFlow<ParsedLyrics>,
  progressFlow: StateFlow<PlaybackProgress>,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val lyrics by lyricsFlow.collectAsStateWithLifecycle()
  val progress by progressFlow.collectAsStateWithLifecycle()
  val idx = if (lyrics.isSynced) lyrics.activeLineIndexAt(progress.positionMs) else 0
  val lineText =
    when {
      lyrics.lines.isEmpty() -> ""
      idx >= 0 && idx < lyrics.lines.size -> lyrics.lines[idx].text
      else -> lyrics.lines.firstOrNull()?.text.orEmpty()
    }

  AnimatedVisibility(
    visible = lineText.isNotBlank(),
    enter =
      fadeIn(animationSpec = tween(240, easing = FastOutSlowInEasing)) +
        expandVertically(
          expandFrom = Alignment.Top,
          animationSpec = tween(260, easing = FastOutSlowInEasing),
        ),
    exit =
      fadeOut(animationSpec = tween(180, easing = FastOutSlowInEasing)) +
        shrinkVertically(
          shrinkTowards = Alignment.Top,
          animationSpec = tween(240, easing = FastOutSlowInEasing),
        ),
    modifier = modifier,
  ) {
    Surface(
      onClick = onClick,
      shape = RoundedCornerShape(10.dp),
      color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
      modifier =
        Modifier.heightIn(min = 48.dp)
          .tvFocusRing(RoundedCornerShape(10.dp))
          .testTag("live_lyric_caption"),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_lyrics),
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(16.dp),
        )
        AnimatedContent(
          targetState = lineText,
          transitionSpec = {
            fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(140))
          },
          label = "live_lyric_line_fade",
        ) { text ->
          Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}
