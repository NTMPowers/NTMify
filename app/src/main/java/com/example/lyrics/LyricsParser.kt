package com.example.lyrics

data class LyricLine(
  val timeMs: Long,
  val text: String,
  val isTimed: Boolean = true,
)

data class ParsedLyrics(
  val lines: List<LyricLine>,
  val isSynced: Boolean,
) {
  /**
   * Returns the active line index for [positionMs] using binary search, or -1 if
   * playback is before the first timestamp or the lyrics are unsynced.
   */
  fun activeLineIndexAt(positionMs: Long): Int {
    if (!isSynced || lines.isEmpty()) return -1
    if (positionMs < lines.first().timeMs) return -1
    var lo = 0
    var hi = lines.lastIndex
    var ans = 0
    while (lo <= hi) {
      val mid = (lo + hi) ushr 1
      if (lines[mid].timeMs <= positionMs) {
        ans = mid
        lo = mid + 1
      } else {
        hi = mid - 1
      }
    }
    return ans
  }
}

object LyricsParser {

  private val lrcTagRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]""")
  private val offsetTagRegex = Regex("""^\[offset:([+-]?\d+)\]$""", RegexOption.IGNORE_CASE)
  private val metaTagRegex = Regex("""^\[[a-zA-Z]+:.*\]$""")

  fun parse(rawText: String): ParsedLyrics {
    if (rawText.isBlank()) return ParsedLyrics(emptyList(), isSynced = false)

    var offsetMs = 0L
    val timedLines = mutableListOf<LyricLine>()
    val plainLines = mutableListOf<LyricLine>()

    rawText.lineSequence().forEach { rawLine ->
      val line = rawLine.trim()
      if (line.isEmpty()) return@forEach

      val offsetMatch = offsetTagRegex.matchEntire(line)
      if (offsetMatch != null) {
        offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
        return@forEach
      }

      val matches = lrcTagRegex.findAll(line).toList()
      if (matches.isNotEmpty()) {
        val text = lrcTagRegex.replace(line, "").trim()
        if (text.isNotEmpty()) {
          for (m in matches) {
            val min = m.groupValues[1].toLongOrNull() ?: 0L
            val sec = m.groupValues[2].toLongOrNull() ?: 0L
            val fracRaw = m.groupValues[3]
            val millis =
              when (fracRaw.length) {
                0 -> 0L
                1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                else -> fracRaw.take(3).toLongOrNull() ?: 0L
              }
            val totalMs = ((min * 60L + sec) * 1000L + millis - offsetMs).coerceAtLeast(0L)
            timedLines.add(LyricLine(timeMs = totalMs, text = text, isTimed = true))
          }
        }
      } else if (!metaTagRegex.matches(line)) {
        plainLines.add(LyricLine(timeMs = 0L, text = line, isTimed = false))
      }
    }

    return if (timedLines.isNotEmpty()) {
      ParsedLyrics(
        lines = timedLines.sortedBy { it.timeMs },
        isSynced = true,
      )
    } else {
      ParsedLyrics(
        lines = plainLines,
        isSynced = false,
      )
    }
  }
}
