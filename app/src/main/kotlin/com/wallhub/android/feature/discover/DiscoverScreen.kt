@file:Suppress("ktlint:standard:function-naming")

package com.wallhub.android.feature.discover

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.carousel.CarouselDefaults
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpOffset
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.compose.LocalImageLoader
import kotlinx.coroutines.launch
import com.wallhub.android.NAVIGATION_EASING
import com.wallhub.android.R
import com.wallhub.android.core.designsystem.LocalWallHubOverlayBottomClearance
import com.wallhub.android.core.designsystem.WallHubColorTokens
import com.wallhub.android.core.designsystem.WallHubDropdownMenu
import com.wallhub.android.core.designsystem.WallHubDropdownMenuItem
import com.wallhub.android.core.designsystem.WallHubEmptyState

import com.wallhub.android.core.designsystem.WallHubPageScaffold
import com.wallhub.android.core.designsystem.WallHubSizeTokens
import com.wallhub.android.core.designsystem.WallHubSpacing
import com.wallhub.android.core.designsystem.localizedAuthor
import com.wallhub.android.core.designsystem.localizedTitle
import com.wallhub.android.core.designsystem.wallHubStyle
import com.wallhub.android.core.model.DiscoverRailFeedback

import com.wallhub.android.feature.discover.model.DiscoverMetadataSource
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private enum class DiscoverPresentation {
    Loading,
    Error,
    Content,
}

/** Pure top-of-feed decision for the top-level Discover tap interaction. */
internal fun discoverInteractionAtTop(
    firstVisibleItemIndex: Int,
    firstVisibleItemOffset: Int,
): Boolean = firstVisibleItemIndex == 0 && firstVisibleItemOffset == 0

@Composable
fun DiscoverRoute(
    onOpenDetail: (Long) -> Unit,
    onOpenRail: (DiscoverRailSpec, String?) -> Unit = { _, _ -> },
    onOpenFollowing: () -> Unit = {},
    onOpenFriendFavorites: () -> Unit = {},
    discoverInteractionRequest: Int = 0,
    scrollTopRequest: Int = 0,
    viewModel: DiscoverViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    DisposableEffect(viewModel) {
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }
    // Top-level Discover tap semantics: off-top only glides the feed back to item 0 without
    // touching data; a tap landing on an already-committed top triggers the manual refresh
    // (the VM coalesces repeated in-flight taps). Back-stack restores use scrollTopRequest.
    LaunchedEffect(discoverInteractionRequest, viewModel) {
        if (discoverInteractionRequest > 0 && viewModel.consumeRefreshRequest(discoverInteractionRequest)) {
            if (discoverInteractionAtTop(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)) {
                // Manual refresh: official bare-GET semantics, no ETag negotiation.
                viewModel.manualRefresh()
            } else {
                listState.animateScrollToItem(0)
            }
        }
    }
    LaunchedEffect(scrollTopRequest) {
        if (scrollTopRequest > 0) {
            listState.scrollToItem(0)
        }
    }
    LaunchedEffect(listState, state.rails.size, state.isLoading, state.hasMore) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .map { it >= (listState.layoutInfo.totalItemsCount - 2).coerceAtLeast(0) }
            .distinctUntilChanged()
            .collect { nearEnd -> if (nearEnd && state.hasMore) viewModel.loadMore() }
    }
    // Viewport-driven dispatch: the set of rail ids actually intersecting the viewport is
    // derived from layoutInfo keys, so partial visibility, scroll offsets, notice headers
    // and empty rails cannot shift indices; the last visible row index only breaks distance
    // ties for pending specs that are not committed yet.
    LaunchedEffect(listState, viewModel) {
        snapshotFlow {
            val railIds = state.rails.mapTo(linkedSetOf()) { it.spec.id }
            val visibleIds =
                listState.layoutInfo.visibleItemsInfo
                    .mapNotNull { info -> (info.key as? String)?.takeIf { it in railIds } }
                    .toSet()
            visibleIds to (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0)
        }.distinctUntilChanged()
            .collect { (visibleIds, anchorIndex) -> viewModel.setViewport(visibleIds, anchorIndex) }
    }
    WallHubPageScaffold(
        title = "",
        titleContent = {
            DiscoverContentMenu(onOpenFollowing, onOpenFriendFavorites)
        },
    ) { padding ->
        // Full-page skeleton only while no rail specs exist yet; once specs commit, the
        // same LazyColumn renders per-rail skeletons with stable keys so the scroll range
        // and row positions never swap layouts mid-load.
        val presentation =
            when {
                state.rails.isEmpty() && state.isLoading -> DiscoverPresentation.Loading
                state.rails.isEmpty() && state.error != null -> DiscoverPresentation.Error
                else -> DiscoverPresentation.Content
            }
        Crossfade(
            targetState = presentation,
            animationSpec = tween(durationMillis = 220, easing = NAVIGATION_EASING),
            modifier = Modifier.fillMaxSize(),
            label = "DiscoverPresentation",
        ) { targetPresentation ->
            when (targetPresentation) {
                DiscoverPresentation.Loading -> DiscoverFirstScreenSkeleton(padding)
                DiscoverPresentation.Error -> DiscoverFullPageError(padding) { viewModel.refresh(freshNetwork = true) }
                DiscoverPresentation.Content ->
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().widthIn(max = WallHubSizeTokens.readableContentMaxWidth),
                        contentPadding =
                            PaddingValues(
                                bottom = LocalWallHubOverlayBottomClearance.current + WallHubSpacing.md,
                            ),
                        verticalArrangement = Arrangement.spacedBy(WallHubSpacing.lg),
                    ) {
                    if (state.partialMissingCount > 0) {
                        item(key = "discover-cm-partial-notice") {
                            Text(
                                stringResource(R.string.discover_cm_partial_results, state.partialMissingCount),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                    }
                    if (state.metadataSource == DiscoverMetadataSource.GENERIC_FALLBACK) {
                        item(key = "discover-fallback-notice") {
                            Text(
                                stringResource(R.string.discover_static_fallback),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                    }
                    items(state.rails, key = { it.spec.id }) { rail ->
                        DiscoverRail(
                            rail = rail,
                            feedback = state.feedback[rail.spec.feedbackKey],
                            onOpenDetail = onOpenDetail,
                            onOpenRail = onOpenRail,
                            onRetry = { viewModel.retryRail(rail.spec.id) },
                            onLike = { viewModel.toggleLike(rail.spec.feedbackKey) },
                            onDislike = { viewModel.toggleDislike(rail.spec.feedbackKey) },
                            onFavorite = { title -> viewModel.toggleFavorite(rail, title) },
                        )
                    }
                    item {
                        Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
                            when {
                                // Full skeleton keeps every manifest row queued; the spinner
                                // only reflects in-flight loads so the bottom sentinel stays
                                // reachable for the once-per-arrival batch regeneration.
                                state.rails.any { it.loadState == DiscoverRailLoadState.LOADING } -> CircularProgressIndicator()
                                state.hasMore ->
                                    IconButton(onClick = viewModel::loadMore) {
                                        Icon(Icons.Outlined.Refresh, stringResource(R.string.discover_load_more))
                                    }
                            }
                        }
                    }
                }
            }
        }
    }
}
}

/** Discover-only first-screen skeleton shown while no rail specs exist yet: three themed
 *  carousel skeleton rows with header placeholders, identical readable width, spacing and
 *  frame geometry to the real list, so the 220ms presentation crossfade lands on the same
 *  layout without top/bottom jumps. The shared page-loading component is untouched. */
@Composable
private fun DiscoverFirstScreenSkeleton(padding: PaddingValues) {
    val loadingDescription = stringResource(R.string.home_loading)
    // Same centering and readable-width constraint as the real content list so the
    // presentation crossfade lands on identical geometry.
    Box(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = WallHubSizeTokens.readableContentMaxWidth)
                .semantics { contentDescription = loadingDescription },
            verticalArrangement = Arrangement.spacedBy(WallHubSpacing.lg),
        ) {
            repeat(3) {
                Column(Modifier.fillMaxWidth()) {
                    DiscoverRailHeaderSkeleton()
                    DiscoverRailSkeleton(cardWidth = DISCOVER_RAIL_CARD_WIDTH, frameHeight = DISCOVER_RAIL_HEIGHT)
                    // Reserve the same action-row height the real loading rail keeps, so rows
                    // 2 and 3 do not shift down when specs arrive and actions fade in.
                    Spacer(Modifier.fillMaxWidth().height(DISCOVER_RAIL_ACTIONS_HEIGHT))
                }
            }
        }
    }
}

/** Pure skeleton title line: identical padding and exact titleLarge row height as the real
 *  header (an invisible space glyph reserves the metric, including accessibility font
 *  scales), no text and no fake business model; a shimmer bar overlays the line box. */
@Composable
private fun DiscoverRailHeaderSkeleton() {
    val shimmerTransition = rememberInfiniteTransition(label = "discover-header-shimmer")
    val shimmerAlpha by
        shimmerTransition.animateFloat(
            initialValue = 0.65f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(animation = tween(durationMillis = 950), repeatMode = RepeatMode.Reverse),
            label = "discover-header-shimmer-alpha",
        )
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Width lives on the parent box so the shimmer bar is a real 140dp rectangle;
        // the transparent space glyph only reserves the exact titleLarge line height.
        Box(
            Modifier
                .width(140.dp)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = shimmerAlpha)),
        ) {
            Text(text = " ", style = MaterialTheme.typography.titleLarge, color = Color.Transparent)
        }
    }
}

@Composable
private fun DiscoverFullPageError(
    padding: PaddingValues,
    onRetry: () -> Unit,
) {
    WallHubEmptyState(
        icon = Icons.Outlined.ErrorOutline,
        title = stringResource(R.string.discover_load_failed),
        actionLabel = stringResource(R.string.discover_retry),
        onAction = onRetry,
        modifier = Modifier.fillMaxSize().padding(padding),
    )
}

@Composable
private fun DiscoverRail(
    rail: DiscoverRailState,
    feedback: DiscoverRailFeedback?,
    onOpenDetail: (Long) -> Unit,
    onOpenRail: (DiscoverRailSpec, String?) -> Unit,
    onRetry: () -> Unit,
    onLike: () -> Unit,
    onDislike: () -> Unit,
    onFavorite: (String) -> Unit,
) {
    // A rail with resolved featured slots but not yet committed items must still show its
    // carousel instead of the empty-state text; both sources count as content.
    val hasContent = rail.items.isNotEmpty() || rail.featuredItems.isNotEmpty()
    val showSkeleton = rail.loadState == DiscoverRailLoadState.QUEUED || rail.loadState == DiscoverRailLoadState.LOADING
    // Stable spec-level geometry: focus showcase specs carry children from assembly time,
    // so the frame size never changes when featured slots resolve mid-load. The carousel
    // branch itself stays featuredItems-driven; the frame height is passed down so the
    // loaded carousel always fills the exact same box the skeleton occupied.
    val frameHeight = discoverRailFrameHeight(rail.spec)
    val cardWidth = discoverRailCardWidth(rail.spec)
    Column(Modifier.fillMaxWidth()) {
        DiscoverRailHeader(rail)
        if (hasContent || showSkeleton) {
            // Fixed-height frame keeps the rail slot stable while data arrives; the
            // crossfade eases the skeleton out and the real carousel in, so loaded rows
            // never hard-cut below their placeholder.
            Box(Modifier.fillMaxWidth().height(frameHeight)) {
                Crossfade(targetState = hasContent, animationSpec = tween(durationMillis = 320), label = "discover-rail-crossfade") { loaded ->
                    if (loaded) {
                        if (rail.featuredItems.isNotEmpty()) {
                            DiscoverFeaturedCarouselRail(rail, onOpenRail, frameHeight)
                        } else {
                            DiscoverCarouselRail(rail, onOpenDetail, frameHeight)
                        }
                    } else {
                        DiscoverRailSkeleton(cardWidth = cardWidth, frameHeight = frameHeight)
                    }
                }
            }
            if (rail.loadState == DiscoverRailLoadState.FAILED_RETRYABLE || rail.loadState == DiscoverRailLoadState.FAILED_FINAL) {
                IconButton(onClick = onRetry, modifier = Modifier.align(Alignment.End).padding(end = 16.dp)) {
                    Icon(Icons.Outlined.Refresh, stringResource(R.string.discover_retry_rail))
                }
            }
        } else {
            when (rail.loadState) {
                DiscoverRailLoadState.READY,
                DiscoverRailLoadState.EMPTY,
                -> Text(
                    stringResource(R.string.discover_rail_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                )
                DiscoverRailLoadState.FAILED_RETRYABLE,
                DiscoverRailLoadState.FAILED_FINAL,
                -> Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.discover_rail_load_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onRetry) {
                        Icon(Icons.Outlined.Refresh, stringResource(R.string.discover_retry_rail))
                    }
                }
                DiscoverRailLoadState.EVICTED -> Unit
                DiscoverRailLoadState.QUEUED,
                DiscoverRailLoadState.LOADING,
                -> Unit
            }
        }
        // The action row reserves a fixed-height slot while the rail is still loading and
        // crossfades into that reserved space when content arrives, so the action bar never
        // inserts as an extra row below loaded cards.
        val actionsVisible = hasContent || rail.loadState == DiscoverRailLoadState.READY
        if (actionsVisible || showSkeleton) {
            Box(Modifier.fillMaxWidth().height(DISCOVER_RAIL_ACTIONS_HEIGHT)) {
                Crossfade(
                    targetState = actionsVisible,
                    animationSpec = tween(durationMillis = 320),
                    label = "discover-rail-actions",
                ) { visible ->
                    if (visible) {
                        DiscoverRailActions(
                            rail = rail,
                            feedback = feedback,
                            onOpenRail = onOpenRail,
                            onLike = onLike,
                            onDislike = onDislike,
                            onFavorite = onFavorite,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Loading placeholder mirroring the real carousel geometry (220.dp cards, 8.dp spacing,
 * 16.dp side padding) inside the fixed rail frame, so the skeleton-to-content crossfade
 * keeps identical horizontal rhythm and height. A restrained alpha pulse on the surface
 * container tone reads as shimmer without demanding attention; the animation only runs
 * while the rail is QUEUED/LOADING.
 */
/** Shared rail geometry: the skeleton frame and the real carousel both consume these so
 *  the loading placeholder and the loaded content occupy identical width and height.
 *  Focus showcase rails (specs carrying children from assembly) use the compact
 *  featured geometry; plain rails use the standard carousel geometry. */
private val DISCOVER_RAIL_CARD_WIDTH = 220.dp
private val DISCOVER_FOCUS_CARD_WIDTH = 190.dp
private val DISCOVER_RAIL_HEIGHT = 236.dp
private val DISCOVER_FOCUS_RAIL_HEIGHT = 210.dp
private val DISCOVER_RAIL_ACTIONS_HEIGHT = 48.dp

/** Stable per-spec frame height, independent of mid-load featured resolution. */
internal fun discoverRailFrameHeight(spec: DiscoverRailSpec): androidx.compose.ui.unit.Dp =
    if (spec.children.isNotEmpty()) DISCOVER_FOCUS_RAIL_HEIGHT else DISCOVER_RAIL_HEIGHT

/** Stable per-spec card width matching the carousel the rail will render. */
internal fun discoverRailCardWidth(spec: DiscoverRailSpec): androidx.compose.ui.unit.Dp =
    if (spec.children.isNotEmpty()) DISCOVER_FOCUS_CARD_WIDTH else DISCOVER_RAIL_CARD_WIDTH

/** Skeleton built on the very same Material3 carousel geometry as the real rail
 *  (same preferred item width, spacing and side padding), so the placeholder and the
 *  loaded cards occupy identical slots. Static placeholders: no user interaction, and
 *  the carousel consumes only horizontal gestures so vertical scrolling is untouched. */
@Composable
private fun DiscoverRailSkeleton(
    cardWidth: androidx.compose.ui.unit.Dp,
    frameHeight: androidx.compose.ui.unit.Dp,
) {
    val style = wallHubStyle()
    val shimmerTransition = rememberInfiniteTransition(label = "discover-rail-shimmer")
    val shimmerAlpha by
        shimmerTransition.animateFloat(
            initialValue = 0.65f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(animation = tween(durationMillis = 950), repeatMode = RepeatMode.Reverse),
            label = "discover-rail-shimmer-alpha",
        )
    val skeletonCarouselState = rememberCarouselState(itemCount = { 3 })
    HorizontalMultiBrowseCarousel(
        state = skeletonCarouselState,
        preferredItemWidth = cardWidth,
        itemSpacing = 8.dp,
        minSmallItemWidth = 56.dp,
        maxSmallItemWidth = 88.dp,
        contentPadding = PaddingValues(horizontal = 16.dp),
        flingBehavior = CarouselDefaults.multiBrowseFlingBehavior(skeletonCarouselState),
        modifier = Modifier.fillMaxWidth().height(frameHeight),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(style.shapes.carousel)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = shimmerAlpha)),
        )
    }
}

@Composable
private fun DiscoverRailHeader(rail: DiscoverRailState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(railTitle(rail), style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun DiscoverRailActions(
    rail: DiscoverRailState,
    feedback: DiscoverRailFeedback?,
    onOpenRail: (DiscoverRailSpec, String?) -> Unit,
    onLike: () -> Unit,
    onDislike: () -> Unit,
    onFavorite: (String) -> Unit,
) {
    val title = railTitle(rail)
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.weight(1f))
        DiscoverTooltipIconButton(stringResource(R.string.discover_like_rail), onLike) {
            Icon(if (feedback?.liked == true) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, null)
        }
        DiscoverTooltipIconButton(stringResource(R.string.discover_dislike_rail), onDislike) {
            Icon(if (feedback?.disliked == true) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown, null)
        }
        DiscoverTooltipIconButton(stringResource(R.string.discover_favorite_rail), { onFavorite(title) }) {
            Icon(if (feedback?.favorited == true) Icons.Filled.Star else Icons.Outlined.StarBorder, null)
        }
        if (rail.spec.children.isEmpty()) {
            DiscoverTooltipIconButton(stringResource(R.string.discover_see_more), { onOpenRail(rail.spec, rail.resolvedTitle) }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, null)
            }
        }
    }
}

/** Pure title-resource routing shared by the home feed; extractable for tests so the
 *  two live rows (focus showcase vs personal published) can be asserted without Compose. */
internal fun discoverRailTitleRes(titleKind: DiscoverTitleKind, hasChildren: Boolean): Int =
    when (titleKind) {
        DiscoverTitleKind.RECENT_APPROVED -> R.string.discover_rail_recent_positive
        DiscoverTitleKind.TRENDING_MONTH -> R.string.discover_rail_trending
        DiscoverTitleKind.TRENDING_YEAR -> R.string.discover_rail_trending_year
        DiscoverTitleKind.MOBILE -> R.string.discover_rail_mobile
        DiscoverTitleKind.AUDIO_RESPONSIVE -> R.string.discover_rail_audio_responsive
        DiscoverTitleKind.GENRE -> R.string.discover_rail_genre
        DiscoverTitleKind.CREATOR -> if (hasChildren) R.string.discover_focus_creators else R.string.discover_rail_creator
        DiscoverTitleKind.COLLECTION -> if (hasChildren) R.string.discover_focus_collections else R.string.discover_rail_collection
        DiscoverTitleKind.KEYWORD -> R.string.discover_rail_keyword
        DiscoverTitleKind.TOP_YEAR -> R.string.discover_top_year
        DiscoverTitleKind.SEASONAL_SPRING -> R.string.discover_seasonal_spring
        DiscoverTitleKind.SEASONAL_SUMMER -> R.string.discover_seasonal_summer
        DiscoverTitleKind.SEASONAL_FALL -> R.string.discover_seasonal_fall
        DiscoverTitleKind.SEASONAL_HALLOWEEN -> R.string.discover_seasonal_halloween
        DiscoverTitleKind.SEASONAL_WINTER -> R.string.discover_seasonal_winter
        DiscoverTitleKind.FRIEND_FAVORITES -> R.string.discover_friend_favorites
        DiscoverTitleKind.FRIEND_CREATED -> R.string.discover_friend_created
    }

/** Title resolution plan the home rail UI uses; split out so unit tests can feed real
 *  DiscoverRailState objects through the same routing without a Compose runtime.
 *  literal wins when present: a plain creator rail with a resolved trustworthy nickname
 *  keeps showing that nickname instead of the generic fallback label. */
internal data class DiscoverRailTitlePlan(
    val resId: Int = 0,
    val args: List<String> = emptyList(),
    val literal: String? = null,
)

internal fun discoverRailTitlePlan(rail: DiscoverRailState): DiscoverRailTitlePlan {
    val hasChildren = rail.spec.children.isNotEmpty()
    val resId = discoverRailTitleRes(rail.spec.titleKind, hasChildren)
    val args =
        when (rail.spec.titleKind) {
            DiscoverTitleKind.GENRE, DiscoverTitleKind.KEYWORD -> listOf(rail.resolvedTitle ?: rail.spec.titleArgument.orEmpty())
            DiscoverTitleKind.TOP_YEAR -> listOf(rail.spec.titleArgument.orEmpty())
            else -> emptyList()
        }
    val literal =
        if (rail.spec.titleKind == DiscoverTitleKind.CREATOR && !hasChildren) {
            rail.resolvedTitle?.takeIf(String::isNotBlank)
        } else {
            null
        }
    return DiscoverRailTitlePlan(resId = resId, args = args, literal = literal)
}

@Composable
private fun railTitle(rail: DiscoverRailState): String {
    val plan = discoverRailTitlePlan(rail)
    plan.literal?.let { return it }
    return if (plan.args.isEmpty()) stringResource(plan.resId) else stringResource(plan.resId, *plan.args.toTypedArray())
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DiscoverCarouselRail(
    rail: DiscoverRailState,
    onOpenDetail: (Long) -> Unit,
    frameHeight: androidx.compose.ui.unit.Dp,
) {
    val carouselState = rememberCarouselState(itemCount = { rail.items.size })
    DiscoverRailCoverPrefetch(rail.items.map { it.previewUrl })
    HorizontalMultiBrowseCarousel(
        state = carouselState,
        preferredItemWidth = DISCOVER_RAIL_CARD_WIDTH,
        itemSpacing = 8.dp,
        minSmallItemWidth = 56.dp,
        maxSmallItemWidth = 88.dp,
        contentPadding = PaddingValues(horizontal = 16.dp),
        flingBehavior = CarouselDefaults.multiBrowseFlingBehavior(carouselState),
        modifier = Modifier.fillMaxWidth().height(frameHeight),
    ) { page ->
        val item = rail.items[page]
        val itemTitle = item.localizedTitle()
        // No raw-id badge: unified gate rejects placeholder markers, bare SteamIDs
        // and "Author <digits>" pseudonyms; legitimate names (including numeric
        // nicknames) render as-is, everything else falls back to the neutral label.
        val itemAuthor =
            if (item.hasTrustworthyAuthorName()) {
                item.localizedAuthor()
            } else {
                stringResource(R.string.detail_unknown)
            }
        val showMetadata = carouselItemDrawInfo.size >= with(LocalDensity.current) { 160.dp.toPx() }
        val style = wallHubStyle()
        Card(
            onClick = { onOpenDetail(item.id) },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            elevation = CardDefaults.cardElevation(defaultElevation = style.elevations.card),
            modifier = Modifier.fillMaxSize().maskClip(style.shapes.carousel),
        ) {
            Box(Modifier.fillMaxSize()) {
                // B9-1: card covers pull the Steam CDN resized bucket instead of the full
                // scene preview, matching the home grid cover shape.
                AsyncImage(
                    com.wallhub.android.feature.home.steamPreviewImageUrl(item.previewUrl.orEmpty(), DISCOVER_CARD_COVER_SIZE_PX),
                    itemTitle,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                if (showMetadata) {
                    Column(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = DISCOVER_CARD_TEXT_SCRIM_ALPHA))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = itemTitle,
                            maxLines = 1,
                            style = MaterialTheme.typography.titleMedium,
                            color = WallHubColorTokens.mediaOverlayContent,
                        )
                        Text(
                            itemAuthor,
                            maxLines = 1,
                            style = MaterialTheme.typography.labelMedium,
                            color = WallHubColorTokens.mediaOverlaySupportingContent,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DiscoverFeaturedCarouselRail(
    rail: DiscoverRailState,
    onOpenRail: (DiscoverRailSpec, String?) -> Unit,
    frameHeight: androidx.compose.ui.unit.Dp,
) {
    val carouselState = rememberCarouselState(itemCount = { rail.featuredItems.size })
    DiscoverRailCoverPrefetch(rail.featuredItems.map { it.cover.previewUrl })
    HorizontalMultiBrowseCarousel(
        state = carouselState,
        preferredItemWidth = DISCOVER_FOCUS_CARD_WIDTH,
        itemSpacing = 8.dp,
        minSmallItemWidth = 56.dp,
        maxSmallItemWidth = 88.dp,
        contentPadding = PaddingValues(horizontal = 16.dp),
        flingBehavior = CarouselDefaults.multiBrowseFlingBehavior(carouselState),
        modifier = Modifier.fillMaxWidth().height(frameHeight),
    ) { page ->
        val featured = rail.featuredItems[page]
        val featuredTitle = featuredTitle(featured)
        val style = wallHubStyle()
        Card(
            onClick = { onOpenRail(featured.spec, featuredTitle) },
            elevation = CardDefaults.cardElevation(defaultElevation = style.elevations.card),
            modifier = Modifier.fillMaxSize().maskClip(style.shapes.carousel),
        ) {
            Box(Modifier.fillMaxSize()) {
                AsyncImage(
                    model = com.wallhub.android.feature.home.steamPreviewImageUrl(featured.cover.previewUrl.orEmpty(), DISCOVER_CARD_COVER_SIZE_PX),
                    contentDescription = featuredTitle,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                Row(
                    modifier =
                        Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = DISCOVER_CARD_TEXT_SCRIM_ALPHA))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (featured.spec.category == DiscoverCategory.CREATOR) {
                        if (!featured.cover.authorAvatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = featured.cover.authorAvatarUrl,
                                contentDescription = featuredTitle,
                                modifier = Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Group,
                                contentDescription = null,
                                tint = WallHubColorTokens.mediaOverlayContent,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    }
                    Text(
                        text = featuredTitle,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall,
                        color = WallHubColorTokens.mediaOverlayContent,
                    )
                }
            }
        }
    }
}

@Composable
private fun featuredTitle(featured: DiscoverFeaturedItem): String =
    when (featured.spec.titleKind) {
        DiscoverTitleKind.TOP_YEAR -> stringResource(R.string.discover_top_year, featured.spec.titleArgument.orEmpty())
        DiscoverTitleKind.SEASONAL_SPRING -> stringResource(R.string.discover_seasonal_spring)
        DiscoverTitleKind.SEASONAL_SUMMER -> stringResource(R.string.discover_seasonal_summer)
        DiscoverTitleKind.SEASONAL_FALL -> stringResource(R.string.discover_seasonal_fall)
        DiscoverTitleKind.SEASONAL_HALLOWEEN -> stringResource(R.string.discover_seasonal_halloween)
        DiscoverTitleKind.SEASONAL_WINTER -> stringResource(R.string.discover_seasonal_winter)
        else -> featured.title ?: stringResource(R.string.detail_unknown)
    }

@Composable
private fun DiscoverContentMenu(
    onOpenFollowing: () -> Unit,
    onOpenFriendFavorites: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val triggerColor by animateColorAsState(
        targetValue =
            if (expanded) {
                val style = wallHubStyle()
                if (style.capabilities.bettboxSurfaces) {
                    style.navigation.selectedContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                }
            } else {
                wallHubStyle().surfaces.control
            },
        animationSpec = tween(DISCOVER_MENU_MOTION_MS),
        label = "DiscoverContentMenuColor",
    )
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(DISCOVER_MENU_MOTION_MS),
        label = "DiscoverContentMenuArrow",
    )
    Box {
        Surface(
            onClick = { expanded = !expanded },
            shape = MaterialTheme.shapes.extraLarge,
            color = triggerColor,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Row(
                modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.Bookmarks,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    stringResource(R.string.discover_content_menu),
                    style = MaterialTheme.typography.labelLarge,
                )
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = arrowRotation },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        WallHubDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            offset = DpOffset(0.dp, 8.dp),
        ) {
            WallHubDropdownMenuItem(
                text = { Text(stringResource(R.string.discover_following)) },
                leadingIcon = { DiscoverContentMenuIcon(Icons.Outlined.Bookmarks) },
                onClick = {
                    expanded = false
                    onOpenFollowing()
                },
                modifier = Modifier.padding(horizontal = 8.dp).clip(MaterialTheme.shapes.large),
            )
            WallHubDropdownMenuItem(
                text = { Text(stringResource(R.string.discover_friend_favorites)) },
                leadingIcon = { DiscoverContentMenuIcon(Icons.Outlined.FavoriteBorder) },
                onClick = {
                    expanded = false
                    onOpenFriendFavorites()
                },
                modifier = Modifier.padding(horizontal = 8.dp).clip(MaterialTheme.shapes.large),
            )
        }
    }
}

@Composable
private fun DiscoverContentMenuIcon(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Surface(
        modifier = Modifier.size(32.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverTooltipIconButton(
    label: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick) { icon() }
    }
}

private const val DISCOVER_CARD_TEXT_SCRIM_ALPHA = 0.56f

// B9-1: Steam CDN resized bucket used for discover card covers and prefetch requests.
private const val DISCOVER_CARD_COVER_SIZE_PX = 256

// B9-5: leading cards per rail prefetch budget once rail data arrives.
private const val DISCOVER_COVER_PREFETCH_COUNT = 8

/**
 * B9-5: pull the resized covers of a rail's leading cards as soon as its data arrives, so
 * image fetching overlaps scrolling instead of starting when the card renders.
 */
@Composable
private fun DiscoverRailCoverPrefetch(previewUrls: List<String?>) {
    val context = LocalContext.current.applicationContext
    val imageLoader = LocalImageLoader.current
    LaunchedEffect(previewUrls) {
        val urls =
            previewUrls
                .take(DISCOVER_COVER_PREFETCH_COUNT)
                .mapNotNull { it?.takeIf(String::isNotBlank) }
                .distinct()
        if (urls.isEmpty()) return@LaunchedEffect
        val prefetchStartedAt = System.currentTimeMillis()
        kotlinx.coroutines.coroutineScope {
            urls.forEach { url ->
                launch {
                    runCatching {
                        imageLoader.execute(
                            com.wallhub.android.feature.home.homeWorkshopCoverRequest(
                                context,
                                com.wallhub.android.feature.home.steamPreviewImageUrl(url, DISCOVER_CARD_COVER_SIZE_PX),
                                DISCOVER_CARD_COVER_SIZE_PX,
                            ),
                        )
                    }
                }
            }
        }
        android.util.Log.i(
            "DiscoverPrefetch",
            "rail prefetch count=${urls.size} durMs=${System.currentTimeMillis() - prefetchStartedAt}",
        )
    }
}
private const val DISCOVER_MENU_MOTION_MS = 180
