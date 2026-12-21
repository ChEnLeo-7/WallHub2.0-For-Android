package com.wallhub.settings

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import com.android.resources.NightMode
import com.wallhub.android.R
import com.wallhub.android.core.designsystem.WallHubAppSurface
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.model.AccentPreference
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.DEFAULT_STEAM_ACCESS_DOH_ENDPOINTS
import com.wallhub.android.core.model.SteamAccessState
import com.wallhub.android.core.model.SteamDohEndpointStatus
import com.wallhub.android.core.model.SteamSessionState
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.VisualStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.wallhub.android.core.designsystem.wallHubStyle
import org.junit.Rule
import org.junit.Test

/**
 * Headless Paparazzi renders of the settings surfaces touched by the settings reorganization.
 * These are preview renders, not golden-image regression baselines: they exist to eyeball the new
 * experimental page, the reordered Steam page and the DoH drawer benchmark button.
 */
class SettingsPreviewPaparazziTest {
    // 1:1 device specs: 1440x3168 px at 560 dpi, zh-CN locale, night mode; full resolution output.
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
    fun rendersExperimentalPage() {
        paparazzi.snapshot {
            WallHubTheme(
                preference = ThemePreference.DARK,
                accent = AccentPreference.MONET,
                visualStyle = VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                WallHubAppSurface {
                WallHubSettingsScaffold(
                    title = stringResource(R.string.settings_category_experimental),
                    onNavigateUp = {},
                    showBackButton = true,
                ) {
                    ExperimentalSettingsContent(
                        preferences = AppPreferences(),
                        steamAccessState = previewAccessState(),
                        onSteamAccessEnabledChange = {},
                        onSteamAccessDohEndpointsChange = { _, _ -> },
                        onRefreshSteamAccess = {},
                        onBenchmarkDoh = {},
                        onOnlineChunkPlaybackEnabledChange = {},
                        onOnlineStreamCacheLimitChange = {},
                        onClearOnlineStreamCache = {},
                    )
                }
                }
            }
        }
    }

    @Test
    fun rendersSteamPageLight() {
        paparazzi.snapshot {
            WallHubTheme(
                preference = ThemePreference.LIGHT,
                accent = AccentPreference.MONET,
                visualStyle = VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                WallHubAppSurface {
                WallHubSettingsScaffold(
                    title = stringResource(R.string.settings_category_steam),
                    onNavigateUp = {},
                    showBackButton = true,
                ) {
                    SteamSettingsContent(
                        session = SteamSessionState(),
                        steamAccessState = previewAccessState(),
                        steamWorkshopDataSource =
                            com.wallhub.android.core.model.SteamWorkshopDataSource.COMMUNITY_HTML,
                        onSteamWorkshopDataSourceChange = {},
                        savedApiKey = "",
                        apiKey = "",
                        onApiKeyChanged = {},
                        onSaveApiKey = {},
                        onOpenApiKeyPage = {},
                        onLoginSteam = { _, _ -> },
                        onSubmitSteamGuardCode = {},
                        onUseManualSteamGuardFallback = {},
                        onRestoreSteamSession = {},
                        onLogoutSteam = {},
                    )
                }
                }
            }
        }
    }

    @Test
    fun rendersSteamPage() {
        paparazzi.snapshot {
            WallHubTheme(
                preference = ThemePreference.DARK,
                accent = AccentPreference.MONET,
                visualStyle = VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                WallHubAppSurface {
                WallHubSettingsScaffold(
                    title = "Steam",
                    onNavigateUp = {},
                    showBackButton = true,
                ) {
                    SteamSettingsContent(
                        session = SteamSessionState(),
                        steamAccessState = previewAccessState(),
                        steamWorkshopDataSource =
                            com.wallhub.android.core.model.SteamWorkshopDataSource.COMMUNITY_HTML,
                        onSteamWorkshopDataSourceChange = {},
                        savedApiKey = "",
                        apiKey = "",
                        onApiKeyChanged = {},
                        onSaveApiKey = {},
                        onOpenApiKeyPage = {},
                        onLoginSteam = { _, _ -> },
                        onSubmitSteamGuardCode = {},
                        onUseManualSteamGuardFallback = {},
                        onRestoreSteamSession = {},
                        onLogoutSteam = {},
                    )
                }
                }
            }
        }
    }

    @Test
    fun rendersDohDrawer() {
        paparazzi.snapshot {
            WallHubTheme(
                preference = ThemePreference.DARK,
                accent = AccentPreference.MONET,
                visualStyle = VisualStyle.MATERIAL3_EXPRESSIVE,
            ) {
                WallHubAppSurface {
                Box(modifier = Modifier.fillMaxSize().background(wallHubStyle().surfaces.sheet)) {
                SteamAccessDohEditor(
                    endpoints = DEFAULT_STEAM_ACCESS_DOH_ENDPOINTS.take(8),
                    disabledEndpoints = emptySet(),
                    endpointStatuses = previewStatuses(),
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
                    onBenchmarkDoh = {},
                )
                }
                }
            }
        }
    }

    private fun previewAccessState(): SteamAccessState =
        SteamAccessState(dohEndpointStatuses = previewStatuses())

    private fun previewStatuses(): List<SteamDohEndpointStatus> =
        DEFAULT_STEAM_ACCESS_DOH_ENDPOINTS.take(8).mapIndexed { index, url ->
            SteamDohEndpointStatus(
                endpoint = url,
                latencyMs = 40L + index * 35L,
                selected = index < 3,
                available = index != 7,
            )
        }
}