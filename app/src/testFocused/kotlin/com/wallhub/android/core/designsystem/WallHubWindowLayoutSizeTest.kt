package com.wallhub.android.core.designsystem

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 钉住"按可用宽高选布局"的分类阈值：横屏手机与竖屏手机都只依赖 dp 尺寸，
 * 不依赖设备型号。三组真机截图尺寸换算如下：
 * - 横屏手机 1824x829 @480dpi -> 608x276dp -> 宽度 MEDIUM、高度 COMPACT（左侧导航栏分支）
 * - 横屏整屏 3168x1440 @560dpi -> 905x411dp -> 宽度 EXPANDED、高度 COMPACT（左侧导航栏分支）
 * - 竖屏手机 1080x2400 @440dpi -> 393x872dp -> 宽度 COMPACT、高度 MEDIUM（顶部单层状态栏内衬）
 */
class WallHubWindowLayoutSizeTest {

    @Test
    fun `landscape phone width maps to medium sidebar branch`() {
        assertEquals(WallHubWindowLayout.MEDIUM, wallHubWindowLayout(608.dp))
        assertEquals(WallHubWindowHeight.COMPACT, wallHubWindowHeight(276.dp))
    }

    @Test
    fun `wide landscape maps to expanded sidebar branch`() {
        assertEquals(WallHubWindowLayout.EXPANDED, wallHubWindowLayout(905.dp))
        assertEquals(WallHubWindowHeight.COMPACT, wallHubWindowHeight(411.dp))
    }

    @Test
    fun `portrait phone maps to compact width`() {
        assertEquals(WallHubWindowLayout.COMPACT, wallHubWindowLayout(393.dp))
        assertEquals(WallHubWindowHeight.MEDIUM, wallHubWindowHeight(872.dp))
    }

    @Test
    fun `width boundaries are inclusive on the lower edge`() {
        assertEquals(WallHubWindowLayout.COMPACT, wallHubWindowLayout(599.dp))
        assertEquals(WallHubWindowLayout.MEDIUM, wallHubWindowLayout(600.dp))
        assertEquals(WallHubWindowLayout.MEDIUM, wallHubWindowLayout(839.dp))
        assertEquals(WallHubWindowLayout.EXPANDED, wallHubWindowLayout(840.dp))
    }

    @Test
    fun `height boundary between compact and medium is 480dp`() {
        assertEquals(WallHubWindowHeight.COMPACT, wallHubWindowHeight(479.dp))
        assertEquals(WallHubWindowHeight.MEDIUM, wallHubWindowHeight(480.dp))
        assertEquals(WallHubWindowHeight.MEDIUM, wallHubWindowHeight(899.dp))
        assertEquals(WallHubWindowHeight.EXPANDED, wallHubWindowHeight(900.dp))
    }
}