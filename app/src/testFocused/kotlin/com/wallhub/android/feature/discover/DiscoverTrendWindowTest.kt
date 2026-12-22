package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.SteamWorkshopDataSource
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.feature.discover.model.DiscoverCuratorCategory
import com.wallhub.android.feature.discover.model.DiscoverCuratorDescriptor
import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** D1: trend semantics carry an explicit creation window aligned with the official native windows. */
class DiscoverTrendWindowTest {
    private val adapter = DiscoverQueryAdapter()

    @Test
    fun `trend_year descriptor carries a 365-day explicit creation window`() {
        val plan = adaptKeyword("Rain", "trend_year").single()
        val query = assertNotNull(plan.query)
        assertWindowDays(query.createdAfterEpochSeconds, 365)
        assertEquals(365, query.days)
        assertEquals(WorkshopSort.TRENDING, query.sort)
        assertTrue(query.discoverLightCriteria)
    }

    @Test
    fun `every official trend window maps to its native day count`() {
        assertEquals(1, adaptKeyword("Rain", "trend_today").single().query?.days)
        assertEquals(7, adaptKeyword("Rain", "trend_week").single().query?.days)
        assertEquals(31, adaptKeyword("Rain", "trend_month").single().query?.days)
        assertEquals(365, adaptKeyword("Rain", "trend_year").single().query?.days)
        assertWindowDays(adaptKeyword("Rain", "trend_today").single().query!!.createdAfterEpochSeconds, 1)
        assertWindowDays(adaptKeyword("Rain", "trend_week").single().query!!.createdAfterEpochSeconds, 7)
        assertWindowDays(adaptKeyword("Rain", "trend_month").single().query!!.createdAfterEpochSeconds, 31)
        assertWindowDays(adaptKeyword("Rain", "trend_year").single().query!!.createdAfterEpochSeconds, 365)
    }

    @Test
    fun `community html path keeps its days parameter alongside the window`() {
        val plan =
            adapter
                .adapt(
                    keywordDescriptor("Rain", "trend_year"),
                    SteamWorkshopDataSource.COMMUNITY_HTML,
                ).single()
        val query = assertNotNull(plan.query)
        assertEquals(365, query.days)
        assertTrue(query.createdAfterEpochSeconds != null)
    }

    private fun assertWindowDays(createdAfter: Long?, days: Int) {
        assertNotNull(createdAfter)
        val now = System.currentTimeMillis() / 1_000L
        assertTrue(
            abs(now - createdAfter - days * 86_400L) <= 120L,
            "createdAfter should sit near now-${days}d: now=$now createdAfter=$createdAfter",
        )
    }

    private fun adaptKeyword(keyword: String, semantic: String) =
        adapter.adapt(keywordDescriptor(keyword, semantic), SteamWorkshopDataSource.CM_WEBSOCKET)

    private fun keywordDescriptor(keyword: String, semantic: String) =
        DiscoverCuratorDescriptor(
            stableId = "kw:$semantic",
            category = DiscoverCuratorCategory.KEYWORD,
            keyword = keyword,
            queryTypes = listOf(semantic),
        )
}