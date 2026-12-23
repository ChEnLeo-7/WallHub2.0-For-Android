package com.wallhub.android.core.network

/**
 * Single source of truth for the wallpaper-cover connection layer.
 *
 * The official Wallpaper Engine client's reverse-engineering research in this repo documents the
 * discover/search request shape but never publishes cover-connection numbers, so every value here
 * is the app's own existing explicit setting, lifted unchanged into one place: the OkHttp client
 * that feeds every cover image, the home cover prefetcher, and the downloads-page cover cards all
 * read from this object instead of carrying private copies.
 *
 * Video and original-file downloads keep their own worker/pool configuration and are deliberately
 * not routed through here.
 */
object WallHubCoverNetwork {
    /** Total concurrent requests the cover image client may hold open. */
    const val IMAGE_CLIENT_MAX_REQUESTS = 128

    /** Per-host concurrent cover requests; the proxy throttles per connection, so throughput scales with lanes. */
    const val IMAGE_CLIENT_MAX_REQUESTS_PER_HOST = 64

    /** Idle connections kept in the cover client's pool. */
    const val IMAGE_CLIENT_MAX_IDLE_CONNECTIONS = 128

    /** Keep-alive duration for pooled cover connections. */
    const val IMAGE_CLIENT_KEEP_ALIVE_MINUTES = 5L

    /** How many home covers are prefetched in parallel. */
    const val HOME_COVER_PREFETCH_CONCURRENCY = 4

    /** Upper bound of prefetched covers per home batch. */
    const val HOME_COVER_PREFETCH_MAX_ITEMS = 100

    /** Debounce before a prefetch batch is dispatched after the last scroll change. */
    const val HOME_COVER_PREFETCH_DEBOUNCE_MS = 120L
}