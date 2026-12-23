package com.wallhub.android.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.wallhub.android.WallHubLandscapeStatusBarEffect
import org.junit.Rule
import org.junit.Test

/** 横屏外壳状态栏效果冒烟：效果组件与顶部内衬组合不崩溃，内容顶格无空带结构不变。 */
class WallHubLandscapeStatusBarEffectPreviewTest {

    @get:Rule
    val paparazzi =
        Paparazzi(
            deviceConfig = DeviceConfig(
                screenWidth = 3168,
                screenHeight = 1440,
                xdpi = 560,
                ydpi = 560,
                density = com.android.resources.Density.XXHIGH,
                orientation = com.android.resources.ScreenOrientation.LANDSCAPE,
                locale = "zh-rCN",
            ),
            showSystemUi = true,
            useDeviceResolution = true,
        )

    @Test
    fun landscapeShellComposesStatusBarEffect() {
        paparazzi.snapshot(name = "status-bar-effect-landscape-shell") {
            shellBody(905.dp, 411.dp)
        }
    }

    @Test
    fun landscapeFullscreenPlaybackDefersStatusBarEffect() {
        // 全屏播放期间效果让位：组合不崩溃且不触发 show 覆盖播放沉浸 hide。
        paparazzi.snapshot(name = "status-bar-effect-landscape-fullscreen") {
            shellBody(905.dp, 411.dp, fullscreenPlayback = true)
        }
    }

    @Composable
    private fun shellBody(
        widthDp: androidx.compose.ui.unit.Dp,
        heightDp: androidx.compose.ui.unit.Dp,
        fullscreenPlayback: Boolean = false,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .consumeWindowInsets(WindowInsets.statusBars),
        ) {
            WallHubLandscapeStatusBarEffect(
                widthDp = widthDp,
                heightDp = heightDp,
                fullscreenPlayback = fullscreenPlayback,
            )
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Text("top-start-no-empty-band")
            }
        }
    }
}

/** 竖屏外壳状态栏效果冒烟：效果组件竖屏不隐藏状态栏，顶部单层内衬照常。 */
class WallHubPortraitStatusBarEffectPreviewTest {

    @get:Rule
    val paparazzi =
        Paparazzi(
            deviceConfig = DeviceConfig(
                screenWidth = 1440,
                screenHeight = 3168,
                xdpi = 560,
                ydpi = 560,
                density = com.android.resources.Density.XXHIGH,
                orientation = com.android.resources.ScreenOrientation.PORTRAIT,
                locale = "zh-rCN",
            ),
            showSystemUi = true,
            useDeviceResolution = true,
        )

    @Test
    fun portraitShellComposesStatusBarEffect() {
        paparazzi.snapshot(name = "status-bar-effect-portrait-shell") {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .consumeWindowInsets(WindowInsets.statusBars),
            ) {
                WallHubLandscapeStatusBarEffect(
                    widthDp = 411.dp,
                    heightDp = 905.dp,
                    fullscreenPlayback = false,
                )
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Text("portrait-top-inset-single-band")
                }
            }
        }
    }
}