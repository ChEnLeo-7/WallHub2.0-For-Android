package com.wallhub.android.core.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage

private const val COVER_FADE_MILLIS = 240

/**
 * Entrance-fade family shared by cover and author-header fades: one duration, one strong ease-out.
 * System animator duration scale is applied by the Compose animation framework itself, so specs
 * here stay un-scaled (multiplying again would double-apply the scale).
 */
const val WALLHUB_ENTRANCE_FADE_MILLIS = 240
val WallHubEntranceEasing = androidx.compose.animation.core.CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

/**
 * 真机默认开启封面淡入；静态预览/渲染环境可以关掉它直接取稳定帧，
 * 避免截图停在淡入第一帧（透明度 0）而看不到封面。
 */
val LocalWallHubCoverFadeEnabled = androidx.compose.runtime.staticCompositionLocalOf { true }

/**
 * Workshop cover that fades in once the image is decoded (or fails) instead of popping in.
 *
 * Reuse this instead of a bare [AsyncImage] wherever a cover must not switch with a hard cut.
 */
@Composable
fun WallHubCoverImage(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val fadeEnabled = LocalWallHubCoverFadeEnabled.current
    var revealed by remember(model) { mutableStateOf(!fadeEnabled) }
    val coverAlpha by
        animateFloatAsState(
            targetValue = if (revealed) 1f else 0f,
            animationSpec = tween(durationMillis = COVER_FADE_MILLIS),
            label = "WallHubCoverFade",
        )
    AsyncImage(
        model = model,
        contentDescription = contentDescription,
        contentScale = contentScale,
        onSuccess = { revealed = true },
        onError = { revealed = true },
        modifier = modifier.graphicsLayer { alpha = coverAlpha },
    )
}
