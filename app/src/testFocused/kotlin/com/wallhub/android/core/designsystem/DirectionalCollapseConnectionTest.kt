package com.wallhub.android.core.designsystem

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlin.test.Test
import kotlin.test.assertEquals

/** 首页底部栏滑动隐藏的方向折叠连接回归：下滑累计 48dp 折叠，上滑累计 24dp 展开。 */
class DirectionalCollapseConnectionTest {
    // 密度 3.5 下 48dp = 168px，24dp = 84px，与设置页预览设备一致。
    private val collapsePx = 168f
    private val expandPx = 84f

    @Test
    fun `downward travel of collapse distance collapses once`() {
        val changes = mutableListOf<Boolean>()
        val connection =
            WallHubDirectionalCollapseConnection(
                collapsed = false,
                collapseDistancePx = collapsePx,
                expandDistancePx = expandPx,
                onCollapsedChanged = { changes += it },
            )
        connection.onPreScroll(Offset(0f, -collapsePx + 1f), NestedScrollSource.UserInput)
        assertEquals(emptyList(), changes)
        connection.onPreScroll(Offset(0f, -1f), NestedScrollSource.UserInput)
        assertEquals(listOf(true), changes)
    }

    @Test
    fun `upward travel of expand distance expands once`() {
        val changes = mutableListOf<Boolean>()
        val connection =
            WallHubDirectionalCollapseConnection(
                collapsed = true,
                collapseDistancePx = collapsePx,
                expandDistancePx = expandPx,
                onCollapsedChanged = { changes += it },
            )
        connection.onPreScroll(Offset(0f, expandPx - 1f), NestedScrollSource.UserInput)
        assertEquals(emptyList(), changes)
        connection.onPreScroll(Offset(0f, 1f), NestedScrollSource.UserInput)
        assertEquals(listOf(false), changes)
    }

    @Test
    fun `direction change resets accumulated travel`() {
        val changes = mutableListOf<Boolean>()
        val connection =
            WallHubDirectionalCollapseConnection(
                collapsed = false,
                collapseDistancePx = collapsePx,
                expandDistancePx = expandPx,
                onCollapsedChanged = { changes += it },
            )
        connection.onPreScroll(Offset(0f, -100f), NestedScrollSource.UserInput)
        connection.onPreScroll(Offset(0f, 60f), NestedScrollSource.UserInput)
        connection.onPreScroll(Offset(0f, -collapsePx), NestedScrollSource.UserInput)
        assertEquals(listOf(true), changes)
    }

    @Test
    fun `repeat request for current state does not notify`() {
        val changes = mutableListOf<Boolean>()
        val connection =
            WallHubDirectionalCollapseConnection(
                collapsed = true,
                collapseDistancePx = collapsePx,
                expandDistancePx = expandPx,
                onCollapsedChanged = { changes += it },
            )
        connection.onPreScroll(Offset(0f, -200f), NestedScrollSource.UserInput)
        assertEquals(emptyList(), changes)
    }
}