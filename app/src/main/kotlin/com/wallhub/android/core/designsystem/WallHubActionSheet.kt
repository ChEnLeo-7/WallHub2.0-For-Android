package com.wallhub.android.core.designsystem

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ImageNotSupported
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

/**
 * Host state for the Material 3 modal action sheet that replaced the former custom
 * shared-transition context-menu overlay.
 */
@Stable
class WallHubActionSheetState<T> {
    var activeItem by mutableStateOf<T?>(null)
        private set

    val isOpen: Boolean
        get() = activeItem != null

    fun open(item: T) {
        activeItem = item
    }

    fun dismiss() {
        activeItem = null
    }
}

@Composable
fun <T> rememberWallHubActionSheetState(): WallHubActionSheetState<T> = remember { WallHubActionSheetState() }

/** Official M3 modal sheet presentation for the currently selected item. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> WallHubActionSheetTrigger(
    state: WallHubActionSheetState<T>,
    item: T,
    onClick: () -> Unit,
    clickLabel: String,
    longClickLabel: String,
    modifier: Modifier = Modifier,
    onLongPress: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier =
            modifier.combinedClickable(
                onClickLabel = clickLabel,
                onLongClickLabel = longClickLabel,
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                    state.open(item)
                },
            ),
    ) {
        content()
    }
}
