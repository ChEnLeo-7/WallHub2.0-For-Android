package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.SteamWorkshopDataSource
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.feature.discover.model.DiscoverCuratorCategory
import com.wallhub.android.feature.discover.model.DiscoverCuratorDescriptor
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** D7: creator rails prefer the CM search path ordered by published votes, carried as author: text. */
class DiscoverCreatorVotesTest {
    private val adapter = DiscoverQueryAdapter()

    @Test
    fun `published_votes creator descriptor sorts by votes and carries the author search`() {
        val plan =
            adapter
                .adapt(
                    DiscoverCuratorDescriptor(
                        stableId = "creator:rain",
                        category = DiscoverCuratorCategory.CREATOR,
                        itemId = "76561198836466609",
                        queryTypes = listOf("published_votes"),
                    ),
                    SteamWorkshopDataSource.CM_WEBSOCKET,
                ).single()
        val query = assertNotNull(plan.query)
        assertEquals(WorkshopSort.MOST_VOTES, query.sort)
        assertEquals("author:76561198836466609", query.searchText)
        assertEquals("76561198836466609", query.creatorId)
        assertTrue(query.discoverLightCriteria)
    }

    @Test
    fun `creator descriptor without published_votes keeps its own ordering`() {
        val plan =
            adapter
                .adapt(
                    DiscoverCuratorDescriptor(
                        stableId = "creator:rain2",
                        category = DiscoverCuratorCategory.CREATOR,
                        itemId = "76561198836466609",
                        queryTypes = listOf("published_desc"),
                    ),
                    SteamWorkshopDataSource.CM_WEBSOCKET,
                ).single()
        assertEquals(WorkshopSort.MOST_RECENT, assertNotNull(plan.query).sort)
    }
}