package com.wallhub.android.data.workshop

import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamUnifiedWorkshopRepository
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.data.steam.SteamWebCookieSource
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit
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

/** The applied-favorites view marker the repository guards on before parsing favorites rows. */
private const val FAVORITES_VIEW_MARKER = "browseOption selected myfavorites"

/**
 * Fidelity cover for the card-scoped single-pass favorites parse (shared with the author-attribution
 * fallback): document order, de-duplication, blank-title skip, missing cover kept without leaking the
 * next card's cover, and tolerance for extra attributes / nested markup in the real legacy corpus.
 */
class AuthorFavoritesParseFidelityTest {

    @Test
    fun `single pass keeps order dedup and never leaks covers across cards`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(fixture()))
            val repository = repository(server, apiKey = "")
            val parsed = repository.fetchAuthorFavoritesParsed(AUTHOR_ID)
            assertEquals(
                listOf(101L, 102L, 105L),
                parsed.items.map { it.id },
            )
            assertEquals(listOf("First Row", "Second Row", "Variant Row"), parsed.items.map { it.title })
            assertEquals("https://img/101.jpg", parsed.items[0].previewUrl)
            assertNull(parsed.items[1].previewUrl)
            assertEquals("https://img/105-extra.jpg", parsed.items[2].previewUrl)
            val favoritesRequest = server.takeRequest()
            assertTrue(favoritesRequest.path.orEmpty().contains("myworkshopfiles"))
        }
    }

    @Test
    fun `blank key still reads the keyless detail batches and merges stats`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(fixture()))
            server.enqueue(MockResponse().setBody(detailsJson()))
            val client =
                OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val request = chain.request()
                        val routed =
                            request.url
                                .newBuilder()
                                .scheme("http")
                                .host("127.0.0.1")
                                .port(server.port)
                                .build()
                        chain.proceed(request.newBuilder().url(routed).build())
                    }
                    .build()
            val repository = repository(server, apiKey = "", client = client)
            repository.fetchAuthorFavoritesParsed(AUTHOR_ID)
            val cards =
                listOf(
                    WorkshopSummary(
                        id = 101L,
                        title = "First Row",
                        previewUrl = "https://img/101.jpg",
                        author = "",
                        creatorId = AUTHOR_ID.toString(),
                    ),
                )
            val enriched = repository.enrichAuthorFavorites(cards)
            assertEquals(listOf(7L), enriched.map { it.favorites })
        }
    }

    @Test
    fun `failed detail batches keep the published cards`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(fixture()))
            val client = failingDetailClient(server)
            val repository = repository(server, apiKey = "key", client = client)
            repository.fetchAuthorFavoritesParsed(AUTHOR_ID)
            val cards =
                listOf(
                    WorkshopSummary(
                        id = 101L,
                        title = "First Row",
                        previewUrl = "https://img/101.jpg",
                        author = "",
                        creatorId = AUTHOR_ID.toString(),
                    ),
                )
            val enriched = repository.enrichAuthorFavorites(cards)
            assertEquals(cards, enriched)
        }
    }

    @Test
    fun `parsed read issues only the favorites page request`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(fixture()))
            val repository = repository(server, apiKey = "key")
            repository.fetchAuthorFavoritesParsed(AUTHOR_ID)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `favorites read stays anonymous and parses the applied filter view`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(fixture()))
            val repository = repository(server, apiKey = "key")
            val parsed = repository.fetchAuthorFavoritesParsed(AUTHOR_ID)
            val request = server.takeRequest(2, TimeUnit.SECONDS)
            assertNull(request?.getHeader("Cookie"), "the public favorites read must not carry the session cookie")
            assertTrue(request?.path.orEmpty().contains("browsefilter=myfavorites"), request?.path)
            assertFalse(parsed.failed)
            assertEquals(listOf(101L, 102L, 105L), parsed.items.map { it.id })
        }
    }

    @Test
    fun `favorites view without the applied filter marker fails closed`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(regressionFixture().replace("<div class=\"$FAVORITES_VIEW_MARKER\"></div>", "")),
            )
            val repository = repository(server, apiKey = "key")
            val parsed = repository.fetchAuthorFavoritesParsed(AUTHOR_ID)
            assertTrue(parsed.failed)
            assertTrue(parsed.items.isEmpty())
        }
    }

    @Test
    fun `enrichment merges by id without reordering cards`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(detailsJson()),
            )
            val client =
                OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val request = chain.request()
                        if (request.url.host == "api.steampowered.com") {
                            val routed =
                                request.url
                                    .newBuilder()
                                    .scheme("http")
                                    .host("127.0.0.1")
                                    .port(server.port)
                                    .build()
                            chain.proceed(request.newBuilder().url(routed).build())
                        } else {
                            chain.proceed(request)
                        }
                    }
                    .build()
            val repository = repository(server, apiKey = "key", client = client)
            val cards =
                listOf(
                    WorkshopSummary(
                        id = 101L,
                        title = "First Row",
                        previewUrl = "https://img/101.jpg",
                        author = "",
                        creatorId = AUTHOR_ID.toString(),
                    ),
                    WorkshopSummary(
                        id = 102L,
                        title = "Second Row",
                        previewUrl = null,
                        author = "",
                        creatorId = AUTHOR_ID.toString(),
                    ),
                    WorkshopSummary(
                        id = 105L,
                        title = "Variant Row",
                        previewUrl = "https://img/105-extra.jpg",
                        author = "",
                        creatorId = AUTHOR_ID.toString(),
                    ),
                )
            val enriched = repository.enrichAuthorFavorites(cards)
            assertEquals(listOf(101L, 102L, 105L), enriched.map { it.id })
            assertEquals(listOf(7L, 8L, 9L), enriched.map { it.favorites })
        }
    }

    @Test
    fun `mismatched id titles skip and stray ids keep their real row`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(regressionFixture()))
            val repository = repository(server, apiKey = "")
            val parsed = repository.fetchAuthorFavoritesParsed(AUTHOR_ID)
            assertEquals(listOf(301L, 202L, 203L), parsed.items.map { it.id })
            assertEquals(listOf("Real Row", "No Cover A", "No Cover B"), parsed.items.map { it.title })
            assertEquals("https://img/301.jpg", parsed.items[0].previewUrl)
            assertNull(parsed.items[1].previewUrl)
            assertNull(parsed.items[2].previewUrl)
        }
    }

    private fun regressionFixture(): String =
        buildString {
            append("<html><body><script>var ids=[301];</script>")
            append("<div class=\"")
            append(FAVORITES_VIEW_MARKER)
            append("\"></div>")
            append(row(301L, "Real Row", "https://img/301.jpg"))
            append(wrongIdRow(201L, 999L, "Mismatch Row", "https://img/201.jpg"))
            append(row(202L, "No Cover A", null))
            append(row(203L, "No Cover B", null))
            append("</body></html>")
        }

    private fun wrongIdRow(id: Long, linkId: Long, title: String, cover: String): String =
        buildString {
            append("<div class=\"workshopItem\"><a class=\"ugc\" data-publishedfileid=\"")
            append(id)
            append("\"><div class=\"workshopItemPreviewHolder\"><img class=\"workshopItemPreviewImage\" src=\"")
            append(cover)
            append("\"></div></a><a href=\"https://steamcommunity.com/sharedfiles/filedetails/?id=")
            append(linkId)
            append("\" class=\"item_link\"><div class=\"workshopItemTitle\">")
            append(title)
            append("</div></a></div>")
        }

    private fun detailsJson(): String =
        "{\"response\":{\"publishedfiledetails\":[" +
            "{\"result\":1,\"publishedfileid\":105,\"favorited\":9}," +
            "{\"result\":1,\"publishedfileid\":102,\"favorited\":8}," +
            "{\"result\":1,\"publishedfileid\":101,\"favorited\":7}" +
            "]}}"

    private fun fixture(): String =
        buildString {
            append("<html><body><div class=\"")
            append(FAVORITES_VIEW_MARKER)
            append("\"></div><div class=\"workshopBrowseItems\">")
            append(row(101L, "First Row", "https://img/101.jpg"))
            append(row(102L, "Second Row", null))
            append(row(101L, "Duplicate Row", "https://img/101-dup.jpg"))
            append(row(103L, "   ", "https://img/103.jpg"))
            append(rowVariant(105L, "Variant Row", "https://img/105-extra.jpg"))
            append("</div></body></html>")
        }

    private fun row(id: Long, title: String, cover: String?): String =
        buildString {
            append("<div class=\"workshopItem\"><a class=\"ugc\" data-publishedfileid=\"")
            append(id)
            append("\">")
            if (cover != null) {
                append("<div class=\"workshopItemPreviewHolder\"><img class=\"workshopItemPreviewImage\" src=\"")
                append(cover)
                append("\"></div>")
            }
            append("</a><a href=\"https://steamcommunity.com/sharedfiles/filedetails/?id=")
            append(id)
            append("\" class=\"item_link\"><div class=\"workshopItemTitle\">")
            append(title)
            append("</div></a></div>")
        }

    private fun rowVariant(id: Long, title: String, cover: String): String =
        buildString {
            append("<div class=\"workshopItem\"><a class=\"ugc\" data-publishedfileid=\"")
            append(id)
            append("\" data-appid=\"431960\" data-filetype=\"0\">")
            append("<div class=\"workshopItemPreviewHolder \"><img class=\"workshopItemPreviewImage \" alt=\"preview\" loading=\"lazy\" src=\"")
            append(cover)
            append("\"></div></a><a href=\"https://steamcommunity.com/sharedfiles/filedetails/?id=")
            append(id)
            append("\" class=\"item_link\"><div class=\"workshopItemTitle ellipsis\">")
            append(title)
            append("</div></a></div>")
        }

    private fun repository(
        server: MockWebServer,
        apiKey: String,
        client: OkHttpClient = OkHttpClient(),
    ): CommunityWorkshopRepository {
        val settings =
            Proxy.newProxyInstance(
                SettingsRepository::class.java.classLoader,
                arrayOf(SettingsRepository::class.java),
            ) { _, method, _ ->
                if (method.name == "getPreferences") {
                    flowOf(AppPreferences(steamApiKey = apiKey))
                } else {
                    null
                }
            } as SettingsRepository
        val unified =
            Proxy.newProxyInstance(
                SteamUnifiedWorkshopRepository::class.java.classLoader,
                arrayOf(SteamUnifiedWorkshopRepository::class.java),
            ) { _, _, _ -> null } as SteamUnifiedWorkshopRepository
        val cookies =
            Proxy.newProxyInstance(
                SteamWebCookieSource::class.java.classLoader,
                arrayOf(SteamWebCookieSource::class.java),
            ) { _, method, _ ->
                if (method.name == "currentSteamLoginSecure") "steamLoginSecure=test" else null
            } as SteamWebCookieSource
        val baseUrl = server.url("/").toString().trimEnd('/')
        return CommunityWorkshopRepository(
            settings,
            unified,
            client,
            webCookieSource = cookies,
            communityBaseUrl = baseUrl,
        )
    }

    private fun countingClient(server: MockWebServer): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                if (request.url.host == "api.steampowered.com") {
                    DETAIL_HITS.set(DETAIL_HITS.get() + 1)
                }
                chain.proceed(request)
            }
            .build()

    private fun failingDetailClient(server: MockWebServer): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                if (request.url.host == "api.steampowered.com") {
                    return@addInterceptor okhttp3.Response.Builder()
                        .request(request)
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(500)
                        .message("server error")
                        .build()
                }
                chain.proceed(request)
            }
            .build()

    private fun detailRequests(client: OkHttpClient): Int = DETAIL_HITS.getAndSet(0)

    private companion object {
        const val AUTHOR_ID = 76_561_198_362_535_938L
        val DETAIL_HITS = java.util.concurrent.atomic.AtomicInteger(0)
    }
}