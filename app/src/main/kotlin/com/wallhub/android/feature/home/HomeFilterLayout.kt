package com.wallhub.android.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Reserve enough width for at least a useful pair of result cards beside the filter pane. */
internal fun homeDockedFilterWidth(availableWidth: Dp): Dp? {
    if (availableWidth < 960.dp) return null
    val pane = (availableWidth * 0.29f).coerceIn(320.dp, 360.dp)
    return pane.takeIf { availableWidth - it >= 600.dp }
}

/** Pixel arithmetic is shared with the actual measure policy; a remainder never creates a new row. */
internal fun filterOptionColumnCount(widthPx: Int, gapPx: Int, minimumWidthPx: Int): Int =
    if ((widthPx - gapPx).coerceAtLeast(0) / 2 >= minimumWidthPx) 2 else 1

@Composable
internal fun FilterOptionGrid(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val gap = with(density) { 8.dp.roundToPx() }
    val minimum = with(density) { (128.dp * fontScale.coerceAtLeast(1f)).roundToPx() }
    Layout(content = content, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        val width = constraints.maxWidth
        val columns = filterOptionColumnCount(width, gap, minimum)
        val cellWidth = (width - gap * (columns - 1)).coerceAtLeast(0) / columns
        val placeables = measurables.map { it.measure(Constraints.fixedWidth(cellWidth)) }
        val rows = placeables.chunked(columns)
        val heights = rows.map { row -> row.maxOf { it.height } }
        val height = heights.sum() + gap * (rows.size - 1).coerceAtLeast(0)
        layout(width, constraints.constrainHeight(height)) {
            var y = 0
            rows.forEachIndexed { index, row ->
                row.forEachIndexed { column, placeable -> placeable.placeRelative(column * (cellWidth + gap), y) }
                y += heights[index] + gap
            }
        }
    }
}

@Composable
internal fun HomeAdaptiveFilterLayout(
    open: Boolean,
    drawerState: DrawerState,
    onDockedChanged: (Boolean) -> Unit,
    onModalActiveChanged: (Boolean) -> Unit,
    filterContent: @Composable (Modifier) -> Unit,
    content: @Composable () -> Unit,
) {
    val currentFilter = androidx.compose.runtime.rememberUpdatedState(filterContent)
    val currentContent = androidx.compose.runtime.rememberUpdatedState(content)
    val movableContent = androidx.compose.runtime.remember {
        androidx.compose.runtime.movableContentOf { currentContent.value() }
    }
    val movableFilter = androidx.compose.runtime.remember {
        androidx.compose.runtime.movableContentOf<Modifier> { modifier -> currentFilter.value(modifier) }
    }
    BoxWithConstraints {
        val paneWidth = homeDockedFilterWidth(maxWidth)
        val docked = paneWidth != null
        androidx.compose.runtime.SideEffect { onDockedChanged(docked) }
        val modalActive = !docked && (open || drawerState.currentValue == DrawerValue.Open || drawerState.targetValue == DrawerValue.Open)
        androidx.compose.runtime.SideEffect { onModalActiveChanged(modalActive) }
        androidx.compose.runtime.LaunchedEffect(open, docked) {
            if (!docked) {
                if (open) drawerState.open() else drawerState.close()
            }
        }
        if (docked) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                // The docked pane used to appear and disappear through a plain `if (open)`, which read
                // as a hard cut between two layouts. Expanding it horizontally with the theme's motion
                // scheme lets the result grid reflow frame by frame, and the paired fade keeps the pane
                // edge from sliding in against the background.
                AnimatedVisibility(
                    visible = open,
                    enter =
                        expandHorizontally(
                            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                        ) + fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                    exit =
                        shrinkHorizontally(
                            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                        ) + fadeOut(MaterialTheme.motionScheme.defaultEffectsSpec()),
                ) {
                    movableFilter(Modifier.width(requireNotNull(paneWidth)).fillMaxHeight())
                }
                Box(Modifier.weight(1f)) { movableContent() }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = open,
                drawerContent = { movableFilter(Modifier) },
                content = movableContent,
            )
        }
    }
}
