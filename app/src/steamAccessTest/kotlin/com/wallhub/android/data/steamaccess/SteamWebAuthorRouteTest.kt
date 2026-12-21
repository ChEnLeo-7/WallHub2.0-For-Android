package com.wallhub.android.data.steamaccess

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression pins for the author-page read route on a network whose DNS substitutes the original
 * Steam host. The persona/followers read asks steamcommunity.com for one author's
 * workshop-files page as `myworkshopfiles/?appid=...`; the eligibility contract must keep the
 * verified web alias in the race for that exact URL shape (device evidence 0.9.79: the trailing
 * slash before the query was rejected, the alias targets were dropped, and the dialer burned its
 * whole budget on poisoned original-host substitutes).
 */
class SteamWebAuthorRouteTest {

    private val personaRequestHead =
        "GET /profiles/76561198281576431/myworkshopfiles/?appid=431960 HTTP/1.1\r\n" +
            "Host: steamcommunity.com\r\n" +
            "User-Agent: WallHub-Android/0.5 (Public Workshop Browser)\r\n" +
            "Connection: close\r\n" +
            "Accept-Encoding: gzip\r\n" +
            "\r\n"

    private val fallbackBrowseHead =
        "GET /profiles/76561198281576431/myworkshopfiles/?appid=431960&p=2&sortmethod=creationorder HTTP/1.1\r\n" +
            "Host: steamcommunity.com\r\n" +
            "User-Agent: WallHub-Android/0.5 (Public Workshop Browser)\r\n" +
            "Connection: close\r\n" +
            "\r\n"

    /** The 301 target shape Steam serves for authors with a custom vanity URL (device capture). */
    private val vanityRedirectHead =
        "GET /id/Price-Of-Missouri/myworkshopfiles?appid=431960 HTTP/1.1\r\n" +
            "Host: steamcommunity.com\r\n" +
            "User-Agent: WallHub-Android/0.5 (Public Workshop Browser)\r\n" +
            "Connection: close\r\n" +
            "\r\n"

    /**
     * The actual vanity redirect the author-works fallback receives on device 0.9.79: Steam normalizes the
     * app's `requiredtags[]` filter into the indexed `requiredtags[0]` form (percent-encoded here). The
     * indexed shape is the same public rating filter and must keep alias eligibility.
     */
    private val indexedRequiredTagsRedirectHead =
        "GET /id/Price-Of-Missouri/myworkshopfiles?appid=431960&p=1&sortmethod=creationorder&requiredtags%5B0%5D=Everyone HTTP/1.1\r\n" +
            "Host: steamcommunity.com\r\n" +
            "User-Agent: WallHub-Android/0.5 (Public Workshop Browser)\r\n" +
            "Connection: close\r\n" +
            "\r\n"

    /** Negative: an indexed parameter outside the approved closure must stay ineligible (fail closed). */
    private val indexedExcludedTagsRedirectHead =
        "GET /id/Price-Of-Missouri/myworkshopfiles?appid=431960&p=1&sortmethod=creationorder&excludedtags%5B0%5D=Everyone HTTP/1.1\r\n" +
            "Host: steamcommunity.com\r\n" +
            "User-Agent: WallHub-Android/0.5 (Public Workshop Browser)\r\n" +
            "Connection: close\r\n" +
            "\r\n"

    /** Public author profile GET (vanity-ownership proof): same-origin, credential-free, query-free. */
    private val profileRequestHead =
        "GET /id/Price-Of-Missouri HTTP/1.1\r\n" +
            "Host: steamcommunity.com\r\n" +
            "User-Agent: WallHub-Android/0.5 (Public Workshop Browser)\r\n" +
            "Connection: close\r\n" +
            "\r\n"

    /** Negative: a profile GET carrying a query parameter is not the query-free proof shape. */
    private val profileQueryHead =
        "GET /id/Price-Of-Missouri?cc=us HTTP/1.1\r\n" +
            "Host: steamcommunity.com\r\n" +
            "User-Agent: WallHub-Android/0.5 (Public Workshop Browser)\r\n" +
            "Connection: close\r\n" +
            "\r\n"

    /** Negative: a profile GET carrying a secret header must drop the alias targets. */
    private val profileSecretHead =
        "GET /id/Price-Of-Missouri HTTP/1.1\r\n" +
            "Host: steamcommunity.com\r\n" +
            "Cookie: steamLoginSecure=secret\r\n" +
            "User-Agent: WallHub-Android/0.5 (Public Workshop Browser)\r\n" +
            "Connection: close\r\n" +
            "\r\n"

    private fun targets(): List<SteamWebDialTarget> {
        val rules = SteamAccessRoutes.webUpstreams("steamcommunity.com")
        assertEquals(2, rules.size)
        return listOf(
            SteamWebDialTarget(rules[0], InetAddress.getByName("23.60.96.107")),
            SteamWebDialTarget(rules[1], InetAddress.getByName("184.27.207.231")),
        )
    }

    @Test
    fun `persona request keeps the verified web alias eligible`() {
        val eligible = steamWebTargetsForRequest("steamcommunity.com", personaRequestHead, targets())
        assertTrue(
            eligible.any { it.rule.tlsAuthority != "steamcommunity.com" },
            "persona request lost the alias targets: ${eligible.map { it.rule.tlsAuthority }}",
        )
    }

    @Test
    fun `persona request counts as a fast-failover anonymous community browse`() {
        assertTrue(usesFastSteamWebFailover("steamcommunity.com", personaRequestHead))
    }

    @Test
    fun `vanity redirect of the author page keeps the verified web alias eligible`() {
        // Device evidence 0.9.79: Steam 301s the numeric author URL to the owner's custom vanity
        // URL; the redirect request must keep alias eligibility or it races only poisoned
        // original-host answers and burns the budget.
        val eligible = steamWebTargetsForRequest("steamcommunity.com", vanityRedirectHead, targets())
        assertTrue(
            eligible.any { it.rule.tlsAuthority != "steamcommunity.com" },
            "vanity redirect lost the alias targets: ${eligible.map { it.rule.tlsAuthority }}",
        )
    }

    @Test
    fun `vanity redirect counts as a fast-failover anonymous community browse`() {
        assertTrue(usesFastSteamWebFailover("steamcommunity.com", vanityRedirectHead))
    }

    @Test
    fun `vanity redirect with the indexed required-tags filter keeps the verified web alias eligible`() {
        // Device evidence 0.9.79: the works fallback's vanity redirect carries requiredtags[0] (the
        // indexed form of requiredtags[]). It is the same public rating filter, so it must keep alias
        // eligibility; without it the redirect races only poisoned original-host answers and fails.
        val eligible = steamWebTargetsForRequest("steamcommunity.com", indexedRequiredTagsRedirectHead, targets())
        assertTrue(
            eligible.any { it.rule.tlsAuthority != "steamcommunity.com" },
            "indexed required-tags redirect lost the alias targets: ${eligible.map { it.rule.tlsAuthority }}",
        )
        assertTrue(usesFastSteamWebFailover("steamcommunity.com", indexedRequiredTagsRedirectHead))
    }

    @Test
    fun `indexed excluded-tags filter stays ineligible and fails closed`() {
        // Negative: the equivalence covers only the proven required-tags index, not every indexed
        // parameter. An indexed excluded-tags filter is outside the approved closure and must drop the
        // alias targets rather than widen eligibility.
        val eligible = steamWebTargetsForRequest("steamcommunity.com", indexedExcludedTagsRedirectHead, targets())
        assertFalse(
            eligible.any { it.rule.tlsAuthority != "steamcommunity.com" },
            "indexed excluded-tags redirect must not gain alias eligibility: ${eligible.map { it.rule.tlsAuthority }}",
        )
    }

    @Test
    fun `public author profile GET keeps the verified web alias eligible`() {
        // The vanity-ownership proof fetches the public author profile (same-origin, no credentials, no
        // query). It must keep alias eligibility so the proof reaches the verified web plane.
        val eligible = steamWebTargetsForRequest("steamcommunity.com", profileRequestHead, targets())
        assertTrue(
            eligible.any { it.rule.tlsAuthority != "steamcommunity.com" },
            "public author profile lost the alias targets: ${eligible.map { it.rule.tlsAuthority }}",
        )
    }

    @Test
    fun `public author profile with a query parameter stays ineligible`() {
        val eligible = steamWebTargetsForRequest("steamcommunity.com", profileQueryHead, targets())
        assertFalse(
            eligible.any { it.rule.tlsAuthority != "steamcommunity.com" },
            "profile with a query parameter must not gain alias eligibility: ${eligible.map { it.rule.tlsAuthority }}",
        )
    }

    @Test
    fun `public author profile with a secret header drops the alias targets`() {
        val eligible = steamWebTargetsForRequest("steamcommunity.com", profileSecretHead, targets())
        assertFalse(
            eligible.any { it.rule.tlsAuthority != "steamcommunity.com" },
            "profile with a secret header must not gain alias eligibility: ${eligible.map { it.rule.tlsAuthority }}",
        )
    }

    @Test
    fun `community fallback browse request keeps the verified web alias eligible`() {
        val eligible = steamWebTargetsForRequest("steamcommunity.com", fallbackBrowseHead, targets())
        assertTrue(
            eligible.any { it.rule.tlsAuthority != "steamcommunity.com" },
            "fallback browse request lost the alias targets: ${eligible.map { it.rule.tlsAuthority }}",
        )
    }

    @Test
    fun `existing anonymous community shapes keep their eligibility`() {
        val browseHead =
            "GET /workshop/browse?appid=431960&p=1 HTTP/1.1\r\nHost: steamcommunity.com\r\nConnection: close\r\n\r\n"
        assertTrue(steamWebTargetsForRequest("steamcommunity.com", browseHead, targets()).size == 2)
        val secretHead =
            "GET /profiles/76561198281576431/myworkshopfiles/?appid=431960 HTTP/1.1\r\n" +
                "Host: steamcommunity.com\r\nCookie: session=1\r\nConnection: close\r\n\r\n"
        assertTrue(steamWebTargetsForRequest("steamcommunity.com", secretHead, targets()).size == 1)
    }

    @Test
    fun `poisoned substitutions are rejected for both address families`() {
        // Device evidence 0.9.79: the dialer connected to a Facebook IPv6 substitution for
        // steamcommunity.com (2a03:2880:...:face:b00c:...) until its budget expired.
        val ipv6 = InetAddress.getByName("2a03:2880:f12c:183:face:b00c:0:25de")
        val ipv4 = InetAddress.getByName("31.13.72.24")
        assertTrue(isPollutedCdnAddress(ipv4), "known polluted IPv4 range must be rejected")
        assertTrue(isPollutedCdnAddress(ipv6), "Facebook IPv6 substitution must be rejected")
        assertFalse(isPollutedCdnAddress(InetAddress.getByName("23.60.96.107")), "real Steam edge kept")
        assertFalse(isPollutedCdnAddress(InetAddress.getByName("184.27.207.231")), "real Akamai edge kept")
    }

    /** The public favorites-filter read (device evidence 0.9.80): credential-free and inside the
     *  approved parameter closure, so the verified web alias stays in the race for it. */
    private val favoritesFilterHead =
        "GET /profiles/76561198281576431/myworkshopfiles/?appid=431960&browsesort=myfavorites&browsefilter=myfavorites&p=1&numperpage=100 HTTP/1.1\r\n" +
            "Host: steamcommunity.com\r\n" +
            "User-Agent: WallHub-Android/0.5 (Public Workshop Browser)\r\n" +
            "Connection: close\r\n" +
            "\r\n"

    @Test
    fun `public favorites filter request keeps the verified web alias eligible`() {
        val eligible = steamWebTargetsForRequest("steamcommunity.com", favoritesFilterHead, targets())
        assertTrue(
            eligible.any { it.rule.tlsAuthority != "steamcommunity.com" },
            "favorites filter request lost the alias targets: ${eligible.map { it.rule.tlsAuthority }}",
        )
    }

    @Test
    fun `favorites filter request carrying a session cookie drops the alias targets`() {
        val cookieHead =
            "GET /profiles/76561198281576431/myworkshopfiles/?appid=431960&browsesort=myfavorites&browsefilter=myfavorites&p=1&numperpage=100 HTTP/1.1\r\n" +
                "Host: steamcommunity.com\r\n" +
                "Cookie: steamLoginSecure=secret\r\n" +
                "Connection: close\r\n" +
                "\r\n"
        val eligible = steamWebTargetsForRequest("steamcommunity.com", cookieHead, targets())
        assertFalse(
            eligible.any { it.rule.tlsAuthority != "steamcommunity.com" },
            "credential-carrying favorites read must not gain alias eligibility: ${eligible.map { it.rule.tlsAuthority }}",
        )
    }

    @Test
    fun `author workshop-files anonymous reads are retry-eligible`() {
        val favorites =
            okhttp3.Request.Builder()
                .url("https://steamcommunity.com/profiles/76561198281576431/myworkshopfiles/?appid=431960&browsesort=myfavorites&browsefilter=myfavorites&p=1&numperpage=100")
                .build()
        assertTrue(mayRetryAnonymousSteamRead(favorites, java.io.IOException("eof"), false))
        val created =
            okhttp3.Request.Builder()
                .url("https://steamcommunity.com/id/Price-Of-Missouri/myworkshopfiles?appid=431960&p=1&sortmethod=creationorder")
                .build()
        assertTrue(mayRetryAnonymousSteamRead(created, java.io.IOException("eof"), false))
        val credentialed =
            okhttp3.Request.Builder()
                .url(created.url)
                .header("Cookie", "steamLoginSecure=secret")
                .build()
        assertFalse(mayRetryAnonymousSteamRead(credentialed, java.io.IOException("eof"), false))
        val widened =
            okhttp3.Request.Builder()
                .url("https://steamcommunity.com/profiles/76561198281576431/myworkshopfiles/?appid=431960&extra=1")
                .build()
        assertFalse(mayRetryAnonymousSteamRead(widened, java.io.IOException("eof"), false))
    }
}