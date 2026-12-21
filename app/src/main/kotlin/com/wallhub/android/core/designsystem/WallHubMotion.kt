package com.wallhub.android.core.designsystem

import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize

/**
 * True when the system animation scale is off, i.e. the user asked for reduced motion.
 *
 * Motion degrades here rather than disappearing: callers drop their spatial layers but keep a short
 * colour or fade cross-fade, so a state change stays legible without travelling across the screen.
 */
@Composable
private fun wallHubReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
}

/**
 * The in-place state-swap transform shared by the subscribe controls: icon and label cross-fade where
 * they already sit while the container size interpolates, so a flip never cuts and never slides a
 * glyph across the control. Reduced motion drops the size interpolation and keeps only the fade.
 */
@Composable
internal fun wallHubCrossfadeMorph(): ContentTransform {
    val fadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val sizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    val morph = fadeIn(fadeSpec).togetherWith(fadeOut(fadeSpec))
    return if (wallHubReduceMotion()) {
        morph
    } else {
        ContentTransform(
            targetContentEnter = morph.targetContentEnter,
            initialContentExit = morph.initialContentExit,
            targetContentZIndex = morph.targetContentZIndex,
            sizeTransform = SizeTransform(clip = false) { _, _ -> sizeSpec },
        )
    }
}