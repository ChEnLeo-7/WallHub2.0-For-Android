package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import com.wallhub.android.core.model.SteamWorkshopDataSource
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Official candidate ordering for Discover rails: quality-filter and dedupe first, cross-rail
 *  duplicates demote (never drop inside the rail), and a scarce pool backfills with already-shown
 *  works instead of staying empty. No tag-relaxation padding. */
class DiscoverCandidateSelectionTest {
    private fun spec(target: Int) =
        DiscoverRailSpec(
            id = "rail",
            category = DiscoverCategory.KEYWORD,
            semantic = "rail",
            titleKind = DiscoverTitleKind.KEYWORD,
            titleArgument = "rail",
            queryPlan = DiscoverQueryPlan(descriptorId = "rail", semantic = "rail", query = WorkshopBrowseQuery(), fidelity = DiscoverQueryFidelity.EXACT),
            priority = 0f,
            weight = 1,
            sticky = false,
            source = DiscoverSpecSource.GENERIC_FALLBACK,
            drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
            qualityRules = DiscoverQualityRules(targetItemCount = target),
        )

    private fun item(id: Long, previewUrl: String? = "https://preview/$id", type: WorkshopType = WorkshopType.VIDEO) =
        WorkshopSummary(id = id, title = "item-$id", author = "author", previewUrl = previewUrl, type = type)

    @Test
    fun `valid candidates are filtered and deduplicated before the target slice`() {
        val candidates =
            listOf(
                item(1L),
                item(1L), // same-rail duplicate
                item(0L), // invalid id
                item(2L, previewUrl = null), // preview required
                item(3L, type = WorkshopType.UNKNOWN), // known type required
                item(4L),
                item(5L),
            )

        val selected = selectDiscoverCandidates(spec(target = 3), candidates, excludedIds = emptySet())

        assertEquals(listOf(1L, 4L, 5L), selected.map(WorkshopSummary::id))
    }

    @Test
    fun `cross-rail duplicates leave the fresh pool without backfill padding`() {
        val candidates = listOf(item(1L), item(2L), item(3L), item(1L))

        val selected = selectDiscoverCandidates(spec(target = 20), candidates, excludedIds = setOf(1L))

        // The already-shown duplicate leaves the fresh pool; no padding back to the target.
        assertEquals(listOf(2L, 3L), selected.map(WorkshopSummary::id))
    }

    @Test
    fun `scarce pool displays sparsely instead of backfilling to the target`() {
        val candidates = listOf(item(1L), item(2L), item(3L), item(4L), item(5L))

        // Only 2 and 3 are fresh; the rail shows 2 items rather than padding with shown works.
        val selected = selectDiscoverCandidates(spec(target = 20), candidates, excludedIds = setOf(1L, 4L, 5L))

        assertEquals(2, selected.size)
        assertEquals(listOf(2L, 3L), selected.map(WorkshopSummary::id))
    }

    @Test
    fun `static trend rails carry the window only and keep the safety tags`() {
        val nowMillis = 1_782_000_000_000L
        val specs = discoverStaticFallbackSpecs(SteamWorkshopDataSource.CM_WEBSOCKET, false, nowMillis)
        val trendMonth = specs.single { it.id == "static:trend-month-approved" }
        val query = trendMonth.queryPlan.query!!
        assertEquals(31, query.days)
        assertNull(query.createdAfterEpochSeconds)
        assertEquals(setOf("Approved"), query.officialTags)
        assertTrue(query.discoverLightCriteria)
    }
}

