package com.example.source

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.example.data.PlaylistRepository
import com.example.data.SourceType
import com.example.data.TrackEntity
import com.example.lyrics.LyricsParser
import com.example.lyrics.LyricsSyncLevel
import com.example.lyrics.SmbLyricsExtractor
import com.example.smb.DeduplicationResult
import com.example.smb.DiffScanResult
import com.example.smb.FolderScanTarget
import com.example.smb.ScanProgress
import com.example.smb.ScannedTrackCandidate
import com.example.smb.SmbDirectoryItem
import com.example.smb.SmbRepository
import com.example.smb.TrackDeduplicator
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Collections
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class StorageVolumeInfo(
  /** Stable identifier that survives USB disconnect/reconnect (volume UUID or "primary"). */
  val sourceId: String,
  val label: String,
  val sourceType: SourceType,
  val isMounted: Boolean,
  /** Direct filesystem path when accessible on this Android version; may change across remounts. */
  val mountPath: String?,
  /** Persisted SAF tree URI granted by the user, if available. */
  val persistedTreeUri: String? = null,
)

/**
 * Unified local device storage & removable USB drive repository.
 *
 * Uses stable volume identifiers (Android [StorageVolume.uuid] or SAF volume IDs like `XXXX-XXXX`)
 * rather than transient mount paths so playlist entries reconnect automatically after USB
 * disconnect/reconnect cycles.
 */
class LocalAndUsbRepository(private val context: Context) {

  private val artworkDir: File by lazy {
    File(context.filesDir, "artwork").apply { mkdirs() }
  }

  private val coverHashCache: MutableMap<String, String> =
    Collections.synchronizedMap(
      object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
          size > 2_000
      }
    )

  /**
   * Lists internal storage and attached removable/USB storage volumes, combining
   * [StorageManager] entries with any persisted SAF tree permissions.
   */
  fun listStorageVolumes(): List<StorageVolumeInfo> {
    val resultById = linkedMapOf<String, StorageVolumeInfo>()
    val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager

    // 1. Persisted SAF tree grants (gives us reliable read access even on Android 11+ TV/Fire TV)
    val persistedTrees = getPersistedTreeUrisByVolumeId()

    // 2. Active Android StorageVolumes
    if (storageManager != null) {
      val volumes =
        try {
          storageManager.storageVolumes
        } catch (_: Throwable) {
          emptyList()
        }
      for (vol in volumes) {
        val isPrimary = vol.isPrimary
        val stableId =
          if (isPrimary) {
            "primary"
          } else {
            normalizeVolumeId(vol.uuid ?: extractUuidFromDescription(vol.getDescription(context)))
          }
        if (stableId.isBlank()) continue
        val isMounted = vol.state == Environment.MEDIA_MOUNTED || vol.state == Environment.MEDIA_MOUNTED_READ_ONLY
        val mountDir =
          try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
              vol.directory?.absolutePath
            } else if (isPrimary) {
              Environment.getExternalStorageDirectory().absolutePath
            } else {
              findLegacyMountPath(stableId)
            }
          } catch (_: Throwable) {
            null
          }
        val desc =
          try {
            vol.getDescription(context)?.takeIf { it.isNotBlank() }
          } catch (_: Throwable) {
            null
          }
        val label =
          when {
            isPrimary -> "Internal storage"
            desc != null -> desc
            else -> "USB drive ($stableId)"
          }
        val sourceType = if (isPrimary) SourceType.LOCAL else SourceType.USB
        resultById[stableId] =
          StorageVolumeInfo(
            sourceId = stableId,
            label = label,
            sourceType = sourceType,
            isMounted = isMounted,
            mountPath = mountDir,
            persistedTreeUri = persistedTrees[stableId],
          )
      }
    }

    // 3. Ensure primary local storage always appears
    if ("primary" !in resultById) {
      val primaryDir =
        try {
          Environment.getExternalStorageDirectory()?.absolutePath
        } catch (_: Throwable) {
          null
        }
      resultById["primary"] =
        StorageVolumeInfo(
          sourceId = "primary",
          label = "Internal storage",
          sourceType = SourceType.LOCAL,
          isMounted = primaryDir != null && File(primaryDir).exists(),
          mountPath = primaryDir,
          persistedTreeUri = persistedTrees["primary"],
        )
    }

    // 4. Include persisted SAF USB trees that aren't currently reported by StorageManager
    for ((volId, treeUri) in persistedTrees) {
      if (volId !in resultById) {
        resultById[volId] =
          StorageVolumeInfo(
            sourceId = volId,
            label = if (volId.equals("primary", ignoreCase = true)) "Internal storage" else "USB drive ($volId)",
            sourceType = if (volId.equals("primary", ignoreCase = true)) SourceType.LOCAL else SourceType.USB,
            isMounted = isSafUriAccessible(treeUri),
            mountPath = null,
            persistedTreeUri = treeUri,
          )
      }
    }

    return resultById.values.toList()
  }

  /**
   * Returns whether a stable volume [sourceId] (e.g. `"primary"` or `"ABCD-1234"`)
   * is currently mounted and readable.
   */
  fun isVolumeAvailable(sourceId: String, sampleUri: String? = null): Boolean {
    val normId = normalizeVolumeId(sourceId)
    val volumes = listStorageVolumes()
    val vol = volumes.firstOrNull { it.sourceId.equals(normId, ignoreCase = true) }
    if (vol != null && vol.isMounted) {
      if (!vol.mountPath.isNullOrBlank()) {
        val dir = File(vol.mountPath)
        if (dir.exists() && dir.canRead()) return true
      }
      if (!vol.persistedTreeUri.isNullOrBlank() && isSafUriAccessible(vol.persistedTreeUri)) {
        return true
      }
    }
    // Check if the specific file/content URI is directly readable
    if (!sampleUri.isNullOrBlank()) {
      return isTrackUriReadable(sampleUri, normId)
    }
    return false
  }

  /**
   * Resolves a track's playable [Uri] dynamically using its stable USB/local [sourceId]
   * so tracks survive USB remount path changes (e.g., `/storage/1234-5678` -> `/storage/NEW`).
   */
  fun resolvePlayableUri(track: TrackEntity): Uri? {
    return when (track.parsedSourceType) {
      SourceType.SMB -> Uri.parse(track.smbUri)
      SourceType.LOCAL, SourceType.USB -> {
        val rawUri = runCatching { Uri.parse(track.smbUri) }.getOrNull()
        // 1. If it's a content:// URI, verify it still resolves (or re-bind to current tree)
        if (rawUri != null && ContentResolver.SCHEME_CONTENT.equals(rawUri.scheme, ignoreCase = true)) {
          if (isContentUriReadable(rawUri)) return rawUri
          // Attempt to resolve via current mount path + relativePath if direct FS path is available
          val reResolved = resolveViaCurrentMount(track.sourceId, track.relativePath)
          if (reResolved != null) return reResolved
          return rawUri
        }
        // 2. If it's a file:// URI or path, prefer re-resolving via current stable volume mount
        val reResolved = resolveViaCurrentMount(track.sourceId, track.relativePath)
        if (reResolved != null) return reResolved
        if (rawUri != null && ContentResolver.SCHEME_FILE.equals(rawUri.scheme, ignoreCase = true)) {
          val f = rawUri.path?.let { File(it) }
          if (f != null && f.exists() && f.canRead()) return rawUri
        }
        rawUri
      }
    }
  }

  private fun resolveViaCurrentMount(sourceId: String, relativePath: String): Uri? {
    if (sourceId.isBlank()) return null
    val normRel = relativePath.replace('\\', '/').trimStart('/')
    if (normRel.isBlank() || normRel.contains(':')) return null
    val vol = listStorageVolumes().firstOrNull { it.sourceId.equals(sourceId, ignoreCase = true) }
    val mountPath = vol?.mountPath ?: return null
    val candidate = File(mountPath, normRel)
    return if (candidate.exists() && candidate.isFile && candidate.canRead()) {
      Uri.fromFile(candidate)
    } else {
      null
    }
  }

  fun takePersistableReadPermission(uri: Uri) {
    try {
      val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
      context.contentResolver.takePersistableUriPermission(uri, flags)
    } catch (_: Throwable) {
    }
  }

  /**
   * Lists directories and supported audio files inside a local or USB directory.
   * Uses direct [File] access when permitted, or falls back to the volume's persisted SAF tree.
   */
  suspend fun listDirectory(
    volume: StorageVolumeInfo,
    relativePath: String,
  ): Result<List<SmbDirectoryItem>> =
    withContext(Dispatchers.IO) {
      try {
        val cleanRel = relativePath.replace('\\', '/').trim('/')
        var directItems: List<SmbDirectoryItem>? = null
        // Try direct File listing first if mount path is readable
        if (!volume.mountPath.isNullOrBlank()) {
          val targetDir =
            if (cleanRel.isEmpty()) File(volume.mountPath)
            else File(volume.mountPath, cleanRel)
          val children = targetDir.listFiles()
          if (children != null) {
            directItems =
              children
                .asSequence()
                .filter { !it.name.startsWith(".") }
                .map { file ->
                  val isDir = file.isDirectory
                  val childRel =
                    if (cleanRel.isEmpty()) file.name else "$cleanRel/${file.name}"
                  SmbDirectoryItem(
                    name = file.name,
                    relativePath = childRel,
                    isDirectory = isDir,
                    sizeBytes = if (isDir) 0L else file.length(),
                    isAudioFile = !isDir && SmbRepository.isSupportedAudio(file.name),
                  )
                }
                .filter { it.isDirectory || it.isAudioFile }
                .sortedWith(
                  compareByDescending<SmbDirectoryItem> { it.isDirectory }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
                )
                .toList()
            if (directItems.any { it.isAudioFile }) {
              return@withContext Result.success(directItems)
            }
          }
        }

        // Supplement / fall back to persisted SAF tree URI (handles Android 11+ scoped storage)
        val treeUriStr = volume.persistedTreeUri
        if (!treeUriStr.isNullOrBlank()) {
          val treeUri = Uri.parse(treeUriStr)
          val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
          val relInTree =
            if (rootDocId != null) relativePathInsideTreeDocId(rootDocId, cleanRel) else cleanRel
          if (relInTree != null) {
            val docItems = runCatching { listSafDirectory(treeUri, relInTree, cleanRel) }.getOrNull()
            if (!docItems.isNullOrEmpty() && (directItems.isNullOrEmpty() || docItems.any { it.isAudioFile })) {
              return@withContext Result.success(docItems)
            }
          }
        }

        // Supplement / fall back to MediaStore for internal storage when audio permission is granted
        if (volume.sourceType == SourceType.LOCAL && hasAudioReadPermission()) {
          val mediaItems = listMediaStoreDirectory(cleanRel)
          if (mediaItems.isNotEmpty()) {
            val merged = LinkedHashMap<String, SmbDirectoryItem>()
            directItems?.forEach { merged[it.relativePath.lowercase(Locale.ROOT)] = it }
            mediaItems.forEach { merged.putIfAbsent(it.relativePath.lowercase(Locale.ROOT), it) }
            return@withContext Result.success(
              merged.values.sortedWith(
                compareByDescending<SmbDirectoryItem> { it.isDirectory }
                  .thenBy { it.name.lowercase(Locale.ROOT) }
              )
            )
          }
        }

        if (directItems != null) {
          return@withContext Result.success(directItems)
        }

        Result.failure(
          SecurityException(
            if (volume.sourceType == SourceType.USB) {
              "Grant access to this USB drive with \"Pick folder\" to browse its files."
            } else {
              "Grant audio permission or use \"Pick folder\" to browse device storage."
            }
          )
        )
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  private fun listSafDirectory(
    treeUri: Uri,
    relativePathInTree: String,
    volumeRelativeBase: String = relativePathInTree,
  ): List<SmbDirectoryItem> {
    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
    val targetDocId =
      if (relativePathInTree.isBlank()) rootDocId
      else resolveSafChildDocId(treeUri, rootDocId, relativePathInTree) ?: return emptyList()
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, targetDocId)
    val projection =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
      )
    val out = mutableListOf<SmbDirectoryItem>()
    context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
      val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
      val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
      val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
      while (cursor.moveToNext()) {
        val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: continue else continue
        if (name.startsWith(".")) continue
        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
        val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
        val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
        val childRel = if (volumeRelativeBase.isBlank()) name else "$volumeRelativeBase/$name"
        val isAudio = !isDir && (mime.startsWith("audio/") || SmbRepository.isSupportedAudio(name))
        if (isDir || isAudio) {
          out.add(
            SmbDirectoryItem(
              name = name,
              relativePath = childRel,
              isDirectory = isDir,
              sizeBytes = size,
              isAudioFile = isAudio,
            )
          )
        }
      }
    }
    return out.sortedWith(
      compareByDescending<SmbDirectoryItem> { it.isDirectory }
        .thenBy { it.name.lowercase(Locale.ROOT) }
    )
  }

  /**
   * Scans local/USB folder and single-file [FolderScanTarget]s recursively into deduplicated
   * [ScannedTrackCandidate]s carrying stable volume [sourceId]s.
   */
  suspend fun scanTargets(
    targets: List<FolderScanTarget>,
    onProgress: (ScanProgress) -> Unit,
  ): Result<DeduplicationResult> =
    withContext(Dispatchers.IO) {
      try {
        val candidates = mutableListOf<ScannedTrackCandidate>()
        var foldersVisited = 0
        val completedTracks = AtomicInteger(0)
        val volumes = listStorageVolumes()

        for (target in targets) {
          currentCoroutineContext().ensureActive()
          val vol = volumes.firstOrNull { it.sourceId.equals(target.sourceId, ignoreCase = true) }

          if (target.isSingleFile) {
            // Single audio file selected from local storage, USB drive, or SAF picker
            val candidate = scanSingleFileTarget(target, vol)
            if (candidate != null) {
              candidates.add(candidate)
              val count = completedTracks.incrementAndGet()
              onProgress(
                ScanProgress(
                  foldersVisited = foldersVisited,
                  audioFilesFound = count,
                  currentFolder = candidate.fileName,
                )
              )
            }
            continue
          }

          val beforeCount = candidates.size
          val cleanRel = target.relativePath.replace('\\', '/').trim('/')
          val explicitTreeUri = target.shareName.takeIf { it.startsWith("content://") }

          // 1. If the user explicitly granted a SAF tree for this target, honor it first
          // so Android 11+ scoped storage never hides files behind an empty File.listFiles().
          if (!explicitTreeUri.isNullOrBlank()) {
            val treeUri = Uri.parse(explicitTreeUri)
            foldersVisited =
              scanSafTreeRecursively(
                treeUri = treeUri,
                target = target,
                startRelativePath = "",
                candidates = candidates,
                foldersVisitedStart = foldersVisited,
                completedTracks = completedTracks,
                onProgress = onProgress,
              )
          }

          // 2. Try direct File traversal if no tracks found yet and mountPath is readable.
          if (candidates.size == beforeCount) {
            val mountPath = vol?.mountPath
            val rootFile =
              if (!mountPath.isNullOrBlank()) {
                if (cleanRel.isEmpty()) File(mountPath) else File(mountPath, cleanRel)
              } else null

            if (rootFile != null && rootFile.exists() && rootFile.canRead()) {
              val queue = ArrayDeque<File>()
              queue.add(rootFile)
              while (queue.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val dir = queue.removeFirst()
                foldersVisited++
                onProgress(
                  ScanProgress(
                    foldersVisited = foldersVisited,
                    audioFilesFound = completedTracks.get(),
                    currentFolder = dir.name.ifBlank { target.displayName },
                  )
                )
                val entries = dir.listFiles() ?: continue
                var coverFile: File? = null
                val audioFiles = mutableListOf<File>()
                val subdirs = mutableListOf<File>()
                for (entry in entries) {
                  val name = entry.name
                  if (name.startsWith(".")) continue
                  when {
                    entry.isDirectory -> subdirs.add(entry)
                    SmbRepository.isSupportedAudio(name) -> audioFiles.add(entry)
                    coverFile == null && SmbRepository.isCoverImage(name) -> coverFile = entry
                  }
                }
                subdirs.sortBy { it.name.lowercase(Locale.ROOT) }
                queue.addAll(subdirs)

                val folderArt = coverFile?.let { cacheLocalCover(it) }
                for (audio in audioFiles) {
                  currentCoroutineContext().ensureActive()
                  val relFromVol =
                    if (mountPath != null) {
                      audio.absolutePath.removePrefix(mountPath).trimStart('/')
                    } else {
                      audio.absolutePath
                    }
                  val cand =
                    extractFromLocalFile(
                      file = audio,
                      sourceType = target.sourceType,
                      sourceId = target.sourceId,
                      shareName = target.displayName,
                      relativePath = relFromVol,
                      sourceFolderKey = target.folderKey,
                      folderFallbackArt = folderArt,
                      isSingleFile = false,
                    )
                  candidates.add(cand)
                  val now = completedTracks.incrementAndGet()
                  if (now % 8 == 0) {
                    onProgress(
                      ScanProgress(
                        foldersVisited = foldersVisited,
                        audioFilesFound = now,
                        currentFolder = dir.name,
                      )
                    )
                  }
                }
              }
            }
          }

          // 3. Fall back to the volume's persisted SAF tree URI (if different from explicitTreeUri)
          if (candidates.size == beforeCount) {
            val volTreeUriStr = vol?.persistedTreeUri
            if (!volTreeUriStr.isNullOrBlank() && volTreeUriStr != explicitTreeUri) {
              val treeUri = Uri.parse(volTreeUriStr)
              val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
              val relInTree =
                if (rootDocId != null) relativePathInsideTreeDocId(rootDocId, cleanRel) else cleanRel
              if (relInTree != null) {
                foldersVisited =
                  scanSafTreeRecursively(
                    treeUri = treeUri,
                    target = target,
                    startRelativePath = relInTree,
                    candidates = candidates,
                    foldersVisitedStart = foldersVisited,
                    completedTracks = completedTracks,
                    onProgress = onProgress,
                  )
              }
            }
          }

          // 4. Fall back to MediaStore for internal storage when READ_MEDIA_AUDIO / READ_EXTERNAL_STORAGE
          // is granted (reliable across Android 10-16 regardless of scoped storage restrictions).
          if (candidates.size == beforeCount && target.sourceType == SourceType.LOCAL && hasAudioReadPermission()) {
            foldersVisited =
              scanMediaStoreRecursively(
                target = target,
                relativePath = cleanRel,
                candidates = candidates,
                foldersVisitedStart = foldersVisited,
                completedTracks = completedTracks,
                onProgress = onProgress,
              )
          }
        }

        onProgress(
          ScanProgress(
            foldersVisited = foldersVisited,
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
   * Fast diff scan for local & USB targets: only extracts tags/art for newly discovered files
   * and marks tracks missing only when their source folder actually listed cleanly.
   */
  suspend fun diffScanLocalTargets(
    targets: List<FolderScanTarget>,
    existingTracks: List<TrackEntity>,
    excludedFileKeys: Set<String>,
    legacyExcludedKeysToClassify: Set<String> = emptySet(),
    refreshExisting: Boolean = false,
    onProgress: (newFound: Int, missingFound: Int) -> Unit = { _, _ -> },
  ): DiffScanResult =
    withContext(Dispatchers.IO) {
      val localTargets = targets.filter { it.sourceType != SourceType.SMB }
      if (localTargets.isEmpty()) return@withContext DiffScanResult()
      if (refreshExisting) coverHashCache.clear()

      val existingFileKeys = existingTracks.mapTo(HashSet()) { PlaylistRepository.buildTrackFileKey(it) }
      val knownDedupeKeys = existingTracks.mapTo(HashSet()) { TrackDeduplicator.buildDedupeKey(it) }
      val skippedDuplicateKeys = HashSet<String>()
      val confirmedManualExcludedKeys = HashSet<String>()
      val existingByFolder = existingTracks.groupBy { it.sourceFolderKey }
      val newCandidates = mutableListOf<ScannedTrackCandidate>()
      val updatedCandidates = mutableListOf<ScannedTrackCandidate>()
      val missingTrackIds = HashSet<Long>()
      val listedFolderKeys = HashSet<String>()
      val volumes = listStorageVolumes()

      fun acceptCandidate(candidate: ScannedTrackCandidate) {
        val fileKey = PlaylistRepository.buildTrackFileKey(candidate)
        if (refreshExisting && fileKey in existingFileKeys) {
          updatedCandidates.add(candidate)
          return
        }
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
          onProgress(newCandidates.size, missingTrackIds.size)
        }
      }

      for (target in localTargets) {
        currentCoroutineContext().ensureActive()
        val vol = volumes.firstOrNull { it.sourceId.equals(target.sourceId, ignoreCase = true) }
        val folderKey = target.folderKey

        if (target.isSingleFile) {
          val candidate = scanSingleFileTarget(target, vol, forceOverwriteArtwork = refreshExisting)
          if (candidate != null) {
            listedFolderKeys.add(folderKey)
            val key = PlaylistRepository.buildTrackFileKey(candidate)
            if ((refreshExisting && key in existingFileKeys) ||
              (key !in existingFileKeys && (key !in excludedFileKeys || key in legacyExcludedKeysToClassify))
            ) {
              acceptCandidate(candidate)
            }
          } else if (vol?.isMounted == true || target.relativePath.startsWith("content://")) {
            listedFolderKeys.add(folderKey)
            existingByFolder[folderKey]?.forEach { missingTrackIds.add(it.id) }
            onProgress(newCandidates.size, missingTrackIds.size)
          }
          continue
        }

        val cleanRel = target.relativePath.replace('\\', '/').trim('/')
        val explicitTreeUri = target.shareName.takeIf { it.startsWith("content://") }
        val seenFileKeys = HashSet<String>()
        var didListCleanly = false

        // 1. Explicit SAF tree URI
        if (!explicitTreeUri.isNullOrBlank()) {
          val listed =
            diffScanSafTree(
              treeUri = Uri.parse(explicitTreeUri),
              target = target,
              startRelativePath = "",
              existingFileKeys = existingFileKeys,
              excludedFileKeys = excludedFileKeys,
              legacyExcludedKeysToClassify = legacyExcludedKeysToClassify,
              seenFileKeys = seenFileKeys,
              refreshExisting = refreshExisting,
              onCandidate = ::acceptCandidate,
            )
          if (listed) didListCleanly = true
        }

        // 2. Direct filesystem traversal
        if (!didListCleanly) {
          val mountPath = vol?.mountPath
          val rootFile =
            if (!mountPath.isNullOrBlank()) {
              if (cleanRel.isEmpty()) File(mountPath) else File(mountPath, cleanRel)
            } else null

          if (rootFile != null && rootFile.exists() && rootFile.canRead()) {
            val queue = ArrayDeque<File>()
            queue.add(rootFile)
            var rootListed = false
            while (queue.isNotEmpty()) {
              currentCoroutineContext().ensureActive()
              val dir = queue.removeFirst()
              val entries = dir.listFiles() ?: continue
              if (dir == rootFile) rootListed = true
              val lrcByStem = HashMap<String, File>()
              var coverFile: File? = null
              val newAudioFiles = mutableListOf<Pair<File, String>>()
              val subdirs = mutableListOf<File>()
              for (entry in entries) {
                val name = entry.name
                if (name.startsWith(".")) continue
                when {
                  entry.isDirectory -> subdirs.add(entry)
                  SmbRepository.isSupportedAudio(name) -> {
                    val relFromVol =
                      if (mountPath != null) entry.absolutePath.removePrefix(mountPath).trimStart('/')
                      else entry.absolutePath
                    val fileKey =
                      PlaylistRepository.buildFileKey(
                        sourceType = target.sourceType,
                        sourceId = target.sourceId,
                        host = target.sourceId,
                        port = 0,
                        shareName = target.displayName,
                        relativePath = relFromVol,
                      )
                    seenFileKeys.add(fileKey)
                    if (
                      (refreshExisting && fileKey in existingFileKeys) ||
                        (fileKey !in existingFileKeys &&
                          (fileKey !in excludedFileKeys || fileKey in legacyExcludedKeysToClassify))
                    ) {
                      newAudioFiles.add(entry to relFromVol)
                    }
                  }
                  coverFile == null && SmbRepository.isCoverImage(name) -> coverFile = entry
                }
              }
              subdirs.sortBy { it.name.lowercase(Locale.ROOT) }
              queue.addAll(subdirs)
              if (newAudioFiles.isNotEmpty()) {
                val folderArt = coverFile?.let { cacheLocalCover(it, forceOverwrite = refreshExisting) }
                for ((audio, relFromVol) in newAudioFiles) {
                  acceptCandidate(
                    extractFromLocalFile(
                      file = audio,
                      sourceType = target.sourceType,
                      sourceId = target.sourceId,
                      shareName = target.displayName,
                      relativePath = relFromVol,
                      sourceFolderKey = folderKey,
                      folderFallbackArt = folderArt,
                      isSingleFile = false,
                      forceOverwriteArtwork = refreshExisting,
                    )
                  )
                }
              }
            }
            if (rootListed) didListCleanly = true
          }
        }

        // 3. Persisted volume SAF tree URI fallback
        if (!didListCleanly) {
          val volTreeUriStr = vol?.persistedTreeUri
          if (!volTreeUriStr.isNullOrBlank() && volTreeUriStr != explicitTreeUri) {
            val treeUri = Uri.parse(volTreeUriStr)
            val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            val relInTree =
              if (rootDocId != null) relativePathInsideTreeDocId(rootDocId, cleanRel) else cleanRel
            if (relInTree != null) {
              val listed =
                diffScanSafTree(
                  treeUri = treeUri,
                  target = target,
                  startRelativePath = relInTree,
                  existingFileKeys = existingFileKeys,
                  excludedFileKeys = excludedFileKeys,
                  legacyExcludedKeysToClassify = legacyExcludedKeysToClassify,
                  seenFileKeys = seenFileKeys,
                  refreshExisting = refreshExisting,
                  onCandidate = ::acceptCandidate,
                )
              if (listed) didListCleanly = true
            }
          }
        }

        // 4. MediaStore fallback for internal storage
        if (!didListCleanly && target.sourceType == SourceType.LOCAL && hasAudioReadPermission()) {
          val tempCandidates = mutableListOf<ScannedTrackCandidate>()
          runCatching {
            scanMediaStoreRecursively(
              target = target,
              relativePath = cleanRel,
              candidates = tempCandidates,
              foldersVisitedStart = 0,
              completedTracks = AtomicInteger(0),
              onProgress = {},
            )
            didListCleanly = true
          }
          for (cand in tempCandidates) {
            val key = PlaylistRepository.buildTrackFileKey(cand)
            seenFileKeys.add(key)
            if ((refreshExisting && key in existingFileKeys) ||
              (key !in existingFileKeys && (key !in excludedFileKeys || key in legacyExcludedKeysToClassify))
            ) {
              acceptCandidate(cand)
            }
          }
        }

        if (didListCleanly) {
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

      DiffScanResult(
        newCandidates = newCandidates,
        updatedCandidates = updatedCandidates,
        missingTrackIds = missingTrackIds,
        listedFolderKeys = listedFolderKeys,
        skippedDuplicateKeys = skippedDuplicateKeys,
        confirmedManualExcludedKeys = confirmedManualExcludedKeys,
      )
    }

  private suspend fun diffScanSafTree(
    treeUri: Uri,
    target: FolderScanTarget,
    startRelativePath: String,
    existingFileKeys: Set<String>,
    excludedFileKeys: Set<String>,
    legacyExcludedKeysToClassify: Set<String> = emptySet(),
    seenFileKeys: MutableSet<String>,
    refreshExisting: Boolean = false,
    onCandidate: (ScannedTrackCandidate) -> Unit,
  ): Boolean {
    val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return false
    val startDocId =
      if (startRelativePath.isBlank()) rootDocId
      else resolveSafChildDocId(treeUri, rootDocId, startRelativePath) ?: return false

    val queue = ArrayDeque<Pair<String, String>>()
    queue.add(startDocId to startRelativePath)
    val projection =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
      )

    var listedAny = false
    while (queue.isNotEmpty()) {
      currentCoroutineContext().ensureActive()
      val (docId, relDir) = queue.removeFirst()
      val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
      val newAudioEntries = mutableListOf<Triple<String, String, Long>>()
      val lrcByStem = HashMap<String, String>()
      var coverDocId: String? = null

      val queryOk =
        runCatching {
          context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            listedAny = true
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
              val childId = if (idIdx >= 0) cursor.getString(idIdx) ?: continue else continue
              val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: continue else continue
              if (name.startsWith(".")) continue
              val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
              val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
              val childRel = if (relDir.isBlank()) name else "$relDir/$name"
              when {
                mime == DocumentsContract.Document.MIME_TYPE_DIR -> queue.add(childId to childRel)
                mime.startsWith("audio/") || SmbRepository.isSupportedAudio(name) -> {
                  val fileKey =
                    PlaylistRepository.buildFileKey(
                      sourceType = target.sourceType,
                      sourceId = target.sourceId,
                      host = target.sourceId,
                      port = 0,
                      shareName = target.displayName,
                      relativePath = childRel,
                    )
                  seenFileKeys.add(fileKey)
                  if (
                    (refreshExisting && fileKey in existingFileKeys) ||
                      (fileKey !in existingFileKeys &&
                        (fileKey !in excludedFileKeys || fileKey in legacyExcludedKeysToClassify))
                  ) {
                    newAudioEntries.add(Triple(childId, name, size))
                  }
                }
                name.lowercase(Locale.ROOT).endsWith(".lrc") ->
                  lrcByStem[name.substringBeforeLast('.').lowercase(Locale.ROOT)] = childId
                coverDocId == null && SmbRepository.isCoverImage(name) -> coverDocId = childId
              }
            }
            true
          } ?: false
        }.getOrDefault(false)
      if (!queryOk && !listedAny) return false

      if (newAudioEntries.isNotEmpty()) {
        val folderArt =
          coverDocId?.let {
            cacheContentCover(
              DocumentsContract.buildDocumentUriUsingTree(treeUri, it),
              forceOverwrite = refreshExisting,
            )
          }
        for ((audioDocId, name, size) in newAudioEntries) {
          currentCoroutineContext().ensureActive()
          val audioUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, audioDocId)
          val audioRel = if (relDir.isBlank()) name else "$relDir/$name"
          onCandidate(
            extractFromContentUri(
              uri = audioUri,
              fileName = name,
              sizeBytes = size,
              sourceType = target.sourceType,
              sourceId = target.sourceId,
              shareName = target.displayName,
              relativePath = audioRel,
              sourceFolderKey = target.folderKey,
              folderFallbackArt = folderArt,
              isSingleFile = false,
              forceOverwriteArtwork = refreshExisting,
            )
          )
        }
      }
    }
    return listedAny
  }

  /**
   * Checks local & USB tracks for explicit pruning: returns IDs of tracks whose volume is
   * unmounted/offline or whose backing file/content URI no longer exists.
   */
  suspend fun findOfflineOrMissingLocalTrackIds(
    tracks: List<TrackEntity>,
    onProgress: (checked: Int, total: Int, offlineFound: Int) -> Unit = { _, _, _ -> },
  ): Set<Long> =
    withContext(Dispatchers.IO) {
      val localTracks = tracks.filter { it.parsedSourceType != SourceType.SMB }
      if (localTracks.isEmpty()) return@withContext emptySet()

      val volumes = listStorageVolumes().associateBy { it.sourceId.lowercase(Locale.ROOT) }
      val total = localTracks.size
      var checked = 0
      val offlineIds = HashSet<Long>()
      for (track in localTracks) {
        currentCoroutineContext().ensureActive()
        val uriStr = track.smbUri
        val isAccessible =
          when {
            uriStr.startsWith("content://", ignoreCase = true) -> {
              runCatching {
                context.contentResolver.openAssetFileDescriptor(Uri.parse(uriStr), "r")?.use { true } ?: false
              }.getOrDefault(false)
            }
            uriStr.startsWith("file://", ignoreCase = true) -> {
              val path = Uri.parse(uriStr).path
              !path.isNullOrBlank() && File(path).exists()
            }
            else -> {
              val vol = volumes[track.sourceId.lowercase(Locale.ROOT)]
              if (vol == null || !vol.isMounted) {
                false
              } else {
                val mount = vol.mountPath
                if (!mount.isNullOrBlank()) {
                  File(mount, track.relativePath.replace('\\', '/').trimStart('/')).exists()
                } else {
                  false
                }
              }
            }
          }
        if (!isAccessible) {
          offlineIds.add(track.id)
        }
        checked++
        if (checked == total || checked % 15 == 0) {
          onProgress(checked, total, offlineIds.size)
        }
      }
      offlineIds
    }

  private fun scanSingleFileTarget(
    target: FolderScanTarget,
    vol: StorageVolumeInfo?,
    forceOverwriteArtwork: Boolean = false,
  ): ScannedTrackCandidate? {
    // Direct content:// URI picked via SAF OpenDocument
    if (target.relativePath.startsWith("content://")) {
      val uri = Uri.parse(target.relativePath)
      val name = queryDisplayName(uri) ?: target.label.substringAfterLast(" / ").ifBlank { "Track" }
      val size = queryFileSize(uri)
      return extractFromContentUri(
        uri = uri,
        fileName = name,
        sizeBytes = size,
        sourceType = target.sourceType,
        sourceId = target.sourceId,
        shareName = target.displayName,
        relativePath = target.relativePath,
        sourceFolderKey = target.folderKey,
        isSingleFile = true,
        forceOverwriteArtwork = forceOverwriteArtwork,
      )
    }

    val mountPath = vol?.mountPath
    if (!mountPath.isNullOrBlank()) {
      val file = File(mountPath, target.relativePath.replace('\\', '/').trimStart('/'))
      if (file.exists() && file.isFile) {
        return extractFromLocalFile(
          file = file,
          sourceType = target.sourceType,
          sourceId = target.sourceId,
          shareName = target.displayName,
          relativePath = target.relativePath.replace('\\', '/').trimStart('/'),
          sourceFolderKey = target.folderKey,
          folderFallbackArt = null,
          isSingleFile = true,
          forceOverwriteArtwork = forceOverwriteArtwork,
        )
      }
    }

    // Single file inside a persisted SAF tree
    val treeUriStr = vol?.persistedTreeUri
    if (!treeUriStr.isNullOrBlank()) {
      val treeUri = Uri.parse(treeUriStr)
      val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
      val docId =
        resolveSafChildDocId(treeUri, rootDocId, target.relativePath.replace('\\', '/').trim('/'))
          ?: return null
      val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
      val name = target.relativePath.replace('\\', '/').substringAfterLast('/')
      return extractFromContentUri(
        uri = docUri,
        fileName = name,
        sizeBytes = queryFileSize(docUri),
        sourceType = target.sourceType,
        sourceId = target.sourceId,
        shareName = target.displayName,
        relativePath = target.relativePath.replace('\\', '/').trimStart('/'),
        sourceFolderKey = target.folderKey,
        isSingleFile = true,
        forceOverwriteArtwork = forceOverwriteArtwork,
      )
    }
    return null
  }

  private suspend fun scanSafTreeRecursively(
    treeUri: Uri,
    target: FolderScanTarget,
    startRelativePath: String,
    candidates: MutableList<ScannedTrackCandidate>,
    foldersVisitedStart: Int,
    completedTracks: AtomicInteger,
    onProgress: (ScanProgress) -> Unit,
  ): Int {
    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
    val startDocId =
      if (startRelativePath.isBlank()) rootDocId
      else resolveSafChildDocId(treeUri, rootDocId, startRelativePath) ?: return foldersVisitedStart

    val queue = ArrayDeque<Pair<String, String>>()
    queue.add(startDocId to startRelativePath)
    var foldersVisited = foldersVisitedStart

    val projection =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
      )

    while (queue.isNotEmpty()) {
      currentCoroutineContext().ensureActive()
      val (docId, relDir) = queue.removeFirst()
      foldersVisited++
      onProgress(
        ScanProgress(
          foldersVisited = foldersVisited,
          audioFilesFound = completedTracks.get(),
          currentFolder = relDir.substringAfterLast('/').ifBlank { target.displayName },
        )
      )

      val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
      val audioEntries = mutableListOf<Triple<String, String, Long>>()
      val lrcByStem = HashMap<String, String>()
      var coverDocId: String? = null

      runCatching {
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
          val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
          val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
          val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
          val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
          while (cursor.moveToNext()) {
            val childId = if (idIdx >= 0) cursor.getString(idIdx) ?: continue else continue
            val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: continue else continue
            if (name.startsWith(".")) continue
            val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
            val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
            val childRel = if (relDir.isBlank()) name else "$relDir/$name"

            when {
              mime == DocumentsContract.Document.MIME_TYPE_DIR -> queue.add(childId to childRel)
              mime.startsWith("audio/") || SmbRepository.isSupportedAudio(name) ->
                audioEntries.add(Triple(childId, name, size))
              name.lowercase(Locale.ROOT).endsWith(".lrc") ->
                lrcByStem[name.substringBeforeLast('.').lowercase(Locale.ROOT)] = childId
              coverDocId == null && SmbRepository.isCoverImage(name) -> coverDocId = childId
            }
          }
        }
      }

      val folderArt =
        coverDocId?.let {
          val artUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, it)
          cacheContentCover(artUri)
        }

      for ((audioDocId, name, size) in audioEntries) {
        currentCoroutineContext().ensureActive()
        val audioUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, audioDocId)
        val audioRel = if (relDir.isBlank()) name else "$relDir/$name"

        val cand =
          extractFromContentUri(
            uri = audioUri,
            fileName = name,
            sizeBytes = size,
            sourceType = target.sourceType,
            sourceId = target.sourceId,
            shareName = target.displayName,
            relativePath = audioRel,
            sourceFolderKey = target.folderKey,
            folderFallbackArt = folderArt,
            isSingleFile = false,
          )
        candidates.add(cand)
        val now = completedTracks.incrementAndGet()
        if (now % 8 == 0) {
          onProgress(
            ScanProgress(
              foldersVisited = foldersVisited,
              audioFilesFound = now,
              currentFolder = relDir.substringAfterLast('/').ifBlank { target.displayName },
            )
          )
        }
      }
    }
    return foldersVisited
  }

  private fun extractFromLocalFile(
    file: File,
    sourceType: SourceType,
    sourceId: String,
    shareName: String,
    relativePath: String,
    sourceFolderKey: String,
    folderFallbackArt: String?,
    isSingleFile: Boolean,
    forceOverwriteArtwork: Boolean = false,
  ): ScannedTrackCandidate {
    var rawTitle: String? = null
    var rawArtist: String? = null
    var rawAlbum: String? = null
    var durationMs = 0L
    var embeddedArtPath: String? = null

    val retriever = MediaMetadataRetriever()
    try {
      retriever.setDataSource(file.absolutePath)
      rawTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()
      rawArtist =
        (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))
          ?.trim()
      rawAlbum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()
      durationMs =
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
      val pic = retriever.embeddedPicture
      if (pic != null && pic.isNotEmpty()) {
        val artKey =
          if (!rawAlbum.isNullOrBlank() && !rawArtist.isNullOrBlank()) {
            "album:${rawArtist.lowercase()}|${rawAlbum.lowercase()}"
          } else {
            "local:$sourceId/$relativePath"
          }
        embeddedArtPath = saveCompressedArtwork(artKey, pic, forceOverwrite = forceOverwriteArtwork)
      }
    } catch (_: Throwable) {
    } finally {
      try {
        retriever.release()
      } catch (_: Throwable) {
      }
    }

    val hasTagTitle = !rawTitle.isNullOrBlank()
    val hasTagArtist = !rawArtist.isNullOrBlank()
    val parentFolder = file.parentFile?.name.orEmpty()
    return ScannedTrackCandidate(
      smbUri = Uri.fromFile(file).toString(),
      host = sourceId,
      port = 0,
      shareName = shareName,
      relativePath = relativePath,
      fileName = file.name,
      title = if (hasTagTitle) rawTitle!! else TrackDeduplicator.cleanTitleFromFilename(file.name),
      artist = if (hasTagArtist) rawArtist!! else "Unknown artist",
      album = if (!rawAlbum.isNullOrBlank()) rawAlbum!! else parentFolder.ifBlank { shareName },
      hasTagTitle = hasTagTitle,
      hasTagArtist = hasTagArtist,
      durationMs = durationMs,
      fileSizeBytes = file.length(),
      artworkPath = embeddedArtPath ?: folderFallbackArt,
      sourceFolderKey = sourceFolderKey,
      lyricsPath = null,
      sourceType = sourceType,
      sourceId = sourceId,
      fallbackHost = "",
      isSingleFile = isSingleFile,
    )
  }

  private fun extractFromContentUri(
    uri: Uri,
    fileName: String,
    sizeBytes: Long,
    sourceType: SourceType,
    sourceId: String,
    shareName: String,
    relativePath: String,
    sourceFolderKey: String,
    folderFallbackArt: String? = null,
    isSingleFile: Boolean = false,
    forceOverwriteArtwork: Boolean = false,
  ): ScannedTrackCandidate {
    var rawTitle: String? = null
    var rawArtist: String? = null
    var rawAlbum: String? = null
    var durationMs = 0L
    var embeddedArtPath: String? = null

    val retriever = MediaMetadataRetriever()
    try {
      retriever.setDataSource(context, uri)
      rawTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()
      rawArtist =
        (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))
          ?.trim()
      rawAlbum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()
      durationMs =
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
      val pic = retriever.embeddedPicture
      if (pic != null && pic.isNotEmpty()) {
        val artKey =
          if (!rawAlbum.isNullOrBlank() && !rawArtist.isNullOrBlank()) {
            "album:${rawArtist.lowercase()}|${rawAlbum.lowercase()}"
          } else {
            "saf:$sourceId/$relativePath"
          }
        embeddedArtPath = saveCompressedArtwork(artKey, pic, forceOverwrite = forceOverwriteArtwork)
      }
    } catch (_: Throwable) {
    } finally {
      try {
        retriever.release()
      } catch (_: Throwable) {
      }
    }

    val hasTagTitle = !rawTitle.isNullOrBlank()
    val hasTagArtist = !rawArtist.isNullOrBlank()
    val parentFolder = relativePath.substringBeforeLast('/', "").substringAfterLast('/')
    return ScannedTrackCandidate(
      smbUri = uri.toString(),
      host = sourceId,
      port = 0,
      shareName = shareName,
      relativePath = relativePath,
      fileName = fileName,
      title = if (hasTagTitle) rawTitle!! else TrackDeduplicator.cleanTitleFromFilename(fileName),
      artist = if (hasTagArtist) rawArtist!! else "Unknown artist",
      album = if (!rawAlbum.isNullOrBlank()) rawAlbum!! else parentFolder.ifBlank { shareName },
      hasTagTitle = hasTagTitle,
      hasTagArtist = hasTagArtist,
      durationMs = durationMs,
      fileSizeBytes = sizeBytes,
      artworkPath = embeddedArtPath ?: folderFallbackArt,
      sourceFolderKey = sourceFolderKey,
      lyricsPath = null,
      sourceType = sourceType,
      sourceId = sourceId,
      fallbackHost = "",
      isSingleFile = isSingleFile,
    )
  }

  private fun getPersistedTreeUrisByVolumeId(): Map<String, String> {
    val map = linkedMapOf<String, String>()
    val perms =
      try {
        context.contentResolver.persistedUriPermissions
      } catch (_: Throwable) {
        return map
      }
    for (perm in perms) {
      if (!perm.isReadPermission) continue
      val uri = perm.uri ?: continue
      if (DocumentsContract.isTreeUri(uri)) {
        val volId = extractStableVolumeIdFromUri(uri, context)
        if (volId.isNotBlank()) {
          map[volId] = uri.toString()
        }
      }
    }
    return map
  }

  private fun resolveSafChildDocId(treeUri: Uri, parentDocId: String, relativePath: String): String? {
    val segments = relativePath.replace('\\', '/').trim('/').split('/').filter { it.isNotEmpty() }
    var currentDocId = parentDocId
    val projection =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
      )
    for (segment in segments) {
      val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, currentDocId)
      var found: String? = null
      try {
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
          val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
          val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
          while (cursor.moveToNext()) {
            val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
            if (name != null && name == segment) {
              found = if (idIdx >= 0) cursor.getString(idIdx) else null
              break
            } else if (found == null && name != null && name.equals(segment, ignoreCase = true)) {
              found = if (idIdx >= 0) cursor.getString(idIdx) else null
            }
          }
        }
      } catch (_: Throwable) {
        return null
      }
      if (found == null) return null
      currentDocId = found
    }
    return currentDocId
  }

  private fun hasAudioReadPermission(): Boolean {
    val perm =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
      } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
      }
    return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
  }

  private fun listMediaStoreDirectory(relativePath: String): List<SmbDirectoryItem> {
    val cleanBase = relativePath.replace('\\', '/').trim('/')
    val basePrefix = if (cleanBase.isEmpty()) "" else "$cleanBase/"
    val dirs = LinkedHashMap<String, SmbDirectoryItem>()
    val files = mutableListOf<SmbDirectoryItem>()

    val collection =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
      } else {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
      }
    val projection =
      buildList {
        add(MediaStore.Audio.Media._ID)
        add(MediaStore.Audio.Media.DISPLAY_NAME)
        add(MediaStore.Audio.Media.SIZE)
        add(MediaStore.Audio.Media.MIME_TYPE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          add(MediaStore.Audio.Media.RELATIVE_PATH)
        } else {
          @Suppress("DEPRECATION")
          add(MediaStore.Audio.Media.DATA)
        }
      }.toTypedArray()

    runCatching {
      context.contentResolver.query(collection, projection, null, null, null)?.use { cursor ->
        val nameIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
        val sizeIdx = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
        val mimeIdx = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
        val relIdx =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
          } else -1
        @Suppress("DEPRECATION")
        val dataIdx =
          if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
          } else -1
        val primaryRoot = runCatching { Environment.getExternalStorageDirectory().absolutePath }.getOrDefault("").trimEnd('/')

        while (cursor.moveToNext()) {
          val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: continue else continue
          if (name.startsWith(".")) continue
          val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
          val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
          if (!mime.startsWith("audio/") && !SmbRepository.isSupportedAudio(name)) continue

          val folderRel =
            if (relIdx >= 0) {
              (cursor.getString(relIdx) ?: "").replace('\\', '/').trim('/')
            } else if (dataIdx >= 0) {
              val fullPath = cursor.getString(dataIdx) ?: continue
              val withoutRoot =
                if (primaryRoot.isNotEmpty() && fullPath.startsWith(primaryRoot)) {
                  fullPath.removePrefix(primaryRoot).trimStart('/')
                } else fullPath.trimStart('/')
              withoutRoot.substringBeforeLast('/', "").trim('/')
            } else ""

          val matchesBase =
            basePrefix.isEmpty() ||
              folderRel.equals(cleanBase, ignoreCase = true) ||
              folderRel.startsWith(basePrefix, ignoreCase = true)
          if (!matchesBase) continue

          val remainder =
            when {
              basePrefix.isEmpty() -> folderRel
              folderRel.equals(cleanBase, ignoreCase = true) -> ""
              else -> folderRel.substring(basePrefix.length).trim('/')
            }

          if (remainder.isEmpty()) {
            val childRel = if (cleanBase.isEmpty()) name else "$cleanBase/$name"
            files.add(
              SmbDirectoryItem(
                name = name,
                relativePath = childRel,
                isDirectory = false,
                sizeBytes = size,
                isAudioFile = true,
              )
            )
          } else {
            val nextDir = remainder.substringBefore('/')
            if (nextDir.isNotEmpty() && !nextDir.startsWith(".")) {
              val childRel = if (cleanBase.isEmpty()) nextDir else "$cleanBase/$nextDir"
              dirs.putIfAbsent(
                nextDir.lowercase(Locale.ROOT),
                SmbDirectoryItem(
                  name = nextDir,
                  relativePath = childRel,
                  isDirectory = true,
                  sizeBytes = 0L,
                  isAudioFile = false,
                ),
              )
            }
          }
        }
      }
    }

    return (dirs.values + files).sortedWith(
      compareByDescending<SmbDirectoryItem> { it.isDirectory }
        .thenBy { it.name.lowercase(Locale.ROOT) }
    )
  }

  private suspend fun scanMediaStoreRecursively(
    target: FolderScanTarget,
    relativePath: String,
    candidates: MutableList<ScannedTrackCandidate>,
    foldersVisitedStart: Int,
    completedTracks: AtomicInteger,
    onProgress: (ScanProgress) -> Unit,
  ): Int {
    val cleanBase = relativePath.replace('\\', '/').trim('/')
    val basePrefix = if (cleanBase.isEmpty()) "" else "$cleanBase/"
    val visitedFolders = HashSet<String>()
    var foldersVisited = foldersVisitedStart

    val collection =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
      } else {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
      }
    val projection =
      buildList {
        add(MediaStore.Audio.Media._ID)
        add(MediaStore.Audio.Media.DISPLAY_NAME)
        add(MediaStore.Audio.Media.TITLE)
        add(MediaStore.Audio.Media.ARTIST)
        add(MediaStore.Audio.Media.ALBUM)
        add(MediaStore.Audio.Media.DURATION)
        add(MediaStore.Audio.Media.SIZE)
        add(MediaStore.Audio.Media.MIME_TYPE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          add(MediaStore.Audio.Media.RELATIVE_PATH)
        } else {
          @Suppress("DEPRECATION")
          add(MediaStore.Audio.Media.DATA)
        }
      }.toTypedArray()

    val primaryRoot = runCatching { Environment.getExternalStorageDirectory().absolutePath }.getOrDefault("").trimEnd('/')

    context.contentResolver.query(collection, projection, null, null, null)?.use { cursor ->
      val idIdx = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
      val nameIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
      val titleIdx = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
      val artistIdx = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
      val albumIdx = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
      val durIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
      val sizeIdx = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
      val mimeIdx = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
      val relIdx =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
        } else -1
      @Suppress("DEPRECATION")
      val dataIdx =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
          cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
        } else -1

      while (cursor.moveToNext()) {
        currentCoroutineContext().ensureActive()
        val id = if (idIdx >= 0) cursor.getLong(idIdx) else continue
        val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: continue else continue
        if (name.startsWith(".")) continue
        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
        if (!mime.startsWith("audio/") && !SmbRepository.isSupportedAudio(name)) continue

        val folderRel =
          if (relIdx >= 0) {
            (cursor.getString(relIdx) ?: "").replace('\\', '/').trim('/')
          } else if (dataIdx >= 0) {
            val fullPath = cursor.getString(dataIdx) ?: continue
            val withoutRoot =
              if (primaryRoot.isNotEmpty() && fullPath.startsWith(primaryRoot)) {
                fullPath.removePrefix(primaryRoot).trimStart('/')
              } else fullPath.trimStart('/')
            withoutRoot.substringBeforeLast('/', "").trim('/')
          } else ""

        val matchesBase =
          basePrefix.isEmpty() ||
            folderRel.equals(cleanBase, ignoreCase = true) ||
            folderRel.startsWith(basePrefix, ignoreCase = true)
        if (!matchesBase) continue

        if (visitedFolders.add(folderRel.lowercase(Locale.ROOT))) {
          foldersVisited++
        }

        val contentUri = ContentUris.withAppendedId(collection, id)
        val audioRel = if (folderRel.isEmpty()) name else "$folderRel/$name"
        val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
        val rawTitle = if (titleIdx >= 0) cursor.getString(titleIdx)?.trim().orEmpty() else ""
        val rawArtist = if (artistIdx >= 0) cursor.getString(artistIdx)?.trim().orEmpty() else ""
        val rawAlbum = if (albumIdx >= 0) cursor.getString(albumIdx)?.trim().orEmpty() else ""
        val durationMs = if (durIdx >= 0) cursor.getLong(durIdx).coerceAtLeast(0L) else 0L

        val baseCand =
          extractFromContentUri(
            uri = contentUri,
            fileName = name,
            sizeBytes = size,
            sourceType = target.sourceType,
            sourceId = target.sourceId,
            shareName = target.displayName,
            relativePath = audioRel,
            sourceFolderKey = target.folderKey,
            isSingleFile = false,
          )
        val cleanArtist =
          rawArtist.takeIf { it.isNotBlank() && !it.equals("<unknown>", ignoreCase = true) }
        val cleanAlbum =
          rawAlbum.takeIf { it.isNotBlank() && !it.equals("<unknown>", ignoreCase = true) }
        val enriched =
          baseCand.copy(
            title = if (baseCand.hasTagTitle) baseCand.title else rawTitle.ifBlank { baseCand.title },
            artist = if (baseCand.hasTagArtist) baseCand.artist else (cleanArtist ?: baseCand.artist),
            album = if (baseCand.album.isNotBlank() && baseCand.album != target.displayName) baseCand.album else (cleanAlbum ?: baseCand.album),
            hasTagTitle = baseCand.hasTagTitle || rawTitle.isNotBlank(),
            hasTagArtist = baseCand.hasTagArtist || cleanArtist != null,
            durationMs = if (baseCand.durationMs > 0L) baseCand.durationMs else durationMs,
          )
        candidates.add(enriched)
        val now = completedTracks.incrementAndGet()
        if (now % 8 == 0) {
          onProgress(
            ScanProgress(
              foldersVisited = foldersVisited,
              audioFilesFound = now,
              currentFolder = folderRel.substringAfterLast('/').ifBlank { target.displayName },
            )
          )
        }
      }
    }
    return foldersVisited
  }

  private fun isSafUriAccessible(treeUriStr: String): Boolean {
    return try {
      val treeUri = Uri.parse(treeUriStr)
      val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
      val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
      context.contentResolver.query(
        childrenUri,
        arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
        null,
        null,
        null,
      )?.use { true } ?: false
    } catch (_: Throwable) {
      false
    }
  }

  private fun isTrackUriReadable(uriStr: String, sourceId: String): Boolean {
    val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return false
    if (ContentResolver.SCHEME_CONTENT.equals(uri.scheme, ignoreCase = true)) {
      return isContentUriReadable(uri)
    }
    if (ContentResolver.SCHEME_FILE.equals(uri.scheme, ignoreCase = true)) {
      val file = uri.path?.let { File(it) }
      if (file != null && file.exists() && file.canRead()) return true
    }
    // Check if stable volume ID is currently mounted
    return if (sourceId.isNotBlank()) {
      listStorageVolumes().any { it.sourceId.equals(sourceId, ignoreCase = true) && it.isMounted }
    } else false
  }

  private fun isContentUriReadable(uri: Uri): Boolean {
    return try {
      context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    } catch (_: Throwable) {
      false
    }
  }

  private fun queryDisplayName(uri: Uri): String? =
    try {
      context.contentResolver.query(
        uri,
        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
        null,
        null,
        null,
      )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (_: Throwable) {
      null
    }

  private fun queryFileSize(uri: Uri): Long =
    try {
      context.contentResolver.query(
        uri,
        arrayOf(DocumentsContract.Document.COLUMN_SIZE),
        null,
        null,
        null,
      )?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L } ?: 0L
    } catch (_: Throwable) {
      0L
    }

  private fun findLegacyMountPath(stableId: String): String? {
    val candidates = listOf(File("/storage/$stableId"), File("/mnt/media_rw/$stableId"))
    return candidates.firstOrNull { it.exists() && it.isDirectory && it.canRead() }?.absolutePath
  }

  private fun cacheLocalCover(file: File, forceOverwrite: Boolean = false): String? =
    runCatching {
      if (file.length() in 1..8_000_000L) {
        saveCompressedArtwork("local_cover:${file.absolutePath}", file.readBytes(), forceOverwrite = forceOverwrite)
      } else null
    }.getOrNull()

  private fun cacheContentCover(uri: Uri, forceOverwrite: Boolean = false): String? =
    runCatching {
      context.contentResolver.openInputStream(uri)?.use { input ->
        val bytes = input.readBytes()
        if (bytes.size in 1..8_000_000) {
          saveCompressedArtwork("saf_cover:$uri", bytes, forceOverwrite = forceOverwrite)
        } else null
      }
    }.getOrNull()

  /**
   * Reads sidecar .lrc and/or embedded lyrics fresh into memory for the active local or USB track.
   * Never writes lyrics permanently to disk.
   */
  suspend fun loadLyricsTextForTrack(track: TrackEntity): String? =
    withContext(Dispatchers.IO) {
      if (track.parsedSourceType == SourceType.SMB) return@withContext null
      val uri = resolvePlayableUri(track) ?: return@withContext null
      var bestText: String? = null
      var bestRank = -1

      fun consider(candidate: String?) {
        if (candidate.isNullOrBlank()) return
        val rank = lyricsSyncRank(candidate)
        if (rank > bestRank) {
          bestRank = rank
          bestText = candidate
        }
      }

      if (ContentResolver.SCHEME_FILE.equals(uri.scheme, ignoreCase = true)) {
        val file = uri.path?.let { File(it) }
        if (file != null && file.exists() && file.canRead()) {
          // 1. Sidecar .lrc next to the audio file
          val sidecar = File(file.parentFile, file.nameWithoutExtension + ".lrc")
          if (sidecar.exists() && sidecar.isFile && sidecar.length() in 1..512_000L) {
            consider(readFileTextAuto(sidecar))
          }
          // 2. Embedded tags inside the audio file
          if (bestRank < lyricsSyncRankValue(LyricsSyncLevel.WORD_SYNCED)) {
            runCatching {
              RandomAccessFile(file, "r").use { raf ->
                val ds = RandomAccessFileMediaDataSource(raf)
                consider(SmbLyricsExtractor.extractEmbeddedLyrics(ds, track.fileName))
              }
            }
          }
        }
      } else if (ContentResolver.SCHEME_CONTENT.equals(uri.scheme, ignoreCase = true)) {
        // 1. Sidecar .lrc inside persisted SAF tree if available
        consider(readSafSidecarLyrics(track))
        // 2. Embedded tags via ParcelFileDescriptor
        if (bestRank < lyricsSyncRankValue(LyricsSyncLevel.WORD_SYNCED)) {
          runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
              val size = pfd.statSize
              if (size > 0L) {
                java.io.FileInputStream(pfd.fileDescriptor).use { fis ->
                  val ds = FileChannelMediaDataSource(fis.channel, size)
                  consider(SmbLyricsExtractor.extractEmbeddedLyrics(ds, track.fileName))
                }
              }
            }
          }
        }
      }
      bestText
    }

  private fun readSafSidecarLyrics(track: TrackEntity): String? {
    val normRel = track.relativePath.replace('\\', '/').trimStart('/')
    val dotIdx = normRel.lastIndexOf('.')
    if (dotIdx <= 0) return null
    val lrcRel = normRel.substring(0, dotIdx) + ".lrc"
    val parentRel = lrcRel.substringBeforeLast('/', "")
    val lrcName = lrcRel.substringAfterLast('/')

    val vol = listStorageVolumes().firstOrNull { it.sourceId.equals(track.sourceId, ignoreCase = true) }
    val treeUriStr = vol?.persistedTreeUri ?: return null
    return runCatching {
      val treeUri = Uri.parse(treeUriStr)
      val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
      val parentDocId =
        if (parentRel.isBlank()) rootDocId
        else resolveSafChildDocId(treeUri, rootDocId, parentRel) ?: return@runCatching null
      val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
      var lrcDocId: String? = null
      context.contentResolver.query(
        childrenUri,
        arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
        null,
        null,
        null,
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val name = cursor.getString(1) ?: continue
          if (name.equals(lrcName, ignoreCase = true)) {
            lrcDocId = cursor.getString(0)
            break
          }
        }
      }
      val docId = lrcDocId ?: return@runCatching null
      val lrcUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
      context.contentResolver.openInputStream(lrcUri)?.use { input ->
        val bytes = input.readBytes()
        if (bytes.size in 1..512_000) decodeTextAuto(bytes, bytes.size).takeIf { it.isNotBlank() }
        else null
      }
    }.getOrNull()
  }

  private fun readFileTextAuto(file: File): String? =
    runCatching {
      val bytes = file.readBytes()
      if (bytes.isEmpty()) null else decodeTextAuto(bytes, bytes.size).takeIf { it.isNotBlank() }
    }.getOrNull()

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

  private fun lyricsSyncRank(text: String): Int =
    lyricsSyncRankValue(LyricsParser.parse(text).syncLevel)

  private fun lyricsSyncRankValue(level: LyricsSyncLevel): Int =
    when (level) {
      LyricsSyncLevel.WORD_SYNCED -> 3
      LyricsSyncLevel.MIXED_SYNCED -> 2
      LyricsSyncLevel.LINE_SYNCED -> 1
      LyricsSyncLevel.UNSYNCED -> 0
    }

  private class RandomAccessFileMediaDataSource(
    private val raf: RandomAccessFile,
  ) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
      if (size <= 0) return 0
      val len = raf.length()
      if (position >= len) return -1
      raf.seek(position)
      val toRead = minOf(size.toLong(), len - position).toInt()
      return raf.read(buffer, offset, toRead)
    }

    override fun getSize(): Long = raf.length()

    override fun close() {
      // Closed by caller
    }
  }

  private class FileChannelMediaDataSource(
    private val channel: java.nio.channels.FileChannel,
    private val fileSize: Long,
  ) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
      if (size <= 0) return 0
      if (position >= fileSize) return -1
      val byteBuf = java.nio.ByteBuffer.wrap(buffer, offset, minOf(size.toLong(), fileSize - position).toInt())
      return channel.read(byteBuf, position)
    }

    override fun getSize(): Long = fileSize

    override fun close() {
      // Closed by caller
    }
  }

  private fun saveCompressedArtwork(
    cacheKey: String,
    rawBytes: ByteArray,
    forceOverwrite: Boolean = false,
  ): String? {
    val crc = CRC32().apply { update(rawBytes) }.value
    val contentSig = "${rawBytes.size}:$crc"
    if (!forceOverwrite) {
      coverHashCache[contentSig]?.let { cached ->
        if (File(cached).exists()) return cached
      }
    }
    val targetFile = File(artworkDir, "${sha256(cacheKey)}.jpg")
    if (!forceOverwrite && targetFile.exists()) {
      coverHashCache[contentSig] = targetFile.absolutePath
      return targetFile.absolutePath
    }
    return try {
      val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
      val maxDim = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
      var sampleSize = 1
      while (maxDim / sampleSize > 720) sampleSize *= 2
      val bitmap =
        BitmapFactory.decodeByteArray(
          rawBytes,
          0,
          rawBytes.size,
          BitmapFactory.Options().apply { inSampleSize = sampleSize },
        ) ?: return null
      val outStream = ByteArrayOutputStream()
      bitmap.compress(Bitmap.CompressFormat.JPEG, 86, outStream)
      bitmap.recycle()
      val tempFile = File(artworkDir, "${targetFile.name}.${Thread.currentThread().id}.tmp")
      FileOutputStream(tempFile).use { it.write(outStream.toByteArray()) }
      if (forceOverwrite || !targetFile.exists()) {
        if (!tempFile.renameTo(targetFile)) {
          targetFile.delete()
          tempFile.renameTo(targetFile)
        }
      } else {
        tempFile.delete()
      }
      coverHashCache[contentSig] = targetFile.absolutePath
      targetFile.absolutePath
    } catch (_: Throwable) {
      null
    }
  }

  private fun sha256(input: String): String =
    MessageDigest.getInstance("SHA-256")
      .digest(input.toByteArray())
      .joinToString("") { "%02x".format(it) }
      .take(24)

  companion object {
    /**
     * Extracts a stable volume ID from a SAF tree or document URI.
     * Example: `content://com.android.externalstorage.documents/tree/ABCD-1234%3AMusic` -> `"ABCD-1234"`.
     * Example: `content://com.android.externalstorage.documents/document/primary%3AMusic/a.flac` -> `"primary"`.
     */
    fun extractStableVolumeIdFromUri(uri: Uri, context: Context? = null): String {
      val authority = uri.authority.orEmpty().lowercase(Locale.ROOT)
      if (
        authority == "com.android.providers.media.documents" ||
          authority == "com.android.providers.downloads.documents" ||
          authority == "media"
      ) {
        return "primary"
      }
      val rawDocId =
        try {
          when {
            DocumentsContract.isTreeUri(uri) -> DocumentsContract.getTreeDocumentId(uri)
            context != null && DocumentsContract.isDocumentUri(context, uri) ->
              DocumentsContract.getDocumentId(uri)
            else -> uri.lastPathSegment
          }
        } catch (_: Throwable) {
          uri.lastPathSegment
        }.orEmpty()
      return extractStableVolumeIdFromDocId(rawDocId)
    }

    /** Pure helper suitable for JVM unit testing. */
    fun extractStableVolumeIdFromDocId(docId: String): String {
      val decoded = decodePercentEscapes(docId).trim()
      val prefix = decoded.substringBefore(':', "").trim()
      if (prefix.isNotEmpty()) {
        val lower = prefix.lowercase(Locale.ROOT)
        if (lower in setOf("primary", "home", "audio", "msf", "raw", "document", "downloads")) {
          return "primary"
        }
        return normalizeVolumeId(prefix)
      }
      return ""
    }

    /**
     * Maps a volume-relative path (e.g. `"Music/Rock"`) into a path relative to a SAF tree root
     * doc ID (e.g. `"primary:Music"` -> `"Rock"`). Returns `null` if the requested path is
     * outside the granted SAF tree.
     */
    fun relativePathInsideTreeDocId(rootDocId: String, fullRelativePath: String): String? {
      val treeRel = decodePercentEscapes(rootDocId).substringAfter(':', "").replace('\\', '/').trim('/')
      val cleanFull = fullRelativePath.replace('\\', '/').trim('/')
      if (treeRel.isEmpty()) return cleanFull
      if (cleanFull.isEmpty()) return ""
      if (cleanFull.equals(treeRel, ignoreCase = true)) return ""
      val prefix = "$treeRel/"
      return if (cleanFull.startsWith(prefix, ignoreCase = true)) {
        cleanFull.substring(prefix.length).trim('/')
      } else {
        null
      }
    }

    private fun decodePercentEscapes(value: String): String {
      if ('%' !in value) return value
      val out = StringBuilder(value.length)
      var i = 0
      while (i < value.length) {
        val ch = value[i]
        if (ch == '%' && i + 2 < value.length) {
          val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
          if (hex != null) {
            out.append(hex.toChar())
            i += 3
            continue
          }
        }
        out.append(ch)
        i++
      }
      return out.toString()
    }

    fun normalizeVolumeId(raw: String?): String {
      val clean = raw?.trim().orEmpty()
      if (clean.isEmpty()) return ""
      return if (clean.equals("primary", ignoreCase = true)) "primary" else clean.uppercase(Locale.ROOT)
    }

    private fun extractUuidFromDescription(desc: String?): String {
      if (desc.isNullOrBlank()) return ""
      val uuidRegex = Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}|[0-9A-Fa-f]{8}-[0-9A-Fa-f-]{27}")
      return uuidRegex.find(desc)?.value ?: desc.replace(Regex("[^A-Za-z0-9_-]"), "_")
    }

    fun buildLocalOrUsbFolderKey(sourceType: SourceType, sourceId: String, relativePath: String): String {
      val norm = relativePath.replace('\\', '/').trim('/')
      return "${sourceType.name.lowercase(Locale.ROOT)}:${normalizeVolumeId(sourceId)}/$norm"
    }
  }
}
