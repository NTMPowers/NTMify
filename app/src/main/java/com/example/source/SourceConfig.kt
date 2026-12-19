package com.example.source

import kotlin.math.min

/**
 * Central configuration for network/storage connection timeouts, retry backoff intervals,
 * and low-frequency availability checks. All source components read from here so behavior
 * stays consistent across SMB, ZeroConfig, USB, and playback recovery.
 */
object SourceConfig {
  /** TCP/SMB connection & request timeout: fast enough to skip dead hosts quickly, tolerant of slow LAN/VPN. */
  const val SMB_CONNECT_TIMEOUT_MS: Long = 4_500L

  /** TCP socket reachability probe timeout (used before full SMB handshake). */
  const val TCP_PROBE_TIMEOUT_MS: Int = 2_500

  /** ZeroConfig mDNS service resolution timeout per discovered server. */
  const val ZEROCONFIG_RESOLVE_TIMEOUT_MS: Long = 4_500L

  /** Initial backoff delay after a source becomes unavailable. */
  const val INITIAL_RETRY_BACKOFF_MS: Long = 5_000L

  /** Exponential backoff multiplier applied on consecutive failures. */
  const val RETRY_BACKOFF_MULTIPLIER: Int = 2

  /** Maximum interval between retries for a source known to be unavailable. */
  const val MAX_RETRY_BACKOFF_MS: Long = 60_000L

  /** Low-frequency wake interval for the background availability monitor (never a tight loop). */
  const val MONITOR_CHECK_INTERVAL_MS: Long = 5_000L

  /** Brief delay before retrying an actively playing track once on a transient error. */
  const val ACTIVE_TRACK_RETRY_DELAY_MS: Long = 350L

  /** Brief delay before advancing to the next available track after a confirmed track failure. */
  const val SKIP_TO_NEXT_DELAY_MS: Long = 200L

  /** Maximum number of consecutive track skips during a single failure sweep before waiting. */
  const val MAX_CONSECUTIVE_SKIP_CHECK: Int = 100

  /**
   * Computes exponential backoff capped at [MAX_RETRY_BACKOFF_MS].
   * [consecutiveFailures] is 1-based (1 -> initial backoff, 2 -> 2x, etc.).
   */
  fun computeBackoffMs(consecutiveFailures: Int): Long {
    if (consecutiveFailures <= 1) return INITIAL_RETRY_BACKOFF_MS
    var delay = INITIAL_RETRY_BACKOFF_MS
    repeat((consecutiveFailures - 1).coerceAtMost(10)) {
      delay = min(delay * RETRY_BACKOFF_MULTIPLIER, MAX_RETRY_BACKOFF_MS)
    }
    return delay
  }
}
