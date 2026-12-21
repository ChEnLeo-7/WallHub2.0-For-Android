package com.wallhub.android.data.steam

import android.util.Log
import com.wallhub.android.core.model.AuthorFollowersOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Anonymous read of a public Steam community profile page for author stats the CM SDK lane
 * does not expose (follower count). Privacy-restricted or failed reads are reported as a
 * marked outcome so the UI can show a clear notice instead of an unknown error.
 *
 * Steam rate-limits anonymous profile reads per IP, so successful counts are kept in a
 * process-local cache with a 30-minute TTL, concurrent/repeat requests for one author are
 * merged into a single flight, and a failed read falls back to the last known count when one
 * exists (so rate limiting degrades to a cached value, or an explicit rate-limit notice only
 * when nothing was ever seen).
 */
internal object SteamCommunityProfileReader {

    /** Field-diagnostic tag for the author-page follower read; carries no cookies or account data. */
    private const val TAG = "WallHubAuthorPage"

    private const val USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"

    private const val FOLLOWERS_TTL_MILLIS = 30 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val cache = mutableMapOf<Long, CacheEntry>()
    private val inFlight = mutableMapOf<Long, Deferred<AuthorFollowersOutcome>>()

    private class CacheEntry(
        val outcome: AuthorFollowersOutcome,
        val storedAt: Long,
    )

    /** Field diagnostics must never break the read itself; unit-test JVMs lack the native Log binding. */
    private inline fun logDiagnostics(block: () -> Unit) {
        runCatching { block() }
    }

    suspend fun fetch(
        client: OkHttpClient,
        steamId: Long,
        sessionCookie: String? = null,
    ): AuthorFollowersOutcome {
        val fresh =
            synchronized(lock) {
                cache[steamId]?.takeIf { System.currentTimeMillis() - it.storedAt <= FOLLOWERS_TTL_MILLIS }
            }?.outcome
        if (fresh != null) return fresh

        val deferred =
            synchronized(lock) {
                inFlight[steamId]
                    ?: scope
                        .async { runFetch(client, steamId, sessionCookie) }
                        .also { inFlight[steamId] = it }
            }
        val outcome = runCatching { deferred.await() }.getOrElse { AuthorFollowersOutcome() }
        synchronized(lock) { inFlight.remove(steamId, deferred) }

        if (outcome.followers != null) {
            synchronized(lock) { cache[steamId] = CacheEntry(outcome, System.currentTimeMillis()) }
            return outcome
        }
        // Failed read (including rate limiting): degrade to the last known count when one exists.
        val degraded = synchronized(lock) { cache[steamId]?.outcome }
        if (degraded != null) {
            logDiagnostics { Log.i(TAG, "followers degraded-to-cache steamId=$steamId count=${degraded.followers}") }
        }
        return degraded ?: outcome
    }

    private suspend fun runFetch(
        client: OkHttpClient,
        steamId: Long,
        sessionCookie: String?,
    ): AuthorFollowersOutcome =
        withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            runCatching {
                val request =
                    Request
                        .Builder()
                        // `l=english` pins the page language so the "Followers" label fallback in
                        // parseFollowers stays deterministic regardless of Steam's locale inference.
                        .url("https://steamcommunity.com/profiles/$steamId/?l=english")
                        .header("User-Agent", USER_AGENT)
                        .apply {
                            if (!sessionCookie.isNullOrBlank()) {
                                header("Cookie", "steamLoginSecure=$sessionCookie")
                            }
                        }.build()
                val (code, html) = execute(client, request)
                when {
                    code == 429 -> {
                        logDiagnostics { Log.w(TAG, "followers rate-limited steamId=$steamId") }
                        AuthorFollowersOutcome(rateLimited = true)
                    }
                    code !in 200..299 -> {
                        logDiagnostics { Log.w(TAG, "followers http-failure steamId=$steamId code=$code") }
                        AuthorFollowersOutcome()
                    }
                    else -> {
                        val followers = parseFollowers(html)
                        when {
                            followers != null -> {
                                logDiagnostics {
                                    Log.i(
                                        TAG,
                                        "followers read steamId=$steamId count=$followers " +
                                            "ms=${System.currentTimeMillis() - startedAt}",
                                    )
                                }
                                AuthorFollowersOutcome(followers = followers)
                            }
                            isPrivateProfile(html) -> {
                                logDiagnostics { Log.i(TAG, "followers private steamId=$steamId") }
                                AuthorFollowersOutcome(privateProfile = true)
                            }
                            else -> {
                                logDiagnostics {
                                    Log.w(
                                        TAG,
                                        "followers parse-miss steamId=$steamId code=$code bytes=${html.length} " +
                                            "centerCount=${html.contains("profile_header_centerCount")} " +
                                            "followersLabel=${html.contains("Followers")}",
                                    )
                                }
                                AuthorFollowersOutcome()
                            }
                        }
                    }
                }
            }.getOrElse {
                // Exception type only: messages can carry request URLs and response fragments.
                logDiagnostics { Log.w(TAG, "followers read-error steamId=$steamId type=${it::class.simpleName}") }
                AuthorFollowersOutcome()
            }
        }

    private suspend fun execute(
        client: OkHttpClient,
        request: Request,
    ): Pair<Int, String> =
        suspendCancellableCoroutine { continuation ->
            client
                .newCall(request)
                .enqueue(
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            continuation.resumeWithException(e)
                        }

                        override fun onResponse(call: Call, response: Response) {
                            response.use { continuation.resume(it.code to it.body?.string().orEmpty()) }
                        }
                    },
                )
        }

    /** Follower count lives in the showcase stats block; a text-window fallback covers markup drift. */
    private fun parseFollowers(html: String): Long? {
        Regex("profile_header_centerCount[^>]*>\\s*([\\d,]+)").find(html)?.let {
            return it.groupValues[1].replace(",", "").toLongOrNull()
        }
        val label = html.indexOf("Followers")
        if (label > 0) {
            val window = html.substring((label - 160).coerceAtLeast(0), label)
            Regex("[\\d,]+").findAll(window).lastOrNull()?.let {
                return it.value.replace(",", "").toLongOrNull()
            }
        }
        return null
    }

    private fun isPrivateProfile(html: String): Boolean =
        html.contains("profile_private", ignoreCase = true) ||
            html.contains("is private", ignoreCase = true) ||
            html.contains("private profile", ignoreCase = true)
}