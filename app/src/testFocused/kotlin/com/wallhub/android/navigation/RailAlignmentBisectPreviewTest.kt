package com.wallhub.android.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.wallhub.android.TopLevelDestination
import com.wallhub.android.core.designsystem.LocalWallHubAdaptiveLayout
import com.wallhub.android.core.designsystem.WallHubAdaptiveLayout
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.designsystem.WallHubWindowHeight
import com.wallhub.android.core.designsystem.WallHubWindowLayout
import com.wallhub.android.topLevelDestinations
import org.junit.Rule
import org.junit.Test

/**
 * 左栏对齐二分排查：设备同配置 3168x1440@560dpi 横屏下，
 * 变体一为生产结构（80dp 宽导航栏+标签+状态栏内衬），变体二去掉宽度修饰符用导航栏默认宽，
 * 变体三为纯导航栏无外壳内衬。对比左缘对齐定位右偏来源。
 */
class RailAlignmentBisectPreviewTest {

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
    fun variantProductionShell() {
        paparazzi.snapshot(name = "rail-bisect-production-shell") {
            railBody(widthModifier = true)
        }
    }

    @Test
    fun variantNoWidthModifier() {
        paparazzi.snapshot(name = "rail-bisect-no-width-modifier") {
            railBody(widthModifier = false)
        }
    }

    @Test
    fun variantBareRailNoShellInset() {
        paparazzi.snapshot(name = "rail-bisect-bare-rail") {
            NavigationRail(modifier = Modifier.width(80.dp)) {
                topLevelDestinations(includeDownloads = true).forEach { destination ->
                    NavigationRailItem(
                        selected = destination == TopLevelDestination.HOME,
                        onClick = {},
                        icon = { Icon(destination.icon, contentDescription = null) },
                        label = { Text(destination.name) },
                    )
                }
            }
        }
    }

    @Composable
    private fun railBody(widthModifier: Boolean) {
        CompositionLocalProvider(
            LocalWallHubAdaptiveLayout provides
                WallHubAdaptiveLayout(width = WallHubWindowLayout.EXPANDED, height = WallHubWindowHeight.COMPACT),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .consumeWindowInsets(WindowInsets.statusBars),
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    NavigationRail(
                        modifier = if (widthModifier) Modifier.width(80.dp) else Modifier,
                        containerColor = MaterialTheme.colorScheme.surface,
                    ) {
                        topLevelDestinations(includeDownloads = true).forEach { destination ->
                            NavigationRailItem(
                                selected = destination == TopLevelDestination.HOME,
                                onClick = {},
                                icon = { Icon(destination.icon, contentDescription = null) },
                                label = { Text(destination.name) },
                                colors = NavigationRailItemDefaults.colors(
                                    indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                ),
                            )
                        }
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        Text("main-area")
                    }
                }
            }
        }
    }
}