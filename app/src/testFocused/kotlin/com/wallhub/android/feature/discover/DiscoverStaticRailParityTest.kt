package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.SteamWorkshopDataSource
import com.wallhub.android.core.model.WorkshopSort
import java.time.Instant
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D3: the static rail group is isomorphic to the official interface-script extraction. */
class DiscoverStaticRailParityTest {
    // 2026-06-25 12:00 UTC: the summer seasonal collection (6/19-7/31) is the only active season.
    private val nowMillis = Instant.parse("2026-06-25T12:00:00Z").toEpochMilli()
    private val specs = discoverStaticFallbackSpecs(SteamWorkshopDataSource.CM_WEBSOCKET, false, nowMillis)

    @Test
    fun `static group holds the official four approved rails, audio rail, 18 genre rails, and the active season`() {
        assertEquals(4 + 1 + 18 + 1, specs.size)
        assertEquals(
            listOf(
                "static:recent-approved",
                "static:trend-month-approved",
                "static:trend-year-approved",
                "static:mobile-approved",
                "static:audio-responsive",
            ),
            specs.take(5).map { it.id },
        )
        assertEquals(18, specs.count { it.category == DiscoverCategory.GENRE })
        val seasonal = specs.single { it.category == DiscoverCategory.COLLECTION }
        assertEquals(1884277844L, seasonal.queryPlan.collectionId)
        assertEquals(1884277844L, seasonal.coverSubmission)
        assertTrue(seasonal.sticky)
    }

    @Test
    fun `approved rails carry the official priorities, stickiness, portrait exclusions, and windows`() {
        // The official table: recent=1, trend_month=0.9, trend_year=unspecified(0), mobile=0.5.
        val recent = specs.single { it.id == "static:recent-approved" }
        assertEquals(1f, recent.priority)
        assertTrue(recent.sticky)
        val recentQuery = assertNotNull(recent.queryPlan.query)
        assertEquals(WorkshopSort.MOST_RECENT, recentQuery.sort)
        assertTrue("Portrait 1080 x 1920" in recentQuery.excludedTags)

        val trendMonth = specs.single { it.id == "static:trend-month-approved" }
        assertEquals(0.9f, trendMonth.priority)
        assertTrue(trendMonth.sticky)
        val trendMonthQuery = assertNotNull(trendMonth.queryPlan.query)
        // Official trend semantics are the trend window only; no extra creation-date stack.
        assertNull(trendMonthQuery.createdAfterEpochSeconds)
        assertEquals(31, trendMonthQuery.days)

        val trendYear = specs.single { it.id == "static:trend-year-approved" }
        assertNull(assertNotNull(trendYear.queryPlan.query).createdAfterEpochSeconds)

        assertEquals(0f, specs.single { it.id == "static:trend-year-approved" }.priority)

        val mobile = specs.single { it.id == "static:mobile-approved" }
        assertEquals(0.5f, mobile.priority)
        val mobileQuery = assertNotNull(mobile.queryPlan.query)
        assertEquals(setOf("Unspecified"), mobileQuery.excludedTags)
        assertTrue(mobileQuery.requiredTagGroups.single().any { it.startsWith("Portrait") })

        val audio = specs.single { it.id == "static:audio-responsive" }
        assertEquals(0f, audio.priority)
        val audioQuery = assertNotNull(audio.queryPlan.query)
        assertEquals(setOf("Audio responsive"), audioQuery.officialTags)
        assertEquals(setOf("Relaxing", "Anime", "CGI", "Game"), audioQuery.excludedTags)
        assertNull(audioQuery.createdAfterEpochSeconds)
    }

    @Test
    fun `unspecified-priority rails stay at neutral zero and genre rails carry no priority`() {
        assertEquals(0f, specs.single { it.id == "static:trend-year-approved" }.priority)
        assertEquals(0f, specs.single { it.id == "static:audio-responsive" }.priority)
        assertTrue(specs.filter { it.category == DiscoverCategory.GENRE }.all { it.priority == 0f })
        // Seasonal collection rails carry the inferred head-block priority (observed official
        // head order), not the neutral zero; they are always pinned sticky.
        assertTrue(specs.filter { it.category == DiscoverCategory.COLLECTION }.all { it.sticky })
    }

    @Test
    fun `genre rails are top_rated with Unspecified excluded and light criteria throughout`() {
        specs.filter { it.category == DiscoverCategory.GENRE }.forEach { genre ->
            val query = assertNotNull(genre.queryPlan.query)
            assertEquals(WorkshopSort.TOP_RATED, query.sort)
            assertTrue("Unspecified" in query.excludedTags)
            assertTrue(query.discoverLightCriteria)
            assertTrue(query.tags.isNotEmpty())
        }
        // The official dual-tag rail carries both tags.
        val mmdAnime = specs.single { it.titleArgument == "MMD+Anime" }
        assertEquals(setOf("MMD", "Anime"), assertNotNull(mmdAnime.queryPlan.query).tags)
        // Every static rail runs the light criteria.
        assertTrue(specs.all { it.queryPlan.query?.discoverLightCriteria == true || it.category == DiscoverCategory.COLLECTION })
    }

    @Test
    fun `winter season wraps the year boundary`() {
        val december = Instant.parse("2026-12-25T12:00:00Z").toEpochMilli()
        val january = Instant.parse("2027-01-15T12:00:00Z").toEpochMilli()
        val april = Instant.parse("2026-04-01T12:00:00Z").toEpochMilli()
        assertEquals(1884258271L, discoverStaticFallbackSpecs(SteamWorkshopDataSource.CM_WEBSOCKET, false, december).single { it.category == DiscoverCategory.COLLECTION }.queryPlan.collectionId)
        assertEquals(1884258271L, discoverStaticFallbackSpecs(SteamWorkshopDataSource.CM_WEBSOCKET, false, january).single { it.category == DiscoverCategory.COLLECTION }.queryPlan.collectionId)
        assertEquals(1884277090L, discoverStaticFallbackSpecs(SteamWorkshopDataSource.CM_WEBSOCKET, false, april).single { it.category == DiscoverCategory.COLLECTION }.queryPlan.collectionId)
    }
}