package com.wallhub.android.navigation

import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsControllerCompat
import com.wallhub.android.wallHubStatusBarBehaviorForOrientation
import com.wallhub.android.wallHubStatusBarHiddenByOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 方向感知状态栏策略纯判定测试：竖屏可见、横屏隐藏、全屏播放让位既有沉浸逻辑、旋转即时翻转。
 */
class WallHubStatusBarOrientationTest {

    @Test
    fun portraitKeepsStatusBarVisible() {
        // 竖屏 392.7x872.7dp：高>宽，状态栏保持显示。
        assertFalse(wallHubStatusBarHiddenByOrientation(392.7.dp, 872.7.dp, fullscreenPlayback = false))
    }

    @Test
    fun portraitHidesStatusBarDuringFullscreenPlayback() {
        // 竖屏全屏播放：让位既有播放沉浸逻辑，本策略不显示状态栏。
        assertFalse(wallHubStatusBarHiddenByOrientation(392.7.dp, 872.7.dp, fullscreenPlayback = true))
    }

    @Test
    fun landscapeHidesStatusBar() {
        // 横屏窄高手机 521.1x236.7dp：宽>高，隐藏状态栏。
        assertTrue(wallHubStatusBarHiddenByOrientation(521.1.dp, 236.7.dp, fullscreenPlayback = false))
    }

    @Test
    fun landscapeWideWindowHidesStatusBar() {
        // 横屏宽窗 905x411dp：同样隐藏状态栏。
        assertTrue(wallHubStatusBarHiddenByOrientation(905.dp, 411.dp, fullscreenPlayback = false))
    }

    @Test
    fun landscapeDefersToFullscreenPlayback() {
        // 横屏全屏播放：隐藏判定让位既有逻辑（由播放沉浸统一处理双栏）。
        assertFalse(wallHubStatusBarHiddenByOrientation(905.dp, 411.dp, fullscreenPlayback = true))
    }

    @Test
    fun squareWindowKeepsStatusBarVisible() {
        // 正方形窗口无宽高优势：维持显示，避免误隐藏。
        assertFalse(wallHubStatusBarHiddenByOrientation(400.dp, 400.dp, fullscreenPlayback = false))
    }

    @Test
    fun fullscreenPlaybackDefersEffectEntirely() {
        // 播放期间效果整体让位：隐藏判定为假且效果组件早退不 show，
        // 避免与播放沉浸 hide(statusBars or navigationBars) 互斥冲突。
        assertFalse(wallHubStatusBarHiddenByOrientation(905.dp, 411.dp, fullscreenPlayback = true))
        assertFalse(wallHubStatusBarHiddenByOrientation(392.7.dp, 872.7.dp, fullscreenPlayback = true))
    }

    @Test
    fun landscapeHidingUsesTransientBehavior() {
        // 横屏隐藏状态栏：瞬态行为保证边缘下拉唤出的状态栏超时自动回隐。
        assertEquals(
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE,
            wallHubStatusBarBehaviorForOrientation(hidden = true),
        )
    }

    @Test
    fun portraitRestoresPreviousBehavior() {
        // 竖屏：返回 null 表示恢复进入横屏前保存的既有行为，不覆盖播放沉浸配置。
        assertEquals(null, wallHubStatusBarBehaviorForOrientation(hidden = false))
    }

    @Test
    fun rotationFlipsHiddenState() {
        // 旋转序列：竖屏显示 → 横屏隐藏 → 转回竖屏显示，键值随之翻转供实时响应。
        val portrait = wallHubStatusBarHiddenByOrientation(392.7.dp, 872.7.dp, fullscreenPlayback = false)
        val landscape = wallHubStatusBarHiddenByOrientation(872.7.dp, 392.7.dp, fullscreenPlayback = false)
        val backToPortrait = wallHubStatusBarHiddenByOrientation(392.7.dp, 872.7.dp, fullscreenPlayback = false)
        assertFalse(portrait)
        assertTrue(landscape)
        assertFalse(backToPortrait)
    }
}