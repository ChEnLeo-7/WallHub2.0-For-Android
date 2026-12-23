package com.wallhub.android.feature.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.wallhub.android.R
import com.wallhub.android.TopLevelDestination
import com.wallhub.android.core.designsystem.LocalWallHubAdaptiveLayout
import com.wallhub.android.core.designsystem.LocalWallHubCoverFadeEnabled
import com.wallhub.android.core.designsystem.WallHubAdaptiveLayout
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.designsystem.WallHubWindowHeight
import com.wallhub.android.core.designsystem.WallHubWindowLayout
import com.wallhub.android.core.designsystem.wallHubStyle
import com.wallhub.android.core.model.AccentPreference
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.SubscriptionState
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.VisualStyle
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import com.wallhub.android.topLevelDestinations
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * 横屏整壳首页预览（3168x1440 @560dpi，即 905x411dp）。
 *
 * 宽度落入展开布局分类，复刻应用外壳真实结构：状态栏内衬 + 左侧 80dp 导航栏 + 首页内容，
 * 并开启系统 UI 以绘制真实状态栏，尽量贴近真机观感。封面经本地样例注入，关闭封面淡入取稳定帧。
 */
class HomeLandscapeShell3168PreviewTest {

    @get:Rule
    val instantAnimations = app.cash.paparazzi.InstantAnimationsRule()

    @get:Rule
    val paparazzi = Paparazzi(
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

    @Before
    fun installFixtureCoverLoader() {
        installHomeFixtureCoverLoader(
            paparazzi.context,
            listOf(
                HomeCoverFixture("12634128392914442740", "home-quick-sheet-cover.jpg"),
                HomeCoverFixture("1848171366529177079", "cover-884307090.jpg"),
                HomeCoverFixture("1727667301570386944", "cover-1081733658.jpg"),
            ),
        )
    }

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Test
    fun rendersHomeLandscapeShellDayMd3e() {
        paparazzi.snapshot(name = "home-landscape-shell-day-md3e") {
            val navigationStyle = wallHubStyle()
            WallHubTheme(
                preference = ThemePreference.LIGHT,
                accent = AccentPreference.MONET,
                visualStyle = VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                CompositionLocalProvider(
                    LocalWallHubCoverFadeEnabled provides false,
                    // 905dp 宽落入展开布局分类；411dp 高为紧凑高度分类，与外壳计算一致。
                    LocalWallHubAdaptiveLayout provides
                        WallHubAdaptiveLayout(
                            width = WallHubWindowLayout.EXPANDED,
                            height = WallHubWindowHeight.COMPACT,
                        ),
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
                                modifier = Modifier.width(80.dp).fillMaxHeight(),
                                containerColor = navigationStyle.navigation.railContainer,
                                header = {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        IconButton(
                                            onClick = {},
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Image(
                                                painter = painterResource(R.drawable.wallhub_logo),
                                                contentDescription = stringResource(R.string.home_reset),
                                                modifier = Modifier.size(40.dp).clip(MaterialTheme.shapes.medium),
                                            )
                                        }
                                    }
                                },
                            ) {
                                Spacer(modifier = Modifier.height(8.dp))
                                topLevelDestinations(includeDownloads = true).forEach { destination ->
                                    val selected = destination == TopLevelDestination.HOME
                                    val label = stringResource(destination.labelRes)
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = {},
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) destination.selectedIcon else destination.icon,
                                                contentDescription = label,
                                            )
                                        },
                                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = navigationStyle.navigation.drawerSelectedContent,
                                            selectedTextColor = navigationStyle.navigation.drawerSelectedContent,
                                            indicatorColor = navigationStyle.navigation.selectedContainer,
                                        ),
                                    )
                                }
                            }
                            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                HomeScreen(
                                    state = HomeUiState(
                                        items = shellLandscapeItems,
                                        cardAction = HomeCardAction.DOWNLOAD,
                                        viewMode = HomeViewMode.GRID,
                                        // 与真机一致：固定 4 列（真机自动列数在该宽度解析为 4），顶部信息关闭。
                                        columns = 4,
                                        showHomeTopInfo = false,
                                        isInitialLoading = false,
                                        totalCount = shellLandscapeItems.size,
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
    }
}

private val shellLandscapeItems: List<WorkshopSummary> = buildList {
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
            previewUrl = "https://images.steamusercontent.com/ugc/1727667301570386944/DB9B2EAC224640FCB974FBA7DAB89EBFCDA69958/",
            type = WorkshopType.WEB,
            tags = listOf("Wallpaper", "Web"),
            subscriptions = 5767679L,
            favorites = 95427L,
            fileSizeBytes = 2700000L,
            subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
        ),
    )
    repeat(15) { index -> add(base[index % base.size].copy(id = base[index % base.size].id + index * 7919L)) }
}