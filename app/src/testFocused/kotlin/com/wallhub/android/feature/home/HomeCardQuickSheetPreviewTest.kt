package com.wallhub.android.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.SubscriptionState
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * 长按卡片完整链路预览。
 *
 * 最大程度仿真真机行为：渲染真实首页源码，在其上叠加遮罩与底部抽屉外壳
 * （顶部圆角 + Material3 真实拖拽把手 + 底贴布局），抽屉内容用真实组件。
 * 封面使用真实项目下载件注入（JVM 渲染无网络），覆盖首页网格与抽屉。
 * 不必编译安装 APK 就能看到长按弹窗后的整屏效果。
 */
class HomeCardQuickSheetPreviewTest {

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
    fun longPressSheetOverHomeScreen() {
        paparazzi.snapshot(name = "home-card-quick-sheet") {
            WallHubTheme(preference = ThemePreference.DARK) {
                // 预览环境关闭封面淡入，直接取稳定帧；真机默认仍开启。
                androidx.compose.runtime.CompositionLocalProvider(
                    com.wallhub.android.core.designsystem.LocalWallHubCoverFadeEnabled provides false,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                    // 真实首页（长按前的背景界面）
                    HomeScreen(
                        state = HomeUiState(
                            items = gridItems,
                            cardAction = HomeCardAction.SUBSCRIBE,
                            viewMode = HomeViewMode.GRID,
                            isInitialLoading = false,
                            totalCount = gridItems.size,
                            totalPages = 1,
                            hasNextPage = false,
                        ),
                        onAction = {},
                    )
                    // 模态遮罩
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.32f)),
                    )
                    // 底部抽屉外壳：顶部大圆角 + 拖拽把手 + 底贴，模拟 ModalBottomSheet 可见外观
                    Column(
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .width(32.dp)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant),
                            )
                        }
                        HomeCardQuickSheetContent(
                            item = previewItem,
                            content = previewHostContent,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                }
            }
        }
    }

}

private val previewItem = WorkshopSummary(
    id = 3844648488L,
    title = "喜多川海梦 4K 雪景",
    author = "wzmnMHkA",
    previewUrl =
        "https://images.steamusercontent.com/ugc/12634128392914442740/DC0E628EC446DCC87FF375CF13E3FC133BCD62A6/",
    type = WorkshopType.SCENE,
    tags = listOf("Scene", "Anime", "Wallpaper"),
    subscriptions = 20684L,
    favorites = 887L,
    fileSizeBytes = 17349325L,
    subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
)

private val gridItems = listOf(
    previewItem,
    WorkshopSummary(
        id = 884307090L,
        title = "Perfect Wallpaper-完美壁纸【落樱粒子+多风格动态音频响应+自定义+幻灯片+视频壁纸】-steam独此一",
        author = "来杀我呀~",
        previewUrl =
            "https://images.steamusercontent.com/ugc/1848171366529177079/D2ADB7FF006F8DCA73EC5CDAA200FB0C48132605/",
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
        previewUrl =
            "https://images.steamusercontent.com/ugc/1727667301570386944/DB9B2EAC224640FCB974FBA7DAB89EBFCDA69958/",
        type = WorkshopType.WEB,
        tags = listOf("Wallpaper", "Web"),
        subscriptions = 5767679L,
        favorites = 95427L,
        fileSizeBytes = 2700000L,
        subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
    ),
)

private val previewHostContent = HomeCardHostContent(
    items = gridItems,
    authorDisplayNames = emptyMap(),
    layoutKey = HomeCardLayoutKey(viewMode = HomeViewMode.GRID, effectiveColumns = 2),
    metrics =
        HomeCardMetrics(
            height = 240.dp,
            gridStatisticsAvailableWidth = 160.dp,
            listStatisticsAvailableWidth = 0.dp,
        ),
    coverSizePx = 512,
    onOpenDetail = {},
    onSearchAuthor = {},
    onCopyText = { _, _ -> },
    onOpenSteam = {},
    onAuthorNameRequested = {},
    onSetSubscribed = { _, _ -> },
)