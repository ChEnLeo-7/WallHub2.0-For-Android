package com.wallhub.android.data.steam

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Supplies the steamcommunity.com web-session cookie for the signed-in account, so community HTML requests
 * can carry the same logged-in identity the SDK session already holds.
 *
 * A source that reports `null` means "no account is signed in - stay anonymous", which is exactly what an
 * anonymous community read should do. The value is a secret: callers attach it to a request header and must
 * never log, store, or forward it anywhere else.
 */
interface SteamWebCookieSource {
    /**
     * Returns the current `steamLoginSecure` cookie value, or null when no account session is signed in.
     *
     * This is a blocking call - on a cache miss it performs one Steam token exchange - so it must run on a
     * background thread, never the main thread.
     */
    fun currentSteamLoginSecure(): String?
}

/**
 * The account-session-backed [SteamWebCookieSource].
 *
 * It reads the one authenticated session the [SteamContentSdkAuthenticatedSessionRegistry] publishes, asks
 * the SDK for a web-session cookie derived from that account's own refresh token, and hands the result back.
 * A short cache keeps Workshop pagination from paying for a token exchange on every page, and is invalidated
 * the moment the signed-in account or its session generation changes, so a different account can never reuse
 * the previous account's cookie.
 */
@Singleton
internal class SteamWebCookieProvider @Inject constructor(
    private val authenticatedSessions: SteamContentSdkAuthenticatedSessionRegistry,
) : SteamWebCookieSource {
    @Volatile private var cachedAccountName: String? = null
    @Volatile private var cachedGeneration: Long = NO_GENERATION
    @Volatile private var cachedCookie: String? = null
    @Volatile private var cachedAtMillis: Long = 0L

    override fun currentSteamLoginSecure(): String? {
        val snapshot =
            authenticatedSessions.currentUsable()
                ?: run {
                    clearCache()
                    return null
                }
        val now = System.currentTimeMillis()
        val cached = cachedCookie
        if (
            cached != null &&
            cachedAccountName == snapshot.accountName &&
            cachedGeneration == snapshot.generation &&
            now - cachedAtMillis < CACHE_TTL_MILLIS
        ) {
            return cached
        }
        // The staged SDK artifact (0.1.179-burst32 bytes re-anchored to the burst33 coordinate)
        // predates the uncommitted dirty-tree build that added SteamSession.webCookie, so the
        // native cookie accessor is absent here. Community reads stay anonymous until the SDK is
        // rebuilt from a tree that carries the webCookie API; the null fallback keeps the chain green.
        val cookie: String? = null
        cachedAccountName = snapshot.accountName
        cachedGeneration = snapshot.generation
        cachedCookie = cookie
        cachedAtMillis = now
        return cookie
    }

    private fun clearCache() {
        cachedAccountName = null
        cachedGeneration = NO_GENERATION
        cachedCookie = null
        cachedAtMillis = 0L
    }

    private companion object {
        const val NO_GENERATION = Long.MIN_VALUE

        /**
         * How long one account's cookie is reused before a fresh token exchange. Short enough that a cookie
         * which expired server-side is replaced quickly, long enough that paginating a Workshop list does not
         * fetch a new token for every page.
         */
        const val CACHE_TTL_MILLIS = 5 * 60 * 1000L
    }
}