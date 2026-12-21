package com.wallhub.android.data.steam

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression cover for the author-page follower read: both parsing anchors, the pinned English
 * locale parameter, the marked rate-limit/private outcomes, empty server-error outcomes and the
 * success cache. Every test uses its own steamId because the reader caches successes
 * process-locally across the whole JVM.
 */
class SteamCommunityProfileReaderTest {

    @Test
    fun `center count markup parses the follower number`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""<div class="profile_header_centerCount">1,284</div>"""))
        server.start()
        try {
            val outcome = SteamCommunityProfileReader.fetch(mockClient(server), 71_001L)
            assertEquals(1_284L, outcome.followers)
            assertFalse(outcome.privateProfile)
            assertFalse(outcome.rateLimited)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `the profile request pins the english locale parameter`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""<div class="profile_header_centerCount">7</div>"""))
        server.start()
        try {
            SteamCommunityProfileReader.fetch(mockClient(server), 71_002L)
            val recorded = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("/profiles/71002/?l=english", recorded.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `label fallback parses the count that precedes the english followers label`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """<div class="stat"><span>9,431</span></div><div class="title">Followers</div>""",
            ),
        )
        server.start()
        try {
            val outcome = SteamCommunityProfileReader.fetch(mockClient(server), 71_003L)
            assertEquals(9_431L, outcome.followers)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `rate limited answer is reported as rate limited`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(429))
        server.start()
        try {
            val outcome = SteamCommunityProfileReader.fetch(mockClient(server), 71_004L)
            assertTrue(outcome.rateLimited)
            assertNull(outcome.followers)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `private profile markup is reported as private`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody("""<div class="profile_private">This profile is private.</div>"""),
        )
        server.start()
        try {
            val outcome = SteamCommunityProfileReader.fetch(mockClient(server), 71_005L)
            assertTrue(outcome.privateProfile)
            assertNull(outcome.followers)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `server error answer yields an empty outcome`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(503))
        server.start()
        try {
            val outcome = SteamCommunityProfileReader.fetch(mockClient(server), 71_006L)
            assertNull(outcome.followers)
            assertFalse(outcome.privateProfile)
            assertFalse(outcome.rateLimited)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a second read within the cache window does not hit the network`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""<div class="profile_header_centerCount">500</div>"""))
        server.enqueue(MockResponse().setBody("""<div class="profile_header_centerCount">501</div>"""))
        server.start()
        try {
            val first = SteamCommunityProfileReader.fetch(mockClient(server), 71_007L)
            val second = SteamCommunityProfileReader.fetch(mockClient(server), 71_007L)
            assertEquals(500L, first.followers)
            assertEquals(500L, second.followers)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    /** Reroutes the reader's hard-coded steamcommunity.com URL to the local mock server. */
    private fun mockClient(server: MockWebServer): OkHttpClient =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val original = chain.request().url
                val query = original.encodedQuery?.let { "?$it" }.orEmpty()
                chain.proceed(chain.request().newBuilder().url(server.url(original.encodedPath + query)).build())
            }
            .build()
}