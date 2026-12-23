package com.wallhub.android.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.wallhub.android.core.designsystem.LocalWallHubAdaptiveLayout
import com.wallhub.android.core.designsystem.LocalWallHubCoverFadeEnabled
import com.wallhub.android.core.designsystem.LocalWallHubOverlayBottomClearance
import com.wallhub.android.core.designsystem.WallHubAdaptiveLayout
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.designsystem.WallHubWindowHeight
import com.wallhub.android.core.designsystem.WallHubWindowLayout
import com.wallhub.android.TopLevelDestination
import com.wallhub.android.core.designsystem.floatingNavigationSystemInset
import com.wallhub.android.core.designsystem.wallHubOverlayBottomClearance
import com.wallhub.android.WallHubFloatingNavigationBar
import com.wallhub.android.topLevelDestinations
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
 * 竖屏顶部内衬回归预览（1080x2400 @440dpi，即 393x872dp）。
 *
 * 镜像生产 COMPACT 浮栏分支：整列单层状态栏内衬，内容区不再叠加第二层；
 * 顶部留白应等于一层状态栏高度，卡片网格与底部浮栏保持原状。
 */
class HomePortraitTopInsetPreviewTest {

    @get:Rule
    val instantAnimations = app.cash.paparazzi.InstantAnimationsRule()

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1080,
            screenHeight = 2400,
            xdpi = 440,
            ydpi = 440,
            density = com.android.resources.Density.XXHIGH,
            orientation = com.android.resources.ScreenOrientation.PORTRAIT,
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
    fun rendersHomePortraitSingleStatusBarInset() {
        paparazzi.snapshot(name = "home-portrait-single-top-inset") {
            WallHubTheme(
                preference = ThemePreference.LIGHT,
                accent = AccentPreference.MONET,
                visualStyle = VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                CompositionLocalProvider(
                    LocalWallHubCoverFadeEnabled provides false,
                    LocalWallHubAdaptiveLayout provides
                        WallHubAdaptiveLayout(
                            width = WallHubWindowLayout.COMPACT,
                            height = WallHubWindowHeight.MEDIUM,
                        ),
                    LocalWallHubOverlayBottomClearance provides
                        wallHubOverlayBottomClearance(floatingNavigationSystemInset(), true),
                ) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .consumeWindowInsets(WindowInsets.statusBars),
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            HomeScreen(
                                state = HomeUiState(
                                    items = portraitItems,
                                    cardAction = HomeCardAction.DOWNLOAD,
                                    viewMode = HomeViewMode.GRID,
                                    columns = 2,
                                    showHomeTopInfo = false,
                                    isInitialLoading = false,
                                    totalCount = portraitItems.size,
                                    totalPages = 1,
                                    hasNextPage = false,
                                ),
                                onAction = {},
                            )
                            // 生产 COMPACT 浮栏分支同款底部叠加层，验证顶部内衬与底部布局互不干扰。
                            WallHubFloatingNavigationBar(
                                destinations = topLevelDestinations(includeDownloads = true),
                                currentTopLevelDestination = TopLevelDestination.HOME,
                                onNavigateTo = {},
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }
        }
    }
}

private val portraitItems: List<WorkshopSummary> = buildList {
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
    )
    repeat(6) { index -> add(base[index % base.size].copy(id = base[index % base.size].id + index * 7919L)) }
}