@file:Suppress("ktlint:standard:function-naming")

package com.wallhub.android.preview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import com.wallhub.android.TopLevelDestination
import com.wallhub.android.WallHubFloatingNavigationBar
import com.wallhub.android.core.designsystem.WallHubAppSurface
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.model.AccentPreference
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.VisualStyle
import com.wallhub.android.topLevelDestinations
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test

/** Review render of the floating navigation capsule shadow, light and dark, on the page backdrop. */
class FloatingNavShadowPreviewTest {
    @get:Rule
    val paparazzi =
        Paparazzi(
            deviceConfig =
                DeviceConfig.PIXEL_5.copy(
                    screenWidth = 1080,
                    screenHeight = 1500,
                    xdpi = 440,
                    ydpi = 440,
                    density = Density.create(440),
                    fontScale = 1.0f,
                    locale = "zh-rCN",
                ),
            showSystemUi = false,
            useDeviceResolution = true,
        )

    @Test
    fun floatingNavShadowLightAndDark() {
        paparazzi.snapshot {
            Column(Modifier.fillMaxSize()) {
                BarCase(ThemePreference.LIGHT, Modifier.weight(1f))
                BarCase(ThemePreference.DARK, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun BarCase(
    preference: ThemePreference,
    modifier: Modifier,
) {
    WallHubTheme(
        preference = preference,
        accent = AccentPreference.VIOLET,
        useSystemMonet = false,
        visualStyle = VisualStyle.MATERIAL3_EXPRESSIVE,
    ) {
        WallHubAppSurface(modifier = modifier) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                WallHubFloatingNavigationBar(
                    destinations = topLevelDestinations(includeDownloads = true),
                    currentTopLevelDestination = TopLevelDestination.HOME,
                    onNavigateTo = {},
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 26.dp),
                )
            }
        }
    }
}