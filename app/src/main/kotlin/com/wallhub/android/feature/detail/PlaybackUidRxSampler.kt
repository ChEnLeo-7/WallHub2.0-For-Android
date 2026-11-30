package com.wallhub.android.feature.detail

internal data class PlaybackUidRxSample(
    val totalBytes: Long,
    val deltaBytes: Long,
    val bytesPerSecond: Long,
    val valid: Boolean,
)

/** Computes passive UID receive throughput; this includes all app traffic, not only video CDN bytes. */
internal class PlaybackUidRxSampler {
    private var previousBytes = INVALID_COUNTER
    private var previousAtMs = INVALID_COUNTER

    fun sample(
        totalBytes: Long,
        atMs: Long,
    ): PlaybackUidRxSample {
        if (totalBytes < 0L || atMs < 0L) {
            previousBytes = INVALID_COUNTER
            previousAtMs = INVALID_COUNTER
            return PlaybackUidRxSample(totalBytes, 0L, 0L, false)
        }
        val elapsedMs = atMs - previousAtMs
        if (previousBytes < 0L || previousAtMs < 0L) return resetBaseline(totalBytes, atMs)
        if (elapsedMs <= 0L || totalBytes < previousBytes) return resetBaseline(totalBytes, atMs)
        val deltaBytes = totalBytes - previousBytes
        previousBytes = totalBytes
        previousAtMs = atMs
        val bytesPerSecond = (deltaBytes.toDouble() * 1000.0 / elapsedMs).toLong()
        return PlaybackUidRxSample(totalBytes, deltaBytes, bytesPerSecond, true)
    }

    private fun resetBaseline(
        totalBytes: Long,
        atMs: Long,
    ): PlaybackUidRxSample {
        previousBytes = totalBytes
        previousAtMs = atMs
        return PlaybackUidRxSample(totalBytes, 0L, 0L, false)
    }

    private companion object {
        const val INVALID_COUNTER = -1L
    }
}
