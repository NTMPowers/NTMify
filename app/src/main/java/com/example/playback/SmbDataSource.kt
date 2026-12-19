package com.example.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import com.example.smb.SmbRepository
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.share.File
import java.io.IOException
import java.util.EnumSet
import kotlin.math.min

/**
 * Media3 [DataSource] streaming from a pooled SMB2 [com.hierynomus.smbj.share.DiskShare]
 * with a 256 KB sequential read-ahead buffer for near-instant track starts and transparent
 * socket reconnection across long-running sessions.
 */
@OptIn(UnstableApi::class)
class SmbDataSource(private val smbRepository: SmbRepository) : BaseDataSource(/* isNetwork = */ true) {

  private var uri: Uri? = null
  private var currentHost: String? = null
  private var currentFallbackHost: String = ""
  private var currentPort: Int = 445
  private var currentShareName: String? = null
  private var currentRelativePath: String? = null
  private var smbFile: File? = null

  private var totalFileSize: Long = 0L
  private var readPosition: Long = 0L
  private var bytesRemaining: Long = 0L
  private var opened: Boolean = false

  // 256 KB read-ahead buffer eliminates round-trips during track header/seek probing
  private val readAheadCapacity = 262_144
  private val readAheadBuffer = ByteArray(readAheadCapacity)
  private var cacheStart = -1L
  private var cacheValidBytes = 0

  override fun open(dataSpec: DataSpec): Long {
    uri = dataSpec.uri
    val parsedUri = dataSpec.uri
    val host = parsedUri.host ?: throw IOException("Missing SMB host in URI: $parsedUri")
    val port = if (parsedUri.port > 0) parsedUri.port else 445
    val segments = parsedUri.pathSegments
    if (segments.size < 2) {
      throw IOException("Invalid SMB URI path: $parsedUri")
    }
    val shareName = segments.first()
    val relativePath = segments.drop(1).joinToString("\\")
    val fallbackHost = parsedUri.getQueryParameter("fallback").orEmpty()

    currentHost = host
    currentFallbackHost = fallbackHost
    currentPort = port
    currentShareName = shareName
    currentRelativePath = relativePath
    cacheStart = -1L
    cacheValidBytes = 0

    transferInitializing(dataSpec)

    try {
      val file = openRemoteFileWithReconnect(host, fallbackHost, port, shareName, relativePath)
      smbFile = file

      val totalSize = file.fileInformation.standardInformation.endOfFile
      totalFileSize = totalSize
      if (dataSpec.position > totalSize) {
        throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
      }

      readPosition = dataSpec.position
      bytesRemaining =
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
          min(dataSpec.length, totalSize - dataSpec.position)
        } else {
          totalSize - dataSpec.position
        }

      opened = true
      transferStarted(dataSpec)
      return bytesRemaining
    } catch (e: DataSourceException) {
      close()
      throw e
    } catch (e: Throwable) {
      close()
      throw IOException("SMB open failed for $parsedUri: ${e.message}", e)
    }
  }

  private fun openRemoteFileWithReconnect(
    host: String,
    fallbackHost: String,
    port: Int,
    shareName: String,
    relativePath: String,
  ): File {
    return try {
      val share = smbRepository.acquireDiskShare(host, port, shareName, fallbackHost)
      share.openFile(
        relativePath,
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        SMB2ShareAccess.ALL,
        SMB2CreateDisposition.FILE_OPEN,
        null,
      )
    } catch (_: Throwable) {
      smbRepository.invalidateShare(host, port, shareName)
      val share = smbRepository.acquireDiskShare(host, port, shareName, fallbackHost)
      share.openFile(
        relativePath,
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        SMB2ShareAccess.ALL,
        SMB2CreateDisposition.FILE_OPEN,
        null,
      )
    }
  }

  override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
    if (length == 0) return 0
    if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

    var file = smbFile ?: return C.RESULT_END_OF_INPUT
    val maxToRead = min(length.toLong(), bytesRemaining).toInt()
    if (maxToRead <= 0) return C.RESULT_END_OF_INPUT

    // Serve from 256 KB read-ahead buffer whenever available
    if (
      cacheStart >= 0L &&
        readPosition >= cacheStart &&
        readPosition < cacheStart + cacheValidBytes
    ) {
      val offsetInCache = (readPosition - cacheStart).toInt()
      val available = cacheValidBytes - offsetInCache
      val copyLen = min(maxToRead, available)
      System.arraycopy(readAheadBuffer, offsetInCache, buffer, offset, copyLen)
      readPosition += copyLen
      bytesRemaining -= copyLen
      bytesTransferred(copyLen)
      return copyLen
    }

    // Refill read-ahead buffer (or read directly if larger than cache)
    return try {
      readWithReconnect(file, buffer, offset, maxToRead)
    } catch (e: IOException) {
      throw e
    } catch (t: Throwable) {
      throw IOException("SMB read error at offset $readPosition: ${t.message}", t)
    }
  }

  private fun readWithReconnect(
    initialFile: File,
    buffer: ByteArray,
    offset: Int,
    maxToRead: Int,
  ): Int {
    var file = initialFile
    for (attempt in 0..1) {
      try {
        if (maxToRead >= readAheadCapacity) {
          val directLen = min(maxToRead, 262_144)
          val bytesRead = file.read(buffer, readPosition, offset, directLen)
          if (bytesRead <= 0) return C.RESULT_END_OF_INPUT
          readPosition += bytesRead
          bytesRemaining -= bytesRead
          bytesTransferred(bytesRead)
          return bytesRead
        } else {
          val availableInFile = (totalFileSize - readPosition).coerceAtLeast(0L)
          val fetchLen = min(readAheadCapacity.toLong(), availableInFile).toInt()
          if (fetchLen <= 0) return C.RESULT_END_OF_INPUT
          val bytesRead = file.read(readAheadBuffer, readPosition, 0, fetchLen)
          if (bytesRead <= 0) return C.RESULT_END_OF_INPUT
          cacheStart = readPosition
          cacheValidBytes = bytesRead
          val copyLen = min(maxToRead, bytesRead)
          System.arraycopy(readAheadBuffer, 0, buffer, offset, copyLen)
          readPosition += copyLen
          bytesRemaining -= copyLen
          bytesTransferred(copyLen)
          return copyLen
        }
      } catch (err: Throwable) {
        if (attempt == 1) {
          throw IOException("SMB read failed at $readPosition: ${err.message}", err)
        }
        val host = currentHost
        val share = currentShareName
        val path = currentRelativePath
        if (host == null || share == null || path == null) {
          throw IOException("SMB read failed: ${err.message}", err)
        }
        try {
          file.close()
        } catch (_: Throwable) {
        }
        cacheStart = -1L
        cacheValidBytes = 0
        smbRepository.invalidateShare(host, currentPort, share)
        file = openRemoteFileWithReconnect(host, currentFallbackHost, currentPort, share, path)
        smbFile = file
      }
    }
    return C.RESULT_END_OF_INPUT
  }

  override fun getUri(): Uri? = uri

  override fun close() {
    uri = null
    currentHost = null
    currentShareName = null
    currentRelativePath = null
    cacheStart = -1L
    cacheValidBytes = 0
    try {
      smbFile?.close()
    } catch (_: Throwable) {
    }
    smbFile = null

    if (opened) {
      opened = false
      transferEnded()
    }
  }
}

@OptIn(UnstableApi::class)
class SchemeAwareSmbDataSourceFactory(
  context: Context,
  private val smbRepository: SmbRepository,
) : DataSource.Factory {

  private val defaultFactory = DefaultDataSource.Factory(context.applicationContext)

  override fun createDataSource(): DataSource {
    val fallback = defaultFactory.createDataSource()
    val smb = SmbDataSource(smbRepository)
    return object : DataSource {
      private var active: DataSource = fallback

      override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
        fallback.addTransferListener(transferListener)
        smb.addTransferListener(transferListener)
      }

      override fun open(dataSpec: DataSpec): Long {
        active = if (dataSpec.uri.scheme.equals("smb", ignoreCase = true)) smb else fallback
        return active.open(dataSpec)
      }

      override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active.read(buffer, offset, length)

      override fun getUri(): Uri? = active.uri

      override fun close() {
        active.close()
      }
    }
  }
}
