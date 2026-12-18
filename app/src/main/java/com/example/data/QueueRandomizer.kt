package com.example.data

import java.security.SecureRandom

/**
 * Provides unbiased Fisher-Yates shuffling backed by [SecureRandom] so playback order
 * is genuinely unpredictable and never repeats deterministic seed sequences.
 */
object QueueRandomizer {

  private val secureRandom = SecureRandom()

  fun shuffleAll(tracks: List<TrackEntity>, random: SecureRandom = secureRandom): List<TrackEntity> {
    if (tracks.isEmpty()) return emptyList()
    val mutable = tracks.toMutableList()
    for (i in mutable.lastIndex downTo 1) {
      val j = random.nextInt(i + 1)
      val tmp = mutable[i]
      mutable[i] = mutable[j]
      mutable[j] = tmp
    }
    return mutable.mapIndexed { index, track -> track.copy(playOrder = index) }
  }

  /**
   * Generates a fresh Fisher-Yates random order across the playlist. When [anchorTrackId]
   * is actively playing, keeps that track at position 0 so audio continues uninterrupted
   * while the entire remaining queue is freshly randomized.
   */
  fun rerandomize(
    tracks: List<TrackEntity>,
    anchorTrackId: Long? = null,
    random: SecureRandom = secureRandom,
  ): List<TrackEntity> {
    if (tracks.isEmpty()) return emptyList()
    if (anchorTrackId == null) return shuffleAll(tracks, random)

    val anchor = tracks.firstOrNull { it.id == anchorTrackId }
      ?: return shuffleAll(tracks, random)
    val others = tracks.filter { it.id != anchorTrackId }.toMutableList()
    for (i in others.lastIndex downTo 1) {
      val j = random.nextInt(i + 1)
      val tmp = others[i]
      others[i] = others[j]
      others[j] = tmp
    }
    val combined = listOf(anchor) + others
    return combined.mapIndexed { index, track -> track.copy(playOrder = index) }
  }

  fun sequentialOrder(tracks: List<TrackEntity>): List<TrackEntity> {
    return tracks
      .sortedBy { it.originalOrder }
      .mapIndexed { index, track -> track.copy(playOrder = index) }
  }
}
