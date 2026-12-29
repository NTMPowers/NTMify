package com.example

import com.example.lyrics.LyricsParser
import com.example.lyrics.WordSingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsWordTimingTest {

  private val section2Example =
    """
    [00:10.00]<00:10.00>Morning <00:10.42>light <00:10.90>rises<00:11.60>
    [00:13.60]
    [00:21.00]Evening comes
    """.trimIndent()

  @Test
  fun section5Table_matchesEveryPositionAndWordState() {
    val parsed = LyricsParser.parse(section2Example)
    assertTrue(parsed.isSynced)
    assertEquals(3, parsed.events.size)
    assertEquals(2, parsed.lines.size)
    assertTrue(parsed.lines.none { it.text.isBlank() })

    // Verify exact spaces preserved
    assertEquals("Morning light rises", parsed.lines[0].text)
    assertEquals(
      listOf("Morning ", "light ", "rises"),
      parsed.lines[0].words.map { it.text },
    )
    assertEquals(10_000L, parsed.lines[0].words[0].startMs)
    assertEquals(10_420L, parsed.lines[0].words[0].endMs)
    assertEquals(10_420L, parsed.lines[0].words[1].startMs)
    assertEquals(10_900L, parsed.lines[0].words[1].endMs)
    assertEquals(10_900L, parsed.lines[0].words[2].startMs)
    assertEquals(11_600L, parsed.lines[0].words[2].endMs)

    // 00:05.00 -> none
    assertNull(parsed.activeEventAt(5_000L))
    assertNull(parsed.activeTextAt(5_000L))
    assertEquals(-1, parsed.activeLineIndexAt(5_000L))

    // 00:10.20 -> "Morning" being sung
    val at1020 = parsed.activeEventAt(10_200L)!!
    assertEquals("Morning light rises", at1020.text)
    assertEquals(
      listOf(WordSingState.SINGING, WordSingState.NOT_SUNG, WordSingState.NOT_SUNG),
      at1020.words.map { it.stateAt(10_200L) },
    )

    // 00:10.50 -> "Morning" sung, "light" being sung
    val at1050 = parsed.activeEventAt(10_500L)!!
    assertEquals("Morning light rises", at1050.text)
    assertEquals(
      listOf(WordSingState.SUNG, WordSingState.SINGING, WordSingState.NOT_SUNG),
      at1050.words.map { it.stateAt(10_500L) },
    )

    // 00:12.00 -> all sung, line still visible
    val at1200 = parsed.activeEventAt(12_000L)!!
    assertEquals("Morning light rises", at1200.text)
    assertEquals(
      listOf(WordSingState.SUNG, WordSingState.SUNG, WordSingState.SUNG),
      at1200.words.map { it.stateAt(12_000L) },
    )

    // 00:13.60 -> CLEAR (none)
    assertTrue(parsed.isClearAt(13_600L))
    assertNull(parsed.activeTextAt(13_600L))
    assertEquals(-1, parsed.activeLineIndexAt(13_600L))

    // 00:21.00 -> Evening comes (line-timed only, whole line highlighted)
    val at2100 = parsed.activeEventAt(21_000L)!!
    assertEquals("Evening comes", at2100.text)
    assertTrue(at2100.words.isEmpty())
    assertEquals(1, at2100.displayIndex)
  }

  @Test
  fun seekBackwardFrom0022To001050_highlightsLightWord() {
    val parsed = LyricsParser.parse(section2Example)

    val beforeSeek = parsed.activeEventAt(22_000L)!!
    assertEquals("Evening comes", beforeSeek.text)

    val afterSeek = parsed.activeEventAt(10_500L)!!
    assertEquals("Morning light rises", afterSeek.text)
    assertEquals(
      listOf(WordSingState.SUNG, WordSingState.SINGING, WordSingState.NOT_SUNG),
      afterSeek.words.map { it.stateAt(10_500L) },
    )
    assertEquals("light ", afterSeek.words[1].text)
  }

  @Test
  fun noTimeTagsLeakIntoDisplayedText_andMalformedTagsDoNotCrashOrHideLine() {
    val lrc =
      """
      [ar:Artist]
      [00:10.00]<00:10.00>Hello <00:xx>world <00:10.50>again<00:11.>
      [00:15.00]Keep a < b intact
      [9999999999999999999999:00.00]Safe overflow
      """.trimIndent()

    val parsed = LyricsParser.parse(lrc)
    assertTrue(parsed.isSynced)
    parsed.lines.forEach { line ->
      assertFalse("Unexpected time tag in '${line.text}'", Regex("""<\d+:""").containsMatchIn(line.text))
      line.words.forEach { word ->
        assertFalse("Unexpected time tag in word '${word.text}'", Regex("""<\d+:""").containsMatchIn(word.text))
      }
    }
    assertEquals("Hello world again", parsed.lines.first { it.timeMs == 10_000L }.text)
    assertEquals("Keep a < b intact", parsed.activeTextAt(15_000L))
  }

  @Test
  fun lastWordWithoutClosingTag_endsAtNextEventStart() {
    val lrc =
      """
      [00:10.00]<00:10.00>One <00:10.50>two
      [00:13.00]Next
      """.trimIndent()

    val parsed = LyricsParser.parse(lrc)
    val firstWords = parsed.lines[0].words
    assertEquals(10_500L, firstWords[0].endMs)
    assertEquals(13_000L, firstWords[1].endMs)
    assertEquals(WordSingState.SINGING, firstWords[1].stateAt(12_999L))
    assertEquals(WordSingState.SUNG, firstWords[1].stateAt(13_000L))
  }

  @Test
  fun lineTimedOnlySong_behavesAsBefore() {
    val lrc =
      """
      [00:10.00]First line
      [00:20.00]Second line
      """.trimIndent()

    val parsed = LyricsParser.parse(lrc)
    assertTrue(parsed.isSynced)
    assertTrue(parsed.lines.all { it.words.isEmpty() })
    assertNull(parsed.activeTextAt(5_000L))
    assertEquals("First line", parsed.activeTextAt(10_000L))
    assertEquals("First line", parsed.activeTextAt(19_999L))
    assertEquals("Second line", parsed.activeTextAt(20_000L))
  }

  @Test
  fun multiTimestampWordTimedLine_shiftsWordTimestampsForEachOccurrence() {
    val lrc = "[00:10.00][00:50.00]<00:10.00>Echo <00:10.50>line<00:11.20>"
    val parsed = LyricsParser.parse(lrc)
    assertEquals(2, parsed.lines.size)
    assertEquals(50_000L, parsed.lines[1].words[0].startMs)
    assertEquals(50_500L, parsed.lines[1].words[0].endMs)
    assertEquals(50_500L, parsed.lines[1].words[1].startMs)
    assertEquals(51_200L, parsed.lines[1].words[1].endMs)
    assertEquals(WordSingState.SINGING, parsed.lines[1].words[1].stateAt(50_700L))
  }

  @Test
  fun bobDylanTimesTheyAreAChangin_parsesAsWordSyncedWithClearLinesAndHighlighting() {
    val lrc =
      """
      [00:02.80]<00:02.80>Come <00:02.96>gather <00:03.11>'round <00:03.27>people <00:03.42>wherever <00:04.74>you <00:05.01>roam<00:05.95>
      [00:05.95]
      [00:08.17]<00:08.17>And <00:08.54>admit <00:08.90>that <00:09.31>the <00:09.46>waters <00:09.73>around <00:10.51>you <00:10.66>have <00:11.24>grown<00:12.55>
      [00:12.55]<00:12.55>And <00:12.56>accept <00:12.56>it <00:12.57>that <00:12.58>soon <00:12.59>you'll <00:12.71>be <00:12.88>drenched <00:14.11>to <00:14.36>the <00:14.59>bone<00:15.25>
      [00:15.25]
      [00:27.55]<00:27.55>For <00:27.68>the <00:27.84>times, <00:28.18>they <00:28.68>are <00:28.91>a-changin'<00:30.06>
      [00:30.06]
      """.trimIndent()

    val parsed = LyricsParser.parse(lrc)
    assertTrue(parsed.isSynced)
    assertEquals(com.example.lyrics.LyricsSyncLevel.WORD_SYNCED, parsed.syncLevel)
    assertEquals("Word synced lyrics", parsed.syncLevel.label)
    assertEquals(4, parsed.lines.size)
    assertEquals(7, parsed.events.size)

    // Before first line
    assertNull(parsed.activeEventAt(1_000L))

    // During "wherever" at 00:04.00
    val line0 = parsed.activeEventAt(4_000L)!!
    assertEquals("Come gather 'round people wherever you roam", line0.text)
    assertEquals(7, line0.words.size)
    assertEquals(WordSingState.SUNG, line0.words[0].stateAt(4_000L)) // Come
    assertEquals(WordSingState.SINGING, line0.words[4].stateAt(4_000L)) // wherever
    assertEquals(WordSingState.NOT_SUNG, line0.words[5].stateAt(4_000L)) // you

    // Clear at 00:05.95
    assertTrue(parsed.isClearAt(5_950L))
    assertNull(parsed.activeTextAt(6_500L))

    // Zero-duration word ("accept" at 12.56..12.56) still transitions cleanly without crashing
    val line2 = parsed.activeEventAt(13_500L)!!
    assertEquals("drenched ", line2.words[7].text)
    assertEquals(WordSingState.SINGING, line2.words[7].stateAt(13_500L))
    assertEquals(WordSingState.SUNG, line2.words[0].stateAt(13_500L))
    assertEquals(WordSingState.NOT_SUNG, line2.words[10].stateAt(13_500L))
  }

  @Test
  fun syncLevelLabels_matchWordMixedLineAndUnsynced() {
    assertEquals(
      com.example.lyrics.LyricsSyncLevel.UNSYNCED,
      LyricsParser.parse("Plain line").syncLevel,
    )
    assertEquals(
      com.example.lyrics.LyricsSyncLevel.LINE_SYNCED,
      LyricsParser.parse("[00:10.00]Line only").syncLevel,
    )
    assertEquals(
      com.example.lyrics.LyricsSyncLevel.MIXED_SYNCED,
      LyricsParser.parse("[00:10.00]<00:10.00>Word <00:10.50>line\n[00:15.00]Line only").syncLevel,
    )
    assertEquals(
      com.example.lyrics.LyricsSyncLevel.WORD_SYNCED,
      LyricsParser.parse("[00:10.00]<00:10.00>Word <00:10.50>line").syncLevel,
    )
  }

  @Test
  fun catStevensTheWind_preservesExactFileTimestampsAndClearLines() {
    val lrc =
      """
      [00:13.22]<00:13.22>I <00:13.45>listen <00:13.74>to <00:13.85>the <00:14.02>wind<00:14.15>
      [00:15.37]<00:15.37>To <00:15.47>the <00:15.59>wind <00:15.74>of <00:15.82>my <00:15.90>soul<00:16.00>
      [00:16.00]
      [00:21.55]<00:21.55>Where <00:21.84>I'll <00:21.95>end <00:22.07>up<00:22.12>
      [00:22.47]<00:22.47>Well <00:22.53>I <00:22.55>think <00:22.62>only <00:22.66>God <00:22.72>really <00:22.77>knows<00:22.80>
      [00:22.80]
      [00:29.83]<00:29.83>I've <00:30.01>sat <00:30.11>upon <00:30.23>the <00:33.20>setting <00:33.46>sun<00:33.55>
      [00:33.55]<00:33.55>But <00:33.94>never, <00:34.80>never, <00:35.74>never, <00:36.51>never<00:37.23>
      [00:38.64]<00:38.64>I <00:38.72>never <00:38.99>wanted <00:39.44>water <00:39.86>once<00:40.17>
      [00:40.17]
      [00:42.32]<00:42.32>No <00:42.44>never, <00:42.97>never, <00:43.37>never<00:43.79>
      [00:43.79]
      """.trimIndent()

    val parsed = LyricsParser.parse(lrc)
    assertTrue(parsed.isSynced)
    assertEquals(com.example.lyrics.LyricsSyncLevel.WORD_SYNCED, parsed.syncLevel)
    assertEquals(8, parsed.lines.size)
    assertEquals(12, parsed.events.size)

    // Verify fast-packed line [00:22.47] preserves exact millisecond boundaries
    val fastLine = parsed.activeEventAt(22_540L)!!
    assertEquals("Well I think only God really knows", fastLine.text)
    assertEquals(7, fastLine.words.size)
    assertEquals(22_530L, fastLine.words[1].startMs)
    assertEquals(22_550L, fastLine.words[1].endMs)
    assertEquals(WordSingState.SINGING, fastLine.words[1].stateAt(22_540L))
    assertEquals(WordSingState.SUNG, fastLine.words[0].stateAt(22_540L))
    assertEquals(WordSingState.NOT_SUNG, fastLine.words[2].stateAt(22_540L))
    assertTrue(parsed.isClearAt(22_800L))

    // Verify long held word [00:29.83] "the " matches exact file timing (30.23 -> 33.20)
    val sunLine = parsed.activeEventAt(31_500L)!!
    assertEquals("the ", sunLine.words[3].text)
    assertEquals(30_230L, sunLine.words[3].startMs)
    assertEquals(33_200L, sunLine.words[3].endMs)
    assertEquals(WordSingState.SINGING, sunLine.words[3].stateAt(31_500L))
    assertEquals(WordSingState.SUNG, sunLine.words[2].stateAt(31_500L))
    assertEquals(WordSingState.NOT_SUNG, sunLine.words[4].stateAt(31_500L))
  }
}
