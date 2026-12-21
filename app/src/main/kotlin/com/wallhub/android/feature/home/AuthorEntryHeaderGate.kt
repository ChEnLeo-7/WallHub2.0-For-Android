package com.wallhub.android.feature.home

/**
 * Demand-only entry gate for the author header read.
 *
 * The author destination's ViewModel already carries its creatorId in the navigation argument at
 * construction, so the header read can start there instead of waiting for the composition
 * LaunchedEffect. The composition dispatch still arrives once and must be suppressed exactly once
 * for the same id: that removes the duplicated entry work (and prevents a fast first failure from
 * re-triggering a second read through the overlapping dispatch) while leaving guards, refresh
 * retries and caching policies untouched. Plain JVM-testable seam, no Android dependencies.
 */
internal class AuthorEntryHeaderGate {

    private var suppressId: Long? = null

    /** Starts the header read once for an author destination; no-op for non-author states. */
    fun startIfAuthor(creatorId: String?, start: (Long) -> Unit) {
        val steamId = creatorId?.toLongOrNull() ?: return
        suppressId = steamId
        start(steamId)
    }

    /** True when this dispatch is the overlapping composition dispatch for the started author. */
    fun consume(steamId: Long): Boolean {
        if (suppressId == steamId) {
            suppressId = null
            return true
        }
        return false
    }
}