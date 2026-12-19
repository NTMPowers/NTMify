package com.example.smb

import com.example.data.SourceType
import java.util.Locale

data class ScannedTrackCandidate(
  val smbUri: String,
  val host: String,
  val port: Int,
  val shareName: String,
  val relativePath: String,
  val fileName: String,
  val title: String,
  val artist: String,
  val album: String,
  val hasTagTitle: Boolean,
  val hasTagArtist: Boolean,
  val durationMs: Long,
  val fileSizeBytes: Long,
  val artworkPath: String?,
  val sourceFolderKey: String = "",
  val lyricsPath: String? = null,
  val sourceType: SourceType = SourceType.SMB,
  val sourceId: String = "",
  val fallbackHost: String = "",
  val isSingleFile: Boolean = false,
)

data class DeduplicationResult(
  val uniqueTracks: List<ScannedTrackCandidate>,
  val duplicatesSkipped: Int,
)

object TrackDeduplicator {

  private val leadingTrackNumRegex = Regex("^\\s*\\d{1,3}[\\s._-]+")
  private val whitespaceRegex = Regex("\\s+")
  private val punctuationRegex = Regex("[^\\p{L}\\p{N}\\s]")

  fun deduplicate(candidates: List<ScannedTrackCandidate>): DeduplicationResult {
    if (candidates.isEmpty()) return DeduplicationResult(emptyList(), 0)

    val orderedKeys = mutableListOf<String>()
    val bestByKey = linkedMapOf<String, ScannedTrackCandidate>()
    var skipped = 0

    for (candidate in candidates) {
      val key = buildDedupeKey(candidate)
      val existing = bestByKey[key]
      if (existing == null) {
        orderedKeys.add(key)
        bestByKey[key] = candidate
      } else {
        skipped++
        if (qualityScore(candidate) > qualityScore(existing)) {
          bestByKey[key] = candidate
        }
      }
    }

    return DeduplicationResult(
      uniqueTracks = orderedKeys.mapNotNull { bestByKey[it] },
      duplicatesSkipped = skipped,
    )
  }

  fun buildDedupeKey(track: ScannedTrackCandidate): String {
    val normTitle = normalize(track.title)
    val normArtist = normalize(track.artist)
    return if (track.hasTagTitle && track.hasTagArtist && normTitle.isNotEmpty() && normArtist.isNotEmpty()) {
      "tag:$normTitle|$normArtist"
    } else {
      val baseName = track.fileName.substringBeforeLast('.')
      val cleanedName = normalize(leadingTrackNumRegex.replace(baseName, ""))
      "file:${cleanedName.ifEmpty { normalize(baseName) }}"
    }
  }

  private fun qualityScore(track: ScannedTrackCandidate): Long {
    val ext = track.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val formatTier =
      when (ext) {
        "flac", "wav", "alac", "aiff" -> 3_000_000_000L
        "m4a", "opus", "aac", "ogg" -> 2_000_000_000L
        else -> 1_000_000_000L
      }
    val artBonus = if (!track.artworkPath.isNullOrBlank()) 500_000_000L else 0L
    // Prefer local/USB over SMB slightly on identical quality
    val localityBonus =
      when (track.sourceType) {
        SourceType.LOCAL -> 2L
        SourceType.USB -> 1L
        SourceType.SMB -> 0L
      }
    return formatTier + artBonus + track.fileSizeBytes.coerceAtMost(499_999_990L) + localityBonus
  }

  fun normalize(input: String): String {
    val lower = input.lowercase(Locale.ROOT).trim()
    val noPunct = punctuationRegex.replace(lower, " ")
    return whitespaceRegex.replace(noPunct, " ").trim()
  }

  fun cleanTitleFromFilename(fileName: String): String {
    val withoutExt = fileName.substringBeforeLast('.')
    val stripped = leadingTrackNumRegex.replace(withoutExt, "").replace('_', ' ').trim()
    return stripped.ifBlank { withoutExt }
  }
}
