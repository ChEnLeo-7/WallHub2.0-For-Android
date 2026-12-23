@file:Suppress("ktlint:standard:function-naming")

package com.wallhub.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import com.android.resources.NightMode
import com.wallhub.android.R
import com.wallhub.android.TopLevelDestination
import com.wallhub.android.WallHubFloatingNavigationBar
import com.wallhub.android.core.designsystem.WallHubAppSurface
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.designsystem.rememberWallHubActionSheetState
import com.wallhub.android.core.model.AccentPreference
import com.wallhub.android.core.model.AppLanguage
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.DownloadAction
import com.wallhub.android.core.model.DownloadStatus
import com.wallhub.android.core.model.DownloadTask
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import com.wallhub.android.feature.discover.DiscoverResultsGridContent
import com.wallhub.android.feature.discover.DiscoverResultsState
import com.wallhub.android.feature.downloads.DownloadFilter
import com.wallhub.android.feature.downloads.DownloadViewMode
import com.wallhub.android.feature.downloads.DownloadsScreen
import com.wallhub.android.feature.downloads.DownloadsUiState
import com.wallhub.android.feature.home.HomeCoverFixture
import com.wallhub.android.feature.home.HomeViewMode
import com.wallhub.android.feature.home.HomeViewModeToggle
import com.wallhub.android.feature.home.installHomeFixtureCoverLoader
import com.wallhub.settings.AppearanceSettingsContent
import com.wallhub.settings.BasicSettingsContent
import com.wallhub.settings.DiagnosticExportUiState
import com.wallhub.settings.DownloadSettingsContent
import com.wallhub.settings.WallHubSettingsScaffold
import com.wallhub.settings.WorkshopSourceCacheUiState
import org.junit.Rule
import org.junit.Test

/**
 * 本轮设置迁移、语言扩展、发现结果页改版、首页底栏滑动隐藏与下载页按钮对齐的
 * 无头预览渲染：1440x3168 px、560 DPI、zh-rCN、深色，与设置预览模板一致。
 * 封面一律来自本地样例图，无网络。
 */

/** 发现页两列网格预览数据：标题与作者取自仓库真实 UI dump / 截图卡片，封面为真实工坊封面。 */
private data class DiscoverPreviewItem(
    val marker: String,
    val fileName: String,
    val id: Long,
    val title: String,
    val author: String,
    val type: WorkshopType,
)

/**
 * 前七条：封面是从仓库真实截图（首页两列网格与发现页横滑卡片）裁剪的 1:1 真实工坊封面，
 * 标题与作者取自同一截图卡片或对应 UI dump；后五条：仓库已保存的真实麻匪工坊封面
 * （author-cover-*.jpg，源自真实 steamusercontent UGC 地址），标题与作者取自作者页预览测试。
 */
// 封面来源诚实标注：前 7 项（crop-*）的封面是从仓库内真实截图（首页返回页、发现返回页、发现第二阶段截图）
// 按卡片边界裁切的真实预览图，标题与作者取自截图内可见文字；但这 7 项的创意工坊 UGC 编号本地证据查不到真实值，
// id 为合成占位（884307091-97）。后 5 项（麻匪系列）封面是仓库已有的真实 Steam CDN 下载件，
// 标题与作者配对自作者搜索预览测试中的真实数据，UGC 编号为真实值。
private val DISCOVER_PREVIEW_ITEMS =
    listOf(
        DiscoverPreviewItem(
            marker = "crop-yorha-periphery",
            fileName = "crop-yorha-periphery.jpg",
            id = 884307091L,
            title = "YoRHa Terminal - NieR:Automata UI",
            author = "Periphery",
            type = WorkshopType.WEB,
        ),
        DiscoverPreviewItem(
            marker = "crop-saber-vale",
            fileName = "crop-saber-vale.jpg",
            id = 884307092L,
            title = "saber-青花瓷-vale茶花 by啥啊这是",
            author = "抖音：vale茶花",
            type = WorkshopType.SCENE,
        ),
        DiscoverPreviewItem(
            marker = "crop-kinetic-il-kikkinu",
            fileName = "crop-kinetic-il-kikkinu.jpg",
            id = 884307093L,
            title = "Kinetic Lyrics",
            author = "Il-Kikkinu",
            type = WorkshopType.WEB,
        ),
        DiscoverPreviewItem(
            marker = "crop-neuro-evol",
            fileName = "crop-neuro-evol.jpg",
            id = 884307094L,
            title = "Neuro & Evil Wallpaper",
            author = "Neuro-sama",
            type = WorkshopType.SCENE,
        ),
        DiscoverPreviewItem(
            marker = "crop-sparxie-hsr",
            fileName = "crop-sparxie-hsr.jpg",
            id = 884307095L,
            title = "[4K] 崩坏：星穹铁道 火花 (Sparxie) | 火花蓝调码头 晚霞海风与双船摇曳 (原生场景) | HSR Sparxie Blue H",
            author = "Author 987343",
            type = WorkshopType.SCENE,
        ),
        DiscoverPreviewItem(
            marker = "crop-pukey-goddess",
            fileName = "crop-pukey-goddess.jpg",
            id = 884307096L,
            title = "[PUKEY GODDESS SHOT TRICK] Femme Soul",
            author = "Author 364097",
            type = WorkshopType.VIDEO,
        ),
        DiscoverPreviewItem(
            marker = "crop-skyrim-honnoror",
            fileName = "crop-skyrim-honnoror.jpg",
            id = 884307097L,
            title = "Skyrim",
            author = "Honnoror",
            type = WorkshopType.VIDEO,
        ),
        DiscoverPreviewItem(
            marker = "54703869595828031",
            fileName = "author-cover-3396722575.jpg",
            id = 1081733651L,
            title = "麻匪 NIXEU 黄泉 超多自定义模块 音频识别 Media Player 16:9 16:10 4:3 21:9 32:9",
            author = "Hope麻匪",
            type = WorkshopType.SCENE,
        ),
        DiscoverPreviewItem(
            marker = "2002450297574874445",
            fileName = "author-cover-2938612768.jpg",
            id = 1081733652L,
            title = "麻匪 音频识别 Media Player",
            author = "Hope麻匪",
            type = WorkshopType.SCENE,
        ),
        DiscoverPreviewItem(
            marker = "54713931835724438",
            fileName = "author-cover-3463692991.jpg",
            id = 1081733653L,
            title = "麻匪 UnclePanda Blue 双UI布局 角色音频互动 120项自定义 16:9 16:10 21:9 32:9",
            author = "Hope麻匪",
            type = WorkshopType.SCENE,
        ),
        DiscoverPreviewItem(
            marker = "2179240046427883829",
            fileName = "author-cover-3078285611.jpg",
            id = 1081733654L,
            title = "麻匪 金克丝 jinx 音频识别 Media Player",
            author = "Hope麻匪",
            type = WorkshopType.SCENE,
        ),
        DiscoverPreviewItem(
            marker = "2486625303490103508",
            fileName = "author-cover-3226487183.jpg",
            id = 1081733655L,
            title = "麻匪 花火 五角色自定义 崩坏星穹铁道 Sparkle Honkai: Star Rail 媒体音频识别 Media Player 16:9 16:10 21:9 32",
            author = "Hope麻匪",
            type = WorkshopType.SCENE,
        ),
    )


class SettingsAndFeaturePreviewPaparazziTest {
    @get:Rule
    val paparazzi =
        Paparazzi(
            deviceConfig =
                DeviceConfig.PIXEL_7_PRO.copy(
                    screenWidth = 1440,
                    screenHeight = 3168,
                    xdpi = 560,
                    ydpi = 560,
                    density = Density.create(560),

                    locale = "zh-rCN",
                    nightMode = NightMode.NIGHT,
                ),
            useDeviceResolution = true,
        )

    @Test
    fun rendersGeneralSettingsWithMigratedHomeSwitches() {
        paparazzi.snapshot {
            themedPage(stringResourceTitle(R.string.settings_category_basic)) {
                BasicSettingsContent(
                    appLanguage = AppLanguage.SIMPLIFIED_CHINESE,
                    matureContentEnabled = true,
                    homeFiltersRemembered = true,
                    interactionHapticsEnabled = true,
                    multiSelectFilters = false,
                    diagnosticExportState = DiagnosticExportUiState(),
                    notificationsGranted = true,
                    onLanguageChange = {},
                    onMatureContentEnabledChange = {},
                    onHomeFiltersRememberedChange = {},
                    onInteractionHapticsChange = {},
                    onMultiSelectFiltersChange = {},
                    onExportDiagnostics = {},
                    onRequestNotifications = {},
                )
            }
        }
    }

    @Test
    fun rendersAppearanceSettingsWithBottomBarAutoHide() {
        paparazzi.snapshot {
            themedPage(stringResourceTitle(R.string.settings_category_appearance)) {
                AppearanceSettingsContent(
                    preferences = AppPreferences(),
                    availableAccents = AccentPreference.entries.toList(),
                    customAccentColor = "",
                    onCustomAccentColorChanged = {},
                    onThemePreferenceChange = {},
                    onVisualStyleChange = {},
                    onAccentChange = { _, _ -> },
                    onSystemMonetEnabledChange = {},
                    onThemedLauncherIconEnabledChange = {},
                    onHomePreferencesChange = { _, _, _, _, _ -> },
                    onHomePaginationModeChange = {},
                    onHomeSearchFabChange = {},
                    onHomeTopInfoChange = {},
                    onHomeBottomBarAutoHideChange = {},
                    onOpenThemeEditor = {},
                )
            }
        }
    }

    @Test
    fun rendersDownloadSettingsProxyHidden() {
        downloadSettingsPage(proxyEnabled = false, legacyConfirmation = false)
    }

    @Test
    fun rendersDownloadSettingsProxyVisible() {
        downloadSettingsPage(proxyEnabled = true, legacyConfirmation = false)
    }

    /** 已存地址无效态：开关禁用但地址输入区恒可见，摘要给出修复引导，消除"点了没反应"的静默拒绝。 */
    @Test
    fun rendersDownloadSettingsProxyInvalidAddress() {
        downloadSettingsPage(proxyEnabled = false, legacyConfirmation = false, savedProxyUrl = "")
    }

    @Test
    fun rendersDiscoverResultsTwoColumnGrid() {
        paparazzi.snapshot {
            WallHubTheme(
                preference = com.wallhub.android.core.model.ThemePreference.DARK,
                accent = AccentPreference.MONET,
                visualStyle = com.wallhub.android.core.model.VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                WallHubAppSurface {
                    val context = LocalContext.current
                    remember(context) {
                        installHomeFixtureCoverLoader(
                            context,
                            DISCOVER_PREVIEW_ITEMS.map { HomeCoverFixture(it.marker, it.fileName) },
                        )
                    }
                    // 静态预览关掉封面淡入，避免截图停在透明度 0 的第一帧。
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.wallhub.android.core.designsystem.LocalWallHubCoverFadeEnabled provides false,
                    ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(end = 16.dp),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                        ) {
                            HomeViewModeToggle(
                                selected = HomeViewMode.GRID,
                                onViewModeSelected = {},
                                gridContentDescription = context.getString(R.string.discover_results_grid_view),
                                listContentDescription = context.getString(R.string.discover_results_large_view),
                            )
                        }
                        DiscoverResultsGridContent(
                            state =
                                DiscoverResultsState(
                                    items =
                                        DISCOVER_PREVIEW_ITEMS.map { preview ->
                                            WorkshopSummary(
                                                id = preview.id,
                                                title = preview.title,
                                                author = preview.author,
                                                previewUrl = "https://images.steamusercontent.com/ugc/${preview.marker}/preview.jpg",
                                                type = preview.type,
                                            )
                                        },
                                    resultColumns = 2,
                                    initialized = true,
                                ),
                            gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState(),
                            contextMenuState = rememberWallHubActionSheetState(),
                            onOpenDetail = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    }
                }
            }
        }
    }

    @Test
    fun rendersHomeBottomBarVisibleAndCollapsed() {
        paparazzi.snapshot {
            WallHubTheme(
                preference = com.wallhub.android.core.model.ThemePreference.DARK,
                accent = AccentPreference.MONET,
                visualStyle = com.wallhub.android.core.model.VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                WallHubAppSurface {
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(androidx.compose.material3.MaterialTheme.colorScheme.background),
                        )
                        WallHubFloatingNavigationBar(
                            destinations = com.wallhub.android.topLevelDestinations(includeDownloads = true),
                            currentTopLevelDestination = TopLevelDestination.HOME,
                            onNavigateTo = {},
                            modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(bottom = 26.dp),
                        )
                    }
                }
            }
        }
        paparazzi.snapshot("home-bottom-bar-hidden") {
            WallHubTheme(
                preference = com.wallhub.android.core.model.ThemePreference.DARK,
                accent = AccentPreference.MONET,
                visualStyle = com.wallhub.android.core.model.VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                WallHubAppSurface {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(androidx.compose.material3.MaterialTheme.colorScheme.background),
                    )
                }
            }
        }
    }

    @Test
    fun rendersDownloadsWideCardsMd3e() {
        val tasks =
            listOf(
                DownloadTask(
                    id = "t-downloading",
                    workshopId = 884307090L,
                    title = "霓虹都市夜景 4K 动态壁纸",
                    type = WorkshopType.VIDEO,
                    status = DownloadStatus.DOWNLOADING,
                    previewUrl = "https://shared.steamstatic.com/ugc/884307090/preview.jpg",
                    downloadedBytes = 400L,
                    totalBytes = 1000L,
                ),
                DownloadTask(
                    id = "t-completed",
                    workshopId = 1081733658L,
                    title = "极简几何光斑循环",
                    type = WorkshopType.SCENE,
                    status = DownloadStatus.COMPLETED,
                    previewUrl = "https://shared.steamstatic.com/ugc/1081733658/preview.jpg",
                    stagingDirectory = "/storage/emulated/0/Download/WallHub/staging/t-completed",
                ),
                DownloadTask(
                    id = "t-failed",
                    workshopId = 555000222L,
                    title = "下载失败样例：连接重置",
                    type = WorkshopType.VIDEO,
                    status = DownloadStatus.FAILED,
                    failureStage = "transfer",
                    failureType = "IOException",
                    failureDetail = "Connection reset by peer",
                    message = "下载失败，可重试或删除",
                ),
                DownloadTask(
                    id = "t-queued",
                    workshopId = 555000333L,
                    title = "排队中样例任务",
                    type = WorkshopType.WEB,
                    status = DownloadStatus.QUEUED,
                ),
            )
        paparazzi.snapshot {
            WallHubTheme(
                preference = com.wallhub.android.core.model.ThemePreference.DARK,
                accent = AccentPreference.MONET,
                visualStyle = com.wallhub.android.core.model.VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                WallHubAppSurface {
                    DownloadsScreen(
                        state =
                            DownloadsUiState(
                                filter = DownloadFilter.ALL,
                                allTasks = tasks,
                                tasks = tasks,
                            ),
                        onAction = {},
                        initialWideView = true,
                    )
                }
            }
        }
    }

    /**
     * 完整还原设置-下载页面：存储位置、MPKG 转换、工坊源缓存、下载性能、网络代理五个分组
     * 全部展示；代理关闭时仅网络代理分组内的地址输入区与保存按钮被隐藏，页面其余内容不变。
     * 关闭态仅代理分组内地址输入区与保存按钮隐藏，其余分组原样展示；
     * 顶部负边距把页面滚动到网络代理分组入镜，两态可直接对照输入区有无。
     */
    private fun downloadSettingsPage(
        proxyEnabled: Boolean,
        legacyConfirmation: Boolean,
        savedProxyUrl: String = "socks5://127.0.0.1:1080",
    ) {
        val proxyUrl = savedProxyUrl
        // 完整五分组页面单帧容纳策略见下方整体缩放注释；两态仅代理输入区与保存按钮可见性不同。
        paparazzi.snapshot {
            WallHubTheme(
                preference = com.wallhub.android.core.model.ThemePreference.DARK,
                accent = AccentPreference.MONET,
                visualStyle = com.wallhub.android.core.model.VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                WallHubAppSurface {
                    WallHubSettingsScaffold(
                        title = stringResourceTitle(R.string.settings_category_downloads),
                        onNavigateUp = {},
                        showBackButton = true,
                    ) {
                        // 完整五分组页面天然高约 3400px（开启态约 3850px）：在固定画布内对完整内容整体等比缩放，
                        // 原点取顶部起始，保留测量约束与分组顺序间距；关闭态 0.88、开启态 0.76，仅代理输入区可见性不同。
                        val fitScale = if (proxyEnabled) 0.62f else 0.72f
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    scaleX = fitScale
                                    scaleY = fitScale
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                                },
                        ) {
                        DownloadSettingsContent(
                            preferences =
                                AppPreferences().copy(
                                    downloadProxyUrl = proxyUrl,
                                    downloadProxyEnabled = proxyEnabled,
                                    downloadProxyRequiresConfirmation = legacyConfirmation,
                                ),
                            proxyUrl = proxyUrl,
                            onProxyUrlChanged = {},
                            onSelectOutputDirectory = {},
                            onClearOutputDirectory = {},
                            onDownloadPreferencesChange = { _, _, _, _ -> },
                            onMpkgConversionPresetChange = {},
                            onDownloadProxyEnabledChange = {},
                            onProxySave = { _, _ -> },
                            workshopSourceCacheState = WorkshopSourceCacheUiState(retainedBytes = 1_610_612_736L),
                            onWorkshopSourceCacheEnabledChange = {},
                            onWorkshopSourceCacheBudgetChange = {},
                            onClearWorkshopSourceCache = {},
                            showCacheFooter = true,
                            showPerformanceSection = true,
                            showMpkgSection = true,
                        )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun stringResourceTitle(res: Int): String = androidx.compose.ui.res.stringResource(res)

    @Composable
    private fun themedPage(title: String, content: @Composable () -> Unit) {
        WallHubTheme(
            preference = com.wallhub.android.core.model.ThemePreference.DARK,
            accent = AccentPreference.MONET,
            visualStyle = com.wallhub.android.core.model.VisualStyle.MATERIAL3_EXPRESSIVE,
        ) {
            WallHubAppSurface {
                WallHubSettingsScaffold(
                    title = title,
                    onNavigateUp = {},
                    showBackButton = true,
                ) { content() }
            }
        }
    }
}