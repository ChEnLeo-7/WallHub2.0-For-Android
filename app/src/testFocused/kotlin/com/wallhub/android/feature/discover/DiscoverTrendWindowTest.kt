package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.SteamWorkshopDataSource
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.feature.discover.model.DiscoverCuratorCategory
import com.wallhub.android.feature.discover.model.DiscoverCuratorDescriptor
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D1 corrected: official trend semantics carry the trend window only - `days` maps straight
 *  onto the SDK WorkshopTrendWindow - with no stacked creation-date restriction, while explicit
 *  curator creation windows survive untouched. */
class DiscoverTrendWindowTest {
    private val adapter = DiscoverQueryAdapter()

    @Test
    fun `trend_year descriptor carries the 365-day official window only`() {
        val plan = adaptKeyword("Rain", "trend_year").single()
        val query = assertNotNull(plan.query)
        assertNull(query.createdAfterEpochSeconds)
        assertNull(query.createdBeforeEpochSeconds)
        assertEquals(365, query.days)
        assertEquals(WorkshopSort.TRENDING, query.sort)
        assertTrue(query.discoverLightCriteria)
    }

    @Test
    fun `every official trend window maps to its native day count without a creation stack`() {
        assertEquals(1, adaptKeyword("Rain", "trend_today").single().query?.days)
        assertEquals(7, adaptKeyword("Rain", "trend_week").single().query?.days)
        assertEquals(31, adaptKeyword("Rain", "trend_month").single().query?.days)
        assertEquals(365, adaptKeyword("Rain", "trend_year").single().query?.days)
        listOf("trend_today", "trend_week", "trend_month", "trend_year").forEach { semantic ->
            assertNull(adaptKeyword("Rain", semantic).single().query!!.createdAfterEpochSeconds)
        }
    }

    @Test
    fun `community html path keeps its days parameter without a creation stack`() {
        val plan =
            adapter
                .adapt(
                    keywordDescriptor("Rain", "trend_year"),
                    SteamWorkshopDataSource.COMMUNITY_HTML,
                ).single()
        val query = assertNotNull(plan.query)
        assertEquals(365, query.days)
        assertNull(query.createdAfterEpochSeconds)
    }

    @Test
    fun `explicit curator creation windows survive the trend path`() {
        val plan =
            adapter
                .adapt(
                    keywordDescriptor("Rain", "trend_month", start = 1_000L, end = 2_000L),
                    SteamWorkshopDataSource.CM_WEBSOCKET,
                ).single()
        val query = assertNotNull(plan.query)
        assertEquals(1_000L, query.createdAfterEpochSeconds)
        assertEquals(2_000L, query.createdBeforeEpochSeconds)
        assertEquals(31, query.days)
    }

    @Test
    fun `genre rails keep the Unspecified exclusion and light criteria`() {
        val plan =
            adapter
                .adapt(
                    DiscoverCuratorDescriptor(
                        stableId = "g1",
                        category = DiscoverCuratorCategory.GENRE,
                        keyword = "Sci-Fi",
                        queryTypes = listOf("top_rated"),
                    ),
                    SteamWorkshopDataSource.CM_WEBSOCKET,
                ).single()
        val query = assertNotNull(plan.query)
        assertTrue("Unspecified" in query.excludedTags)
        assertTrue(query.discoverLightCriteria)
    }

    private fun adaptKeyword(keyword: String, semantic: String, start: Long? = null, end: Long? = null) =
        adapter.adapt(keywordDescriptor(keyword, semantic, start, end), SteamWorkshopDataSource.CM_WEBSOCKET)

    private fun keywordDescriptor(keyword: String, semantic: String, start: Long? = null, end: Long? = null) =
        DiscoverCuratorDescriptor(
            stableId = "kw:$semantic",
            category = DiscoverCuratorCategory.KEYWORD,
            keyword = keyword,
            queryTypes = listOf(semantic),
            timestampStart = start,
            timestampEnd = end,
        )
}