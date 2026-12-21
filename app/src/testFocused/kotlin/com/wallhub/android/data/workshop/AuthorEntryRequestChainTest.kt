package com.wallhub.android.data.workshop

import com.wallhub.android.core.model.AuthorPersona
import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamUnifiedWorkshopRepository
import java.lang.reflect.Proxy
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Entry-chain regression: opening an author page dispatches persona and followers together; both
 * must share ONE myworkshopfiles read (no duplicate hop), and the persona disk-free short-circuit
 * must not issue a second read inside the TTL. Plain JVM (no Robolectric, no Android context):
 * the persona cache context is null so only the page read and the in-memory chain run.
 */
class AuthorEntryRequestChainTest {

    @Test
    fun `concurrent persona and followers entry issues exactly one page read`() = runBlocking {
        val page =
            "<html><head><title>Steam Community :: ChainAuthor :: Workshop Items</title></head>" +
                "<body><div id=\"HeaderUserAvatar\" >" +
                "<a href=\"https://steamcommunity.com/profiles/76561198000000001\">" +
                "<div class=\"playerAvatar medium offline\">" +
                "<picture><img src=\"https://avatars.fastly.steamstatic.com/0123456789abcdef0123456789abcdef_medium.jpg\"></picture>" +
                "</div></a></div>" +
                "<div class=\"followStatsBlock\"><div class=\"followStatsContainer\"><div class=\"followStat\">42</div></div>" +
                "<div class=\"followStatsTitleContainer\"><div class=\"followStatName\">Followers</div></div></div>" +
                "</body></html>"
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(page))
        server.start()
        try {
            val repository = repository(mockClient(server))
            val persona = async { repository.fetchAuthorPersona(76_561_198_000_000_001L) }
            val followers = async { repository.fetchAuthorFollowers(76_561_198_000_000_001L) }
            val personaResult: AuthorPersona? = persona.await()
            val followersResult = followers.await()
            assertNotNull(personaResult)
            assertEquals("ChainAuthor", personaResult.name)
            assertEquals(42L, followersResult.followers)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    private fun repository(client: OkHttpClient): CommunityWorkshopRepository {
        val settings =
            Proxy.newProxyInstance(
                SettingsRepository::class.java.classLoader,
                arrayOf(SettingsRepository::class.java),
            ) { _, _, _ -> null } as SettingsRepository
        val unified =
            Proxy.newProxyInstance(
                SteamUnifiedWorkshopRepository::class.java.classLoader,
                arrayOf(SteamUnifiedWorkshopRepository::class.java),
            ) { _, _, _ -> null } as SteamUnifiedWorkshopRepository
        return CommunityWorkshopRepository(settings, unified, client)
    }

    /** Reroutes the hard-coded steamcommunity.com URL to the local mock server. */
    private fun mockClient(server: MockWebServer): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val routed =
                    request.url
                        .newBuilder()
                        .scheme("http")
                        .host(server.hostName)
                        .port(server.port)
                        .build()
                chain.proceed(request.newBuilder().url(routed).build())
            }
            .build()
}