package com.wallhub.android.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * 交互震动总开关：由应用层按用户偏好提供，默认开启。
 * 需要受控震动的点击组件通过 [wallHubTapHaptic] 取回调，避免各处自行判断开关。
 */
val LocalWallHubInteractionHaptics = staticCompositionLocalOf { true }

/**
 * 返回一个单击震动回调：开关开启时执行一次虚拟按键强度的触觉反馈，关闭时为空操作。
 */
@Composable
fun wallHubTapHaptic(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    val enabled = LocalWallHubInteractionHaptics.current
    return remember(haptics, enabled) {
        {
            if (enabled) {
                haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
            }
        }
    }
}