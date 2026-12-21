package com.wallhub.android.feature.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.feature.quickaction.WorkshopQuickSheet

/**
 * Thin home wrapper around the shared quick sheet: the sheet UI, motion, cover save flow and copy
 * feedback live once in [WorkshopQuickSheet]; home only resolves the item from its host content.
 */
@Composable
internal fun HomeCardQuickSheet(
    content: HomeCardHostContent,
    itemId: Long,
    onDismiss: () -> Unit,
) {
    val item = content.items.firstOrNull { it.id == itemId } ?: return
    WorkshopQuickSheet.Scaffold(onDismiss = onDismiss) {
        WorkshopQuickSheet.Content(
            item = item,
            coverSizePx = content.coverSizePx,
            onCopyText = content.onCopyText,
        )
    }
}

/** Compatibility seam kept for existing preview tests; delegates to the shared sheet content. */
@Composable
internal fun HomeCardQuickSheetContent(
    item: WorkshopSummary,
    content: HomeCardHostContent,
    modifier: Modifier = Modifier,
) {
    WorkshopQuickSheet.Content(
        item = item,
        coverSizePx = content.coverSizePx,
        onCopyText = content.onCopyText,
        modifier = modifier,
    )
}