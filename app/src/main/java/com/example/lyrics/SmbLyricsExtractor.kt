package com.example.lyrics

import android.media.MediaDataSource
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.min

/**
 * Extracts embedded synced/unsynced lyrics (LRC text or binary SYLT) directly from
 * FLAC Vorbis comments, ID3v2 USLT/SYLT tags, OGG Vorbis/Opus headers, and MP4/M4A ©lyr atoms
 * via [MediaDataSource] with minimal SMB reads.
 */
object SmbLyricsExtractor {

  fun extractEmbeddedLyrics(dataSource: MediaDataSource, fileName: String): String? {
    val size = dataSource.size
    if (size < 16L) return null
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val probe = ByteArray(16)
    if (dataSource.readAt(0L, probe, 0, 12) < 4) return null

    // ID3v2 header can appear at offset 0 on MP3, AAC, WAV, or even FLAC
    if (probe[0] == 'I'.code.toByte() && probe[1] == 'D'.code.toByte() && probe[2] == '3'.code.toByte()) {
      extractFromId3v2(dataSource, size)?.let { if (it.isNotBlank()) return it }
    }

    return when {
      probe[0] == 'f'.code.toByte() &&
        probe[1] == 'L'.code.toByte() &&
        probe[2] == 'a'.code.toByte() &&
        probe[3] == 'C'.code.toByte() -> extractFromFlac(dataSource, size)

      probe[4] == 'f'.code.toByte() &&
        probe[5] == 't'.code.toByte() &&
        probe[6] == 'y'.code.toByte() &&
        probe[7] == 'p'.code.toByte() -> extractFromMp4(dataSource, size)

      probe[0] == 'O'.code.toByte() &&
        probe[1] == 'g'.code.toByte() &&
        probe[2] == 'g'.code.toByte() &&
        probe[3] == 'S'.code.toByte() -> extractFromOgg(dataSource, size)

      ext == "flac" -> extractFromFlac(dataSource, size)
      ext == "m4a" || ext == "mp4" -> extractFromMp4(dataSource, size)
      else -> null
    }
  }

  private fun extractFromFlac(ds: MediaDataSource, fileSize: Long): String? {
    var pos = 4L
    val hdr = ByteArray(4)
    for (blockIndex in 0..32) {
      if (pos + 4 > fileSize) break
      if (ds.readAt(pos, hdr, 0, 4) < 4) break
      val isLast = (hdr[0].toInt() and 0x80) != 0
      val blockType = hdr[0].toInt() and 0x7F
      val blockLen =
        ((hdr[1].toInt() and 0xFF) shl 16) or
          ((hdr[2].toInt() and 0xFF) shl 8) or
          (hdr[3].toInt() and 0xFF)
      pos += 4L
      if (blockType == 4 && blockLen in 8..2_000_000 && pos + blockLen <= fileSize) {
        val data = ByteArray(blockLen)
        if (readExact(ds, pos, data)) {
          parseVorbisComments(data)?.let { return it }
        }
      }
      pos += blockLen
      if (isLast) break
    }
    return null
  }

  private fun parseVorbisComments(data: ByteArray, startOffset: Int = 0): String? {
    if (startOffset + 8 > data.size) return null
    var p = startOffset
    val vendorLen = readLeInt(data, p)
    p += 4
    if (vendorLen < 0 || p + vendorLen + 4 > data.size) return null
    p += vendorLen
    val count = readLeInt(data, p)
    p += 4
    if (count < 0 || count > 4096) return null

    var bestLyrics: String? = null
    var bestRank = -1
    for (i in 0 until count) {
      if (p + 4 > data.size) break
      val len = readLeInt(data, p)
      p += 4
      if (len < 0 || p + len > data.size) break
      val entry = String(data, p, len, StandardCharsets.UTF_8)
      p += len
      val eq = entry.indexOf('=')
      if (eq > 0) {
        val key = entry.substring(0, eq).uppercase(Locale.ROOT)
        val value = entry.substring(eq + 1).trim()
        if (value.isNotEmpty() &&
          (key == "SYNCEDLYRICS" || key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "UNSYNCED LYRICS")
        ) {
          val rank = lyricsSyncRank(value) + if (key == "SYNCEDLYRICS") 1 else 0
          if (rank > bestRank) {
            bestRank = rank
            bestLyrics = value
          }
        }
      }
    }
    return bestLyrics
  }

  private fun lyricsSyncRank(text: String): Int =
    when (LyricsParser.parse(text).syncLevel) {
      LyricsSyncLevel.WORD_SYNCED -> 6
      LyricsSyncLevel.MIXED_SYNCED -> 4
      LyricsSyncLevel.LINE_SYNCED -> 2
      LyricsSyncLevel.UNSYNCED -> 0
    }

  private fun extractFromOgg(ds: MediaDataSource, fileSize: Long): String? {
    val bufLen = min(131_072L, fileSize).toInt()
    val buf = ByteArray(bufLen)
    val read = ds.readAt(0L, buf, 0, bufLen)
    if (read < 32) return null

    // Look for Vorbis type-3 comment packet ("\x03vorbis") or OpusTags ("OpusTags")
    val vorbisMarker = byteArrayOf(0x03, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())
    val opusMarker = "OpusTags".toByteArray(StandardCharsets.US_ASCII)

    val vIdx = indexOfBytes(buf, read, vorbisMarker)
    if (vIdx >= 0) {
      return parseVorbisComments(buf, vIdx + vorbisMarker.size)
    }
    val oIdx = indexOfBytes(buf, read, opusMarker)
    if (oIdx >= 0) {
      return parseVorbisComments(buf, oIdx + opusMarker.size)
    }
    return null
  }

  private fun extractFromId3v2(ds: MediaDataSource, fileSize: Long): String? {
    val hdr = ByteArray(10)
    if (ds.readAt(0L, hdr, 0, 10) < 10) return null
    val majorVer = hdr[3].toInt() and 0xFF
    if (majorVer < 2 || majorVer > 4) return null
    val tagSize = readSyncSafeInt(hdr, 6)
    if (tagSize <= 0 || tagSize > 8_000_000) return null

    val limit = min(10L + tagSize, fileSize).toInt()
    // Read up to 512 KB of ID3 header (enough unless huge album art sits before lyrics)
    val firstChunkSize = min(limit, 524_288)
    val data = ByteArray(firstChunkSize)
    if (!readExact(ds, 0L, data)) return null

    val flags = hdr[5].toInt() and 0xFF
    var pos = 10
    if ((flags and 0x40) != 0 && pos + 4 <= data.size) {
      val extSize = if (majorVer == 4) readSyncSafeInt(data, pos) else readBeInt(data, pos)
      pos += if (majorVer == 4) extSize else (4 + extSize)
    }

    var bestLyrics: String? = null
    var bestRank = -1
    val frameHeaderSize = if (majorVer == 2) 6 else 10

    while (pos + frameHeaderSize <= limit) {
      if (pos + frameHeaderSize > data.size) break
      if (data[pos].toInt() == 0) break

      val frameId =
        if (majorVer == 2) String(data, pos, 3, StandardCharsets.US_ASCII)
        else String(data, pos, 4, StandardCharsets.US_ASCII)
      val frameSize =
        when (majorVer) {
          2 ->
            ((data[pos + 3].toInt() and 0xFF) shl 16) or
              ((data[pos + 4].toInt() and 0xFF) shl 8) or
              (data[pos + 5].toInt() and 0xFF)
          4 -> readSyncSafeInt(data, pos + 4)
          else -> readBeInt(data, pos + 4)
        }
      pos += frameHeaderSize
      if (frameSize <= 0 || pos + frameSize > limit) break

      if (frameId == "SYLT" || frameId == "SLT") {
        val frameBytes = readSlice(ds, pos.toLong(), frameSize, data)
        if (frameBytes != null) {
          parseSyltFrame(frameBytes)?.let { text ->
            val rank = lyricsSyncRank(text) + 1
            if (rank > bestRank) {
              bestRank = rank
              bestLyrics = text
            }
          }
        }
      } else if (frameId == "USLT" || frameId == "ULT") {
        val frameBytes = readSlice(ds, pos.toLong(), frameSize, data)
        if (frameBytes != null) {
          val text = parseUsltFrame(frameBytes)
          if (!text.isNullOrBlank()) {
            val rank = lyricsSyncRank(text)
            if (rank > bestRank) {
              bestRank = rank
              bestLyrics = text
            }
          }
        }
      }
      pos += frameSize
    }
    return bestLyrics
  }

  private fun parseUsltFrame(frame: ByteArray): String? {
    if (frame.size < 5) return null
    val encoding = frame[0].toInt() and 0xFF
    val isUtf16 = encoding == 1 || encoding == 2
    var p = 4 // skip encoding (1) + language (3)
    p = skipNullTerminated(frame, p, isUtf16)
    if (p >= frame.size) return null
    val charset = id3Charset(encoding, frame, p)
    return String(frame, p, frame.size - p, charset).trim('\u0000', '\uFEFF', ' ', '\r', '\n')
  }

  private fun parseSyltFrame(frame: ByteArray): String? {
    if (frame.size < 7) return null
    val encoding = frame[0].toInt() and 0xFF
    val timeStampFormat = frame[4].toInt() and 0xFF // 2 == milliseconds
    if (timeStampFormat != 2) return null
    val isUtf16 = encoding == 1 || encoding == 2
    var p = 6 // skip encoding(1) + lang(3) + format(1) + contentType(1)
    p = skipNullTerminated(frame, p, isUtf16) // skip content descriptor
    if (p >= frame.size) return null
    val charset = id3Charset(encoding, frame, p)

    val lrc = StringBuilder()
    val currentLinePieces = mutableListOf<Pair<Long, String>>()

    fun flushLine() {
      if (currentLinePieces.isEmpty()) return
      val nonBlankText = currentLinePieces.joinToString("") { it.second }.trim('\u0000', '\uFEFF', ' ', '\t')
      if (nonBlankText.isEmpty()) {
        currentLinePieces.clear()
        return
      }
      val lineTimeMs = currentLinePieces.first().first
      val meaningfulPieces = currentLinePieces.filter { it.second.isNotEmpty() }
      if (meaningfulPieces.size > 1) {
        lrc.append(formatLrcBracketTimestamp(lineTimeMs))
        meaningfulPieces.forEach { (pieceTimeMs, pieceText) ->
          lrc.append(formatLrcAngleTimestamp(pieceTimeMs))
          lrc.append(pieceText.trim('\u0000', '\uFEFF'))
        }
        lrc.append('\n')
      } else {
        appendLrcLine(lrc, lineTimeMs, nonBlankText)
      }
      currentLinePieces.clear()
    }

    while (p < frame.size) {
      val textStart = p
      val textEnd = findNullTerminator(frame, p, isUtf16)
      val piece = String(frame, textStart, textEnd - textStart, charset)
      p = textEnd + if (isUtf16) 2 else 1
      if (p + 4 > frame.size) break
      val timeMs = readBeInt(frame, p).toLong() and 0xFFFFFFFFL
      p += 4

      if (piece.contains('\n') || piece.contains('\r')) {
        val normalized = piece.replace("\r\n", "\n").replace('\r', '\n')
        val parts = normalized.split('\n')
        parts.forEachIndexed { idx, part ->
          if (part.isNotEmpty()) {
            currentLinePieces.add(timeMs to part)
          }
          if (idx < parts.lastIndex) {
            flushLine()
          }
        }
      } else if (piece.isNotEmpty()) {
        currentLinePieces.add(timeMs to piece)
      }
    }
    flushLine()
    return lrc.toString().takeIf { it.isNotBlank() }
  }

  private fun formatLrcBracketTimestamp(timeMs: Long): String {
    val totalSec = timeMs / 1000L
    val min = totalSec / 60L
    val sec = totalSec % 60L
    val cs = (timeMs % 1000L) / 10L
    return String.format(Locale.US, "[%02d:%02d.%02d]", min, sec, cs)
  }

  private fun formatLrcAngleTimestamp(timeMs: Long): String {
    val totalSec = timeMs / 1000L
    val min = totalSec / 60L
    val sec = totalSec % 60L
    val cs = (timeMs % 1000L) / 10L
    return String.format(Locale.US, "<%02d:%02d.%02d>", min, sec, cs)
  }

  private fun appendLrcLine(sb: StringBuilder, timeMs: Long, text: String) {
    val clean = text.trim()
    if (clean.isEmpty()) return
    sb.append(formatLrcBracketTimestamp(timeMs))
    sb.append(clean)
    sb.append('\n')
  }

  private fun extractFromMp4(ds: MediaDataSource, fileSize: Long): String? {
    val moov = findMp4Box(ds, 0L, fileSize, "moov") ?: return null
    val udta = findMp4Box(ds, moov.contentStart, moov.end, "udta") ?: return null
    val meta = findMp4Box(ds, udta.contentStart, udta.end, "meta") ?: return null
    val ilst = findMp4Box(ds, meta.contentStart + 4L, meta.end, "ilst") ?: return null
    val lyr = findMp4Box(ds, ilst.contentStart, ilst.end, "©lyr") ?: return null
    val dataBox = findMp4Box(ds, lyr.contentStart, lyr.end, "data") ?: return null
    val payloadLen = (dataBox.end - (dataBox.contentStart + 8L)).toInt()
    if (payloadLen <= 0 || payloadLen > 512_000) return null
    val bytes = ByteArray(payloadLen)
    if (!readExact(ds, dataBox.contentStart + 8L, bytes)) return null
    return String(bytes, StandardCharsets.UTF_8).trim().takeIf { it.isNotEmpty() }
  }

  private data class Mp4Box(val contentStart: Long, val end: Long)

  private fun findMp4Box(
    ds: MediaDataSource,
    start: Long,
    end: Long,
    targetType: String,
  ): Mp4Box? {
    var pos = start
    val hdr = ByteArray(8)
    while (pos + 8L <= end) {
      if (ds.readAt(pos, hdr, 0, 8) < 8) return null
      val boxSize = readBeInt(hdr, 0).toLong() and 0xFFFFFFFFL
      if (boxSize < 8L) return null
      val type = String(hdr, 4, 4, StandardCharsets.ISO_8859_1)
      val boxEnd = (pos + boxSize).coerceAtMost(end)
      if (type == targetType) {
        return Mp4Box(pos + 8L, boxEnd)
      }
      pos = boxEnd
    }
    return null
  }

  private fun readSlice(ds: MediaDataSource, pos: Long, len: Int, inlineBuf: ByteArray): ByteArray? {
    if (len <= 0 || len > 512_000) return null
    if (pos + len <= inlineBuf.size) {
      return inlineBuf.copyOfRange(pos.toInt(), pos.toInt() + len)
    }
    val out = ByteArray(len)
    return if (readExact(ds, pos, out)) out else null
  }

  private fun readExact(ds: MediaDataSource, startPos: Long, out: ByteArray): Boolean {
    var readTotal = 0
    while (readTotal < out.size) {
      val n = ds.readAt(startPos + readTotal, out, readTotal, out.size - readTotal)
      if (n <= 0) return false
      readTotal += n
    }
    return true
  }

  private fun id3Charset(encoding: Int, bytes: ByteArray, offset: Int): Charset =
    when (encoding) {
      0 -> StandardCharsets.ISO_8859_1
      1 -> {
        if (offset + 1 < bytes.size && bytes[offset] == 0xFE.toByte() && bytes[offset + 1] == 0xFF.toByte()) {
          StandardCharsets.UTF_16BE
        } else {
          StandardCharsets.UTF_16
        }
      }
      2 -> StandardCharsets.UTF_16BE
      3 -> StandardCharsets.UTF_8
      else -> StandardCharsets.UTF_8
    }

  private fun skipNullTerminated(bytes: ByteArray, start: Int, isUtf16: Boolean): Int {
    val end = findNullTerminator(bytes, start, isUtf16)
    return (end + if (isUtf16) 2 else 1).coerceAtMost(bytes.size)
  }

  private fun findNullTerminator(bytes: ByteArray, start: Int, isUtf16: Boolean): Int {
    var p = start
    if (isUtf16) {
      while (p + 1 < bytes.size) {
        if (bytes[p].toInt() == 0 && bytes[p + 1].toInt() == 0) return p
        p += 2
      }
    } else {
      while (p < bytes.size) {
        if (bytes[p].toInt() == 0) return p
        p++
      }
    }
    return bytes.size
  }

  private fun indexOfBytes(haystack: ByteArray, haystackLen: Int, needle: ByteArray): Int {
    outer@ for (i in 0..(haystackLen - needle.size)) {
      for (j in needle.indices) {
        if (haystack[i + j] != needle[j]) continue@outer
      }
      return i
    }
    return -1
  }

  private fun readLeInt(b: ByteArray, o: Int): Int =
    (b[o].toInt() and 0xFF) or
      ((b[o + 1].toInt() and 0xFF) shl 8) or
      ((b[o + 2].toInt() and 0xFF) shl 16) or
      ((b[o + 3].toInt() and 0xFF) shl 24)

  private fun readBeInt(b: ByteArray, o: Int): Int =
    ((b[o].toInt() and 0xFF) shl 24) or
      ((b[o + 1].toInt() and 0xFF) shl 16) or
      ((b[o + 2].toInt() and 0xFF) shl 8) or
      (b[o + 3].toInt() and 0xFF)

  private fun readSyncSafeInt(b: ByteArray, o: Int): Int =
    ((b[o].toInt() and 0x7F) shl 21) or
      ((b[o + 1].toInt() and 0x7F) shl 14) or
      ((b[o + 2].toInt() and 0x7F) shl 7) or
      (b[o + 3].toInt() and 0x7F)
}
