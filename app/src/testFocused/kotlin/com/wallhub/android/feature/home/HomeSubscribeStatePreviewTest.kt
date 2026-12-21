package com.wallhub.android.feature.home

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.SubscriptionState
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import org.junit.Rule
import org.junit.Test

/**
 * 首页订阅态预览。
 *
 * 同一屏里同时排布已订阅与未订阅的卡片，用来直接对比两种按钮处理在真实卡片上的观感，
 * 不必编译安装 APK 就能看到改动效果。示例数据取自真实的 Wallpaper Engine 创意工坊条目。
 */
class HomeSubscribeStatePreviewTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1440,
            screenHeight = 3168,
            xdpi = 560,
            ydpi = 560,
            density = Density.XXHIGH,
            locale = "zh-rCN",
        ),
        useDeviceResolution = true,
    )

    @Test
    fun homeGridContrastsSubscribedWithUnsubscribed() {
        paparazzi.snapshot(name = "home-subscribe-states") {
            WallHubTheme(preference = ThemePreference.DARK) {
                HomeScreen(
                    state = HomeUiState(
                        items = previewItems,
                        cardAction = HomeCardAction.SUBSCRIBE,
                        viewMode = HomeViewMode.GRID,
                        isInitialLoading = false,
                        totalCount = previewItems.size,
                        totalPages = 1,
                        hasNextPage = false,
                    ),
                    onAction = {},
                )
            }
        }
    }
}

private val previewItems = listOf(
    WorkshopSummary(
        id = 884307090L,
        title = "Perfect Wallpaper-完美壁纸【落樱粒子+多风格动态音频响应+自定义+幻灯片+视频壁纸】-steam独此一",
        author = "来杀我呀~",
        type = WorkshopType.WEB,
        tags = listOf("Wallpaper", "Web", "Audio responsive", "Relaxing", "Approved"),
        subscriptions = 9277949L,
        favorites = 471091L,
        views = 1209875L,
        fileSizeBytes = 669459522L,
        subscriptionState = SubscriptionState.SUBSCRIBED,
    ),
    WorkshopSummary(
        id = 1081733658L,
        title = "Customizable Module Visualizer",
        author = "Arthesian",
        type = WorkshopType.WEB,
        tags = listOf("Wallpaper", "Web", "Audio responsive", "Approved", "Everyone"),
        subscriptions = 5681679L,
        favorites = 95592L,
        views = 405460L,
        fileSizeBytes = 2861727L,
        subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
    ),
    WorkshopSummary(
        id = 2447928310L,
        title = "Floating In Space By VISUALDON",
        author = "VISUALDON",
        type = WorkshopType.VIDEO,
        tags = listOf("Wallpaper", "Video", "Sci-Fi", "Approved", "1920 x 1080"),
        subscriptions = 3096901L,
        favorites = 273241L,
        views = 263744L,
        fileSizeBytes = 229421007L,
        subscriptionState = SubscriptionState.SUBSCRIBED,
    ),
    WorkshopSummary(
        id = 1289832516L,
        title = "Aeolian by WLOP",
        author = "Eliza",
        type = WorkshopType.VIDEO,
        tags = listOf("Wallpaper", "Video", "Anime", "Approved", "1920 x 1080"),
        subscriptions = 2872131L,
        favorites = 329563L,
        views = 330376L,
        fileSizeBytes = 225992811L,
        subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
    ),
    WorkshopSummary(
        id = 1748506393L,
        title = "Colorful Fluid Animation [Audio Responsive]",
        author = "Delivator",
        type = WorkshopType.WEB,
        tags = listOf("Abstract", "Wallpaper", "Web", "Audio responsive", "Approved"),
        subscriptions = 2855405L,
        favorites = 176498L,
        views = 167882L,
        fileSizeBytes = 1502995L,
        subscriptionState = SubscriptionState.SUBSCRIBED,
    ),
    WorkshopSummary(
        id = 2887099508L,
        title = "猫猫的耳朵可以摸吗？| Ever touch ear？【TIM】",
        author = "TIM",
        type = WorkshopType.SCENE,
        tags = listOf("Wallpaper", "Scene", "Anime", "Audio responsive", "3840 x 2160"),
        subscriptions = 723067L,
        favorites = 180589L,
        views = 438777L,
        fileSizeBytes = 126761613L,
        subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
    ),
    WorkshopSummary(
        id = 3299228616L,
        title = "Lonely Cat: Audio visualizer , Clock , Chill , Multi languag",
        author = "Glory SPx",
        type = WorkshopType.SCENE,
        tags = listOf("Scene", "Animal", "Wallpaper", "Audio responsive", "Customizable"),
        subscriptions = 3549903L,
        favorites = 242043L,
        views = 107467L,
        fileSizeBytes = 12504324L,
        subscriptionState = SubscriptionState.SUBSCRIBED,
    ),
    WorkshopSummary(
        id = 3122339805L,
        title = "Pixels",
        author = "mlem",
        type = WorkshopType.SCENE,
        tags = listOf("Wallpaper", "Scene", "Audio responsive", "Pixel art", "1920 x 1080"),
        subscriptions = 3184478L,
        favorites = 70660L,
        views = 86346L,
        fileSizeBytes = 3070111L,
        subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
    ),
)