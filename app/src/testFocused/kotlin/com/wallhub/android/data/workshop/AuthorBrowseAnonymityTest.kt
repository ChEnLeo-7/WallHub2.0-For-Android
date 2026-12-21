package com.wallhub.android.data.workshop

import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamUnifiedWorkshopRepository
import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopFilterCatalog
import com.wallhub.android.core.model.WorkshopRating
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.data.steam.AuthorAttributionViolationException
import com.wallhub.android.data.steam.SteamWebCookieSource
import com.wallhub.android.data.steamaccess.mayUseSteamWebAlias
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression for the author-works load failure observed on device 0.9.79 (Neuro-sama sample):
 * the public author works read attached the signed-in session cookie, which the alias-upstream
 * safety gate deliberately refuses for credential-carrying requests, so on networks where the
 * original-host answers are poisoned the read was raced on polluted addresses only and ended in
 * a silently closed connection (EOF). The public read must stay credential-free even when a
 * session exists; the gate itself must keep refusing credential-carrying heads.
 */
class AuthorBrowseAnonymityTest {

    @Test
    fun `author works browse stays credential-free even with a signed-in session`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
        server.enqueue(
            MockResponse().setBody("{\"response\":{\"publishedfiledetails\":[]}}"),
        )
        server.start()
        try {
            val repository =
                repository(
                    mockClient(server),
                    baseUrl = "http://${server.hostName}:${server.port}",
                    cookieSource = FixedCookieSource("SESSION-SECRET"),
                )
            val page = repository.browse(authorEntryQuery(setOf(WorkshopRating.ALL)))
            assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
            val request = server.takeRequest()
            assertNull(request.getHeader("Cookie"), "the public author works read must not carry the session cookie")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `author browse renders placeholder rows when the detail enrichment lane hangs`() = runBlocking {
        // Device evidence 0.9.88: the page-gating enrichment awaited the api detail batches on the
        // main 45s client, so a dead lane held the author works loader in spinner state. The
        // bounded public-detail client must cap the wait and still render the parsed rows.
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
        // Second read (vanity proof) answers; the detail batch is left unanswered so the
        // enrichment lane hangs until its bounded deadline gives up.
        server.enqueue(MockResponse().setBody("<html></html>"))
        server.start()
        try {
            val repository =
                repository(
                    mockClient(server),
                    baseUrl = "http://${server.hostName}:${server.port}",
                    cookieSource = FixedCookieSource("SESSION-SECRET"),
                )
            val startedAt = System.nanoTime()
            val page = repository.browse(authorEntryQuery(setOf(WorkshopRating.ALL)))
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
            assertTrue(elapsedMs < 20_000, "bounded enrichment must cap a hung detail lane, took ${elapsedMs}ms")
            assertTrue(page.items.all { it.subscriptions == null && it.fileSizeBytes == null })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `ordinary browse never carries the session cookie and mature listings keep it`() {
        assertNull(communityBrowseSessionCookie("SESSION-SECRET", allowNsfw = false))
        assertNull(communityBrowseSessionCookie(null, allowNsfw = false))
        assertEquals("SESSION-SECRET", communityBrowseSessionCookie("SESSION-SECRET", allowNsfw = true))
        assertNull(communityBrowseSessionCookie(null, allowNsfw = true))
    }

    @Test
    fun `alias gate refuses credential-carrying head and accepts the anonymous head`() {
        val anonymousHead =
            "GET /profiles/$AUTHOR_ID/myworkshopfiles/?appid=431960&p=1&sortmethod=creationorder HTTP/1.1\r\n" +
                "Host: steamcommunity.com\r\n" +
                "Connection: close\r\n" +
                "User-Agent: WallHub-Android/0.5 (Public Workshop Browser)\r\n" +
                "\r\n"
        val credentialHead =
            "GET /profiles/$AUTHOR_ID/myworkshopfiles/?appid=431960&p=1&sortmethod=creationorder HTTP/1.1\r\n" +
                "Host: steamcommunity.com\r\n" +
                "Cookie: steamLoginSecure=SESSION-SECRET\r\n" +
                "Connection: close\r\n" +
                "User-Agent: WallHub-Android/0.5 (Public Workshop Browser)\r\n" +
                "\r\n"
        assertTrue(mayUseSteamWebAlias("steamcommunity.com", anonymousHead))
        assertFalse(mayUseSteamWebAlias("steamcommunity.com", credentialHead))
    }

    private class FixedCookieSource(private val cookie: String) : SteamWebCookieSource {
        override fun currentSteamLoginSecure(): String = cookie
    }

    private fun repository(
        client: OkHttpClient,
        baseUrl: String,
        cookieSource: SteamWebCookieSource?,
    ): CommunityWorkshopRepository {
        val settings =
            Proxy.newProxyInstance(
                SettingsRepository::class.java.classLoader,
                arrayOf(SettingsRepository::class.java),
            ) { _, method, _ ->
                if (method.name == "getPreferences") flowOf(com.wallhub.android.core.model.AppPreferences()) else null
            } as SettingsRepository
        val unified =
            Proxy.newProxyInstance(
                SteamUnifiedWorkshopRepository::class.java.classLoader,
                arrayOf(SteamUnifiedWorkshopRepository::class.java),
            ) { _, method, _ ->
                if (method.name == "browsePublic") throw AuthorAttributionViolationException(AUTHOR_ID) else null
            } as SteamUnifiedWorkshopRepository
        return CommunityWorkshopRepository(
            settings,
            unified,
            client,
            webCookieSource = cookieSource,
            communityBaseUrl = baseUrl,
        )
    }

    private fun mockClient(server: MockWebServer): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val routed =
                    request.url
                        .newBuilder()
                        .port(server.port)
                        .build()
                chain.proceed(request.newBuilder().url(routed).build())
            }
            .build()

    /** The raw query text the product's author entry states, before normalization. */
    private fun authorEntryQuery(ratings: Set<WorkshopRating>) =
        WorkshopBrowseQuery(
            searchText = "author:$AUTHOR_ID",
            sort = WorkshopSort.MOST_RECENT,
            ratings = ratings,
            genres = WorkshopFilterCatalog.genres.toSet(),
            resolutions = WorkshopFilterCatalog.resolutions.toSet(),
            days = 0,
            page = 1,
        )

    /** Minimized from the real anonymous capture of an author myworkshopfiles page (legacy rows). */
    private fun legacyAuthorPage(steamId: Long): String =
        """
        <html><head><title>Steam Community :: ChainAuthor :: Workshop Items</title></head>
        <body>
        <div class="workshopBrowseItems">
        <div class="workshopItem">
            <a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3844234486" class="ugc" data-appid="431960" data-publishedfileid="3844234486">
                <div id="sharedfile_3844234486" class="workshopItemPreviewHolder ">
                    <img class="workshopItemPreviewImage " src="https://images.steamusercontent.com/ugc/17667909866248423057/EFC7EAEE5E8B8998AFB5FC9AC1C358862EBE3338/">
                </div>
            </a>
            <a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3844234486" class="item_link"><div class="workshopItemTitle ellipsis">Fast &amp; Furious Rides (22 Cars) [Ultrawide]</div></a>
        </div>
        <div class="workshopItem">
            <a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3844234487" class="ugc" data-appid="431960" data-publishedfileid="3844234487">
                <div id="sharedfile_3844234487" class="workshopItemPreviewHolder ">
                    <img class="workshopItemPreviewImage " src="https://images.steamusercontent.com/ugc/17667909866248423058/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA/">
                </div>
            </a>
            <a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3844234487" class="item_link"><div class="workshopItemTitle ellipsis">Second Row Title</div></a>
        </div>
        </div>
        </body></html>
        """.trimIndent()

    private companion object {
        const val AUTHOR_ID = 76_561_198_362_535_938L
    }
}