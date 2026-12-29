package com.example

import android.media.MediaDataSource
import com.example.lyrics.LyricsParser
import com.example.lyrics.LyricsSyncLevel
import com.example.lyrics.SmbLyricsExtractor
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmbLyricsExtractorRobolectricTest {

  private class ByteArrayMediaDataSource(private val bytes: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
      if (position >= bytes.size) return -1
      val len = minOf(size, (bytes.size - position).toInt())
      System.arraycopy(bytes, position.toInt(), buffer, offset, len)
      return len
    }

    override fun getSize(): Long = bytes.size.toLong()

    override fun close() {}
  }

  private fun writeBeInt(out: ByteArrayOutputStream, value: Int) {
    out.write((value ushr 24) and 0xFF)
    out.write((value ushr 16) and 0xFF)
    out.write((value ushr 8) and 0xFF)
    out.write(value and 0xFF)
  }

  private fun writeSyncSafeInt(out: ByteArrayOutputStream, value: Int) {
    out.write((value ushr 21) and 0x7F)
    out.write((value ushr 14) and 0x7F)
    out.write((value ushr 7) and 0x7F)
    out.write(value and 0x7F)
  }

  private fun buildId3v24(frames: List<Pair<String, ByteArray>>): ByteArray {
    val body = ByteArrayOutputStream()
    for ((id, payload) in frames) {
      body.write(id.toByteArray(StandardCharsets.US_ASCII))
      writeSyncSafeInt(body, payload.size)
      body.write(0)
      body.write(0)
      body.write(payload)
    }
    val bodyBytes = body.toByteArray()
    val out = ByteArrayOutputStream()
    out.write("ID3".toByteArray(StandardCharsets.US_ASCII))
    out.write(4) // v2.4
    out.write(0)
    out.write(0)
    writeSyncSafeInt(out, bodyBytes.size)
    out.write(bodyBytes)
    // Pad past 16 bytes
    out.write(ByteArray(32))
    return out.toByteArray()
  }

  @Test
  fun id3v24_wordSyncedUsltBeatsLineSyncedSylt() {
    // Build a line-synced SYLT frame
    val sylt = ByteArrayOutputStream()
    sylt.write(3) // UTF-8
    sylt.write("eng".toByteArray(StandardCharsets.US_ASCII))
    sylt.write(2) // ms timestamps
    sylt.write(1) // lyrics
    sylt.write(0) // empty descriptor terminator
    sylt.write("Come gather\n".toByteArray(StandardCharsets.UTF_8))
    sylt.write(0)
    writeBeInt(sylt, 2800)

    // Build a word-synced UTF-16 USLT frame
    val lrcText =
      "[00:02.80]<00:02.80>Come <00:02.96>gather <00:03.11>'round <00:03.27>people<00:05.95>\n[00:05.95]"
    val uslt = ByteArrayOutputStream()
    uslt.write(1) // UTF-16 with BOM
    uslt.write("eng".toByteArray(StandardCharsets.US_ASCII))
    uslt.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00)) // empty UTF-16LE descriptor
    uslt.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte())) // UTF-16LE BOM for lyrics text
    uslt.write(lrcText.toByteArray(StandardCharsets.UTF_16LE))

    val mp3Bytes = buildId3v24(listOf("SYLT" to sylt.toByteArray(), "USLT" to uslt.toByteArray()))
    val extracted = SmbLyricsExtractor.extractEmbeddedLyrics(ByteArrayMediaDataSource(mp3Bytes), "song.mp3")
    assertNotNull(extracted)
    val parsed = LyricsParser.parse(extracted!!)
    assertEquals(LyricsSyncLevel.WORD_SYNCED, parsed.syncLevel)
    assertEquals(4, parsed.lines.first().words.size)
  }

  @Test
  fun id3v24_wordSyncedSyltPreservesWordTimestamps() {
    val sylt = ByteArrayOutputStream()
    sylt.write(3) // UTF-8
    sylt.write("eng".toByteArray(StandardCharsets.US_ASCII))
    sylt.write(2) // ms timestamps
    sylt.write(1) // lyrics
    sylt.write(0) // empty descriptor terminator
    listOf("Come " to 2800, "gather " to 2960, "roam\n" to 5010).forEach { (piece, ms) ->
      sylt.write(piece.toByteArray(StandardCharsets.UTF_8))
      sylt.write(0)
      writeBeInt(sylt, ms)
    }

    val mp3Bytes = buildId3v24(listOf("SYLT" to sylt.toByteArray()))
    val extracted = SmbLyricsExtractor.extractEmbeddedLyrics(ByteArrayMediaDataSource(mp3Bytes), "song.mp3")
    assertNotNull(extracted)
    val parsed = LyricsParser.parse(extracted!!)
    assertEquals(LyricsSyncLevel.WORD_SYNCED, parsed.syncLevel)
    assertEquals("Come gather roam", parsed.lines.first().text)
    assertEquals(3, parsed.lines.first().words.size)
  }
}
