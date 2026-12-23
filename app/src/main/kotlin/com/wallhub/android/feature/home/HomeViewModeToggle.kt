package com.wallhub.android.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.wallhub.android.core.designsystem.wallHubStyle

/**
 * The grid/list view-mode toggle shared by the Home toolbar and the Discover results toolbar, so both
 * pages carry the same segmented-button geometry, colors and icons.
 */
@Composable
internal fun HomeViewModeToggle(
    selected: HomeViewMode,
    onViewModeSelected: (HomeViewMode) -> Unit,
    gridContentDescription: String,
    listContentDescription: String,
) {
    val borderless = BorderStroke(0.dp, Color.Transparent)
    val toggleColors =
        SegmentedButtonDefaults.colors(
            activeContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            activeContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            inactiveContainerColor = wallHubStyle().surfaces.control,
            inactiveContentColor = MaterialTheme.colorScheme.onSurface,
        )
    SingleChoiceSegmentedButtonRow {
        SegmentedButton(
            selected = selected == HomeViewMode.GRID,
            onClick = { onViewModeSelected(HomeViewMode.GRID) },
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            modifier = Modifier.size(40.dp),
            contentPadding = PaddingValues(0.dp),
            border = borderless,
            colors = toggleColors,
            icon = {},
            label = {
                Icon(
                    imageVector = Icons.Outlined.GridView,
                    contentDescription = gridContentDescription,
                    modifier = Modifier.size(20.dp),
                )
            },
        )
        SegmentedButton(
            selected = selected == HomeViewMode.LIST,
            onClick = { onViewModeSelected(HomeViewMode.LIST) },
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            modifier = Modifier.size(40.dp),
            contentPadding = PaddingValues(0.dp),
            border = borderless,
            colors = toggleColors,
            icon = {},
            label = {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ViewList,
                    contentDescription = listContentDescription,
                    modifier = Modifier.size(20.dp),
                )
            },
        )
    }
}