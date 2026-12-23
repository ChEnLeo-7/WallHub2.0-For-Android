package com.wallhub.android.navigation

import androidx.compose.ui.unit.dp
import com.wallhub.android.core.designsystem.WallHubWindowLayout
import com.wallhub.android.wallHubShellNavigationLayout
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 外壳导航分支分类纯函数测试：竖屏恒保留紧凑底部导航；横屏手机即使宽度低于 600dp
 * 紧凑阈值也改走左侧边栏分支；全屏播放维持紧凑分支；宽/中等分类原样透传。
 * 尺寸取自真机截图换算：1824x829 @480/500/560dpi 与竖屏 1080x2400 @440dpi。
 */
class WallHubShellNavigationLayoutTest {

    @Test
    fun `portrait compact keeps bottom navigation`() {
        assertEquals(
            WallHubWindowLayout.COMPACT,
            wallHubShellNavigationLayout(
                widthClass = WallHubWindowLayout.COMPACT,
                widthDp = 392.7.dp,
                heightDp = 872.7.dp,
                fullscreenPlayback = false,
            ),
        )
    }

    @Test
    fun `landscape narrow phone below 600dp gets sidebar branch`() {
        // 560dpi：1824x829 -> 521.1x236.7dp，宽度分类为紧凑但横屏改走侧边栏。
        assertEquals(
            WallHubWindowLayout.MEDIUM,
            wallHubShellNavigationLayout(
                widthClass = WallHubWindowLayout.COMPACT,
                widthDp = 521.1.dp,
                heightDp = 236.7.dp,
                fullscreenPlayback = false,
            ),
        )
        // 500dpi：583.7x265.3dp 同样落入侧边栏分支。
        assertEquals(
            WallHubWindowLayout.MEDIUM,
            wallHubShellNavigationLayout(
                widthClass = WallHubWindowLayout.COMPACT,
                widthDp = 583.7.dp,
                heightDp = 265.3.dp,
                fullscreenPlayback = false,
            ),
        )
    }

    @Test
    fun `medium and expanded width classes pass through`() {
        assertEquals(
            WallHubWindowLayout.MEDIUM,
            wallHubShellNavigationLayout(
                widthClass = WallHubWindowLayout.MEDIUM,
                widthDp = 663.3.dp,
                heightDp = 301.5.dp,
                fullscreenPlayback = false,
            ),
        )
        assertEquals(
            WallHubWindowLayout.EXPANDED,
            wallHubShellNavigationLayout(
                widthClass = WallHubWindowLayout.EXPANDED,
                widthDp = 904.3.dp,
                heightDp = 411.4.dp,
                fullscreenPlayback = false,
            ),
        )
    }

    @Test
    fun `fullscreen playback keeps compact branch on landscape phone`() {
        assertEquals(
            WallHubWindowLayout.COMPACT,
            wallHubShellNavigationLayout(
                widthClass = WallHubWindowLayout.COMPACT,
                widthDp = 521.1.dp,
                heightDp = 236.7.dp,
                fullscreenPlayback = true,
            ),
        )
    }

    @Test
    fun `square window is not treated as landscape`() {
        assertEquals(
            WallHubWindowLayout.COMPACT,
            wallHubShellNavigationLayout(
                widthClass = WallHubWindowLayout.COMPACT,
                widthDp = 400.dp,
                heightDp = 400.dp,
                fullscreenPlayback = false,
            ),
        )
    }
}