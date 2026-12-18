package com.example.smb

import android.media.MediaDataSource
import com.hierynomus.smbj.share.File
import kotlin.math.min

/**
 * Wraps an SMBJ [File] in Android's random-access [MediaDataSource] with a 128 KB
 * read-ahead buffer so [android.media.MediaMetadataRetriever] does not trigger dozens
 * of small SMB round-trips per audio file while parsing tags and embedded cover art.
 */
class SmbMediaDataSource(
  private val smbFile: File,
  private val fileSize: Long,
) : MediaDataSource() {

  private val readAheadSize = 131_072 // 128 KB
  private val readAheadBuffer = ByteArray(readAheadSize)
  private var bufferStart = -1L
  private var bufferValidBytes = 0
  private val lock = Any()

  override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
    if (position < 0 || position >= fileSize) return -1
    if (size <= 0) return 0

    synchronized(lock) {
      val toRead = min(size.toLong(), fileSize - position).toInt()
      var totalRead = 0

      while (totalRead < toRead) {
        val currentPos = position + totalRead
        val remaining = toRead - totalRead

        // Serve from read-ahead buffer when cached
        if (
          bufferStart >= 0L &&
            currentPos >= bufferStart &&
            currentPos < bufferStart + bufferValidBytes
        ) {
          val offsetInBuf = (currentPos - bufferStart).toInt()
          val availableInBuf = bufferValidBytes - offsetInBuf
          val copyLen = min(remaining, availableInBuf)
          System.arraycopy(readAheadBuffer, offsetInBuf, buffer, offset + totalRead, copyLen)
          totalRead += copyLen
          continue
        }

        // For very large reads larger than readAheadSize, read directly into caller buffer
        if (remaining >= readAheadSize) {
          val chunkLen = min(readAheadSize, remaining)
          val temp = ByteArray(chunkLen)
          val read = smbFile.read(temp, currentPos)
          if (read <= 0) break
          System.arraycopy(temp, 0, buffer, offset + totalRead, read)
          totalRead += read
          if (read < chunkLen) break
        } else {
          // Refill read-ahead window at currentPos
          val fetchLen = min(readAheadSize.toLong(), fileSize - currentPos).toInt()
          val read = smbFile.read(readAheadBuffer, currentPos, 0, fetchLen)
          if (read <= 0) break
          bufferStart = currentPos
          bufferValidBytes = read
          val copyLen = min(remaining, read)
          System.arraycopy(readAheadBuffer, 0, buffer, offset + totalRead, copyLen)
          totalRead += copyLen
        }
      }

      return if (totalRead == 0) -1 else totalRead
    }
  }

  override fun getSize(): Long = fileSize

  override fun close() {
    synchronized(lock) {
      bufferStart = -1L
      bufferValidBytes = 0
      try {
        smbFile.close()
      } catch (_: Exception) {
      }
    }
  }
}
