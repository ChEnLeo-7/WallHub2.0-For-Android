package com.wallhub.android.feature.discover

import com.wallhub.android.feature.home.HomeViewMode
import kotlin.test.Test
import kotlin.test.assertEquals

/** 发现结果页视图模式与首页切换组件共用同一映射：1 列即大卡列表，其余为网格。 */
class DiscoverResultsViewModeMappingTest {
    @Test
    fun `single column maps to list mode`() {
        assertEquals(HomeViewMode.LIST, discoverResultsViewModeForColumns(1))
    }

    @Test
    fun `two columns map to grid mode`() {
        assertEquals(HomeViewMode.GRID, discoverResultsViewModeForColumns(2))
    }

    @Test
    fun `unexpected column counts fall back to grid mode`() {
        assertEquals(HomeViewMode.GRID, discoverResultsViewModeForColumns(3))
    }
}