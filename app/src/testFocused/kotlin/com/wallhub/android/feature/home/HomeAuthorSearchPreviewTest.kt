package com.wallhub.android.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.InstantAnimationsRule
import app.cash.paparazzi.Paparazzi
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.model.AuthorFavoritesStatus
import com.wallhub.android.core.model.AuthorFollowersStatus
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.SubscriptionState
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * 作者检索（author:<id>）整屏预览：渲染真实首页源码，检索框回显作者查询式，
 * 结果网格为该作者的真实作品样例（封面为本地下载件注入）。
 */
class HomeAuthorSearchPreviewTest {

    @get:Rule
    val instantAnimations = InstantAnimationsRule()

    @get:Rule
    val paparazzi =
        Paparazzi(
            deviceConfig =
                DeviceConfig(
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
    fun installAuthorCovers() {
        installHomeFixtureCoverLoader(paparazzi.context, authorFixtures)
    }

    @Test
    fun authorProfileFavoritesTab() {
        paparazzi.snapshot(name = "home-author-profile-favorites") {
            WallHubTheme(preference = ThemePreference.DARK) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.wallhub.android.core.designsystem.LocalWallHubCoverFadeEnabled provides false,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HomeScreen(
                            state =
                                HomeUiState(
                                    items = authorItems,
                                    cardAction = HomeCardAction.SUBSCRIBE,
                                    viewMode = HomeViewMode.GRID,
                                    isInitialLoading = false,
                                    totalCount = authorItems.size,
                                    totalPages = 1,
                                    hasNextPage = false,
                                    query = "author:76561198109148999",
                                    creatorId = "76561198109148999",
                                    authorDisplayNames = authorItems.associate { it.id to AUTHOR_NAME },
                                    authorFollowers = 96950L,
                                    authorFollowersStatus = AuthorFollowersStatus.AVAILABLE,
                                    authorFavoritesStatus = AuthorFavoritesStatus.NEED_LOGIN,
                                ),
                            onAction = {},
                            onBack = {},
                            authorInitialTab = HomeAuthorTab.FAVORITES,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun authorProfileRateLimited() {
        paparazzi.snapshot(name = "home-author-rate-limited") {
            WallHubTheme(preference = ThemePreference.DARK) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.wallhub.android.core.designsystem.LocalWallHubCoverFadeEnabled provides false,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HomeScreen(
                            state =
                                HomeUiState(
                                    items = authorItems,
                                    cardAction = HomeCardAction.SUBSCRIBE,
                                    viewMode = HomeViewMode.GRID,
                                    isInitialLoading = false,
                                    totalCount = authorItems.size,
                                    totalPages = 1,
                                    hasNextPage = false,
                                    query = "author:76561198109148999",
                                    creatorId = "76561198109148999",
                                    authorDisplayNames = authorItems.associate { it.id to AUTHOR_NAME },
                                    authorFollowers = null,
                                    authorFollowersStatus = AuthorFollowersStatus.RATE_LIMITED,
                                    authorName = AUTHOR_NAME,
                                ),
                            onAction = {},
                            onBack = {},
                        )
                    }
                }
            }
        }
    }

    @Test
    fun authorSearchResultsGrid() {
        paparazzi.snapshot(name = "home-author-search") {
            WallHubTheme(preference = ThemePreference.DARK) {
                // 预览环境关闭封面淡入，直接取稳定帧；真机默认仍开启。
                androidx.compose.runtime.CompositionLocalProvider(
                    com.wallhub.android.core.designsystem.LocalWallHubCoverFadeEnabled provides false,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HomeScreen(
                            state =
                                HomeUiState(
                                    items = authorItems,
                                    cardAction = HomeCardAction.SUBSCRIBE,
                                    viewMode = HomeViewMode.GRID,
                                    isInitialLoading = false,
                                    totalCount = authorItems.size,
                                    totalPages = 1,
                                    hasNextPage = false,
                                    query = "author:76561198109148999",
                                    creatorId = "76561198109148999",
                                    authorDisplayNames = authorItems.associate { it.id to AUTHOR_NAME },
                                    authorFollowers = 96950L,
                                    authorFollowersStatus = AuthorFollowersStatus.AVAILABLE,
                                ),
                            onAction = {},
                            // 作者检索页为带返回的二级形态：顶部常驻检索框回显查询式
                            onBack = {},
                        )
                    }
                }
            }
        }
    }
}

private const val AUTHOR_NAME = "Hope麻匪"

private const val AVATAR_URL =
    "https://avatars.fastly.steamstatic.com/bdb8bd5ea5509b30eaa0d370cc149b13730ee5a2_medium.jpg"

/** 作者 Hope麻匪 的真实作品样例；marker 为封面地址唯一段。 */
private val authorFixtures =
    listOf(
        HomeCoverFixture("54703869595828031", "author-cover-3396722575.jpg"),
        HomeCoverFixture("2002450297574874445", "author-cover-2938612768.jpg"),
        HomeCoverFixture("54713931835724438", "author-cover-3463692991.jpg"),
        HomeCoverFixture("2179240046427883829", "author-cover-3078285611.jpg"),
        HomeCoverFixture("2486625303490103508", "author-cover-3226487183.jpg"),
        HomeCoverFixture("54712126529163476", "author-cover-3448845950.jpg"),
        HomeCoverFixture("bdb8bd5ea5509b30eaa0d370cc149b13730ee5a2", "author-avatar.jpg"),
    )

private val authorItems =
    listOf(
        WorkshopSummary(
            id = 3396722575L,
            title = "麻匪 NIXEU 黄泉 超多自定义模块 音频识别 Media Player 16:9 16:10 4:3 21:9 32:9",
            author = AUTHOR_NAME,
            authorAvatarUrl = AVATAR_URL,
            previewUrl = "https://images.steamusercontent.com/ugc/54703869595828031/6C39945FC4763C07BF046490E4EBFF0871600C64/",
            type = WorkshopType.WEB,
            tags = listOf("Wallpaper", "Web"),
            subscriptions = 128443L,
            favorites = 41208L,
            fileSizeBytes = 842316800L,
            subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
        ),
        WorkshopSummary(
            id = 2938612768L,
            title = "麻匪 音频识别 Media Player",
            author = AUTHOR_NAME,
            authorAvatarUrl = AVATAR_URL,
            previewUrl = "https://images.steamusercontent.com/ugc/2002450297574874445/7D0EF9A8512C413D18A361A90FAEF5D3D931479C/",
            type = WorkshopType.WEB,
            tags = listOf("Wallpaper", "Web"),
            subscriptions = 486201L,
            favorites = 152337L,
            fileSizeBytes = 524288000L,
            subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
        ),
        WorkshopSummary(
            id = 3463692991L,
            title = "麻匪 UnclePanda Blue 双UI布局 角色音频互动 120项自定义 16:9 16:10 21:9 32:9",
            author = AUTHOR_NAME,
            authorAvatarUrl = AVATAR_URL,
            previewUrl = "https://images.steamusercontent.com/ugc/54713931835724438/7FAD8E33715CAFD77516C059C6264E4643FFDF26/",
            type = WorkshopType.WEB,
            tags = listOf("Wallpaper", "Web"),
            subscriptions = 96512L,
            favorites = 30874L,
            fileSizeBytes = 906512384L,
            subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
        ),
        WorkshopSummary(
            id = 3078285611L,
            title = "麻匪 金克丝 jinx 音频识别 Media Player",
            author = AUTHOR_NAME,
            authorAvatarUrl = AVATAR_URL,
            previewUrl = "https://images.steamusercontent.com/ugc/2179240046427883829/42F14060465AED5838FFB653ABA948E186A97AC5/",
            type = WorkshopType.WEB,
            tags = listOf("Wallpaper", "Web"),
            subscriptions = 143980L,
            favorites = 47912L,
            fileSizeBytes = 671088640L,
            subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
        ),
        WorkshopSummary(
            id = 3226487183L,
            title = "麻匪 花火 五角色自定义 崩坏星穹铁道 Sparkle Honkai: Star Rail 媒体音频识别 Media Player 16:9 16:10 21:9 32",
            author = AUTHOR_NAME,
            authorAvatarUrl = AVATAR_URL,
            previewUrl = "https://images.steamusercontent.com/ugc/2486625303490103508/4D56C73B964B40831987C27EC7768B35650566EA/",
            type = WorkshopType.WEB,
            tags = listOf("Wallpaper", "Web"),
            subscriptions = 88124L,
            favorites = 27653L,
            fileSizeBytes = 754974720L,
            subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
        ),
        WorkshopSummary(
            id = 3448845950L,
            title = "麻匪 媒体音频标签【148项自定义】Media Player 16:9 16:10 21:9 32:9",
            author = AUTHOR_NAME,
            authorAvatarUrl = AVATAR_URL,
            previewUrl = "https://images.steamusercontent.com/ugc/54712126529163476/9A11DB3D6B114763E01F636701F1109E76DC6941/",
            type = WorkshopType.WEB,
            tags = listOf("Wallpaper", "Web"),
            subscriptions = 71238L,
            favorites = 22145L,
            fileSizeBytes = 603979776L,
            subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
        ),
    )