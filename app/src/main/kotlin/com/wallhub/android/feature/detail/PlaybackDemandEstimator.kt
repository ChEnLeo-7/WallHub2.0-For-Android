package com.wallhub.android.feature.detail

internal data class PlaybackDemandEstimate(
    val bufferedBytes: Long,
    val bitrateBitsPerSecond: Long,
    val deliveredBytesPerSecond: Long,
)

/** Converts Media3's time feedback into a bounded byte demand for the rolling SDK prefetcher. */
internal class PlaybackDemandEstimator(
    private val minBytes: Long = 256L * 1024L,
    private val maxBytes: Long = 24L * 1024L * 1024L,
) {
    private var lastBitrateBitsPerSecond = 0L
    init {
        require(minBytes > 0L)
        require(minBytes <= maxBytes)
    }

    fun estimate(
        bufferedDurationMs: Long,
        mediaBitrateBitsPerSecond: Long,
        deliveredBytesPerSecond: Long,
    ): PlaybackDemandEstimate {
        val safeDelivered = deliveredBytesPerSecond.coerceAtLeast(0L)
        val safeMediaBitrate = mediaBitrateBitsPerSecond.coerceAtLeast(0L)
        val measuredBitrate = safeMediaBitrate.takeIf { it > 0L } ?: safeDelivered.saturatingMultiply(8L)
        if (measuredBitrate > 0L) lastBitrateBitsPerSecond = measuredBitrate
        val effectiveBitrate = lastBitrateBitsPerSecond
        val bufferedBytes =
            if (effectiveBitrate == 0L || bufferedDurationMs <= 0L) {
                0L
            } else {
                effectiveBitrate
                    .saturatingMultiply(bufferedDurationMs)
                    .div(8_000L)
                    .coerceIn(0L, maxBytes)
            }
        return PlaybackDemandEstimate(
            bufferedBytes = bufferedBytes,
            bitrateBitsPerSecond = effectiveBitrate,
            deliveredBytesPerSecond = safeDelivered,
        )
    }

    private fun Long.saturatingMultiply(other: Long): Long =
        if (this == 0L || other == 0L) 0L else if (this > Long.MAX_VALUE / other) Long.MAX_VALUE else this * other
}
