package com.wallhub.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.cash.paparazzi.Snapshot
import app.cash.paparazzi.SnapshotHandler
import com.android.resources.Density
import com.wallhub.android.core.model.DEFAULT_STEAM_ACCESS_DOH_ENDPOINTS
import com.wallhub.android.core.model.SteamDohEndpointStatus
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import org.junit.Rule
import org.junit.Test

class SetupDohPaparazziTest {
    @get:Rule
    val paparazzi =
        Paparazzi(
            deviceConfig =
                DeviceConfig.NEXUS_5.copy(
                    screenWidth = 480,
                    screenHeight = 1056,
                    density = Density.MEDIUM,
                    xdpi = 160,
                    ydpi = 160,
                ),
            theme = "android:Theme.Material.Light.NoActionBar",
            renderingMode = com.android.ide.common.rendering.api.SessionParams.RenderingMode.NORMAL,
            snapshotHandler = FullSizeSnapshotHandler(),
        )

    @Test
    fun setupDohSelection() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme()) {
                SetupDohSheetPreview()
            }
        }
    }
}

private class FullSizeSnapshotHandler : SnapshotHandler {
    override fun newFrameHandler(
        snapshot: Snapshot,
        frameCount: Int,
        fps: Int,
    ): SnapshotHandler.FrameHandler =
        object : SnapshotHandler.FrameHandler {
            override fun handle(image: BufferedImage) {
                val output = File("build/reports/paparazzi/doh-setup-full.png")
                output.parentFile?.mkdirs()
                ImageIO.write(image, "png", output)
            }

            override fun close() = Unit
        }

    override fun close() = Unit
}

@Composable
private fun SetupDohSheetPreview() {
    val endpoints =
        DEFAULT_STEAM_ACCESS_DOH_ENDPOINTS.take(6) +
            "https://dns.example/dns-query"
    val statuses =
        endpoints.mapIndexed { index, endpoint ->
            SteamDohEndpointStatus(
                endpoint = endpoint,
                latencyMs = 40L + index * 17L,
                selected = index < 4,
                available = index != 5,
            )
        }
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0x66000000)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                SteamAccessDohEditor(
                    modifier = Modifier.fillMaxSize(),
                    endpoints = endpoints,
                    disabledEndpoints = setOf(endpoints.last()),
                    endpointStatuses = statuses,
                    endpointText = "",
                    endpointError = null,
                    hasChanges = true,
                    onEndpointTextChange = {},
                    onAddEndpoint = {},
                    onReorder = {},
                    onEnabledChange = { _, _ -> },
                    onDelete = {},
                    onRestoreDefaults = {},
                    onCancel = {},
                    onSave = {},
                )
            }
        }
    }
}
