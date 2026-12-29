package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.lyrics.LyricWord
import com.example.lyrics.ParsedLyrics
import com.example.lyrics.WordSingState
import com.example.playback.PlaybackProgress
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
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
  val activeLineFocusRequester = remember { FocusRequester() }
  val scope = rememberCoroutineScope()
  var didInitialScroll by remember(lyrics) { mutableStateOf(false) }

  val positionMs = progress.positionMs
  val activeEvent = lyrics.activeEventAt(positionMs)
  val activeIndex = activeEvent?.displayIndex ?: -1
  val targetFocusIndex = if (lyrics.isSynced && activeIndex >= 0) activeIndex else 0

  val upcomingColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.42f)
  val singingColor = MaterialTheme.colorScheme.primary
  val sungColor = MaterialTheme.colorScheme.onSurface
  val pastLineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f)

  LaunchedEffect(activeIndex, lyrics) {
    if (lyrics.lines.isEmpty()) return@LaunchedEffect
    if (!didInitialScroll) {
      didInitialScroll = true
      val scrollTarget = if (activeIndex >= 0) (activeIndex - 2).coerceAtLeast(0) else 0
      listState.scrollToItem(scrollTarget)
    } else if (activeIndex >= 0) {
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
            text = lyrics.syncLevel.label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("lyrics_sync_level_label"),
          )
        }

        LazyColumn(
          state = listState,
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
          modifier =
            Modifier.fillMaxSize()
              .focusProperties {
                onEnter = {
                  val isVisible =
                    listState.layoutInfo.visibleItemsInfo.any { it.index == targetFocusIndex }
                  if (isVisible) {
                    runCatching { activeLineFocusRequester.requestFocus() }
                  } else {
                    scope.launch {
                      listState.scrollToItem((targetFocusIndex - 2).coerceAtLeast(0))
                      withFrameNanos {}
                      runCatching { activeLineFocusRequester.requestFocus() }
                    }
                  }
                }
              }
              .focusGroup()
              .testTag("lyrics_list"),
        ) {
          itemsIndexed(
            items = lyrics.lines,
            key = { idx, line -> "${idx}_${line.timeMs}" },
          ) { index, line ->
            val isActive = lyrics.isSynced && index == activeIndex
            val isPast =
              lyrics.isSynced &&
                if (activeIndex >= 0) {
                  index < activeIndex
                } else {
                  activeEvent != null && line.timeMs < activeEvent.timeMs
                }
            val baseTextColor =
              when {
                !lyrics.isSynced -> sungColor
                isActive -> singingColor
                isPast -> pastLineColor
                else -> upcomingColor
              }

            Box(
              modifier =
                Modifier.fillMaxWidth()
                  .then(
                    if (index == targetFocusIndex) {
                      Modifier.focusRequester(activeLineFocusRequester)
                    } else {
                      Modifier
                    }
                  )
                  .clip(RoundedCornerShape(10.dp))
                  .tvFocusRing(RoundedCornerShape(10.dp))
                  .clickable(enabled = line.isTimed) { onSeekTo(line.timeMs) }
                  .heightIn(min = 48.dp)
                  .padding(horizontal = 10.dp, vertical = 8.dp),
              contentAlignment = Alignment.Center,
            ) {
              // Keep style and font weight identical across all states so word highlighting
              // never changes character width or line wrapping.
              if (isActive && line.words.isNotEmpty()) {
                val annotated =
                  buildWordHighlightedText(
                    words = line.words,
                    positionMs = positionMs,
                    unsungColor = upcomingColor,
                    singingColor = singingColor,
                    sungColor = sungColor,
                  )
                Text(
                  text = annotated,
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Medium,
                  textAlign = TextAlign.Center,
                )
              } else {
                Text(
                  text = line.text,
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Medium,
                  color = baseTextColor,
                  textAlign = TextAlign.Center,
                )
              }
            }
          }
        }
      }
    }
  }
}

/**
 * Single-line synced lyric caption that keeps its box, icon, and fixed height visible
 * for the entire song so CLEAR lines, intros, repeated lines, and long lines never
 * fade, flicker, or shift artwork layout.
 */
@Composable
fun LiveLyricCaption(
  lyricsFlow: StateFlow<ParsedLyrics>,
  progressFlow: StateFlow<PlaybackProgress>,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val lyrics by lyricsFlow.collectAsStateWithLifecycle()
  // Decide once per song whether the lyrics area exists at all.
  if (lyrics.lines.isEmpty()) return

  val progress by progressFlow.collectAsStateWithLifecycle()
  val positionMs = progress.positionMs
  val activeEvent = if (lyrics.isSynced) lyrics.activeEventAt(positionMs) else null
  val plainFallbackText = if (!lyrics.isSynced) lyrics.lines.firstOrNull()?.text.orEmpty() else ""

  val captionStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
  val density = LocalDensity.current
  val reservedHeight =
    remember(density, captionStyle.lineHeight) {
      with(density) {
        val lineHeightDp =
          if (captionStyle.lineHeight.isSp) captionStyle.lineHeight.toDp() else 20.dp
        (lineHeightDp + 16.dp).coerceAtLeast(48.dp)
      }
    }

  val unsungColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.42f)
  val singingColor = MaterialTheme.colorScheme.primary
  val sungColor = MaterialTheme.colorScheme.onSurface
  val isEmptyCue = lyrics.isSynced && (activeEvent == null || activeEvent.isClear)

  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
    modifier =
      modifier
        .height(reservedHeight)
        .tvFocusRing(RoundedCornerShape(10.dp))
        .testTag("live_lyric_caption"),
  ) {
    if (isEmptyCue) {
      // Show only the centered icon during intros and CLEAR pauses (no trailing gap).
      Box(
        modifier = Modifier.widthIn(min = reservedHeight).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_lyrics),
          contentDescription = null,
          tint = singingColor,
          modifier = Modifier.size(16.dp),
        )
      }
    } else {
      Row(
        modifier = Modifier.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          painter = painterResource(R.drawable.ic_lyrics),
          contentDescription = null,
          tint = singingColor,
          modifier = Modifier.size(16.dp),
        )
        when {
          !lyrics.isSynced -> {
            Text(
              text = plainFallbackText,
              style = captionStyle,
              color = singingColor,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
          activeEvent != null && activeEvent.words.isNotEmpty() -> {
            val annotated =
              buildWordHighlightedText(
                words = activeEvent.words,
                positionMs = positionMs,
                unsungColor = unsungColor,
                singingColor = singingColor,
                sungColor = sungColor,
              )
            Text(
              text = annotated,
              style = captionStyle,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
          else -> {
            Text(
              text = activeEvent?.text.orEmpty(),
              style = captionStyle,
              color = singingColor,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

private fun buildWordHighlightedText(
  words: List<LyricWord>,
  positionMs: Long,
  unsungColor: Color,
  singingColor: Color,
  sungColor: Color,
): AnnotatedString =
  buildAnnotatedString {
    words.forEach { word ->
      val color =
        when (word.stateAt(positionMs)) {
          WordSingState.NOT_SUNG -> unsungColor
          WordSingState.SINGING -> singingColor
          WordSingState.SUNG -> sungColor
        }
      withStyle(SpanStyle(color = color)) {
        append(word.text)
      }
    }
  }


