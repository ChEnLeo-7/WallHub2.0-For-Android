package com.wallhub.android.feature.home

import androidx.compose.ui.unit.dp
import com.wallhub.android.core.designsystem.WallHubWindowLayout
import com.wallhub.android.core.designsystem.wallHubOverlayBottomClearance
import com.wallhub.android.core.model.HomePaginationMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 首页底部分页稳定性的回归保护：
 * 页码模式下滚到底不触发额外加载；底部间距在底栏自动隐藏前后保持一致，
 * 分页条不会随滚动方向上下跳动，也不会与浮动搜索按钮重叠。
 */
class HomePaginationStabilityTest {
    @Test
    fun `paged mode never auto loads at the bottom`() {
        assertFalse(
            homeShouldAutoLoadMore(
                paginationMode = HomePaginationMode.PAGED,
                isInitialLoading = false,
                isLoadingMore = false,
                hasNextPage = true,
                lastVisibleItemIndex = 29,
                lastIndex = 29,
                threshold = 4,
            ),
        )
    }

    @Test
    fun `infinite scroll loads only near the bottom and only once per page`() {
        assertTrue(
            homeShouldAutoLoadMore(
                paginationMode = HomePaginationMode.INFINITE_SCROLL,
                isInitialLoading = false,
                isLoadingMore = false,
                hasNextPage = true,
                lastVisibleItemIndex = 27,
                lastIndex = 29,
                threshold = 4,
            ),
        )
        assertFalse(
            homeShouldAutoLoadMore(
                paginationMode = HomePaginationMode.INFINITE_SCROLL,
                isInitialLoading = false,
                isLoadingMore = false,
                hasNextPage = true,
                lastVisibleItemIndex = 10,
                lastIndex = 29,
                threshold = 4,
            ),
        )
        assertFalse(
            homeShouldAutoLoadMore(
                paginationMode = HomePaginationMode.INFINITE_SCROLL,
                isInitialLoading = false,
                isLoadingMore = false,
                hasNextPage = false,
                lastVisibleItemIndex = 29,
                lastIndex = 29,
                threshold = 4,
            ),
        )
        assertFalse(
            homeShouldAutoLoadMore(
                paginationMode = HomePaginationMode.INFINITE_SCROLL,
                isInitialLoading = false,
                isLoadingMore = true,
                hasNextPage = true,
                lastVisibleItemIndex = 29,
                lastIndex = 29,
                threshold = 4,
            ),
        )
    }

    @Test
    fun `bottom clearance stays stable while bottom bar hides`() {
        val stableClearance = wallHubOverlayBottomClearance(24.dp, true)
        val withBarHidden =
            homeGridBottomContentPadding(
                navInset = 24.dp,
                liveNavClearance = 0.dp,
                floatingSearchFab = true,
                fabSize = 64.dp,
            )
        val withBarVisible =
            homeGridBottomContentPadding(
                navInset = 24.dp,
                liveNavClearance = stableClearance,
                floatingSearchFab = true,
                fabSize = 64.dp,
            )
        assertEquals(withBarHidden, withBarVisible)
    }

    @Test
    fun `bottom clearance keeps the pagination bar above the search fab`() {
        val stableClearance = wallHubOverlayBottomClearance(24.dp, true)
        val padding =
            homeGridBottomContentPadding(
                navInset = 24.dp,
                liveNavClearance = 0.dp,
                floatingSearchFab = true,
                fabSize = 64.dp,
            )
        assertTrue(padding >= 64.dp + stableClearance)
    }

    @Test
    fun `column clamp keeps configured counts distinct when width allows`() {
        val three = effectiveHomeGridColumns(availableWidth = 360.dp, configuredColumns = 3, windowLayout = WallHubWindowLayout.COMPACT)
        val six = effectiveHomeGridColumns(availableWidth = 360.dp, configuredColumns = 6, windowLayout = WallHubWindowLayout.COMPACT)
        val two = effectiveHomeGridColumns(availableWidth = 360.dp, configuredColumns = 2, windowLayout = WallHubWindowLayout.COMPACT)
        assertEquals(3, three)
        assertEquals(3, six)
        assertEquals(2, two)
    }
}