package com.wallhub.android.data.steam

import java.util.concurrent.TimeUnit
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
 * Regression cover for private author pages that still expose public identity fields: the real
 * anonymous capture of profiles/76561199799834631 shows myworkshopfiles 302-redirecting to the
 * profile page, whose same response carries the public display name and header avatar while the
 * followers section stays absent. The reader must keep the private marker, still extract those
 * public fields, never surface followers, let a freshly confirmed private read win over a stale
 * cached public snapshot, and keep degrading to cache (without extra network) on 429/failures.
 */
class PrivateAuthorAdaptationTest {

    @Test
    fun `private page keeps marker and public name and avatar while followers stay unavailable`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(privatePageWithPublicFields(73_001L)))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 73_001L)
            assertTrue(snapshot.privateProfile)
            assertEquals("Neuro-sama", snapshot.name)
            assertEquals(
                "https://avatars.akamai.steamstatic.com/627618e8e4c0a60868d85f657d71ef63f024bbaf_full.jpg",
                snapshot.avatarUrl,
            )
            assertNull(snapshot.followers)
            assertTrue(snapshot.parsed)
            assertFalse(snapshot.rateLimited)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `stale public cache loses to a freshly confirmed private read without public fields`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(publicPage(73_002L, "97,002")))
        server.enqueue(MockResponse().setBody(privatePageMarkerOnly(73_002L)))
        server.start()
        try {
            val first = AuthorWorkshopPageReader.fetch(mockClient(server), 73_002L)
            assertEquals(97_002L, first.followers)
            AuthorWorkshopPageReader.expireCacheEntryForTest(73_002L)
            val second = AuthorWorkshopPageReader.fetch(mockClient(server), 73_002L)
            assertTrue(second.privateProfile)
            assertNull(second.followers)
            assertNull(second.name)
            assertTrue(second.parsed)
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `rate limited re-read degrades to cache without a second request`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(publicPage(73_003L, "97,003")))
        server.enqueue(MockResponse().setResponseCode(429).setBody("slow down"))
        server.start()
        try {
            AuthorWorkshopPageReader.fetch(mockClient(server), 73_003L)
            AuthorWorkshopPageReader.expireCacheEntryForTest(73_003L)
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 73_003L)
            assertEquals(97_003L, snapshot.followers)
            assertFalse(snapshot.rateLimited)
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    private fun publicPage(steamId: Long, followers: String): String =
        """
        <html><head><title>Steam Community :: TestAuthor :: Workshop Items</title></head>
        <body>
          <div id="HeaderUserAvatar"><a href="/profiles/$steamId/"><div class="playerAvatar">
            <img src="https://avatars.akamai.steamstatic.com/avatar-$steamId.jpg"></div></a></div>
          <div class="followStatsBlock"><div class="followStatsContainer"><div class="followStat">$followers</div></div><div class="followStatsTitleContainer"><div class="followStatName">Followers</div></div></div>
        </body></html>
        """.trimIndent()

    /** Minimized from the real anonymous capture of profiles/76561199799834631 (302 target page). */
    private fun privatePageWithPublicFields(steamId: Long): String =
        """
        <html><head>
        <title>Steam Community :: Neuro-sama</title>
        <meta property="og:title" content="Steam Community :: Neuro-sama">
        </head>
        <body class="flat_page profile_page private_profile responsive_page ">
        <script>g_rgProfileData = {"url":"https:\/\/steamcommunity.com\/profiles\/$steamId\/","steamid":"$steamId","personaname":"Neuro-sama"};</script>
        <div class="no_header profile_page private_profile">
        <div class="profile_header">
        <div class="playerAvatar profile_header_size offline"><div class="playerAvatarAutoSizeInner">
        <img srcset="https://avatars.akamai.steamstatic.com/627618e8e4c0a60868d85f657d71ef63f024bbaf_full.jpg" >
        </div></div>
        <span class="actual_persona_name">Neuro-sama</span>
        </div>
        <div class="profile_private_info">This profile is private.</div>
        </div>
        </body></html>
        """.trimIndent()

    private fun privatePageMarkerOnly(steamId: Long): String =
        """
        <html><body class="flat_page profile_page private_profile responsive_page ">
        <div class="profile_private_info">This profile is private.</div>
        </body></html>
        """.trimIndent()

    private fun mockClient(server: MockWebServer): OkHttpClient =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val request =
                    chain.request()
                        .newBuilder()
                        .url(
                            chain.request()
                                .url
                                .newBuilder()
                                .scheme("http")
                                .host(server.hostName)
                                .port(server.port)
                                .build(),
                        )
                        .build()
                chain.proceed(request)
            }
            .build()
}