package com.wallhub.android.feature.home

import java.net.URI

/**
 * Steam's image CDN accepts the same sizing query the desktop client uses for Workshop thumbnails.
 * The resize is performed server-side and keeps every animation frame, so a 128 request is still an
 * animated GIF, only smaller. Non-Steam hosts are returned unchanged.
 */
internal fun steamPreviewImageUrl(
    rawUrl: String,
    targetPx: Int,
): String {
    if (rawUrl.isBlank() || rawUrl.contains("imw=", ignoreCase = true)) return rawUrl
    val host = runCatching { URI(rawUrl).host }.getOrNull()?.lowercase() ?: return rawUrl
    if (!host.isSteamImageHost()) return rawUrl
    val bucket =
        when {
            targetPx <= 128 -> 128
            targetPx <= 256 -> 256
            else -> 384
        }
    val separator = if (rawUrl.contains('?')) '&' else '?'
    return rawUrl + separator + "imw=$bucket&imh=$bucket&ima=fit&impolicy=Letterbox"
}

private fun String.isSteamImageHost(): Boolean =
    endsWith(".steamusercontent.com") ||
        endsWith(".steamstatic.com") ||
        endsWith(".akamaihd.net")
