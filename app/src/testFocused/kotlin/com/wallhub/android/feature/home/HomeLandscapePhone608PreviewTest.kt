package com.wallhub.android.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.wallhub.android.TopLevelDestination
import com.wallhub.android.WallHubPadNavigationSidebar
import com.wallhub.android.core.designsystem.LocalWallHubAdaptiveLayout
import com.wallhub.android.core.designsystem.LocalWallHubCoverFadeEnabled
import com.wallhub.android.core.designsystem.WallHubAdaptiveLayout
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.designsystem.WallHubWindowHeight
import com.wallhub.android.core.designsystem.WallHubWindowLayout
import com.wallhub.android.core.model.AccentPreference
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.SubscriptionState
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.VisualStyle
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import com.wallhub.android.topLevelDestinations
import com.wallhub.android.wallHubShellNavigationLayout
import org.junit.Rule
import org.junit.Test

/**
 * 横屏手机整壳首页预览，走生产导航分类与生产侧边栏组件：
 * 同一 1824x829 像素尺寸在 480dpi 下宽度分类为中等（608dp），在 560dpi 下宽度分类为紧凑（521dp）——
 * 后者由外壳分类函数按横屏宽高比改走侧边栏分支，验证低于 600dp 的横屏手机同样获得
 * 左侧竖向导航 + 宽网格，且顶部内衬恒为单层状态栏高度。每个类仅挂一个 Paparazzi 规则，
 * 避免同线程多场景冲突。
 */
class HomeLandscapePhone480PreviewTest {

    @get:Rule
    val paparazzi =
        Paparazzi(
            deviceConfig = DeviceConfig(
                screenWidth = 1824,
                screenHeight = 829,
                xdpi = 480,
                ydpi = 480,
                density = com.android.resources.Density.XXHIGH,
                orientation = com.android.resources.ScreenOrientation.LANDSCAPE,
                locale = "zh-rCN",
            ),
            showSystemUi = true,
            useDeviceResolution = true,
        )

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Test
    fun rendersHomeLandscapePhone480dpiDayMd3e() {
        // 1824x829 @480dpi -> 608.0x276.3dp：宽度分类中等，外壳分支原样透传侧边栏。
        paparazzi.snapshot(name = "home-landscape-phone-480dpi-day-md3e") {
            installHomeFixtureCoverLoader(
                paparazzi.context,
                listOf(
                    HomeCoverFixture("12634128392914442740", "home-quick-sheet-cover.jpg"),
                    HomeCoverFixture("1848171366529177079", "cover-884307090.jpg"),
                    HomeCoverFixture("1727667301570386944", "cover-1081733658.jpg"),
                ),
            )
            HomeLandscapePhoneShell(widthDp = 608.0.dp, heightDp = 276.3.dp)
        }
    }
}

class HomeLandscapePhone560PreviewTest {

    @get:Rule
    val paparazzi =
        Paparazzi(
            deviceConfig = DeviceConfig(
                screenWidth = 1824,
                screenHeight = 829,
                xdpi = 560,
                ydpi = 560,
                density = com.android.resources.Density.XXHIGH,
                orientation = com.android.resources.ScreenOrientation.LANDSCAPE,
                locale = "zh-rCN",
            ),
            showSystemUi = true,
            useDeviceResolution = true,
        )

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Test
    fun rendersHomeLandscapePhone560dpiDayMd3e() {
        // 1824x829 @560dpi -> 521.1x236.7dp：宽度分类紧凑，外壳按横屏宽高比改走侧边栏分支。
        paparazzi.snapshot(name = "home-landscape-phone-560dpi-day-md3e") {
            installHomeFixtureCoverLoader(
                paparazzi.context,
                listOf(
                    HomeCoverFixture("12634128392914442740", "home-quick-sheet-cover.jpg"),
                    HomeCoverFixture("1848171366529177079", "cover-884307090.jpg"),
                    HomeCoverFixture("1727667301570386944", "cover-1081733658.jpg"),
                ),
            )
            HomeLandscapePhoneShell(widthDp = 521.1.dp, heightDp = 236.7.dp)
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun HomeLandscapePhoneShell(
    widthDp: Dp,
    heightDp: Dp,
) {
    // 生产分类：宽度尺寸类按 600/840dp 阈值；外壳导航分支再按横屏宽高比修正。
    val widthClass =
        when {
            widthDp < 600.dp -> WallHubWindowLayout.COMPACT
            widthDp < 840.dp -> WallHubWindowLayout.MEDIUM
            else -> WallHubWindowLayout.EXPANDED
        }
    val shellLayout =
        wallHubShellNavigationLayout(
            widthClass = widthClass,
            widthDp = widthDp,
            heightDp = heightDp,
            fullscreenPlayback = false,
        )
    WallHubTheme(
        preference = ThemePreference.LIGHT,
        accent = AccentPreference.MONET,
        visualStyle = VisualStyle.MATERIAL3_EXPRESSIVE,
    ) {
        CompositionLocalProvider(
            LocalWallHubCoverFadeEnabled provides false,
            LocalWallHubAdaptiveLayout provides
                WallHubAdaptiveLayout(width = shellLayout, height = WallHubWindowHeight.COMPACT),
        ) {
            // 生产外壳结构：整列单层状态栏内衬 + 左侧生产导航栏组件 + 右侧首页内容区。
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .consumeWindowInsets(WindowInsets.statusBars),
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    WallHubPadNavigationSidebar(
                        destinations = topLevelDestinations(includeDownloads = true),
                        currentDestination = TopLevelDestination.HOME,
                        expanded = true,
                        enabled = true,
                        onExpandedChange = {},
                        onNavigateTo = {},
                        onHomeReturn = {},
                        onHomeReset = {},
                    )
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        HomeScreen(
                            state = HomeUiState(
                                items = phoneLandscapeItems,
                                cardAction = HomeCardAction.DOWNLOAD,
                                viewMode = HomeViewMode.GRID,
                                columns = 0,
                                showHomeTopInfo = false,
                                isInitialLoading = false,
                                totalCount = phoneLandscapeItems.size,
                                totalPages = 1,
                                hasNextPage = false,
                            ),
                            onAction = {},
                        )
                    }
                }
            }
        }
    }
}

private val phoneLandscapeItems: List<WorkshopSummary> = buildList {
    val base = listOf(
        WorkshopSummary(
            id = 3844648488L,
            title = "喜多川海梦 4K 雪景",
            author = "wzmnMHkA",
            previewUrl = "https://images.steamusercontent.com/ugc/12634128392914442740/DC0E628EC446DCC87FF375CF13E3FC133BCD62A6/",
            type = WorkshopType.SCENE,
            tags = listOf("Scene", "Anime"),
            subscriptions = 20684L,
            favorites = 887L,
            fileSizeBytes = 17349325L,
            subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
        ),
        WorkshopSummary(
            id = 884307090L,
            title = "Perfect Wallpaper-完美壁纸【落樱粒子+多风格动态音频响应+自定义+幻灯片+视频壁纸】",
            author = "来杀我呀~",
            previewUrl = "https://images.steamusercontent.com/ugc/1848171366529177079/D2ADB7FF006F8DCA73EC5CDAA200FB0C48132605/",
            type = WorkshopType.WEB,
            tags = listOf("Wallpaper", "Web"),
            subscriptions = 9277949L,
            favorites = 471091L,
            fileSizeBytes = 669459522L,
            subscriptionState = SubscriptionState.SUBSCRIBED,
        ),
        WorkshopSummary(
            id = 1081733658L,
            title = "Customizable Module Visualizer",
            author = "Arthesian",
            previewUrl = "https://images.steamusercontent.com/ugc/1727667301570386944/DB9B2EAC22487FF375CF13E3FC133BCD62A6/",
            type = WorkshopType.WEB,
            tags = listOf("Wallpaper", "Web"),
            subscriptions = 5767679L,
            favorites = 95427L,
            fileSizeBytes = 2700000L,
            subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
        ),
    )
    repeat(9) { index -> add(base[index % base.size].copy(id = base[index % base.size].id + index * 7919L)) }
}