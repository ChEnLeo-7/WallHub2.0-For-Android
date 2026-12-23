package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopRating
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.core.model.WorkshopType
import com.wallhub.android.DiscoverResultsDestination
import com.wallhub.android.toResultsDestination
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 创作者结果页与好友收藏全量加载回归：纯查询构建器对齐官方轻量准则，
 * 自动连续翻页判定与滚动触发分页区分验证。
 */
class DiscoverResultsFullLoadTest {
    private fun fakeSummary(id: Long) =
        WorkshopSummary(id = id, title = "work$id", author = "author$id")

    @Test
    fun `page failure enters stable error state blocking near-end auto retry`() {
        val partial = DiscoverResultsState(items = listOf(fakeSummary(1L)), page = 1, hasMore = true, isLoading = true)

        val failed = stableFailureState(partial, "shell page owner unverified")

        assertFalse(failed.isLoading, "失败后加载态须结束")
        assertFalse(failed.hasMore, "hasMore 收敛阻断 near-end 自动重发同一页")
        assertEquals("shell page owner unverified", failed.error)
        assertEquals(1, failed.items.size, "已显示的部分作品须保留")

        val reset = retryResetState(failed)
        assertEquals(0, reset.page)
        assertTrue(reset.hasMore, "用户重试恢复单次新请求能力")
        assertFalse(reset.isLoading)
        assertEquals(null, reset.error)
    }

    @Test
    fun `creator drilldown query uses light criteria with wallpaper everyone and rail sort`() {
        val destination =
            DiscoverResultsDestination(
                railId = "curator:focus-creators:most_recent",
                titleKind = DiscoverTitleKind.CREATOR.name,
                titleArgument = "Curator",
                semantic = "most_recent",
                creatorId = "76561198000000001",
                tags = "Approved",
                excludedTags = "Gore",
                officialTags = "Official",
                types = "Wallpaper",
                ratings = "Everyone",
                genres = "Action",
                resolutions = "1080p",
                sort = WorkshopSort.MOST_RECENT.name,
                days = 30,
                exactPhrase = true,
                searchText = "keyword",
                requiredTagGroups = "A|B",
                fullLoad = true,
            )

        val query = destination.toWorkshopQuery(page = 1)

        assertEquals("76561198000000001", query.creatorId)
        assertEquals(WorkshopSort.MOST_RECENT, query.sort)
        assertEquals(setOf("Approved", "Wallpaper", "Everyone"), query.tags)
        assertEquals(setOf("Gore"), query.excludedTags)
        assertEquals(emptySet<WorkshopType>(), query.types)
        assertEquals(emptySet<String>(), query.genres)
        assertEquals(emptySet<WorkshopRating>(), query.ratings)
        assertEquals(emptySet<String>(), query.resolutions)
        assertEquals(emptySet<String>(), query.officialTags)
        assertEquals(emptySet<String>(), query.excludedOfficialTags)
        assertEquals(emptyList(), query.requiredTagGroups)
        assertEquals("", query.searchText)
        assertFalse(query.exactPhrase)
        assertEquals(50, query.pageSize)
        assertTrue(query.discoverLightCriteria, "创作者结果页须走 SDK 轻量准则创作者搜索通道")
    }

    @Test
    fun `friends favorites query carries only wallpaper everyone and favorites sort`() {
        val destination =
            DiscoverResultsDestination(
                railId = "friends:favorites",
                titleKind = DiscoverTitleKind.FRIEND_FAVORITES.name,
                semantic = "friends_favorites",
                tags = "Approved|Gore",
                excludedTags = "Gore",
                officialTags = "Official",
                types = "Wallpaper",
                ratings = "Mature",
                genres = "Action",
                resolutions = "4K",
                sort = WorkshopSort.FRIENDS_FAVORITES.name,
                days = 30,
                exactPhrase = true,
                searchText = "kw",
                requiredTagGroups = "X|Y",
                fullLoad = true,
            )

        val query = destination.toWorkshopQuery(page = 1)

        assertEquals(WorkshopSort.FRIENDS_FAVORITES, query.sort)
        assertEquals(setOf("Wallpaper", "Everyone"), query.tags)
        assertEquals(emptySet<String>(), query.excludedTags)
        assertEquals(emptySet<WorkshopType>(), query.types)
        assertEquals(emptySet<String>(), query.genres)
        assertEquals(emptySet<WorkshopRating>(), query.ratings)
        assertEquals(emptySet<String>(), query.resolutions)
        assertEquals(emptySet<String>(), query.officialTags)
        assertEquals(emptySet<String>(), query.excludedOfficialTags)
        assertEquals(emptyList(), query.requiredTagGroups)
        assertEquals("", query.searchText)
        assertFalse(query.exactPhrase)
        assertEquals(0, query.days)
        assertEquals(50, query.pageSize)
        assertTrue(query.discoverLightCriteria, "好友收藏须走轻量准则通道且排序保持 friends_favorites")
        assertEquals(WorkshopSort.FRIENDS_FAVORITES, query.sort)
    }

    @Test
    fun `toResultsDestination marks creator rails full load`() {
        val spec =
            com.wallhub.android.feature.discover.DiscoverRailSpec(
                id = "curator:focus-creators:most_recent",
                category = DiscoverCategory.CREATOR,
                semantic = "most_recent",
                titleKind = com.wallhub.android.feature.discover.DiscoverTitleKind.CREATOR,
                queryPlan =
                    com.wallhub.android.feature.discover.DiscoverQueryPlan(
                        descriptorId = "focus",
                        semantic = "most_recent",
                        query = com.wallhub.android.core.model.WorkshopBrowseQuery(creatorId = "76561198000000001"),
                        fidelity = com.wallhub.android.feature.discover.DiscoverQueryFidelity.EXACT,
                    ),
                priority = 1f,
                weight = 1,
                sticky = false,
                source = DiscoverSpecSource.CURATOR_MANIFEST,
                drillDown = com.wallhub.android.feature.discover.DiscoverDrillDown.CREATOR_RESULTS,
            )
        assertTrue(spec.toResultsDestination().fullLoad, "创作者轨道下钻目标须默认全量加载")
        val keyword = spec.copy(titleKind = com.wallhub.android.feature.discover.DiscoverTitleKind.KEYWORD)
        assertFalse(keyword.toResultsDestination().fullLoad)
    }

    @Test
    fun `auto chain continues until no next page and stops at cap`() {
        val fullLoad =
            DiscoverResultsDestination(
                railId = "curator:focus-creators:x",
                titleKind = DiscoverTitleKind.CREATOR.name,
                semantic = "most_recent",
                creatorId = "76561198000000001",
                fullLoad = true,
            )
        val scrollPaged = fullLoad.copy(fullLoad = false)

        // 全量目标：有下一页即连续翻页，触达页数上限停止。
        var page = 1
        var chained = 0
        while (shouldAutoChainFullLoad(fullLoad, page, hasNextPage = true) && page < 100) {
            chained++
            page++
        }
        assertEquals(99, chained) // 总页数未知时串行回退触达 100 页安全上限停止
        assertFalse(shouldAutoChainFullLoad(fullLoad, 100, hasNextPage = true))
        // 无下一页即停止。
        assertFalse(shouldAutoChainFullLoad(fullLoad, 1, hasNextPage = false))
        // 服务端报告总页数时按总页数提前停止，避免盲拉。
        assertFalse(shouldAutoChainFullLoad(fullLoad, 3, hasNextPage = true, totalPages = 3))
        assertTrue(shouldAutoChainFullLoad(fullLoad, 2, hasNextPage = true, totalPages = 5))
        // 非全量目标永不自动链式翻页，维持滚动触发。
        assertFalse(shouldAutoChainFullLoad(scrollPaged, 1, hasNextPage = true))
    }

    @Test
    fun `creator destination sort follows rail semantic not curator default`() {
        val spec =
            DiscoverRailSpec(
                id = "curator:focus-creators:most_recent",
                category = DiscoverCategory.CREATOR,
                semantic = "most_recent",
                titleKind = DiscoverTitleKind.CREATOR,
                queryPlan =
                    DiscoverQueryPlan(
                        descriptorId = "focus",
                        semantic = "most_recent",
                        query =
                            com.wallhub.android.core.model.WorkshopBrowseQuery(
                                creatorId = "76561198000000001",
                                sort = WorkshopSort.MOST_VOTES,
                            ),
                        fidelity = DiscoverQueryFidelity.EXACT,
                    ),
                priority = 1f,
                weight = 1,
                sticky = false,
                source = DiscoverSpecSource.CURATOR_MANIFEST,
                drillDown = DiscoverDrillDown.CREATOR_RESULTS,
            )
        val destination = spec.toResultsDestination()
        assertEquals(WorkshopSort.MOST_RECENT.name, destination.sort, "创作者结果页排序须跟随轨道语义最近发布")
        assertEquals(WorkshopSort.MOST_RECENT, destination.toWorkshopQuery(page = 1).sort)
    }

    @Test
    fun `non full load destinations keep single page size`() {
        val destination =
            DiscoverResultsDestination(
                railId = "static:trend-month-approved",
                titleKind = DiscoverTitleKind.KEYWORD.name,
                semantic = "trend_month",
                fullLoad = false,
            )
        assertEquals(20, destination.toWorkshopQuery(page = 1).pageSize)
    }
}