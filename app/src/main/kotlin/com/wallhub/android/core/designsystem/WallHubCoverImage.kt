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
    var revealed by remember(model) { mutableStateOf(false) }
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
