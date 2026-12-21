package com.wallhub.android.data.steam

import android.util.Log
import com.wallhub.android.core.model.WALLPAPER_ENGINE_APP_ID
import java.io.IOException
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
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Unified author-page read: one request to the author's workshop-files page feeds name, author
 * avatar URL and follower count together, so the author header never fans out into three endpoints.
 *
 * Markup contract (observed 2026-12-14, single sample — feasibility, not a stability promise):
 * - name: `<title>Steam Community :: <name> :: Workshop Items</title>`, falling back to the
 *   profile-link text for the same account id;
 * - followers: the `followStat` number immediately preceding the `followStatName` label, windowed
 *   so unrelated numbers elsewhere on the page can never be mistaken for the count;
 * - avatar: the first image-like `avatars.<cdn>.steamstatic.com` URL **inside an anchor to
 *   the author's own profile** (the uploader avatar on the author card, wrapped in `playerAvatar`).
 *   The URL is taken as given (src/srcset candidate, host + image-path validated) — hashes are never
 *   parsed or re-assembled, so hash length variants cannot defeat the read. Scoping to the author
 *   anchor keeps comment avatars or future page furniture out; workshop thumbnails live on
 *   `shared.fastly.steamstatic.com` and are excluded by host regardless.
 *
 * Safety mirrors the follower reader: 30-minute process-local cache, in-flight merge per author,
 * degrade-to-cache on failed reads, marked 429/private outcomes, and sanitized diagnostics (status
 * codes, byte-presence flags, exception types — never URLs, HTML or user data).
 */
object AuthorWorkshopPageReader {

    private const val TAG = "WallHubAuthorPage"
    private const val CACHE_TTL_MILLIS = 30 * 60 * 1000L
    private const val USER_AGENT = "WallHub-Android/0.5 (Public Workshop Browser)"

    private val lock = Any()
    private val cache = mutableMapOf<Long, CacheEntry>()
    private val inFlight = mutableMapOf<Long, Deferred<Snapshot>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One author-page read outcome; `parsed` marks that at least one field was actually found. */
    data class Snapshot(
        val name: String? = null,
        val avatarUrl: String? = null,
        val followers: Long? = null,
        val rateLimited: Boolean = false,
        val privateProfile: Boolean = false,
        val parsed: Boolean = false,
    )

    private data class CacheEntry(
        val snapshot: Snapshot,
        val storedAt: Long,
    )

    /** Test-only seam: ages the cached entry beyond the TTL so the next read re-fetches. */
    internal fun expireCacheEntryForTest(steamId: Long) {
        synchronized(lock) {
            cache[steamId]?.let { cache[steamId] = it.copy(storedAt = it.storedAt - CACHE_TTL_MILLIS - 1_000L) }
        }
    }

    suspend fun fetch(client: OkHttpClient, steamId: Long): Snapshot {
        val fresh =
            synchronized(lock) {
                cache[steamId]?.takeIf { System.currentTimeMillis() - it.storedAt <= CACHE_TTL_MILLIS }
            }?.snapshot
        if (fresh != null) return fresh

        val deferred =
            synchronized(lock) {
                inFlight[steamId]
                    ?: scope
                        .async { runFetch(client, steamId) }
                        .also { inFlight[steamId] = it }
            }
        val outcome = runCatching { deferred.await() }.getOrElse { Snapshot() }
        synchronized(lock) { inFlight.remove(steamId, deferred) }

        if (outcome.parsed) {
            synchronized(lock) { cache[steamId] = CacheEntry(outcome, System.currentTimeMillis()) }
            return outcome
        }
        // Failed read (including rate limiting): degrade to the last known snapshot when one exists.
        val degraded = synchronized(lock) { cache[steamId]?.snapshot }
        if (degraded != null) {
            logDiagnostics { Log.i(TAG, "author page degraded-to-cache steamId=$steamId followers=${degraded.followers}") }
        }
        return degraded ?: outcome
    }

    private suspend fun runFetch(client: OkHttpClient, steamId: Long): Snapshot =
        withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            runCatching {
                val request =
                    Request
                        .Builder()
                        .url("https://steamcommunity.com/profiles/$steamId/myworkshopfiles/?appid=$WALLPAPER_ENGINE_APP_ID")
                        .header("User-Agent", USER_AGENT)
                        .build()
                val (code, html) = execute(client, request)
                when {
                    code == 429 -> {
                        logDiagnostics { Log.w(TAG, "author page rate-limited steamId=$steamId") }
                        Snapshot(rateLimited = true)
                    }
                    code !in 200..299 -> {
                        logDiagnostics { Log.w(TAG, "author page http-failure steamId=$steamId code=$code") }
                        Snapshot()
                    }
                    else -> {
                        val snapshot = parse(html, steamId)
                        // Sanitized presence flags for an avatar parse miss: booleans/counts only,
                        // never the HTML itself (device evidence 0.9.80: page read parses name and
                        // followers but the avatar stays null on device).
                        if (snapshot.avatarUrl == null && snapshot.name != null) {
                            logDiagnostics { Log.i(TAG, "author avatar miss steamId=$steamId ${avatarMissFlags(html)}") }
                        }
                        logDiagnostics {
                            Log.i(
                                TAG,
                                "author page read steamId=$steamId name=${snapshot.name != null} " +
                                    "avatar=${snapshot.avatarUrl != null} followers=${snapshot.followers != null} " +
                                    "ms=${System.currentTimeMillis() - startedAt}",
                            )
                        }
                        snapshot
                    }
                }
            }.getOrElse {
                // Exception type only: messages can carry request URLs and response fragments.
                logDiagnostics { Log.w(TAG, "author page read-error steamId=$steamId type=${it::class.simpleName}") }
                Snapshot()
            }
        }

    private fun parse(html: String, steamId: Long): Snapshot {
        // Private pages keep their marker but no longer short-circuit: the real anonymous capture of
        // a private profile (myworkshopfiles 302 -> profile page) carries the public display name
        // and header avatar in the same response, so those fields are extracted while followers
        // stay unavailable (never guessed, never surfaced from the private page).
        val privateProfile = isPrivateProfile(html)
        val name =
            TITLE_NAME.find(html)?.groupValues?.get(1)?.trim()?.takeIf(String::isNotEmpty)
                ?: PROFILE_LINK_NAME(steamId).find(html)?.groupValues?.get(1)?.trim()?.takeIf(String::isNotEmpty)
                ?: profilePersonaName(html, steamId)
        val followers = if (privateProfile) null else followersFrom(html)
        val avatar = headerAvatar(html) ?: profileHeaderAvatar(html, steamId) ?: uploaderAvatar(html, steamId)
        return Snapshot(
            name = name,
            avatarUrl = avatar,
            followers = followers,
            privateProfile = privateProfile,
            parsed = name != null || followers != null || avatar != null || privateProfile,
        )
    }

    /**
     * Profile-page display name, attribution-guarded: the embedded g_rgProfileData steamid must
     * equal the requested author, otherwise neither the two-part page title nor the persona span
     * is trusted (a redirect landing on somebody else's page must not attribute names).
     */
    private fun profilePersonaName(html: String, steamId: Long): String? {
        if (!PROFILE_STEAM_ID(steamId).containsMatchIn(html)) return null
        return PROFILE_TITLE_NAME.find(html)?.groupValues?.get(1)?.trim()?.takeIf(String::isNotEmpty)
            ?: ACTUAL_PERSONA_NAME.find(html)?.groupValues?.get(1)?.trim()?.takeIf(String::isNotEmpty)
    }

    /**
     * Header avatar on the profile page variant: the avatar picture sits inside the
     * playerAvatarAutoSizeInner block (or the playerAvatar header div when the auto-size wrapper is
     * absent); the first allowlisted Steam static-image URL in that window is the avatar, scoped
     * away from workshop thumbnails outside the header.
     */
    private fun profileHeaderAvatar(html: String, steamId: Long): String? {
        // Same attribution guard as the profile name: a redirect landing on another profile must
        // not contribute an avatar either.
        if (!PROFILE_STEAM_ID(steamId).containsMatchIn(html)) return null
        val start = html.indexOf("playerAvatarAutoSizeInner").takeIf { it >= 0 }
            ?: html.indexOf("class=\"playerAvatar").takeIf { it >= 0 }
            ?: return null
        val window = html.substring(start, minOf(html.length, start + HEADER_AVATAR_WINDOW))
        return AVATAR_CANDIDATE
            .findAll(window)
            .firstOrNull { isAvatarCdnImageUrl(it.value) }
            ?.value
            ?.let(::schemeNormalized)
    }

    /**
     * Strict adjacency only: the count div must close directly into the title container that
     * carries the Followers label. A windowed "last number before the label" rule mis-parsed a
     * real page variant (device evidence 0.9.70: rendered 10 for an author with 6.7万 followers),
     * so any non-adjacent structure now yields null (unavailable) instead of a guessed number.
     * The label accepts the singular "Follower" form Steam uses for a count of 1.
     */
    private fun followersFrom(html: String): Long? =
        FOLLOW_STATS_BLOCK.find(html)?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull()

    /** The avatar is only trusted inside an anchor to the author's own profile (uploader avatar). */
    private fun uploaderAvatar(html: String, steamId: Long): String? {
        AUTHOR_ANCHOR(steamId).findAll(html).forEach { anchor ->
            AVATAR_CANDIDATE.findAll(anchor.value).forEach { candidate ->
                if (isAvatarCdnImageUrl(candidate.value)) return schemeNormalized(candidate.value)
            }
        }
        return null
    }

    /**
     * Primary avatar source: the profile header block (#HeaderUserAvatar). Real Steam DOM puts the
     * playerAvatar class on the div INSIDE the header anchor (the anchor itself carries only href),
     * and the first picture inside the anchor is the profile_avatar_frame decoy (a shared.fastly/
     * akamai items png) that must never be taken as the avatar; the true avatar picture follows on
     * the avatars CDN (jpg) or as an animated gif. Scope: first anchor in the header window, frame
     * block stripped, then first allowlisted Steam static-image url.
     */
    private fun headerAvatar(html: String): String? {
        val start = html.indexOf(HEADER_AVATAR_MARKER)
        if (start < 0) return null
        val window = html.substring(start, minOf(html.length, start + HEADER_AVATAR_WINDOW))
        // The window may open on a leading navigation anchor (device evidence 0.9.84: the first
        // anchor in the header window was not the avatar anchor on some regional variants), so the
        // first three anchors are tried in order and the first allowlisted picture wins.
        for (anchor in HEADER_ANCHOR.findAll(window).take(3)) {
            val body = PROFILE_AVATAR_FRAME.replace(anchor.value, "")
            AVATAR_CANDIDATE.findAll(body).firstOrNull { isAvatarCdnImageUrl(it.value) }?.let {
                return schemeNormalized(it.value)
            }
        }
        return null
    }

    /** Scheme-relative asset URLs are https in practice (Coil needs an absolute URL). */
    private fun schemeNormalized(url: String): String = if (url.startsWith("//")) "https:$url" else url

    /** Official Steam static-image hosts only; the URL is used exactly as provided (no hash work). */
    private fun isAvatarCdnImageUrl(url: String): Boolean {
        val rest = url.removePrefix("https://").removePrefix("http://").removePrefix("//")
        val host = rest.substringBefore('/')
        // shared.<cdn>.steamstatic.com carries animated header avatars (gifs) inside the header scope;
        // avatars.<cdn>.steamstatic.com carries the plain avatar jpgs. Header scoping plus the frame
        // strip keep workshop thumbnails (same hosts, outside the header anchor) out of consideration.
        // Device evidence 0.9.83/0.9.86: regional edges of the enhanced lane rewrite static hosts to
        // regional CDN mirrors (shared.cdn.queniuqe.com, shared.st.dl.eccdnx.com — both verified to
        // serve the same avatar assets), so those families are allowlisted alongside the global one.
        val hostAllowed =
            host.matches(Regex("shared\\.[a-z0-9.-]+\\.(?:steamstatic|queniuqe|eccdnx)\\.com")) ||
                host.matches(Regex("avatars\\.[a-z0-9.-]+\\.(?:steamstatic|queniuqe|eccdnx)\\.com"))
        if (!hostAllowed) return false
        val path = rest.substringAfter('/').substringBefore('?')
        return path.endsWith(".jpg") || path.endsWith(".png") || path.endsWith(".webp") || path.endsWith(".gif")
    }

    /**
     * Sanitized diagnostics for an avatar parse miss: presence flags and counts only (never the
     * HTML, URLs or titles), so a device miss can be localised to the missing stage: header marker,
     * first anchor window, frame strip, allowlisted candidate inside the window, or the absence of
     * any avatars/shared CDN url / protocol-relative form in the whole document.
     */
    private fun avatarMissFlags(html: String): String {
        val start = html.indexOf(HEADER_AVATAR_MARKER)
        val window = if (start < 0) "" else html.substring(start, minOf(html.length, start + HEADER_AVATAR_WINDOW))
        val anchor = HEADER_ANCHOR.find(window)
        val body = anchor?.let { PROFILE_AVATAR_FRAME.replace(it.value, "") }.orEmpty()
        // Candidate hosts inside the header anchor bodies (hostnames only, DIAG convention):
        // image-extension candidates and extension-less candidates separately, to localise which
        // host/URL form the regional variant serves without logging the page itself.
        val (imgHosts, plainHosts) =
            HEADER_ANCHOR
                .findAll(window)
                .take(3)
                .flatMap { a -> AVATAR_CANDIDATE.findAll(PROFILE_AVATAR_FRAME.replace(a.value, "")) }
                .map { it.value.substringAfter("//").substringBefore('/') }
                .toSet()
                .let { hosts ->
                    val img =
                        HEADER_ANCHOR
                            .findAll(window)
                            .take(3)
                            .flatMap { a -> AVATAR_CANDIDATE.findAll(PROFILE_AVATAR_FRAME.replace(a.value, "")) }
                            .map { it.value }
                            .filter { v -> v.substringAfterLast('/').substringBefore('?').matches(Regex(".*\\.(jpg|png|webp|gif)", RegexOption.IGNORE_CASE)) }
                            .map { it.substringAfter("//").substringBefore('/') }
                            .toSet()
                    hosts to (hosts - img)
                }
        return "header=${start >= 0} anchor=${anchor != null} frame=${anchor != null && body != anchor.value} " +
            "winCand=${AVATAR_CANDIDATE.findAll(body).any { isAvatarCdnImageUrl(it.value) }} " +
            "docAvatars=${AVATAR_HOST_MARKER.containsMatchIn(html)} docShared=${SHARED_HOST_MARKER.containsMatchIn(html)} " +
            "docCommunity=${COMMUNITY_HOST_MARKER.containsMatchIn(html)} docStatic=${html.contains("steamstatic.com")} " +
            "protoRel=${html.contains("//avatars.") || html.contains("//shared.")} imgHosts=${imgHosts.joinToString(",")} plainHosts=${plainHosts.joinToString(",")} " +
            "chars=${html.length}"
    }

    private fun isPrivateProfile(html: String): Boolean =
        html.contains("profile_private", ignoreCase = true) ||
            html.contains("is private", ignoreCase = true) ||
            html.contains("private profile", ignoreCase = true)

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

    private inline fun logDiagnostics(block: () -> Unit) {
        runCatching { block() }
    }

    private val TITLE_NAME =
        Regex("<title>\\s*Steam Community :: (.+?) :: Workshop Items\\s*</title>", RegexOption.DOT_MATCHES_ALL)

    // Scheme-agnostic asset URL: matches both absolute ("https://host/path") and scheme-relative
    // ("//host/path") forms — device evidence 0.9.83: some enhanced-lane edges serve the regional
    // CDN assets without a scheme. Extraction normalizes to https (Coil needs an absolute URL).
    private val AVATAR_CANDIDATE = Regex("//[a-z0-9.-]+/[^\\s\"'<>]+")
    private val AVATAR_HOST_MARKER = Regex("https://avatars\\.[a-z0-9.-]+\\.(?:steamstatic|queniuqe|eccdnx)\\.com")
    private val SHARED_HOST_MARKER = Regex("https://shared\\.[a-z0-9.-]+\\.(?:steamstatic|queniuqe|eccdnx)\\.com")
    private val COMMUNITY_HOST_MARKER = Regex("https://community\\.[a-z0-9.-]+\\.steamstatic\\.com")

    private const val HEADER_AVATAR_MARKER = "HeaderUserAvatar"
    private const val HEADER_AVATAR_WINDOW = 4000

    private val HEADER_ANCHOR =
        Regex("<a\\s[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)

    private val PROFILE_AVATAR_FRAME =
        Regex("<div[^>]*class=\"[^\"]*profile_avatar_frame[^\"]*\"[^>]*>.*?</div>", RegexOption.DOT_MATCHES_ALL)

    private fun AUTHOR_ANCHOR(steamId: Long): Regex =
        Regex("<a[^>]*href=\"https://steamcommunity\\.com/profiles/$steamId[^\"]*\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)

    private val FOLLOW_STATS_BLOCK =
        Regex(
            """followStat">\s*([\d,]+)\s*</div>\s*</div>\s*<div class="followStatsTitleContainer">\s*<div class="followStatName">\s*Followers?""",
        )

    private fun PROFILE_LINK_NAME(steamId: Long): Regex =
        Regex("<a[^>]*href=\"https://steamcommunity\\.com/profiles/$steamId[^\"]*\"[^>]*>\\s*([^<]{1,60})\\s*</a>")

    /** Two-part community page title (profile variant, no ":: Workshop Items" suffix). */
    private val PROFILE_TITLE_NAME =
        Regex("<title>\\s*Steam Community :: (.+?)\\s*</title>", RegexOption.DOT_MATCHES_ALL)

    private val ACTUAL_PERSONA_NAME =
        Regex("<span class=\"actual_persona_name\">([^<]+)</span>")

    /** Attribution guard: the embedded profile data must name the requested author. */
    private fun PROFILE_STEAM_ID(steamId: Long): Regex =
        Regex("\"steamid\"\\s*:\\s*\"$steamId\"")
}