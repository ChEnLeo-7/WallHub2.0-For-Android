package com.wallhub.android.feature.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.wallhub.android.core.designsystem.LocalWallHubCoverFadeEnabled
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.model.AccentPreference
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.SubscriptionState
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.VisualStyle
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * 首页三列日间渲染预览。
 *
 * 严格按最新首页源码渲染：真实 HomeScreen + 真实卡片组件，配置项"首页卡片单行数量"=3，
 * 日间模式 + Material3 表达外观。设备规格对齐真机截图（1440x3168、560dpi、中文locale），
 * 封面经本地下载件注入（JVM 无网络），关闭封面淡入以取稳定帧。
 */
class HomeThreeColumnsDayMd3ePreviewTest {

    @get:Rule
    val instantAnimations = app.cash.paparazzi.InstantAnimationsRule()

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1440,
            screenHeight = 3168,
            xdpi = 560,
            ydpi = 560,
            density = com.android.resources.Density.XXHIGH,
            locale = "zh-rCN",
        ),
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
    fun rendersHomeThreeColumnsDayMd3e() {
        paparazzi.snapshot(name = "home-three-columns-day-md3e") {
            WallHubTheme(
                preference = ThemePreference.LIGHT,
                accent = AccentPreference.MONET,
                visualStyle = VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                CompositionLocalProvider(LocalWallHubCoverFadeEnabled provides false) {
                    HomeScreen(
                        state = HomeUiState(
                            items = threeColumnItems,
                            cardAction = HomeCardAction.DOWNLOAD,
                            viewMode = HomeViewMode.GRID,
                            columns = 3,
                            isInitialLoading = false,
                            totalCount = threeColumnItems.size,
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

private val threeColumnItems: List<WorkshopSummary> = buildList {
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
    // 网格以条目 id 作为键，循环复用样例时必须保证 id 唯一，封面仍按地址 marker 命中本地样例图。
    repeat(18) { index -> add(base[index % base.size].copy(id = base[index % base.size].id + index * 7919L)) }
}