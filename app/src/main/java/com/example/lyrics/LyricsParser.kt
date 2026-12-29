package com.example.lyrics

enum class WordSingState {
  NOT_SUNG,
  SINGING,
  SUNG,
}

enum class LyricsSyncLevel(val label: String) {
  WORD_SYNCED("Word synced lyrics"),
  MIXED_SYNCED("Word & line synced lyrics"),
  LINE_SYNCED("Line synced lyrics"),
  UNSYNCED("Unsynced lyrics"),
}

data class LyricWord(
  val startMs: Long,
  val endMs: Long,
  val text: String,
) {
  fun stateAt(positionMs: Long): WordSingState =
    when {
      positionMs < startMs -> WordSingState.NOT_SUNG
      positionMs < endMs -> WordSingState.SINGING
      else -> WordSingState.SUNG
    }
}

data class LyricLine(
  val timeMs: Long,
  val text: String,
  val isTimed: Boolean = true,
  val words: List<LyricWord> = emptyList(),
)

/**
 * A timed LRC event. When [text] is null the event is a CLEAR marker indicating
 * that no lyric should be highlighted or displayed until the next event.
 * [displayIndex] points into [ParsedLyrics.lines], or -1 for CLEAR events.
 */
data class LyricEvent(
  val timeMs: Long,
  val text: String?,
  val displayIndex: Int,
  val words: List<LyricWord> = emptyList(),
) {
  val isClear: Boolean
    get() = text == null
}

data class ParsedLyrics(
  val lines: List<LyricLine>,
  val isSynced: Boolean,
  val events: List<LyricEvent> =
    if (isSynced) {
      lines.mapIndexed { index, line ->
        LyricEvent(
          timeMs = line.timeMs,
          text = line.text,
          displayIndex = index,
          words = line.words,
        )
      }
    } else {
      emptyList()
    },
) {
  val syncLevel: LyricsSyncLevel
    get() =
      when {
        !isSynced -> LyricsSyncLevel.UNSYNCED
        lines.isEmpty() -> LyricsSyncLevel.LINE_SYNCED
        lines.all { it.words.isNotEmpty() } -> LyricsSyncLevel.WORD_SYNCED
        lines.any { it.words.isNotEmpty() } -> LyricsSyncLevel.MIXED_SYNCED
        else -> LyricsSyncLevel.LINE_SYNCED
      }
  /**
   * Returns the active event for [positionMs] using binary search, or null if
   * playback is before the first timestamp or the lyrics are unsynced.
   */
  fun activeEventAt(positionMs: Long): LyricEvent? {
    if (!isSynced || events.isEmpty()) return null
    if (positionMs < events.first().timeMs) return null
    var lo = 0
    var hi = events.lastIndex
    var ans = 0
    while (lo <= hi) {
      val mid = (lo + hi) ushr 1
      if (events[mid].timeMs <= positionMs) {
        ans = mid
        lo = mid + 1
      } else {
        hi = mid - 1
      }
    }
    return events[ans]
  }

  /**
   * Returns the active displayable line index for [positionMs] in [lines], or -1
   * if playback is before the first timestamp, the current event is a CLEAR
   * marker, or the lyrics are unsynced.
   */
  fun activeLineIndexAt(positionMs: Long): Int =
    activeEventAt(positionMs)?.displayIndex ?: -1

  /**
   * Returns the text to show in a single-line view at [positionMs], or null if
   * nothing should be shown (before first event, CLEAR event, or unsynced).
   */
  fun activeTextAt(positionMs: Long): String? =
    activeEventAt(positionMs)?.text

  /**
   * Returns true if [positionMs] falls on a CLEAR pause event.
   */
  fun isClearAt(positionMs: Long): Boolean =
    activeEventAt(positionMs)?.isClear == true
}

object LyricsParser {

  private val lrcTagRegex = Regex("""\[(\d+):(\d{2})(?:[.:](\d{1,3}))?\]""")
  private val wordTagRegex = Regex("""<(\d+):(\d{2})(?:[.:](\d{1,3}))?>""")
  private val malformedWordTimeTagRegex = Regex("""<\d+:[^>]*>""")
  private val offsetTagRegex = Regex("""^\[offset:([+-]?\d+)\]$""", RegexOption.IGNORE_CASE)
  private val metaTagRegex = Regex("""^\[[a-zA-Z]+:.*\]$""")

  private data class ParsedWordDraft(
    val startMs: Long,
    val explicitEndMs: Long?,
    val text: String,
  )

  private data class RawEvent(
    val timeMs: Long,
    val text: String?,
    val words: List<ParsedWordDraft>,
  )

  fun parse(rawText: String): ParsedLyrics {
    if (rawText.isBlank()) return ParsedLyrics(emptyList(), isSynced = false)

    var offsetMs = 0L
    val rawEvents = mutableListOf<RawEvent>()
    val plainLines = mutableListOf<LyricLine>()

    rawText.lineSequence().forEach { rawLine ->
      val line = rawLine.trimStart('\uFEFF').trim()
      if (line.isEmpty()) return@forEach

      val offsetMatch = offsetTagRegex.matchEntire(line)
      if (offsetMatch != null) {
        offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
        return@forEach
      }

      val matches = lrcTagRegex.findAll(line).toList()
      if (matches.isNotEmpty()) {
        val afterLineTags = lrcTagRegex.replace(line, "")
        val parsedTimes =
          matches.map { m ->
            (parseTimestampMs(m.groupValues[1], m.groupValues[2], m.groupValues[3]) - offsetMs)
              .coerceAtLeast(0L)
          }
        val firstLineMs = parsedTimes.first()
        val (displayText, baseWords) = parseWordsAndText(afterLineTags, firstLineMs, offsetMs)
        val eventText = displayText.ifEmpty { null }

        for (lineMs in parsedTimes) {
          val delta = lineMs - firstLineMs
          val shiftedWords =
            if (eventText == null || baseWords.isEmpty()) {
              emptyList()
            } else if (delta == 0L) {
              baseWords
            } else {
              baseWords.map { w ->
                ParsedWordDraft(
                  startMs = (w.startMs + delta).coerceAtLeast(0L),
                  explicitEndMs = w.explicitEndMs?.let { (it + delta).coerceAtLeast(0L) },
                  text = w.text,
                )
              }
            }
          rawEvents.add(RawEvent(timeMs = lineMs, text = eventText, words = shiftedWords))
        }
      } else if (!metaTagRegex.matches(line)) {
        val sanitized = sanitizeWordTags(line)
        if (sanitized.isNotEmpty()) {
          plainLines.add(LyricLine(timeMs = 0L, text = sanitized, isTimed = false))
        }
      }
    }

    return if (rawEvents.isNotEmpty()) {
      val sorted = rawEvents.sortedBy { it.timeMs }
      val displayLines = mutableListOf<LyricLine>()
      val events =
        sorted.mapIndexed { idx, event ->
          if (event.text == null) {
            LyricEvent(timeMs = event.timeMs, text = null, displayIndex = -1, words = emptyList())
          } else {
            val nextEventStartMs = sorted.getOrNull(idx + 1)?.timeMs
            val resolvedWords =
              event.words.mapIndexed { wordIdx, draft ->
                val endMs =
                  when {
                    draft.explicitEndMs != null -> draft.explicitEndMs.coerceAtLeast(draft.startMs)
                    wordIdx < event.words.lastIndex ->
                      event.words[wordIdx + 1].startMs.coerceAtLeast(draft.startMs)
                    nextEventStartMs != null -> nextEventStartMs.coerceAtLeast(draft.startMs)
                    else -> Long.MAX_VALUE
                  }
                LyricWord(
                  startMs = draft.startMs,
                  endMs = endMs,
                  text = draft.text,
                )
              }
            val displayIndex = displayLines.size
            displayLines.add(
              LyricLine(
                timeMs = event.timeMs,
                text = event.text,
                isTimed = true,
                words = resolvedWords,
              ),
            )
            LyricEvent(
              timeMs = event.timeMs,
              text = event.text,
              displayIndex = displayIndex,
              words = resolvedWords,
            )
          }
        }
      ParsedLyrics(
        lines = displayLines,
        isSynced = true,
        events = events,
      )
    } else {
      ParsedLyrics(
        lines = plainLines,
        isSynced = false,
      )
    }
  }

  private fun parseWordsAndText(
    afterLineTags: String,
    lineStartMs: Long,
    offsetMs: Long,
  ): Pair<String, List<ParsedWordDraft>> {
    val wordMatches = wordTagRegex.findAll(afterLineTags).toList()
    if (wordMatches.isEmpty()) {
      val cleanText = sanitizeWordTags(afterLineTags).trim()
      return cleanText to emptyList()
    }

    val rawSegments = mutableListOf<Pair<Long, String>>()
    var closingEndMs: Long? = null

    val prefixText = sanitizeWordTags(afterLineTags.substring(0, wordMatches.first().range.first))
    if (prefixText.isNotBlank()) {
      rawSegments.add(lineStartMs to prefixText)
    } else if (prefixText.isNotEmpty() && wordMatches.size > 1) {
      // Keep intentional leading space attached to next segment if present? Ignore leading-only whitespace before first tag.
    }

    wordMatches.forEachIndexed { index, match ->
      val tagMs =
        (parseTimestampMs(match.groupValues[1], match.groupValues[2], match.groupValues[3]) - offsetMs)
          .coerceAtLeast(0L)
      val textStart = match.range.last + 1
      val textEnd =
        if (index < wordMatches.lastIndex) wordMatches[index + 1].range.first
        else afterLineTags.length
      val segmentText = sanitizeWordTags(afterLineTags.substring(textStart, textEnd))

      if (index == wordMatches.lastIndex && segmentText.isBlank()) {
        closingEndMs = tagMs
      } else if (segmentText.isNotEmpty()) {
        rawSegments.add(tagMs to segmentText)
      }
    }

    // If all segments are blank/whitespace, this line is a CLEAR marker.
    val joinedRaw = rawSegments.joinToString("") { it.second }
    if (joinedRaw.isBlank()) {
      return "" to emptyList()
    }

    // Trim trailing spaces only on the final segment if there is no explicit text after it.
    val drafts =
      rawSegments.mapIndexed { idx, (startMs, segmentText) ->
        val text =
          when {
            idx == 0 && idx == rawSegments.lastIndex -> segmentText.trim()
            idx == 0 -> segmentText.trimStart()
            idx == rawSegments.lastIndex -> segmentText.trimEnd()
            else -> segmentText
          }
        val explicitEnd = if (idx == rawSegments.lastIndex) closingEndMs else null
        ParsedWordDraft(startMs = startMs, explicitEndMs = explicitEnd, text = text)
      }

    val fullText = drafts.joinToString("") { it.text }
    return fullText to drafts
  }

  private fun sanitizeWordTags(text: String): String =
    malformedWordTimeTagRegex.replace(wordTagRegex.replace(text, ""), "")

  private fun parseTimestampMs(minStr: String, secStr: String, fracRaw: String): Long {
    val min = minStr.toLongOrNull() ?: 0L
    val sec = secStr.toLongOrNull() ?: 0L
    val millis =
      when (fracRaw.length) {
        0 -> 0L
        1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
        2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
        else -> fracRaw.take(3).toLongOrNull() ?: 0L
      }
    return ((min * 60L + sec) * 1000L + millis).coerceAtLeast(0L)
  }
}
