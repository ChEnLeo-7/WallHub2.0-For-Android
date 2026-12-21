package com.wallhub.android.feature.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wallhub.android.R
import com.wallhub.android.core.designsystem.WallHubActionSheetState
import com.wallhub.android.core.designsystem.WallHubActionSheetTrigger
import com.wallhub.android.core.designsystem.WallHubSurfaceCard
import com.wallhub.android.core.designsystem.rememberWallHubActionSheetState
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.feature.quickaction.WorkshopQuickSheet
import com.wallhub.android.feature.quickaction.rememberQuickSheetCopyFeedback
import com.wallhub.android.feature.quickaction.rememberQuickSheetCoverSizePx

internal typealias LibraryContextMenuCoordinator = WallHubActionSheetState<WorkshopSummary>

@Composable
internal fun rememberLibraryContextMenuCoordinator(): LibraryContextMenuCoordinator =
    rememberWallHubActionSheetState()

@Composable
internal fun LibraryContextMenuLayer(
    coordinator: LibraryContextMenuCoordinator,
    onActiveChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    LaunchedEffect(coordinator, coordinator.activeItem) {
        onActiveChanged(coordinator.activeItem != null)
    }
    DisposableEffect(coordinator) {
        onDispose { onActiveChanged(false) }
    }
    Column(modifier = modifier) { content() }
}

/**
 * Library card long-press now opens the shared quick sheet (square cover, title, copyable project
 * id, download cover) instead of the former author/stats/actions drawer; the author, statistics,
 * wallpaper download, subscription removal and Steam actions stay available through their normal
 * entry points (detail page and library rows), never from the sheet.
 */
@Composable
internal fun LibraryContextMenuCard(
    item: WorkshopSummary,
    coordinator: LibraryContextMenuCoordinator,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = MaterialTheme.shapes.medium
    WallHubActionSheetTrigger(
        state = coordinator,
        item = item,
        onClick = onOpen,
        clickLabel = stringResource(R.string.library_view_details),
        longClickLabel = stringResource(R.string.library_open_actions_menu),
        modifier = modifier.fillMaxWidth().testTag("library-workshop-${item.id}"),
    ) {
        WallHubSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            shape = shape,
            content = content,
        )
    }
    if (coordinator.activeItem?.id == item.id) {
        val copyFeedback = rememberQuickSheetCopyFeedback()
        val coverSizePx = rememberQuickSheetCoverSizePx()
        WorkshopQuickSheet.Scaffold(onDismiss = coordinator::dismiss) {
            WorkshopQuickSheet.Content(
                item = item,
                coverSizePx = coverSizePx,
                onCopyText = copyFeedback,
            )
        }
    }
}