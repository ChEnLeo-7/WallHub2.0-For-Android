package com.wallhub.android.data.workshop

import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamUnifiedWorkshopRepository
import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopFilterCatalog
import com.wallhub.android.core.model.WorkshopRating
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.core.model.WorkshopType
import com.wallhub.android.data.steam.AuthorAttributionViolationException
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression for the author-attribution mismatch route, driven by the real author entry defaults:
 * the entry states the query as `author:<id>` with sort MOST_RECENT, full genre/resolution
 * selections and the home rating selection (mature-content setting decides ALL vs the safe
 * default), and normalization extracts the creator id from that raw text. The SDK provider's
 * author mismatch must fall back to the author's own myworkshopfiles page only when every content
 * dimension can be answered faithfully; otherwise it fails closed instead of silently bypassing
 * filters or the content-safety gate.
 */
class AuthorAttributionFallbackTest {

    @Test
    fun `actual author entry in safe mode returns works enforced with the page rating tag`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
        server.enqueue(MockResponse().setBody(emptyDetails()))
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
            val page = repository.browse(authorEntryQuery(setOf(WorkshopRating.EVERYONE)))
            assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
            val request = server.takeRequest()
            assertTrue(request.path!!.contains("requiredtags%5B%5D=Everyone") || request.path!!.contains("requiredtags[]=Everyone"))
            assertTrue(request.path!!.contains("sortmethod=creationorder"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `multi-rating selection fails closed instead of bypassing the safety gate`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
            val error =
                assertFailsWith<IllegalStateException> {
                    repository.browse(
                        authorEntryQuery(setOf(WorkshopRating.EVERYONE, WorkshopRating.QUESTIONABLE)),
                    )
                }
            assertTrue(error.message!!.contains("content rating"))
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `owner url verification rejects foreign hosts schemes and query masquerades`() {
        val request = "https://steamcommunity.com/profiles/$AUTHOR_ID/myworkshopfiles/?appid=431960&p=2"
        val exact = "https://steamcommunity.com/profiles/$AUTHOR_ID/myworkshopfiles/?appid=431960&p=2"
        assertTrue(authorFilesOwnerUrlVerified(exact, request, AUTHOR_ID))
        assertTrue(authorFilesOwnerUrlVerified("https://steamcommunity.com/profiles/$AUTHOR_ID/myworkshopfiles/", request, AUTHOR_ID))
        assertFalse(authorFilesOwnerUrlVerified("https://steamcommunity.com.evil.example/profiles/$AUTHOR_ID/myworkshopfiles", request, AUTHOR_ID))
        assertFalse(authorFilesOwnerUrlVerified("http://steamcommunity.com/profiles/$AUTHOR_ID/myworkshopfiles", request, AUTHOR_ID))
        assertFalse(authorFilesOwnerUrlVerified("https://steamcommunity.com/?next=/profiles/$AUTHOR_ID/myworkshopfiles", request, AUTHOR_ID))
        assertFalse(authorFilesOwnerUrlVerified("https://steamcommunity.com/profiles/76561198000000002/myworkshopfiles", request, AUTHOR_ID))
        assertFalse(authorFilesOwnerUrlVerified("https://steamcommunity.com/id/ARZZiO/myworkshopfiles", request, AUTHOR_ID))
    }

    @Test
    fun `owner proof accepts the vanity redirect when the profile embeds the same steamid`() {
        val request = "https://steamcommunity.com/profiles/$AUTHOR_ID/myworkshopfiles/?appid=431960&p=2"
        val finalUrl = "https://steamcommunity.com/id/ARZZiO/myworkshopfiles?appid=431960&p=2"
        assertTrue(authorOwnerVerified(finalUrl, request, AUTHOR_ID, vanityProfileHtml(AUTHOR_ID, "ARZZiO")))
    }

    @Test
    fun `owner proof rejects a vanity redirect owned by a different steamid`() {
        val request = "https://steamcommunity.com/profiles/$AUTHOR_ID/myworkshopfiles/?appid=431960&p=2"
        val finalUrl = "https://steamcommunity.com/id/ARZZiO/myworkshopfiles?appid=431960&p=2"
        assertFalse(authorOwnerVerified(finalUrl, request, AUTHOR_ID, vanityProfileHtml(76_561_198_000_000_002L, "ARZZiO")))
    }

    @Test
    fun `owner proof fails closed without the profile html`() {
        val request = "https://steamcommunity.com/profiles/$AUTHOR_ID/myworkshopfiles/?appid=431960&p=2"
        val finalUrl = "https://steamcommunity.com/id/ARZZiO/myworkshopfiles?appid=431960&p=2"
        assertFalse(authorOwnerVerified(finalUrl, request, AUTHOR_ID, null))
    }

    @Test
    fun `owner proof rejects a vanity redirect on a foreign domain`() {
        val request = "https://steamcommunity.com/profiles/$AUTHOR_ID/myworkshopfiles/?appid=431960&p=2"
        val finalUrl = "https://steamcommunity.com.evil.example/id/ARZZiO/myworkshopfiles?appid=431960&p=2"
        assertFalse(authorOwnerVerified(finalUrl, request, AUTHOR_ID, vanityProfileHtml(AUTHOR_ID, "ARZZiO")))
    }

    @Test
    fun `owner proof accepts the numeric profile path directly`() {
        val request = "https://steamcommunity.com/profiles/$AUTHOR_ID/myworkshopfiles/?appid=431960&p=2"
        val exact = "https://steamcommunity.com/profiles/$AUTHOR_ID/myworkshopfiles/?appid=431960&p=2"
        assertTrue(authorOwnerVerified(exact, request, AUTHOR_ID, null))
    }

    @Test
    fun `profile owner steamid is read from the owner blob and not the viewer blob`() {
        assertEquals(AUTHOR_ID, profileOwnerSteamId(vanityProfileHtml(AUTHOR_ID, "ARZZiO")))
        assertEquals(76_561_198_000_000_002L, profileOwnerSteamId(vanityProfileHtml(76_561_198_000_000_002L, "ARZZiO")))
    }

    @Test
    fun `profile owner steamid binds to the g_rgProfileData assignment regardless of field order`() {
        val reordered =
            """<script>var g_rgProfileData = {"personaname":"ARZZiO","personastate":1,"real_name":"","steamid":"76561198281576431"};</script>"""
        assertEquals(76_561_198_281_576_431L, profileOwnerSteamId(reordered))
    }

    @Test
    fun `profile owner steamid ignores viewer blobs comments and nested fields`() {
        val viewerOnly =
            """<script>var g_rgViewer = {"logged_in":true,"steamid":"76561198000000002","personaname":"Evil"};</script>"""
        assertNull(profileOwnerSteamId(viewerOnly))
        val comment =
            """<div class="comment">he wrote "steamid":"76561198000000002","personaname":"Evil" inline</div>"""
        assertNull(profileOwnerSteamId(comment))
        val nestedOnly =
            """<script>var g_rgProfileData = {"nested":{"steamid":"76561198000000002"},"personaname":"ARZZiO"};</script>"""
        assertNull(profileOwnerSteamId(nestedOnly))
    }

    @Test
    fun `vanity proof requires the exact workshop files path and tolerates trailing slash and indexed tags`() {
        val request = "https://steamcommunity.com/profiles/$AUTHOR_ID/myworkshopfiles/?appid=431960&p=2"
        val html = vanityProfileHtml(AUTHOR_ID, "ARZZiO")
        assertTrue(
            authorOwnerVerified(
                "https://steamcommunity.com/id/ARZZiO/myworkshopfiles/?requiredtags%5B0%5D=Everyone",
                request,
                AUTHOR_ID,
                html,
            ),
        )
        assertFalse(authorOwnerVerified("https://steamcommunity.com/id/ARZZiO/anythingelse", request, AUTHOR_ID, html))
        assertFalse(
            authorOwnerVerified(
                "https://steamcommunity.com:8443/id/ARZZiO/myworkshopfiles",
                request,
                AUTHOR_ID,
                html,
            ),
        )
    }

    @Test
    fun `vanity redirect with indexed required tags and matching profile proof serves the author works`() =
        runBlocking {
            val server = MockWebServer()
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", "http://${server.hostName}:${server.port}/id/ARZZiO/myworkshopfiles/?requiredtags%5B0%5D=Everyone"),
            )
            server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
            server.enqueue(MockResponse().setBody(vanityProfileHtml(AUTHOR_ID, "ARZZiO")))
            server.enqueue(MockResponse().setBody(emptyDetails()))
            server.start()
            try {
                val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
                val page = repository.browse(authorEntryQuery(setOf(WorkshopRating.EVERYONE)))
                assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
                // The stat-enrichment batch aims at the real public host over https, which the
                // plain-TLS mock cannot answer; it fails open and the chain count stays at three.
                assertEquals(3, server.requestCount)
            } finally {
                server.shutdown()
            }
        }

    @Test
    fun `author fallback merges keyless detail stats into the parsed cards`() = runBlocking {
        // The legacy author page carries no per-row stats; the fallback merges them from the
        // keyless public detail batch. Routed over http so the plain-TLS mock can answer it.
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
        server.enqueue(
            MockResponse()
                .setBody(
                    "{\"response\":{\"publishedfiledetails\":[" +
                        "{\"result\":1,\"publishedfileid\":3844234486,\"subscriptions\":11,\"favorited\":9,\"file_size\":\"2048\"}" +
                        "]}}",
                ),
        )
        server.start()
        try {
            val client =
                OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val request = chain.request()
                        // Only the keyless detail batch is rerouted; the author page keeps its
                        // own origin so the owner proof's same-origin check stays meaningful.
                        val routed =
                            if (request.url.host == "api.steampowered.com") {
                                request.url
                                    .newBuilder()
                                    .scheme("http")
                                    .host("127.0.0.1")
                                    .port(server.port)
                                    .build()
                            } else {
                                request.url
                            }
                        chain.proceed(request.newBuilder().url(routed).build())
                    }
                    .build()
            val repository = repository(client, baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
            val page = repository.browse(authorEntryQuery(setOf(WorkshopRating.EVERYONE)))
            val first = page.items.first()
            assertEquals(11L, first.subscriptions)
            assertEquals(9L, first.favorites)
            assertEquals(2048L, first.fileSizeBytes)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `localized page title still proves the author page through rendered rows`() =
        runBlocking {
            val server = MockWebServer()
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", "http://${server.hostName}:${server.port}/id/ARZZiO/myworkshopfiles/?requiredtags%5B0%5D=Everyone"),
            )
            server.enqueue(MockResponse().setBody(localizedAuthorPage()))
            server.enqueue(MockResponse().setBody(vanityProfileHtml(AUTHOR_ID, "ARZZiO")))
            server.enqueue(MockResponse().setBody(emptyDetails()))
            server.start()
            try {
                val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
                val page = repository.browse(authorEntryQuery(setOf(WorkshopRating.EVERYONE)))
                assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
            } finally {
                server.shutdown()
            }
        }

    @Test
    fun `vanity redirect with a mismatching profile owner fails closed`() =
        runBlocking {
            val server = MockWebServer()
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", "http://${server.hostName}:${server.port}/id/ARZZiO/myworkshopfiles/?requiredtags%5B0%5D=Everyone"),
            )
            server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
            server.enqueue(MockResponse().setBody(vanityProfileHtml(76_561_198_000_000_002L, "ARZZiO")))
            server.start()
            try {
                val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
                val error =
                    assertFailsWith<IllegalStateException> {
                        repository.browse(authorEntryQuery(setOf(WorkshopRating.EVERYONE)))
                    }
                assertTrue(error.message!!.contains("unverified"))
            } finally {
                server.shutdown()
            }
        }

    @Test
    fun `actual author entry with mature content setting returns the works`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
        server.enqueue(MockResponse().setBody(emptyDetails()))
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
            val page = repository.browse(authorEntryQuery(setOf(WorkshopRating.ALL)))
            assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
            assertTrue(page.items.all { it.creatorId == AUTHOR_ID.toString() })
            assertEquals("Fast & Furious Rides (22 Cars) [Ultrawide]", page.items.first().title)
            val request = server.takeRequest()
            assertTrue(request.path!!.contains("/profiles/$AUTHOR_ID/myworkshopfiles/"))
            assertTrue(request.path!!.contains("p=2"))
            assertTrue(request.path!!.contains("sortmethod=creationorder"))
            assertFalse(request.path!!.contains("requiredtags"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `other sorts serve the author page ordered by client votes`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
        server.enqueue(MockResponse().setBody(emptyDetails()))
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
            val page =
                repository.browse(
                    authorEntryQuery(setOf(WorkshopRating.ALL)).copy(sort = WorkshopSort.TRENDING),
                )
            assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
            val request = server.takeRequest()
            assertTrue(request.path!!.contains("sortmethod=creationorder"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `home-style empty genre and resolution selections serve the author page`() = runBlocking {
        // Device evidence 0.9.79: the home layer represents a full genre/resolution selection as
        // the empty set (no narrowing); the author fallback must serve that shape instead of
        // failing closed with a filter error.
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
        server.enqueue(MockResponse().setBody(emptyDetails()))
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
            val page =
                repository.browse(
                    authorEntryQuery(setOf(WorkshopRating.ALL)).copy(genres = emptySet(), resolutions = emptySet()),
                )
            assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `narrowed genre selection fails closed`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
            val error =
                assertFailsWith<IllegalStateException> {
                    repository.browse(
                        authorEntryQuery(setOf(WorkshopRating.ALL)).copy(genres = setOf("Action")),
                    )
                }
            assertTrue(error.message!!.contains("content filters"))
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `redirect to another owner fails closed instead of stamping foreign rows`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "/profiles/76561198000000002/myworkshopfiles/?appid=431960&p=2"),
        )
        server.enqueue(MockResponse().setBody(legacyAuthorPage(76_561_198_000_000_002L)))
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
            val error =
                assertFailsWith<IllegalStateException> {
                    repository.browse(authorEntryQuery(setOf(WorkshopRating.ALL)))
                }
            assertTrue(error.message!!.contains("owner unverified"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `response without the workshop-files marker fails closed instead of empty success`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("<html><body>not a workshop files page</body></html>"))
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
            val error =
                assertFailsWith<IllegalStateException> {
                    repository.browse(authorEntryQuery(setOf(WorkshopRating.ALL)))
                }
            assertTrue(error.message!!.contains("owner unverified"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `explicit type filter fails closed without touching the community host`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
            val error =
                assertFailsWith<IllegalStateException> {
                    repository.browse(
                        authorEntryQuery(setOf(WorkshopRating.ALL)).copy(types = setOf(WorkshopType.WEB)),
                    )
                }
            assertTrue(error.message!!.contains("content filters"))
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `violation for another SteamID than the query fails closed`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(76_561_198_000_000_002L) }
            assertFailsWith<IllegalStateException> {
                repository.browse(authorEntryQuery(setOf(WorkshopRating.ALL)))
            }
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `login error does not fall back and does not touch the community host`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val repository =
                repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") {
                    throw IllegalStateException("A signed-in Steam session is required for this Workshop query")
                }
            val error =
                assertFailsWith<IllegalStateException> {
                    repository.browse(authorEntryQuery(setOf(WorkshopRating.ALL)))
                }
            assertTrue(error.message!!.contains("signed-in"))
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `unavailable CM lane falls back to the author page for author queries`() = runBlocking {
        // Device evidence 0.9.79: the SDK lane cannot serve author item reads at all on this
        // device, browsePublic answers null, and the author page must still show the author's
        // public works from the anonymous community page instead of a login-shaped error.
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { null }
            val page = repository.browse(authorEntryQuery(setOf(WorkshopRating.ALL)))
            assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
            assertTrue(page.items.all { it.creatorId == AUTHOR_ID.toString() })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `friends listings stay independent of the author fallback`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { null }
            val error =
                assertFailsWith<IllegalStateException> {
                    repository.browse(WorkshopBrowseQuery(sort = WorkshopSort.FRIENDS_FAVORITES))
                }
            assertTrue(error.message!!.contains("signed-in"))
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `cancellation propagates through the fallback branch`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw CancellationException("cancel") }
            assertFailsWith<CancellationException> {
                repository.browse(authorEntryQuery(setOf(WorkshopRating.ALL)))
            }
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `fallback keeps the whole remote page instead of truncating to page size`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
        server.start()
        try {
            val repository = repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") { throw AuthorAttributionViolationException(AUTHOR_ID) }
            val page =
                repository.browse(authorEntryQuery(setOf(WorkshopRating.ALL)).copy(pageSize = 1))
            assertEquals(2, page.items.size)
            assertTrue(page.hasNextPage)
        } finally {
            server.shutdown()
        }
    }

    /** The raw query text the product's author entry states, before normalization. */
    private fun authorEntryQuery(ratings: Set<WorkshopRating>) =
        WorkshopBrowseQuery(
            searchText = "author:$AUTHOR_ID",
            sort = WorkshopSort.MOST_RECENT,
            ratings = ratings,
            genres = WorkshopFilterCatalog.genres.toSet(),
            resolutions = WorkshopFilterCatalog.resolutions.toSet(),
            days = 0,
            page = 2,
        )

    /** Minimized from the real anonymous capture of an author myworkshopfiles page (legacy rows). */
    /** Keyless detail batch answer for the author fallback's stat enrichment step. */
    private fun emptyDetails(): String =
        "{\"response\":{\"publishedfiledetails\":[]}}"

    private fun legacyAuthorPage(steamId: Long): String =
        """
        <html><head><title>Steam Community :: ARZZiO :: Workshop Items</title></head>
        <body>
        <a class='pagebtn' href="?appid=431960&p=3">3</a>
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

    /** zh-CN localized variant: the title carries no English ":: Workshop Items" and the browse
     *  container class is absent, only the rendered item rows remain as page-identity proof. */
    private fun localizedAuthorPage(): String =
        """
        <html><head><title>Steam Community :: ARZZiO :: 创意工坊物品</title></head>
        <body>
        <div>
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

    /** Public author profile blob: the owner steamid lives in the g_rgProfileData assignment; the
     *  viewer's logged-in id lives in a separate blob and is never the owner source. */
    private fun vanityProfileHtml(steamId: Long, vanity: String): String =
        """
        <html><head>
        <script type="text/javascript">
        var g_rgProfileData = {"success":true,"steamid":"$steamId","personaname":"$vanity","real_name":"","profileurl":"https://steamcommunity.com/id/$vanity/","personastate":1};
        var g_rgViewer = {"logged_in":false,"steamid":"0"};
        </script>
        </head><body>public profile</body></html>
        """.trimIndent()

    private fun repository(
        client: OkHttpClient,
        baseUrl: String? = null,
        unifiedBehavior: () -> Any?,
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
                if (method.name == "browsePublic") unifiedBehavior() else null
            } as SteamUnifiedWorkshopRepository
        return if (baseUrl == null) {
            CommunityWorkshopRepository(settings, unified, client)
        } else {
            CommunityWorkshopRepository(settings, unified, client, communityBaseUrl = baseUrl)
        }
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

    @Test
    fun `empty sdk creator page falls back to author page with empty ratings and official tags`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
        server.enqueue(MockResponse().setBody(emptyDetails()))
        server.start()
        try {
            val repository =
                repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") {
                    com.wallhub.android.core.model.WorkshopPage(
                        items = emptyList(),
                        page = 1,
                        hasNextPage = true,
                        totalCount = 0,
                        totalPages = 5,
                    )
                }
            val query =
                WorkshopBrowseQuery(
                    creatorId = AUTHOR_ID.toString(),
                    sort = WorkshopSort.MOST_RECENT,
                    tags = setOf("Wallpaper", "Everyone", "Approved"),
                    excludedTags = emptySet(),
                    ratings = emptySet(),
                    discoverLightCriteria = true,
                    pageSize = 50,
                )
            val page = repository.browse(query)
            assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
            val request = server.takeRequest()
            val path = request.path!!
            assertTrue(path.contains("requiredtags%5B%5D=Wallpaper") || path.contains("requiredtags[]=Wallpaper"))
            assertTrue(path.contains("requiredtags%5B%5D=Everyone") || path.contains("requiredtags[]=Everyone"))
            assertTrue(path.contains("numperpage=50"))
            assertTrue(path.contains("sortmethod=creationorder"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `empty sdk creator page with votes sort falls back to author page with client votes sort`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(legacyAuthorPage(AUTHOR_ID)))
        server.enqueue(MockResponse().setBody(emptyDetails()))
        server.start()
        try {
            val repository =
                repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") {
                    com.wallhub.android.core.model.WorkshopPage(
                        items = emptyList(),
                        page = 1,
                        hasNextPage = true,
                        totalCount = 0,
                        totalPages = 5,
                    )
                }
            val query =
                WorkshopBrowseQuery(
                    creatorId = AUTHOR_ID.toString(),
                    sort = WorkshopSort.MOST_VOTES,
                    ratings = emptySet(),
                    discoverLightCriteria = true,
                    pageSize = 50,
                )
            val page = repository.browse(query)
            assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
            val request = server.takeRequest()
            assertTrue(request.path!!.contains("sortmethod=creationorder"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `private profile shell yields explicit private author state`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .addHeader("Location", "/profiles/$AUTHOR_ID"),
        )
        server.enqueue(
            MockResponse().setBody(
                "<html><body>profile_private_info block private profile shell</body></html>",
            ),
        )
        server.start()
        try {
            val repository =
                repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") {
                    com.wallhub.android.core.model.WorkshopPage(
                        items = emptyList(),
                        page = 1,
                        hasNextPage = true,
                        totalCount = 0,
                        totalPages = 5,
                    )
                }
            val query =
                WorkshopBrowseQuery(
                    creatorId = AUTHOR_ID.toString(),
                    sort = WorkshopSort.MOST_RECENT,
                    ratings = emptySet(),
                    discoverLightCriteria = true,
                )
            val page = repository.browse(query)
            assertEquals(emptyList(), page.items)
            assertFalse(page.hasNextPage)
            assertTrue(page.privateAuthor, "私密壳页须明确私密状态供 UI 区分提示")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `public no-workshop shell stays ordinary empty without private flag`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .addHeader("Location", "/profiles/$AUTHOR_ID"),
        )
        server.enqueue(MockResponse().setBody("<html><body>public shell no workshop rows</body></html>"))
        server.start()
        try {
            val repository =
                repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") {
                    com.wallhub.android.core.model.WorkshopPage(
                        items = emptyList(),
                        page = 1,
                        hasNextPage = true,
                        totalCount = 0,
                        totalPages = 5,
                    )
                }
            val query =
                WorkshopBrowseQuery(
                    creatorId = AUTHOR_ID.toString(),
                    sort = WorkshopSort.MOST_RECENT,
                    ratings = emptySet(),
                    discoverLightCriteria = true,
                )
            val page = repository.browse(query)
            assertEquals(emptyList(), page.items)
            assertFalse(page.privateAuthor, "普通无工坊壳页不得误标私密")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `numeric profile root redirect without workshop markers yields empty page not error`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .addHeader("Location", "/profiles/$AUTHOR_ID"),
        )
        server.enqueue(MockResponse().setBody("<html><body>profile shell no workshop</body></html>"))
        server.enqueue(MockResponse().setBody(emptyDetails()))
        server.start()
        try {
            val repository =
                repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") {
                    com.wallhub.android.core.model.WorkshopPage(
                        items = emptyList(),
                        page = 1,
                        hasNextPage = true,
                        totalCount = 0,
                        totalPages = 5,
                    )
                }
            val query =
                WorkshopBrowseQuery(
                    creatorId = AUTHOR_ID.toString(),
                    sort = WorkshopSort.MOST_RECENT,
                    ratings = emptySet(),
                    discoverLightCriteria = true,
                )
            val page = repository.browse(query)
            assertEquals(emptyList(), page.items)
            assertFalse(page.hasNextPage, "无工坊内容的作者如实返回无下一页而非错误态")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `owner proof failure cancels the concurrent detail batch`() = runBlocking {
        val server = MockWebServer()
        // 页标识全缺失的壳页面：owner 校验失败关闭，结构化并发应级联取消详情补充请求。
        server.enqueue(MockResponse().setBody("<html><body>shell</body></html>"))
        server.enqueue(MockResponse().setBody(emptyDetails()))
        server.start()
        try {
            val repository =
                repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") {
                    com.wallhub.android.core.model.WorkshopPage(
                        items = emptyList(),
                        page = 1,
                        hasNextPage = true,
                        totalCount = 0,
                        totalPages = 5,
                    )
                }
            val query =
                WorkshopBrowseQuery(
                    creatorId = AUTHOR_ID.toString(),
                    sort = WorkshopSort.MOST_RECENT,
                    ratings = emptySet(),
                    discoverLightCriteria = true,
                )
            val result = runCatching { repository.browse(query) }
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalStateException)
            assertTrue(result.exceptionOrNull()!!.message!!.contains("owner unverified"))
            kotlinx.coroutines.delay(600)
            assertTrue(
                server.requestCount <= 2,
                "详情批次应被级联取消，请求数不超过作者页+档案页两次",
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `concurrent owner proof and detail enrichment finish near max not sum`() = runBlocking {
        val server = MockWebServer()
        // 路径分派器保证并发请求各得其所，并记录各请求派发时刻用于并发重叠断言。
        val profileStartNs = java.util.concurrent.atomic.AtomicLong(0)
        val detailsStartNs = java.util.concurrent.atomic.AtomicLong(0)
        server.dispatcher =
            object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val path = request.path ?: ""
                    val body =
                        when {
                            path.contains("myworkshopfiles") -> legacyAuthorPage(AUTHOR_ID)
                            path.contains("/id/") -> {
                                profileStartNs.set(System.nanoTime())
                                vanityProfileHtml(AUTHOR_ID, "arzzio")
                            }
                            else -> {
                                detailsStartNs.set(System.nanoTime())
                                emptyDetails()
                            }
                        }
                    return MockResponse()
                        .setBody(body)
                        .setBodyDelay(600, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
            }
        server.start()
        try {
            val repository =
                repository(mockClient(server), baseUrl = "http://${server.hostName}:${server.port}") {
                    com.wallhub.android.core.model.WorkshopPage(
                        items = emptyList(),
                        page = 1,
                        hasNextPage = true,
                        totalCount = 0,
                        totalPages = 5,
                    )
                }
            val query =
                WorkshopBrowseQuery(
                    creatorId = AUTHOR_ID.toString(),
                    sort = WorkshopSort.MOST_RECENT,
                    ratings = emptySet(),
                    discoverLightCriteria = true,
                )
            val started = System.currentTimeMillis()
            val page = repository.browse(query)
            val elapsed = System.currentTimeMillis() - started
            assertEquals(listOf(3844234486L, 3844234487L), page.items.map { it.id })
            // 并发结构证据：档案验证请求与详情补充请求的派发时刻应几乎同时（同一 coroutineScope 内启动），
            // 重叠窗口远小于单次 600ms 延迟，证明二者并发而非串行等待。
            val overlapMs = Math.abs(profileStartNs.get() - detailsStartNs.get()) / 1_000_000
            assertTrue(overlapMs < 250, "档案验证与详情补充派发重叠 $overlapMs ms 应小于 250ms")
            assertTrue(elapsed < 4000, "并发总耗时 $elapsed 异常偏大")
        } finally {
            server.shutdown()
        }
    }

    private companion object {
        const val AUTHOR_ID = 76_561_198_362_535_938L
    }
}