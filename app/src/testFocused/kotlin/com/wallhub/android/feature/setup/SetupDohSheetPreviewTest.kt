package com.wallhub.android.feature.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.InstantAnimationsRule
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import com.wallhub.android.R
import com.wallhub.android.core.designsystem.WallHubDropdownMenuItem
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.designsystem.wallHubStyle
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.DEFAULT_STEAM_ACCESS_DOH_ENDPOINTS
import com.wallhub.android.core.model.SteamDohEndpointStatus
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.settings.SteamAccessDohEditor
import org.junit.Rule
import org.junit.Test

/**
 * 初始化流程中打开 DoH 线路抽屉的整屏仿真（简体中文、Material 3 Expressive 外观）：
 * 背景为初始化向导的网络步骤页（DoH 线路入口所在页），叠加模态遮罩与底部抽屉外壳，
 * 抽屉内容为真实的 DoH 线路编辑器（初始化态：线路未测速、无未保存改动）。
 *
 * 抽屉外壳按真实 ModalBottomSheet 的结构等价复刻：其内部即 Surface 容器（提供局部内容色），
 * 顶部圆角与容器色取应用样式对象；内容区宽度上限与高度上限沿用设置页打开抽屉时的真实参数。
 */
@OptIn(ExperimentalMaterial3Api::class)
class SetupDohSheetPreviewTest {

    @get:Rule
    val instantAnimations = InstantAnimationsRule()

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

    /** 诊断快照：用少量线路让三个分组（国内/国外/自定义）的标题同框，验证新标题样式全组生效。 */
    @Test
    fun groupHeadersAcrossRegions() {
        paparazzi.snapshot(name = "doh-group-headers") {
            WallHubTheme(
                preference = ThemePreference.DARK,
                visualStyle = com.wallhub.android.core.model.VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier.fillMaxSize().background(com.wallhub.android.core.designsystem.wallHubStyle().surfaces.sheet),
                ) {
                    SteamAccessDohEditor(
                        endpoints =
                            listOf(
                                "https://sm2.doh.pub/dns-query",
                                "https://doh.cleanbrowsing.org/doh/family-filter/",
                            ),
                        disabledEndpoints = emptySet(),
                        endpointStatuses = emptyList(),
                        endpointText = "",
                        endpointError = null,
                        hasChanges = false,
                        onEndpointTextChange = {},
                        onAddEndpoint = {},
                        onReorder = {},
                        onEnabledChange = { _, _ -> },
                        onDelete = {},
                        onRestoreDefaults = {},
                        onCancel = {},
                        onSave = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    @Test
    fun dohRouteSheetOverSetupNetworkPage() {
        paparazzi.snapshot(name = "setup-doh-route-sheet") {
            WallHubTheme(
                preference = ThemePreference.DARK,
                visualStyle = com.wallhub.android.core.model.VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                val style = wallHubStyle()
                CompositionLocalProvider(LocalWallHubWizardNavigateBack provides {}) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // 初始化向导的网络步骤页（真实组件，含页头与 DoH 线路入口行）
                        NetworkPage(
                            preferences = AppPreferences(),
                            onSaveDohEndpoints = { _, _ -> },
                            onContinue = { _, _, _, _, _ -> },
                        )
                        // 模态遮罩
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.32f)),
                        )
                        // 底部抽屉外壳：圆角 + 容器色 + 拖拽把手，内容区限高 92%、限宽 760dp
                        Surface(
                            modifier = Modifier.align(Alignment.BottomCenter),
                            shape = style.shapes.sheet,
                            color = style.surfaces.sheet,
                        ) {
                            Column {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(top = 12.dp, bottom = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    BottomSheetDefaults.DragHandle(Modifier)
                                }
                                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier =
                                            Modifier
                                                .align(Alignment.TopCenter)
                                                .fillMaxWidth()
                                                .widthIn(max = 760.dp)
                                                .heightIn(max = maxHeight * 0.92f),
                                    ) {
                                        SteamAccessDohEditor(
                                            endpoints = DEFAULT_STEAM_ACCESS_DOH_ENDPOINTS,
                                            disabledEndpoints = emptySet(),
                                            endpointStatuses = emptyList(),
                                            endpointText = "",
                                            endpointError = null,
                                            hasChanges = false,
                                            onEndpointTextChange = {},
                                            onAddEndpoint = {},
                                            onReorder = {},
                                            onEnabledChange = { _, _ -> },
                                            onDelete = {},
                                            onRestoreDefaults = {},
                                            onCancel = {},
                                            onSave = {},
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 三点菜单展开态仿真：弹层小窗为独立窗口层，静态预览截不到，
     * 这里按统一菜单组件的真实参数（200dp 宽、15dp 圆角、菜单表面色、6dp 阴影）
     * 在首行卡片菜单图标下方等价复刻其容器与菜单项，观感与资料页小窗一致。
     */
    @Test
    fun dohOverflowMenuOpen() {
        paparazzi.snapshot(name = "doh-overflow-menu-open") {
            WallHubTheme(
                preference = ThemePreference.DARK,
                visualStyle = com.wallhub.android.core.model.VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                val style = wallHubStyle()
                CompositionLocalProvider(LocalWallHubWizardNavigateBack provides {}) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        NetworkPage(
                            preferences = AppPreferences(),
                            onSaveDohEndpoints = { _, _ -> },
                            onContinue = { _, _, _, _, _ -> },
                        )
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.32f)),
                        )
                        Surface(
                            modifier = Modifier.align(Alignment.BottomCenter),
                            shape = style.shapes.sheet,
                            color = style.surfaces.sheet,
                        ) {
                            Column {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(top = 12.dp, bottom = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    BottomSheetDefaults.DragHandle(Modifier)
                                }
                                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier =
                                            Modifier
                                                .align(Alignment.TopCenter)
                                                .fillMaxWidth()
                                                .widthIn(max = 760.dp)
                                                .heightIn(max = maxHeight * 0.92f),
                                    ) {
                                        SteamAccessDohEditor(
                                            endpoints =
                                                listOf(
                                                    "https://dns.alidns.com/dns-query",
                                                    "https://sm2.doh.pub/dns-query",
                                                    "https://doh.360.cn/dns-query",
                                                ),
                                            disabledEndpoints = emptySet(),
                                            endpointStatuses = emptyList(),
                                            endpointText = "",
                                            endpointError = null,
                                            hasChanges = false,
                                            onEndpointTextChange = {},
                                            onAddEndpoint = {},
                                            onReorder = {},
                                            onEnabledChange = { _, _ -> },
                                            onDelete = {},
                                            onRestoreDefaults = {},
                                            onCancel = {},
                                            onSave = {},
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                            }
                        }
                        // 展开的三点菜单小窗（统一菜单组件外观的等价复刻）
                        Surface(
                            modifier =
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 452.dp, end = 12.dp)
                                    .width(200.dp),
                            shape = RoundedCornerShape(15.dp),
                            color = style.surfaces.menu,
                            tonalElevation = 0.dp,
                            shadowElevation = 6.dp,
                        ) {
                            Column {
                                WallHubDropdownMenuItem(
                                    text = { Text(stringResource(R.string.settings_doh_move_up)) },
                                    onClick = {},
                                    enabled = false,
                                    leadingIcon = { Icon(Icons.Outlined.ArrowUpward, contentDescription = null) },
                                )
                                WallHubDropdownMenuItem(
                                    text = { Text(stringResource(R.string.settings_doh_move_down)) },
                                    onClick = {},
                                    leadingIcon = { Icon(Icons.Outlined.ArrowDownward, contentDescription = null) },
                                )
                                WallHubDropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(R.string.settings_action_delete_doh_url),
                                            color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    onClick = {},
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.Delete,
                                            contentDescription = null,
                                            tint = androidx.compose.material3.MaterialTheme.colorScheme.error,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** 诊断快照：同一卡片列表内并排呈现节点状态的全部表现档。 */
    @Test
    fun dohEndpointStatusStates() {
        paparazzi.snapshot(name = "doh-status-states") {
            WallHubTheme(
                preference = ThemePreference.DARK,
                visualStyle = com.wallhub.android.core.model.VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                androidx.compose.foundation.layout.Box(
                    modifier =
                        Modifier.fillMaxSize()
                            .background(wallHubStyle().surfaces.sheet),
                ) {
                    SteamAccessDohEditor(
                        endpoints =
                            listOf(
                                "https://dns.alidns.com/dns-query",
                                "https://sm2.doh.pub/dns-query",
                                "https://doh.360.cn/dns-query",
                                "https://www.c-dns.com/dns-query",
                                "https://dns.23-4.cn/dns-query",
                                "https://fresh.example/dns-query",
                            ),
                        disabledEndpoints = setOf("https://dns.23-4.cn/dns-query"),
                        endpointStatuses =
                            listOf(
                                SteamDohEndpointStatus(
                                    endpoint = "https://dns.alidns.com/dns-query",
                                    latencyMs = 45L,
                                    selected = true,
                                    available = true,
                                ),
                                SteamDohEndpointStatus(
                                    endpoint = "https://sm2.doh.pub/dns-query",
                                    latencyMs = 120L,
                                    available = true,
                                ),
                                SteamDohEndpointStatus(
                                    endpoint = "https://doh.360.cn/dns-query",
                                    latencyMs = 320L,
                                    available = true,
                                ),
                                SteamDohEndpointStatus(
                                    endpoint = "https://www.c-dns.com/dns-query",
                                    latencyMs = null,
                                    available = false,
                                ),
                                SteamDohEndpointStatus(
                                    endpoint = "https://dns.23-4.cn/dns-query",
                                    latencyMs = 90L,
                                    available = true,
                                ),
                                // 第六条无状态记录 = 未测速
                            ),
                        endpointText = "",
                        endpointError = null,
                        hasChanges = false,
                        onEndpointTextChange = {},
                        onAddEndpoint = {},
                        onReorder = {},
                        onEnabledChange = { _, _ -> },
                        onDelete = {},
                        onRestoreDefaults = {},
                        onCancel = {},
                        onSave = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}