package com.example.smb

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.example.data.PlaylistRepository
import com.example.data.SourceType
import com.example.data.TrackEntity
import com.example.lyrics.SmbLyricsExtractor
import com.example.source.LocalAndUsbRepository
import com.example.source.SourceConfig
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Collections
import java.util.EnumSet
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class SmbCredentials(
  val username: String = "",
  val password: String = "",
  val domain: String = "",
  val useGuest: Boolean = true,
)

data class SmbDirectoryItem(
  val name: String,
  val relativePath: String,
  val isDirectory: Boolean,
  val sizeBytes: Long = 0L,
  val isAudioFile: Boolean = false,
)

data class FolderScanTarget(
  val host: String,
  val displayName: String,
  val port: Int = 445,
  val shareName: String,
  val relativePath: String,
  val label: String,
  val sourceType: SourceType = SourceType.SMB,
  val sourceId: String = "",
  val fallbackHost: String = "",
  val isSingleFile: Boolean = false,
) {
  val folderKey: String
    get() =
      when (sourceType) {
        SourceType.SMB -> {
          val prefix = if (isSingleFile) "file:" else ""
          prefix + SmbRepository.buildFolderKey(host, port, shareName, relativePath)
        }
        SourceType.LOCAL, SourceType.USB -> {
          val prefix = if (isSingleFile) "file:" else ""
          prefix + LocalAndUsbRepository.buildLocalOrUsbFolderKey(
            sourceType,
            sourceId.ifBlank { host },
            relativePath,
          )
        }
      }
}

data class ScanProgress(
  val foldersVisited: Int = 0,
  val audioFilesFound: Int = 0,
  val currentFolder: String = "",
  val isFinalizing: Boolean = false,
)

data class DiffScanResult(
  val newCandidates: List<ScannedTrackCandidate> = emptyList(),
  val missingTrackIds: Set<Long> = emptySet(),
  val listedFolderKeys: Set<String> = emptySet(),
  val skippedDuplicateKeys: Set<String> = emptySet(),
  val confirmedManualExcludedKeys: Set<String> = emptySet(),
)

class SmbRepository(private val context: Context) {

  private data class ShareKey(val host: String, val port: Int, val shareName: String)

  private class PooledShare(
    val connection: Connection,
    val session: Session,
    val diskShare: DiskShare,
  ) {
    fun isHealthy(): Boolean =
      try {
        connection.isConnected && session.connection.isConnected && diskShare.isConnected
      } catch (_: Throwable) {
        false
      }

    fun closeQuietly() {
      try {
        diskShare.close()
      } catch (_: Throwable) {
      }
      try {
        session.close()
      } catch (_: Throwable) {
      }
      try {
        connection.close()
      } catch (_: Throwable) {
      }
    }
  }

  private val credentialsByHost = ConcurrentHashMap<String, SmbCredentials>()
  private val fallbackByHost = ConcurrentHashMap<String, String>()
  private val coverHashCache: MutableMap<String, String> =
    Collections.synchronizedMap(
      object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
          size > 2_000
      }
    )
  private val sharePoolLock = Any()
  private val sharePool = HashMap<ShareKey, PooledShare>()

  // soTimeout = 0 prevents SMBJ's PacketReader thread from throwing SocketTimeoutException
  // during idle/paused playback; request/connect timeout comes from central SourceConfig.
  private val smbjConfig: SmbConfig =
    SmbConfig.builder()
      .withTimeout(SourceConfig.SMB_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .withSoTimeout(0, TimeUnit.MILLISECONDS)
      .build()

  @Volatile private var sharedClient: SMBClient = SMBClient(smbjConfig)

  private val artworkDir: File by lazy {
    File(context.filesDir, "artwork").apply { mkdirs() }
  }

  private val lyricsDir: File by lazy {
    File(context.filesDir, "lyrics").apply { mkdirs() }
  }

  fun setCredentials(host: String, credentials: SmbCredentials) {
    credentialsByHost[host] = credentials
    fallbackByHost[host]?.takeIf { it.isNotBlank() }?.let { fb ->
      credentialsByHost[fb] = credentials
    }
    invalidateHost(host)
  }

  fun clearCredentials(host: String) {
    credentialsByHost.remove(host)
    fallbackByHost[host]?.takeIf { it.isNotBlank() }?.let { fb ->
      credentialsByHost.remove(fb)
      invalidateHost(fb)
    }
    invalidateHost(host)
  }

  fun registerHostFallback(primaryHost: String, fallbackHost: String) {
    val p = primaryHost.trim()
    val f = fallbackHost.trim()
    if (p.isNotEmpty() && f.isNotEmpty() && !p.equals(f, ignoreCase = true)) {
      fallbackByHost[p] = f
      // Share credentials across primary IP and fallback hostname
      credentialsByHost[p]?.let { credentialsByHost.putIfAbsent(f, it) }
      credentialsByHost[f]?.let { credentialsByHost.putIfAbsent(p, it) }
    }
  }

  fun getFallbackHost(host: String): String = fallbackByHost[host.trim()].orEmpty()

  fun getCredentials(host: String): SmbCredentials {
    credentialsByHost[host]?.let { return it }
    val fb = fallbackByHost[host]
    if (!fb.isNullOrBlank()) credentialsByHost[fb]?.let { return it }
    return SmbCredentials()
  }

  fun createClient(): SMBClient = SMBClient(smbjConfig)

  private fun getOrCreateClient(): SMBClient = sharedClient

  private fun connectWithFallback(
    client: SMBClient,
    primaryHost: String,
    fallbackHost: String,
    port: Int,
  ): Pair<Connection, String> {
    val effectiveFallback = fallbackHost.ifBlank { getFallbackHost(primaryHost) }
    val targets = ZeroConfigDiscovery.orderConnectionTargets(primaryHost, effectiveFallback)
    var lastError: Throwable? = null
    for (target in targets) {
      try {
        val conn = client.connect(target, port)
        return conn to target
      } catch (t: Throwable) {
        lastError = t
      }
    }
    throw lastError ?: java.io.IOException("Could not connect to $primaryHost:$port")
  }

  /**
   * Acquires a pooled, authenticated [DiskShare] for rapid track transitions and playback.
   * Re-establishes the connection transparently if the underlying socket has dropped.
   */
  fun acquireDiskShare(
    host: String,
    port: Int = 445,
    shareName: String,
    fallbackHost: String = "",
  ): DiskShare {
    if (fallbackHost.isNotBlank()) registerHostFallback(host, fallbackHost)
    val key = ShareKey(host, port, shareName)
    synchronized(sharePoolLock) {
      val existing = sharePool[key]
      if (existing != null && existing.isHealthy()) {
        return existing.diskShare
      }
      existing?.closeQuietly()
      sharePool.remove(key)

      val client = getOrCreateClient()
      val (connection, connectedHost) = connectWithFallback(client, host, fallbackHost, port)
      try {
        val session = authenticate(connection, host.ifBlank { connectedHost })
        val share =
          session.connectShare(shareName) as? DiskShare
            ?: run {
              session.close()
              connection.close()
              error("Share '$shareName' is not a disk share")
            }
        sharePool[key] = PooledShare(connection, session, share)
        return share
      } catch (e: Throwable) {
        try {
          connection.close()
        } catch (_: Throwable) {
        }
        throw e
      }
    }
  }

  fun invalidateShare(host: String, port: Int = 445, shareName: String) {
    val key = ShareKey(host, port, shareName)
    val removed = synchronized(sharePoolLock) { sharePool.remove(key) }
    removed?.closeQuietly()
  }

  fun invalidateHost(host: String) {
    val removed =
      synchronized(sharePoolLock) {
        val toClose = sharePool.entries.filter { it.key.host == host }
        toClose.mapNotNull { entry -> sharePool.remove(entry.key) }
      }
    removed.forEach { it.closeQuietly() }
  }

  fun authenticate(connection: Connection, host: String): Session {
    val creds = getCredentials(host)
    if (!creds.useGuest && creds.username.isNotBlank()) {
      return connection.authenticate(
        AuthenticationContext(creds.username, creds.password.toCharArray(), creds.domain)
      )
    }
    return try {
      connection.authenticate(AuthenticationContext.guest())
    } catch (_: Exception) {
      connection.authenticate(AuthenticationContext.anonymous())
    }
  }

  suspend fun listShares(
    host: String,
    port: Int = 445,
    fallbackHost: String = "",
  ): Result<List<String>> =
    withContext(Dispatchers.IO) {
      try {
        if (fallbackHost.isNotBlank()) registerHostFallback(host, fallbackHost)
        createClient().use { client ->
          val (connection, connectedHost) = connectWithFallback(client, host, fallbackHost, port)
          connection.use { conn ->
            authenticate(conn, host.ifBlank { connectedHost }).use { session ->
              val transport = SMBTransportFactories.SRVSVC.getTransport(session)
              val serverService = ServerService(transport)
              val shares =
                serverService.shares0
                  .mapNotNull { it.netName?.trim() }
                  .filter { name ->
                    name.isNotBlank() &&
                      !name.endsWith("$") &&
                      !name.equals("print$", ignoreCase = true)
                  }
                  .distinct()
                  .sortedBy { it.lowercase(Locale.ROOT) }
              Result.success(shares)
            }
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  suspend fun listDirectory(
    host: String,
    port: Int = 445,
    shareName: String,
    relativePath: String,
    fallbackHost: String = "",
  ): Result<List<SmbDirectoryItem>> =
    withContext(Dispatchers.IO) {
      try {
        val items =
          withPooledShareRetry(host, port, shareName, fallbackHost) { diskShare ->
            val normalizedPath = normalizeSmbPath(relativePath)
            diskShare.list(normalizedPath)
              .asSequence()
              .filter { it.fileName != "." && it.fileName != ".." }
              .map { info ->
                val isDir =
                  (info.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                val childPath =
                  if (normalizedPath.isEmpty()) info.fileName
                  else "$normalizedPath\\${info.fileName}"
                SmbDirectoryItem(
                  name = info.fileName,
                  relativePath = childPath,
                  isDirectory = isDir,
                  sizeBytes = info.endOfFile,
                  isAudioFile = !isDir && isSupportedAudio(info.fileName),
                )
              }
              .filter { it.isDirectory || it.isAudioFile }
              .sortedWith(
                compareByDescending<SmbDirectoryItem> { it.isDirectory }
                  .thenBy { it.name.lowercase(Locale.ROOT) }
              )
              .toList()
          }
        Result.success(items)
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  private inline fun <T> withPooledShareRetry(
    host: String,
    port: Int,
    shareName: String,
    fallbackHost: String = "",
    block: (DiskShare) -> T,
  ): T {
    return try {
      block(acquireDiskShare(host, port, shareName, fallbackHost))
    } catch (_: Exception) {
      invalidateShare(host, port, shareName)
      block(acquireDiskShare(host, port, shareName, fallbackHost))
    }
  }

  suspend fun scanFolderRecursively(
    host: String,
    port: Int = 445,
    shareName: String,
    rootPath: String,
    onProgress: (ScanProgress) -> Unit,
  ): Result<DeduplicationResult> =
    scanFoldersRecursively(
      targets =
        listOf(
          FolderScanTarget(
            host = host,
            displayName = host,
            port = port,
            shareName = shareName,
            relativePath = rootPath,
            label = "$shareName/$rootPath",
          )
        ),
      onProgress = onProgress,
    )

  suspend fun scanFoldersRecursively(
    targets: List<FolderScanTarget>,
    onProgress: (ScanProgress) -> Unit,
  ): Result<DeduplicationResult> =
    withContext(Dispatchers.IO) {
      try {
        val candidates = Collections.synchronizedList(mutableListOf<ScannedTrackCandidate>())
        val scanSemaphore = Semaphore(permits = 4)
        var foldersVisited = 0
        val completedTracks = AtomicInteger(0)

        createClient().use { client ->
          val smbTargets = targets.filter { it.sourceType == SourceType.SMB }
          val byHostPort = smbTargets.groupBy { it.host to it.port }
          for ((hostPort, hostTargets) in byHostPort) {
            val (host, port) = hostPort
            val fallbackHost = hostTargets.firstNotNullOfOrNull { it.fallbackHost.takeIf { h -> h.isNotBlank() } }.orEmpty()
            if (fallbackHost.isNotBlank()) registerHostFallback(host, fallbackHost)
            val (conn, connectedHost) = connectWithFallback(client, host, fallbackHost, port)
            conn.use { connection ->
              authenticate(connection, host.ifBlank { connectedHost }).use { session ->
                val byShare = hostTargets.groupBy { it.shareName }
                for ((shareName, shareTargets) in byShare) {
                  val share =
                    session.connectShare(shareName) as? DiskShare
                      ?: error("Share '$shareName' is not a disk share")
                  share.use { diskShare ->
                    for (target in shareTargets) {
                      val folderKey = target.folderKey
                      if (target.isSingleFile) {
                        val normFile = normalizeSmbPath(target.relativePath)
                        val info =
                          try {
                            diskShare.getFileInformation(normFile).standardInformation
                          } catch (_: Exception) {
                            continue
                          }
                        val parentDir = normFile.substringBeforeLast('\\', "")
                        val stem = normFile.substringAfterLast('\\').substringBeforeLast('.')
                        val sidecarCandidate =
                          if (parentDir.isEmpty()) "$stem.lrc" else "$parentDir\\$stem.lrc"
                        val candidate =
                          extractTrackCandidate(
                            diskShare = diskShare,
                            host = host,
                            port = port,
                            shareName = shareName,
                            filePath = normFile,
                            sizeBytes = info.endOfFile,
                            folderFallbackArt = null,
                            sidecarLrcPath = sidecarCandidate,
                            sourceFolderKey = folderKey,
                            fallbackHost = target.fallbackHost,
                            isSingleFile = true,
                          )
                        candidates.add(candidate)
                        val totalNow = completedTracks.incrementAndGet()
                        onProgress(
                          ScanProgress(
                            foldersVisited = foldersVisited,
                            audioFilesFound = totalNow,
                            currentFolder = candidate.fileName,
                          )
                        )
                        continue
                      }

                      val queue = ArrayDeque<String>()
                      queue.add(normalizeSmbPath(target.relativePath))

                      while (queue.isNotEmpty()) {
                        currentCoroutineContext().ensureActive()
                        val currentDir = queue.removeFirst()
                        foldersVisited++
                        val displayDir =
                          currentDir.replace('\\', '/').ifBlank { shareName }
                        onProgress(
                          ScanProgress(
                            foldersVisited = foldersVisited,
                            audioFilesFound = completedTracks.get(),
                            currentFolder = displayDir,
                          )
                        )

                        val entries =
                          try {
                            diskShare.list(currentDir)
                          } catch (_: Exception) {
                            continue
                          }

                        val subdirs = mutableListOf<String>()
                        val audioEntries = mutableListOf<Pair<String, Long>>()
                        val lrcByStem = HashMap<String, String>()
                        var folderCoverPath: String? = null

                        for (entry in entries) {
                          val name = entry.fileName
                          if (name == "." || name == "..") continue
                          val isDir =
                            (entry.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                          val childPath =
                            if (currentDir.isEmpty()) name else "$currentDir\\$name"
                          if (isDir) {
                            subdirs.add(childPath)
                          } else if (isSupportedAudio(name)) {
                            audioEntries.add(childPath to entry.endOfFile)
                          } else if (name.lowercase(Locale.ROOT).endsWith(".lrc")) {
                            val stem = name.substringBeforeLast('.').lowercase(Locale.ROOT)
                            lrcByStem[stem] = childPath
                          } else if (folderCoverPath == null && isCoverImage(name)) {
                            folderCoverPath = childPath
                          }
                        }

                        subdirs.sortBy { it.lowercase(Locale.ROOT) }
                        queue.addAll(subdirs)

                        val cachedFolderArtPath =
                          if (folderCoverPath != null && audioEntries.isNotEmpty()) {
                            cacheFolderCover(diskShare, folderCoverPath)
                          } else {
                            null
                          }

                        if (audioEntries.isNotEmpty()) {
                          val folderCandidates =
                            coroutineScope {
                              audioEntries
                                .map { (filePath, sizeBytes) ->
                                  async(Dispatchers.IO) {
                                    scanSemaphore.withPermit {
                                      currentCoroutineContext().ensureActive()
                                      val audioName = filePath.substringAfterLast('\\')
                                      val stem = audioName.substringBeforeLast('.').lowercase(Locale.ROOT)
                                      val sidecarLrc = lrcByStem[stem]
                                      val candidate =
                                        extractTrackCandidate(
                                          diskShare = diskShare,
                                          host = host,
                                          port = port,
                                          shareName = shareName,
                                          filePath = filePath,
                                          sizeBytes = sizeBytes,
                                          folderFallbackArt = cachedFolderArtPath,
                                          sidecarLrcPath = sidecarLrc,
                                          sourceFolderKey = folderKey,
                                          fallbackHost = target.fallbackHost,
                                          isSingleFile = false,
                                        )
                                      val totalNow = completedTracks.incrementAndGet()
                                      if (totalNow % 8 == 0) {
                                        onProgress(
                                          ScanProgress(
                                            foldersVisited = foldersVisited,
                                            audioFilesFound = totalNow,
                                            currentFolder = displayDir,
                                          )
                                        )
                                      }
                                      candidate
                                    }
                                  }
                                }
                                .awaitAll()
                            }
                          candidates.addAll(folderCandidates)
                        }
                      }
                    }
                  }
                }
              }
            }
          }
        }

        onProgress(
          ScanProgress(
            foldersVisited = 0,
            audioFilesFound = candidates.size,
            currentFolder = "",
            isFinalizing = true,
          )
        )
        Result.success(TrackDeduplicator.deduplicate(candidates))
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  /**
   * Fast directory-listing diff scan for SMB targets:
   * - lists directories only (never re-opens already-indexed audio files)
   * - extracts metadata only for newly discovered files not in [existingTracks] or [excludedFileKeys]
   * - marks missing tracks ONLY under folders that were fully listed without network/timeout errors
   */
  suspend fun diffScanSmbTargets(
    targets: List<FolderScanTarget>,
    existingTracks: List<TrackEntity>,
    excludedFileKeys: Set<String>,
    maxConcurrency: Int = 2,
    legacyExcludedKeysToClassify: Set<String> = emptySet(),
    onProgress: (newFound: Int, missingFound: Int) -> Unit = { _, _ -> },
  ): DiffScanResult =
    withContext(Dispatchers.IO) {
      val smbTargets = targets.filter { it.sourceType == SourceType.SMB }
      if (smbTargets.isEmpty()) return@withContext DiffScanResult()

      val existingFileKeys = existingTracks.mapTo(HashSet()) { PlaylistRepository.buildTrackFileKey(it) }
      val knownDedupeKeys = existingTracks.mapTo(HashSet()) { TrackDeduplicator.buildDedupeKey(it) }
      val skippedDuplicateKeys = HashSet<String>()
      val confirmedManualExcludedKeys = HashSet<String>()
      val newCandidates = mutableListOf<ScannedTrackCandidate>()
      val missingTrackIds = HashSet<Long>()
      val listedFolderKeys = HashSet<String>()
      val scanSemaphore = Semaphore(permits = maxConcurrency.coerceIn(1, 3))

      val existingByFolder = existingTracks.groupBy { it.sourceFolderKey }

      createClient().use { client ->
        val byHostPort = smbTargets.groupBy { it.host to it.port }
        for ((hostPort, hostTargets) in byHostPort) {
          currentCoroutineContext().ensureActive()
          val (host, port) = hostPort
          val fallbackHost =
            hostTargets.firstNotNullOfOrNull { it.fallbackHost.takeIf { h -> h.isNotBlank() } }.orEmpty()
          if (fallbackHost.isNotBlank()) registerHostFallback(host, fallbackHost)

          val connPair =
            try {
              connectWithFallback(client, host, fallbackHost, port)
            } catch (ce: CancellationException) {
              throw ce
            } catch (_: Throwable) {
              continue
            }

          connPair.first.use { connection ->
            val session =
              try {
                authenticate(connection, host.ifBlank { connPair.second })
              } catch (ce: CancellationException) {
                throw ce
              } catch (_: Throwable) {
                return@use
              }

            session.use { authedSession ->
              val byShare = hostTargets.groupBy { it.shareName }
              for ((shareName, shareTargets) in byShare) {
                currentCoroutineContext().ensureActive()
                val diskShare =
                  try {
                    authedSession.connectShare(shareName) as? DiskShare
                  } catch (ce: CancellationException) {
                    throw ce
                  } catch (_: Throwable) {
                    null
                  } ?: continue

                diskShare.use { share ->
                  for (target in shareTargets) {
                    currentCoroutineContext().ensureActive()
                    val folderKey = target.folderKey
                    val sourceId = target.sourceId.ifBlank { "$host:$port".lowercase(Locale.ROOT) }

                    if (target.isSingleFile) {
                      val normFile = normalizeSmbPath(target.relativePath)
                      val fileKey =
                        PlaylistRepository.buildFileKey(
                          sourceType = SourceType.SMB,
                          sourceId = sourceId,
                          host = host,
                          port = port,
                          shareName = shareName,
                          relativePath = normFile,
                        )
                      try {
                        val info = share.getFileInformation(normFile).standardInformation
                        listedFolderKeys.add(folderKey)
                        val needsLegacyClassify = fileKey in legacyExcludedKeysToClassify
                        if (fileKey !in existingFileKeys && (fileKey !in excludedFileKeys || needsLegacyClassify)) {
                          val parentDir = normFile.substringBeforeLast('\\', "")
                          val stem = normFile.substringAfterLast('\\').substringBeforeLast('.')
                          val sidecarCandidate =
                            if (parentDir.isEmpty()) "$stem.lrc" else "$parentDir\\$stem.lrc"
                          val candidate =
                            extractTrackCandidate(
                              diskShare = share,
                              host = host,
                              port = port,
                              shareName = shareName,
                              filePath = normFile,
                              sizeBytes = info.endOfFile,
                              folderFallbackArt = null,
                              sidecarLrcPath = sidecarCandidate,
                              sourceFolderKey = folderKey,
                              fallbackHost = target.fallbackHost,
                              isSingleFile = true,
                            )
                          val dedupeKey = TrackDeduplicator.buildDedupeKey(candidate)
                          if (needsLegacyClassify) {
                            if (dedupeKey in knownDedupeKeys) {
                              skippedDuplicateKeys.add(fileKey)
                            } else {
                              confirmedManualExcludedKeys.add(fileKey)
                            }
                          } else if (dedupeKey in knownDedupeKeys) {
                            skippedDuplicateKeys.add(fileKey)
                          } else {
                            knownDedupeKeys.add(dedupeKey)
                            newCandidates.add(candidate)
                            onProgress(newCandidates.size, missingTrackIds.size)
                          }
                        }
                      } catch (ce: CancellationException) {
                        throw ce
                      } catch (t: Throwable) {
                        if (isSmbNotFound(t)) {
                          listedFolderKeys.add(folderKey)
                          existingByFolder[folderKey]?.forEach { missingTrackIds.add(it.id) }
                          onProgress(newCandidates.size, missingTrackIds.size)
                        }
                      }
                      continue
                    }

                    val seenFileKeys = HashSet<String>()
                    val queue = ArrayDeque<String>()
                    queue.add(normalizeSmbPath(target.relativePath))
                    var rootListed = false
                    var fullyListed = true

                    while (queue.isNotEmpty()) {
                      currentCoroutineContext().ensureActive()
                      val currentDir = queue.removeFirst()
                      val entries =
                        try {
                          share.list(currentDir).also {
                            if (currentDir == normalizeSmbPath(target.relativePath)) {
                              rootListed = true
                            }
                          }
                        } catch (ce: CancellationException) {
                          throw ce
                        } catch (t: Throwable) {
                          if (!isSmbNotFound(t)) {
                            fullyListed = false
                          }
                          continue
                        }

                      val subdirs = mutableListOf<String>()
                      val newAudioEntries = mutableListOf<Pair<String, Long>>()
                      val lrcByStem = HashMap<String, String>()
                      var folderCoverPath: String? = null

                      for (entry in entries) {
                        val name = entry.fileName
                        if (name == "." || name == "..") continue
                        val isDir =
                          (entry.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                        val childPath = if (currentDir.isEmpty()) name else "$currentDir\\$name"
                        if (isDir) {
                          subdirs.add(childPath)
                        } else if (isSupportedAudio(name)) {
                          val fileKey =
                            PlaylistRepository.buildFileKey(
                              sourceType = SourceType.SMB,
                              sourceId = sourceId,
                              host = host,
                              port = port,
                              shareName = shareName,
                              relativePath = childPath,
                            )
                          seenFileKeys.add(fileKey)
                          if (
                            fileKey !in existingFileKeys &&
                              (fileKey !in excludedFileKeys || fileKey in legacyExcludedKeysToClassify)
                          ) {
                            newAudioEntries.add(childPath to entry.endOfFile)
                          }
                        } else if (name.lowercase(Locale.ROOT).endsWith(".lrc")) {
                          lrcByStem[name.substringBeforeLast('.').lowercase(Locale.ROOT)] = childPath
                        } else if (folderCoverPath == null && isCoverImage(name)) {
                          folderCoverPath = childPath
                        }
                      }

                      subdirs.sortBy { it.lowercase(Locale.ROOT) }
                      queue.addAll(subdirs)

                      if (newAudioEntries.isNotEmpty()) {
                        val cachedFolderArtPath =
                          folderCoverPath?.let { cacheFolderCover(share, it) }
                        val folderCandidates =
                          coroutineScope {
                            newAudioEntries
                              .map { (filePath, sizeBytes) ->
                                async(Dispatchers.IO) {
                                  scanSemaphore.withPermit {
                                    currentCoroutineContext().ensureActive()
                                    val audioName = filePath.substringAfterLast('\\')
                                    val stem =
                                      audioName.substringBeforeLast('.').lowercase(Locale.ROOT)
                                    extractTrackCandidate(
                                      diskShare = share,
                                      host = host,
                                      port = port,
                                      shareName = shareName,
                                      filePath = filePath,
                                      sizeBytes = sizeBytes,
                                      folderFallbackArt = cachedFolderArtPath,
                                      sidecarLrcPath = lrcByStem[stem],
                                      sourceFolderKey = folderKey,
                                      fallbackHost = target.fallbackHost,
                                      isSingleFile = false,
                                    )
                                  }
                                }
                              }
                              .awaitAll()
                          }
                        for (candidate in folderCandidates) {
                          val fileKey = PlaylistRepository.buildTrackFileKey(candidate)
                          val dedupeKey = TrackDeduplicator.buildDedupeKey(candidate)
                          if (fileKey in legacyExcludedKeysToClassify) {
                            if (dedupeKey in knownDedupeKeys) {
                              skippedDuplicateKeys.add(fileKey)
                            } else {
                              confirmedManualExcludedKeys.add(fileKey)
                            }
                          } else if (dedupeKey in knownDedupeKeys) {
                            skippedDuplicateKeys.add(fileKey)
                          } else {
                            knownDedupeKeys.add(dedupeKey)
                            newCandidates.add(candidate)
                          }
                        }
                        onProgress(newCandidates.size, missingTrackIds.size)
                      }
                    }

                    if (rootListed && fullyListed) {
                      listedFolderKeys.add(folderKey)
                      val prevMissing = missingTrackIds.size
                      existingByFolder[folderKey]?.forEach { track ->
                        if (PlaylistRepository.buildTrackFileKey(track) !in seenFileKeys) {
                          missingTrackIds.add(track.id)
                        }
                      }
                      if (missingTrackIds.size != prevMissing) {
                        onProgress(newCandidates.size, missingTrackIds.size)
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }

      DiffScanResult(
        newCandidates = newCandidates,
        missingTrackIds = missingTrackIds,
        listedFolderKeys = listedFolderKeys,
        skippedDuplicateKeys = skippedDuplicateKeys,
        confirmedManualExcludedKeys = confirmedManualExcludedKeys,
      )
    }

  /**
   * Probes all SMB tracks in a playlist for explicit pruning:
   * - if a host/share is offline, refuses auth, or times out -> ALL tracks on it are marked removable
   * - if a share responds -> lists each parent folder once and marks missing files or errored folders
   */
  suspend fun findOfflineOrMissingSmbTrackIds(
    tracks: List<TrackEntity>,
    onProgress: (checked: Int, total: Int, offlineFound: Int) -> Unit = { _, _, _ -> },
  ): Set<Long> =
    withContext(Dispatchers.IO) {
      val smbTracks = tracks.filter { it.parsedSourceType == SourceType.SMB }
      if (smbTracks.isEmpty()) return@withContext emptySet()

      val total = smbTracks.size
      var checked = 0
      val offlineIds = HashSet<Long>()
      createClient().use { client ->
        val byHostPort = smbTracks.groupBy { it.host to it.port }
        for ((hostPort, hostTracks) in byHostPort) {
          currentCoroutineContext().ensureActive()
          val (host, port) = hostPort
          val fallbackHost =
            hostTracks.firstNotNullOfOrNull { it.fallbackHost.takeIf { h -> h.isNotBlank() } }.orEmpty()
          if (fallbackHost.isNotBlank()) registerHostFallback(host, fallbackHost)

          val connPair =
            try {
              connectWithFallback(client, host, fallbackHost, port)
            } catch (ce: CancellationException) {
              throw ce
            } catch (_: Throwable) {
              hostTracks.forEach { offlineIds.add(it.id) }
              checked += hostTracks.size
              onProgress(checked, total, offlineIds.size)
              continue
            }

          connPair.first.use { connection ->
            val session =
              try {
                authenticate(connection, host.ifBlank { connPair.second })
              } catch (ce: CancellationException) {
                throw ce
              } catch (_: Throwable) {
                hostTracks.forEach { offlineIds.add(it.id) }
                checked += hostTracks.size
                onProgress(checked, total, offlineIds.size)
                return@use
              }

            session.use { authedSession ->
              val byShare = hostTracks.groupBy { it.shareName }
              for ((shareName, shareTracks) in byShare) {
                currentCoroutineContext().ensureActive()
                val diskShare =
                  try {
                    authedSession.connectShare(shareName) as? DiskShare
                  } catch (ce: CancellationException) {
                    throw ce
                  } catch (_: Throwable) {
                    null
                  }
                if (diskShare == null) {
                  shareTracks.forEach { offlineIds.add(it.id) }
                  checked += shareTracks.size
                  onProgress(checked, total, offlineIds.size)
                  continue
                }

                diskShare.use { share ->
                  val byParentDir =
                    shareTracks.groupBy {
                      normalizeSmbPath(it.relativePath).substringBeforeLast('\\', "")
                    }
                  for ((parentDir, dirTracks) in byParentDir) {
                    currentCoroutineContext().ensureActive()
                    val namesInDir =
                      try {
                        share.list(parentDir)
                          .asSequence()
                          .filter { it.fileName != "." && it.fileName != ".." }
                          .map { it.fileName.lowercase(Locale.ROOT) }
                          .toHashSet()
                      } catch (ce: CancellationException) {
                        throw ce
                      } catch (_: Throwable) {
                        null
                      }
                    if (namesInDir == null) {
                      dirTracks.forEach { offlineIds.add(it.id) }
                    } else {
                      for (track in dirTracks) {
                        val fileName =
                          normalizeSmbPath(track.relativePath).substringAfterLast('\\')
                            .ifBlank { track.fileName }
                            .lowercase(Locale.ROOT)
                        if (fileName !in namesInDir) {
                          offlineIds.add(track.id)
                        }
                      }
                    }
                    checked += dirTracks.size
                    onProgress(checked, total, offlineIds.size)
                  }
                }
              }
            }
          }
        }
      }
      offlineIds
    }

  private fun isSmbNotFound(t: Throwable): Boolean {
    val msg = t.message.orEmpty()
    return msg.contains("STATUS_OBJECT_NAME_NOT_FOUND", ignoreCase = true) ||
      msg.contains("STATUS_OBJECT_PATH_NOT_FOUND", ignoreCase = true) ||
      msg.contains("STATUS_NO_SUCH_FILE", ignoreCase = true)
  }

  private fun extractTrackCandidate(
    diskShare: DiskShare,
    host: String,
    port: Int,
    shareName: String,
    filePath: String,
    sizeBytes: Long,
    folderFallbackArt: String?,
    sidecarLrcPath: String?,
    sourceFolderKey: String,
    fallbackHost: String = "",
    isSingleFile: Boolean = false,
  ): ScannedTrackCandidate {
    val fileName = filePath.substringAfterLast('\\')
    val parentFolder = filePath.substringBeforeLast('\\', "").substringAfterLast('\\')

    var rawTitle: String? = null
    var rawArtist: String? = null
    var rawAlbum: String? = null
    var durationMs = 0L
    var embeddedArtPath: String? = null
    var savedLyricsPath: String? = null

    if (sidecarLrcPath != null) {
      savedLyricsPath = cacheSmbTextLyrics(diskShare, host, shareName, filePath, sidecarLrcPath)
    }

    val retriever = MediaMetadataRetriever()
    try {
      val smbFile =
        diskShare.openFile(
          filePath,
          EnumSet.of(AccessMask.GENERIC_READ),
          null,
          SMB2ShareAccess.ALL,
          SMB2CreateDisposition.FILE_OPEN,
          null,
        )
      SmbMediaDataSource(smbFile, sizeBytes).use { dataSource ->
        retriever.setDataSource(dataSource)
        rawTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()
        rawArtist =
          (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
              ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))
            ?.trim()
        rawAlbum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()
        durationMs =
          retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            ?: 0L
        val pic = retriever.embeddedPicture
        if (pic != null && pic.isNotEmpty()) {
          val artKey =
            if (!rawAlbum.isNullOrBlank() && !rawArtist.isNullOrBlank()) {
              "album:${rawArtist.lowercase()}|${rawAlbum.lowercase()}"
            } else {
              "track:$host/$shareName/$filePath"
            }
          embeddedArtPath = saveCompressedArtwork(artKey, pic)
        }
        if (savedLyricsPath == null) {
          val embeddedLyrics = SmbLyricsExtractor.extractEmbeddedLyrics(dataSource, fileName)
          if (!embeddedLyrics.isNullOrBlank()) {
            savedLyricsPath = saveLyricsText("track:$host/$shareName/$filePath", embeddedLyrics)
          }
        }
      }
    } catch (_: Exception) {
    } finally {
      try {
        retriever.release()
      } catch (_: Exception) {
      }
    }

    val hasTagTitle = !rawTitle.isNullOrBlank()
    val hasTagArtist = !rawArtist.isNullOrBlank()
    val finalTitle =
      if (hasTagTitle) rawTitle!! else TrackDeduplicator.cleanTitleFromFilename(fileName)
    val finalArtist = if (hasTagArtist) rawArtist!! else "Unknown Artist"
    val finalAlbum =
      if (!rawAlbum.isNullOrBlank()) rawAlbum!!
      else parentFolder.ifBlank { shareName }

    return ScannedTrackCandidate(
      smbUri = buildSmbUri(host, port, shareName, filePath),
      host = host,
      port = port,
      shareName = shareName,
      relativePath = filePath,
      fileName = fileName,
      title = finalTitle,
      artist = finalArtist,
      album = finalAlbum,
      hasTagTitle = hasTagTitle,
      hasTagArtist = hasTagArtist,
      durationMs = durationMs,
      fileSizeBytes = sizeBytes,
      artworkPath = embeddedArtPath ?: folderFallbackArt,
      sourceFolderKey = sourceFolderKey,
      lyricsPath = savedLyricsPath,
      sourceType = SourceType.SMB,
      sourceId = "$host:$port".lowercase(Locale.ROOT),
      fallbackHost = fallbackHost,
      isSingleFile = isSingleFile,
    )
  }

  /**
   * Lazily checks for sidecar .lrc or embedded lyrics when playing an already-scanned track
   * whose [TrackEntity.lyricsPath] is not yet populated.
   */
  suspend fun fetchLyricsForTrack(track: TrackEntity): String? =
    withContext(Dispatchers.IO) {
      if (track.parsedSourceType != SourceType.SMB) return@withContext null
      val cacheKey = "track:${track.host}/${track.shareName}/${track.relativePath}"
      val existingFile = File(lyricsDir, "${sha256(cacheKey)}.lrc")
      if (existingFile.exists() && existingFile.length() > 0L) {
        return@withContext existingFile.absolutePath
      }

      try {
        withPooledShareRetry(track.host, track.port, track.shareName, track.fallbackHost) { diskShare ->
          // 1. Check sidecar .lrc file next to the audio file
          val dotIdx = track.relativePath.lastIndexOf('.')
          if (dotIdx > 0) {
            val lrcCandidate = track.relativePath.substring(0, dotIdx) + ".lrc"
            val sidecarSaved =
              cacheSmbTextLyrics(
                diskShare = diskShare,
                host = track.host,
                shareName = track.shareName,
                audioRelativePath = track.relativePath,
                lrcPath = lrcCandidate,
              )
            if (sidecarSaved != null) return@withPooledShareRetry sidecarSaved
          }

          // 2. Check embedded tags (FLAC / ID3v2 USLT+SYLT / OGG / M4A)
          val smbFile =
            diskShare.openFile(
              track.relativePath,
              EnumSet.of(AccessMask.GENERIC_READ),
              null,
              SMB2ShareAccess.ALL,
              SMB2CreateDisposition.FILE_OPEN,
              null,
            )
          val size = smbFile.fileInformation.standardInformation.endOfFile
          SmbMediaDataSource(smbFile, size).use { ds ->
            val text = SmbLyricsExtractor.extractEmbeddedLyrics(ds, track.fileName)
            if (!text.isNullOrBlank()) {
              return@withPooledShareRetry saveLyricsText(cacheKey, text)
            }
          }
          null
        }
      } catch (_: Throwable) {
        null
      }
    }

  private fun cacheSmbTextLyrics(
    diskShare: DiskShare,
    host: String,
    shareName: String,
    audioRelativePath: String,
    lrcPath: String,
  ): String? {
    val cacheKey = "track:$host/$shareName/$audioRelativePath"
    val targetFile = File(lyricsDir, "${sha256(cacheKey)}.lrc")
    if (targetFile.exists() && targetFile.length() > 0L) return targetFile.absolutePath

    return try {
      diskShare.openFile(
        lrcPath,
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        SMB2ShareAccess.ALL,
        SMB2CreateDisposition.FILE_OPEN,
        null,
      ).use { smbFile ->
        val size = smbFile.fileInformation.standardInformation.endOfFile
        if (size <= 0 || size > 512_000) return null
        val bytes = ByteArray(size.toInt())
        var readTotal = 0
        while (readTotal < bytes.size) {
          val chunkLen = minOf(65536, bytes.size - readTotal)
          val read = smbFile.read(bytes, readTotal.toLong(), 0, chunkLen)
          if (read <= 0) break
          readTotal += read
        }
        val text = decodeTextAuto(bytes, readTotal)
        if (text.isBlank()) null else saveLyricsText(cacheKey, text)
      }
    } catch (_: Throwable) {
      null
    }
  }

  private fun decodeTextAuto(bytes: ByteArray, length: Int): String {
    if (length >= 2) {
      val b0 = bytes[0].toInt() and 0xFF
      val b1 = bytes[1].toInt() and 0xFF
      if (b0 == 0xFF && b1 == 0xFE) {
        return String(bytes, 2, length - 2, StandardCharsets.UTF_16LE)
      }
      if (b0 == 0xFE && b1 == 0xFF) {
        return String(bytes, 2, length - 2, StandardCharsets.UTF_16BE)
      }
    }
    if (length >= 3 &&
      (bytes[0].toInt() and 0xFF) == 0xEF &&
      (bytes[1].toInt() and 0xFF) == 0xBB &&
      (bytes[2].toInt() and 0xFF) == 0xBF
    ) {
      return String(bytes, 3, length - 3, StandardCharsets.UTF_8)
    }
    return String(bytes, 0, length, StandardCharsets.UTF_8)
  }

  private fun saveLyricsText(cacheKey: String, text: String): String? {
    val targetFile = File(lyricsDir, "${sha256(cacheKey)}.lrc")
    return try {
      targetFile.writeText(text, StandardCharsets.UTF_8)
      targetFile.absolutePath
    } catch (_: Throwable) {
      null
    }
  }

  private fun cacheFolderCover(diskShare: DiskShare, coverPath: String): String? {
    val key = "folder:${diskShare.smbPath}|$coverPath"
    val targetFile = File(artworkDir, "${sha256(key)}.jpg")
    if (targetFile.exists()) return targetFile.absolutePath

    return try {
      diskShare.openFile(
        coverPath,
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        SMB2ShareAccess.ALL,
        SMB2CreateDisposition.FILE_OPEN,
        null,
      ).use { smbFile ->
        val size = smbFile.fileInformation.standardInformation.endOfFile
        if (size <= 0 || size > 8_000_000) return null
        val bytes = ByteArray(size.toInt())
        var readTotal = 0
        while (readTotal < bytes.size) {
          val chunk = ByteArray(minOf(65536, bytes.size - readTotal))
          val read = smbFile.read(chunk, readTotal.toLong())
          if (read <= 0) break
          System.arraycopy(chunk, 0, bytes, readTotal, read)
          readTotal += read
        }
        saveCompressedArtwork(key, bytes)
      }
    } catch (_: Exception) {
      null
    }
  }

  private fun saveCompressedArtwork(cacheKey: String, rawBytes: ByteArray): String? {
    val crc = CRC32().apply { update(rawBytes) }.value
    val contentSig = "${rawBytes.size}:$crc"
    coverHashCache[contentSig]?.let { cachedPath ->
      if (File(cachedPath).exists()) return cachedPath
    }

    val targetFile = File(artworkDir, "${sha256(cacheKey)}.jpg")
    if (targetFile.exists()) {
      coverHashCache[contentSig] = targetFile.absolutePath
      return targetFile.absolutePath
    }

    return try {
      val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
      val maxDim = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
      var sampleSize = 1
      while (maxDim / sampleSize > 720) {
        sampleSize *= 2
      }
      val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
      val bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
        ?: return null
      val outStream = ByteArrayOutputStream()
      bitmap.compress(Bitmap.CompressFormat.JPEG, 86, outStream)
      bitmap.recycle()

      val tempFile = File(artworkDir, "${targetFile.name}.${Thread.currentThread().id}.tmp")
      FileOutputStream(tempFile).use { fos ->
        fos.write(outStream.toByteArray())
      }
      if (!targetFile.exists()) {
        tempFile.renameTo(targetFile)
      } else {
        tempFile.delete()
      }
      val resolvedPath = targetFile.absolutePath
      coverHashCache[contentSig] = resolvedPath
      resolvedPath
    } catch (_: Exception) {
      null
    }
  }

  private fun sha256(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
    return digest.joinToString("") { "%02x".format(it) }.take(24)
  }

  companion object {
    private val AUDIO_EXTENSIONS =
      setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "wma", "alac", "aiff", "ape", "wv")

    private val COVER_FILENAMES =
      setOf("cover.jpg", "cover.png", "folder.jpg", "folder.png", "front.jpg", "front.png", "album.jpg", "albumart.jpg")

    fun isSupportedAudio(fileName: String): Boolean {
      val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
      return ext in AUDIO_EXTENSIONS
    }

    fun isCoverImage(fileName: String): Boolean =
      fileName.lowercase(Locale.ROOT) in COVER_FILENAMES

    fun normalizeSmbPath(path: String): String =
      path.replace('/', '\\').trim('\\')

    fun buildFolderKey(host: String, port: Int, shareName: String, relativePath: String): String {
      val norm = normalizeSmbPath(relativePath)
      return "$host:$port/$shareName/$norm"
    }

    fun isSmbAuthFailure(error: Throwable?): Boolean {
      var current = error
      val visited = HashSet<Throwable>()
      while (current != null && visited.add(current)) {
        if (current is SMBApiException) {
          when (current.status) {
            NtStatus.STATUS_LOGON_FAILURE,
            NtStatus.STATUS_ACCESS_DENIED,
            NtStatus.STATUS_ACCOUNT_DISABLED,
            NtStatus.STATUS_PASSWORD_EXPIRED,
            NtStatus.STATUS_LOGON_TYPE_NOT_GRANTED -> return true
            else -> Unit
          }
          when (current.statusCode) {
            0xC000006AL, // STATUS_WRONG_PASSWORD
            0xC000006EL, // STATUS_ACCOUNT_RESTRICTION
            0xC000006FL, // STATUS_INVALID_LOGON_HOURS
            0xC0000070L, // STATUS_INVALID_WORKSTATION
            0xC0000224L, // STATUS_PASSWORD_MUST_CHANGE
            0xC0000413L -> return true // STATUS_AUTHENTICATION_FIREWALL_FAILED
          }
        }
        val msg = current.message.orEmpty().lowercase(Locale.ROOT)
        if (
          msg.contains("status_logon_failure") ||
            msg.contains("status_access_denied") ||
            msg.contains("status_wrong_password") ||
            msg.contains("authentication failed") ||
            msg.contains("logon failure") ||
            msg.contains("access denied")
        ) {
          return true
        }
        current = current.cause
      }
      return false
    }

    fun buildSmbUri(host: String, port: Int, shareName: String, relativePath: String): String {
      val cleanPath = relativePath.replace('\\', '/').trimStart('/')
      val segments = cleanPath.split('/').filter { it.isNotEmpty() }
      return Uri.Builder()
        .scheme("smb")
        .encodedAuthority("$host:$port")
        .appendPath(shareName)
        .apply { segments.forEach { appendPath(it) } }
        .build()
        .toString()
    }
  }
}
