package com.example

import com.example.lyrics.LyricsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsClearLinesTest {

  private val example1Lrc =
    """
    [00:10.00]Morning light on the harbour wall
    [00:14.20]Boats are waiting for the tide
    [00:18.50]
    [00:31.00]Evening comes and the lanterns glow
    [00:35.40]
    """.trimIndent()

  private val example2Lrc =
    """
    [00:10.00]Morning light on the harbour wall
    [00:31.00]Evening comes and the lanterns glow
    """.trimIndent()

  @Test
  fun example1_matchesEveryTableRowAndOmitsEmptyDisplayRows() {
    val parsed = LyricsParser.parse(example1Lrc)
    assertTrue(parsed.isSynced)
    // 5 timed events (3 lyrics + 2 clears), but only 3 displayable rows (no blank rows)
    assertEquals(5, parsed.events.size)
    assertEquals(3, parsed.lines.size)
    assertTrue(parsed.lines.none { it.text.isBlank() })

    // 00:05.00 -> nothing (before first event)
    assertNull(parsed.activeTextAt(5_000L))
    assertEquals(-1, parsed.activeLineIndexAt(5_000L))
    assertFalse(parsed.isClearAt(5_000L))

    // 00:12.00 -> Morning light on the harbour wall
    assertEquals("Morning light on the harbour wall", parsed.activeTextAt(12_000L))
    assertEquals(0, parsed.activeLineIndexAt(12_000L))
    assertFalse(parsed.isClearAt(12_000L))

    // 00:16.00 -> Boats are waiting for the tide
    assertEquals("Boats are waiting for the tide", parsed.activeTextAt(16_000L))
    assertEquals(1, parsed.activeLineIndexAt(16_000L))
    assertFalse(parsed.isClearAt(16_000L))

    // 00:18.50 -> nothing (CLEAR)
    assertNull(parsed.activeTextAt(18_500L))
    assertEquals(-1, parsed.activeLineIndexAt(18_500L))
    assertTrue(parsed.isClearAt(18_500L))

    // 00:25.00 -> nothing (CLEAR)
    assertNull(parsed.activeTextAt(25_000L))
    assertEquals(-1, parsed.activeLineIndexAt(25_000L))
    assertTrue(parsed.isClearAt(25_000L))

    // 00:31.00 -> Evening comes and the lanterns glow
    assertEquals("Evening comes and the lanterns glow", parsed.activeTextAt(31_000L))
    assertEquals(2, parsed.activeLineIndexAt(31_000L))
    assertFalse(parsed.isClearAt(31_000L))

    // 00:40.00 -> nothing (CLEAR)
    assertNull(parsed.activeTextAt(40_000L))
    assertEquals(-1, parsed.activeLineIndexAt(40_000L))
    assertTrue(parsed.isClearAt(40_000L))
  }

  @Test
  fun example2_withoutClearLinesKeepsPreviousLineUntilNextStarts() {
    val parsed = LyricsParser.parse(example2Lrc)
    assertTrue(parsed.isSynced)
    assertEquals(2, parsed.events.size)
    assertEquals(2, parsed.lines.size)

    assertEquals("Morning light on the harbour wall", parsed.activeTextAt(25_000L))
    assertEquals(0, parsed.activeLineIndexAt(25_000L))
    assertFalse(parsed.isClearAt(25_000L))
  }

  @Test
  fun seekBackwardFrom0033To0020_inExample1ShowsNothing() {
    val parsed = LyricsParser.parse(example1Lrc)

    assertEquals("Evening comes and the lanterns glow", parsed.activeTextAt(33_000L))
    assertNull(parsed.activeTextAt(20_000L))
    assertEquals(-1, parsed.activeLineIndexAt(20_000L))
    assertTrue(parsed.isClearAt(20_000L))
  }

  @Test
  fun seekForwardFrom0005To0016_inExample1ShowsSecondLine() {
    val parsed = LyricsParser.parse(example1Lrc)

    assertNull(parsed.activeTextAt(5_000L))
    assertEquals("Boats are waiting for the tide", parsed.activeTextAt(16_000L))
    assertEquals(1, parsed.activeLineIndexAt(16_000L))
    assertFalse(parsed.isClearAt(16_000L))
  }

  @Test
  fun emptyAndSpacesOnlyTimestampLines_bothCountAsClear() {
    val emptyParsed =
      LyricsParser.parse(
        """
        [00:10.00]First line
        [00:18.50]
        """.trimIndent(),
      )
    val spacesParsed =
      LyricsParser.parse(
        """
        [00:10.00]First line
        [00:18.50]   
        """.trimIndent(),
      )

    assertEquals(emptyParsed, spacesParsed)
    assertEquals(1, spacesParsed.lines.size)
    assertEquals(2, spacesParsed.events.size)
    assertTrue(spacesParsed.events[1].isClear)
    assertTrue(spacesParsed.isClearAt(18_500L))
    assertNull(spacesParsed.activeTextAt(18_500L))
  }

  @Test
  fun crlfAndLfLineEndings_produceIdenticalResults() {
    val lf = example1Lrc.replace("\r\n", "\n")
    val crlf = lf.replace("\n", "\r\n")

    assertEquals(LyricsParser.parse(lf), LyricsParser.parse(crlf))
  }

  @Test
  fun fractionalDecimalsMinutesOver99MultiTagsMetadataAndWordTags_areHandled() {
    val lrc =
      """
      [ar:Harbour Band]
      [ti:Tide Song]
      [00:05]No decimals
      [00:10.5]One decimal
      [00:10.50]Two decimals
      [00:10.500]Three decimals
      [105:00.25]Long track line
      [00:20.00][00:50.00]<00:20.00>Chorus <00:20.50>line
      [00:30.00]<00:30.00>   
      [00:40.00][01:00.00]
      """.trimIndent()

    val parsed = LyricsParser.parse(lrc)
    assertTrue(parsed.isSynced)

    // Metadata ignored
    assertTrue(parsed.lines.none { it.text.contains("Harbour") || it.text.contains("Tide") })
    // Decimals: .5 == .50 == .500 == 500 ms
    assertEquals(5_000L, parsed.events[0].timeMs)
    assertEquals(10_500L, parsed.events[1].timeMs)
    assertEquals(10_500L, parsed.events[2].timeMs)
    assertEquals(10_500L, parsed.events[3].timeMs)
    // Word tags stripped & multi-timestamps expanded
    assertEquals("Chorus line", parsed.activeTextAt(20_000L))
    assertEquals("Chorus line", parsed.activeTextAt(50_000L))
    // Word-tag-only line becomes CLEAR
    assertTrue(parsed.isClearAt(30_000L))
    assertNull(parsed.activeTextAt(30_000L))
    // Multi-timestamp clear lines
    assertTrue(parsed.isClearAt(40_000L))
    assertTrue(parsed.isClearAt(60_000L))
    // Minutes above 99
    assertEquals("Long track line", parsed.activeTextAt((105L * 60L) * 1000L + 250L))
  }

  @Test
  fun plainLyricsWithoutTimestamps_stayUnsynced() {
    val parsed =
      LyricsParser.parse(
        """
        First plain line
        Second plain line
        """.trimIndent(),
      )

    assertFalse(parsed.isSynced)
    assertTrue(parsed.events.isEmpty())
    assertEquals(listOf("First plain line", "Second plain line"), parsed.lines.map { it.text })
    assertEquals(-1, parsed.activeLineIndexAt(10_000L))
    assertNull(parsed.activeTextAt(10_000L))
  }
}
