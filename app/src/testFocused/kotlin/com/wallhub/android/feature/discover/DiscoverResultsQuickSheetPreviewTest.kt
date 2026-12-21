package com.wallhub.android.feature.discover

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.InstantAnimationsRule
import app.cash.paparazzi.Paparazzi
import com.wallhub.android.core.designsystem.LocalWallHubCoverFadeEnabled
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.feature.home.HomeCoverFixture
import com.wallhub.android.feature.home.installHomeFixtureCoverLoader
import com.wallhub.android.feature.quickaction.WorkshopQuickSheet
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Fixed-data preview of the quick sheet exactly as the Discover results screen composes it after a
 * long press: the shared scaffold plus shared content with one fixed result item. The snapshot pins
 * the drawer surface (square cover, title, copyable project id, single download-cover action) and,
 * because the shared content composable structurally contains no author, statistics, subscription
 * or Steam controls, their absence is part of the pinned surface.
 */
class DiscoverResultsQuickSheetPreviewTest {

    @get:Rule
    val instantAnimations = InstantAnimationsRule()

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
            listOf(HomeCoverFixture("12634128392914442740", "home-quick-sheet-cover.jpg")),
        )
    }

    @Test
    fun resultsLongPressQuickSheetWithFixedData() {
        val item =
            WorkshopSummary(
                id = 3844648488L,
                title = "喜多川海梦 4K 雪景",
                author = "wzmnMHIcA",
                previewUrl = "https://images.steamusercontent.com/ugc/12634128392914442740/DC0E628EC446DCC87FF375CF13E3FC133BCD62A6/",
            )
        paparazzi.snapshot(name = "discover-results-quick-sheet-content") {
            WallHubTheme(preference = ThemePreference.DARK) {
                CompositionLocalProvider(LocalWallHubCoverFadeEnabled provides false) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorkshopQuickSheet.Content(
                            item = item,
                            coverSizePx = 1344,
                            onCopyText = { _, _ -> },
                        )
                    }
                }
            }
        }
    }
}