package com.wallhub.android.feature.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.width
import com.wallhub.android.R
import com.wallhub.android.core.designsystem.WallHubCoverImage
import com.wallhub.android.core.designsystem.WallHubSpacing
import com.wallhub.android.core.designsystem.localizedTitle
import com.wallhub.android.core.designsystem.wallHubCrossfadeMorph
import com.wallhub.android.core.designsystem.wallHubStyle
import com.wallhub.android.core.format.formatByteSize
import com.wallhub.android.core.format.formatCompactCount
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.SubscriptionState
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType

/**
 * The visible home grid card. The Material 3 [Card] owns presentation; the grid item owns tap and
 * long-press gestures so the quick-action [HomeCardQuickSheet] remains the only long-press surface.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HomeWorkshopCard(
    item: WorkshopSummary,
    action: HomeCardAction,
    coverSizePx: Int,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onPrimaryAction: () -> Unit,
    listMode: Boolean = false,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val style = wallHubStyle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by
        animateFloatAsState(
            targetValue = if (pressed) 0.985f else 1f,
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
            label = "HomeCardPressScale",
        )
    val title = item.localizedTitle()
    val subscribed = item.subscriptionState == SubscriptionState.SUBSCRIBED
    // Subscribed reads as an achieved state rather than a call to action: the check icon plus the
    // outlined shell replace the filled bell affordance so the two states differ without reading.
    val subscribedAction = action == HomeCardAction.SUBSCRIBE && subscribed
    val typeLabel = item.type.label()
    val cardModifier =
        modifier
            .fillMaxWidth()
            .then(if (listMode) Modifier.height(96.dp) else Modifier)
            .clip(style.shapes.card)
            .scale(pressScale)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClickLabel = stringResource(R.string.home_view_details),
                onLongClickLabel = stringResource(R.string.home_open_actions_menu),
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                },
            )
    Card(
        modifier = cardModifier,
        shape = style.shapes.card,
        colors = CardDefaults.cardColors(containerColor = style.surfaces.browseCard),
        elevation =
            CardDefaults.cardElevation(
                defaultElevation = style.elevations.card,
                pressedElevation = 2.dp,
            ),
    ) {
        if (listMode) {
            HomeListCardContent(
                item = item,
                action = action,
                typeLabel = typeLabel,
                coverSizePx = coverSizePx,
                onPrimaryAction = onPrimaryAction,
            )
        } else if (compact) {
            HomeCompactGridCardContent(item = item, coverSizePx = coverSizePx)
        } else {
            Box {
            WallHubCoverImage(
                model = homeWorkshopCoverRequest(context, item.previewUrl.orEmpty(), coverSizePx),
                contentDescription = title,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            )
            if (typeLabel != null) {
                Surface(
                    modifier = Modifier.align(Alignment.TopStart).padding(WallHubSpacing.sm),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.type == WorkshopType.VIDEO) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        Text(
                            text = typeLabel,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            HomeSubscribedBadge(
                subscribed = subscribed,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(WallHubSpacing.sm),
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(WallHubSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(WallHubSpacing.xxs),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.author,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            HomeCardStatsRow(item = item)
            HomeCardActionButton(
                action = action,
                subscribedAction = subscribedAction,
                onClick = onPrimaryAction,
                modifier = Modifier.fillMaxWidth().padding(top = WallHubSpacing.xxxs),
            )
        }
        }
    }
}

/**
 * Width below which grid cards render the compact poster variant: only the cover and the
 * subscribed badge, so no title, statistic or action can be truncated, overflow or drop at
 * narrow column counts. Full data stays one tap away in the detail / quick sheet.
 */
internal val HomeCardCompactWidthThreshold = 160.dp

@Composable
private fun HomeCompactGridCardContent(
    item: WorkshopSummary,
    coverSizePx: Int,
) {
    val context = LocalContext.current
    val title = item.localizedTitle()
    val subscribed = item.subscriptionState == SubscriptionState.SUBSCRIBED
    Box {
        WallHubCoverImage(
            model = homeWorkshopCoverRequest(context, item.previewUrl.orEmpty(), coverSizePx),
            contentDescription = title,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
        )
        HomeSubscribedBadge(
            subscribed = subscribed,
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(WallHubSpacing.sm),
        )
    }
}

@Composable
private fun HomeListCardContent(
    item: WorkshopSummary,
    action: HomeCardAction,
    typeLabel: String?,
    coverSizePx: Int,
    onPrimaryAction: () -> Unit,
) {
    val context = LocalContext.current
    val title = item.localizedTitle()
    val subscribed = item.subscriptionState == SubscriptionState.SUBSCRIBED
    val subscribedAction = action == HomeCardAction.SUBSCRIBE && subscribed
    val supportingLine =
        listOfNotNull(
            item.author.takeIf { it.isNotBlank() },
            typeLabel,
        ).joinToString(" · ")
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val showActionLabel = maxWidth >= 480.dp
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                WallHubCoverImage(
                    model = homeWorkshopCoverRequest(context, item.previewUrl.orEmpty(), coverSizePx),
                    contentDescription = title,
                    modifier = Modifier.size(96.dp),
                )
                HomeSubscribedBadge(
                    subscribed = subscribed,
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(WallHubSpacing.sm),
                )
            }
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = supportingLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                HomeCardStatsRow(item = item)
            }
            if (showActionLabel) {
                HomeCardActionButton(
                    action = action,
                    subscribedAction = subscribedAction,
                    onClick = onPrimaryAction,
                    modifier = Modifier.padding(end = 8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                )
            } else {
                HomeCardActionIconButton(
                    action = action,
                    subscribedAction = subscribedAction,
                    onClick = onPrimaryAction,
                    modifier = Modifier.padding(end = 8.dp).size(40.dp),
                )
            }
        }
    }
}

/**
 * The home card's primary action. A subscription card does not swap button components: the shell stays
 * a single [Button] whose container and content tints interpolate, a hairline ring grows in, and only
 * the icon and label cross-fade where they already sit. Endpoints reuse the Material 3 roles the plain
 * buttons use, so the resting states are unchanged and the transition reads as one object becoming
 * another instead of two objects cutting over.
 */
@Composable
private fun HomeCardActionButton(
    action: HomeCardAction,
    subscribedAction: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
) {
    val colorScheme = MaterialTheme.colorScheme
    val bettbox = wallHubStyle().capabilities.bettboxSurfaces
    val containerColor by
        animateColorAsState(
            targetValue =
                if (subscribedAction) {
                    Color.Transparent
                } else if (bettbox) {
                    colorScheme.primary
                } else {
                    colorScheme.secondaryContainer
                },
            animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>(),
            label = "HomeActionContainer",
        )
    val contentColor by
        animateColorAsState(
            targetValue =
                if (subscribedAction) {
                    colorScheme.primary
                } else if (bettbox) {
                    colorScheme.onPrimary
                } else {
                    colorScheme.onSecondaryContainer
                },
            animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>(),
            label = "HomeActionContent",
        )
    val ringWidth by
        animateDpAsState(
            targetValue = if (subscribedAction) WallHubSpacing.hairline else 0.dp,
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Dp>(),
            label = "HomeActionRingWidth",
        )
    val ringColor by
        animateColorAsState(
            targetValue = if (subscribedAction) colorScheme.outline else Color.Transparent,
            animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>(),
            label = "HomeActionRingColor",
        )
    val morph = wallHubCrossfadeMorph()
    Button(
        onClick = onClick,
        modifier = modifier,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = containerColor,
                contentColor = contentColor,
            ),
        border = BorderStroke(ringWidth, ringColor),
        contentPadding = contentPadding,
    ) {
        AnimatedContent(
            targetState = subscribedAction,
            transitionSpec = { morph },
            label = "HomeActionState",
        ) { subscribed ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = action.icon(subscribed),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = action.stateLabel(subscribed),
                    modifier = Modifier.padding(start = WallHubSpacing.xs),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The narrow list row's icon-only action. It morphs on the same language as [HomeCardActionButton] but
 * keeps the plain [IconButton] shell: this Material 3 version exposes no shape token that matches the
 * icon button's own corner radius, so a hand-drawn ring would not line up with it. The container tint,
 * the content tint and the icon still cross-fade, which separates the two states at 40.dp.
 */
@Composable
private fun HomeCardActionIconButton(
    action: HomeCardAction,
    subscribedAction: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val bettbox = wallHubStyle().capabilities.bettboxSurfaces
    val containerColor by
        animateColorAsState(
            targetValue =
                if (subscribedAction) {
                    Color.Transparent
                } else if (bettbox) {
                    colorScheme.primary
                } else {
                    colorScheme.secondaryContainer
                },
            animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>(),
            label = "HomeActionIconContainer",
        )
    val contentColor by
        animateColorAsState(
            targetValue =
                if (subscribedAction) {
                    colorScheme.primary
                } else if (bettbox) {
                    colorScheme.onPrimary
                } else {
                    colorScheme.onSecondaryContainer
                },
            animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>(),
            label = "HomeActionIconContent",
        )
    val morph = wallHubCrossfadeMorph()
    IconButton(
        onClick = onClick,
        modifier = modifier,
        colors =
            IconButtonDefaults.filledTonalIconButtonColors().copy(
                containerColor = containerColor,
                contentColor = contentColor,
            ),
    ) {
        AnimatedContent(
            targetState = subscribedAction,
            transitionSpec = { morph },
            label = "HomeActionIconState",
        ) { subscribed ->
            Icon(
                imageVector = action.icon(subscribed),
                contentDescription = action.stateLabel(subscribed),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * 卡片统计行：按实测宽度动态压缩项间距，尽量让体积后缀（如 MB）完整显示；
 * 间距压到零仍放不下时仅体积项末尾省略，前两项始终完整。
 */
@Composable
internal fun HomeCardStatsRow(
    item: WorkshopSummary,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val targetGapPx = with(density) { WallHubSpacing.sm.toPx() }.toInt()
    val thirdText = item.fileSizeBytes?.let(::formatByteSize) ?: "— MB"
    // 体积文本的自然宽度用零高度隐藏文本测量：若用布局回报宽度，省略态会通过
    // 间距计算形成反馈均衡，把省略号锁死。
    var rowWidthPx by remember { mutableIntStateOf(0) }
    var firstWidthPx by remember { mutableIntStateOf(0) }
    var secondWidthPx by remember { mutableIntStateOf(0) }
    var thirdIntrinsicPx by remember { mutableIntStateOf(0) }
    val measured = firstWidthPx + secondWidthPx + thirdIntrinsicPx
    val gapPx =
        if (rowWidthPx > 0 && measured > 0) {
            ((rowWidthPx - measured) / 2).coerceIn(0, targetGapPx)
        } else {
            targetGapPx
        }
    Box(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.onSizeChanged { rowWidthPx = it.width },
            verticalAlignment = Alignment.CenterVertically,
        ) {
        Box(modifier = Modifier.onSizeChanged { firstWidthPx = it.width }) {
            HomeCardStatistic(
                icon = Icons.Outlined.PeopleOutline,
                value = item.subscriptions?.let(::formatCompactCount) ?: "—",
            )
        }
        Spacer(modifier = Modifier.width((gapPx / density.density).dp))
        Box(modifier = Modifier.onSizeChanged { secondWidthPx = it.width }) {
            HomeCardStatistic(
                icon = Icons.Outlined.FavoriteBorder,
                value = item.favorites?.let(::formatCompactCount) ?: "—",
            )
        }
            Spacer(modifier = Modifier.width((gapPx / density.density).dp))
            Text(
                text = thirdText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = thirdText,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            modifier =
                Modifier
                    .height(0.dp)
                    .onSizeChanged { thirdIntrinsicPx = it.width },
        )
    }
}

@Composable
private fun HomeCardStatistic(
    icon: ImageVector,
    value: String,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/**
 * Text-free "subscribed" marker overlaid on a home card cover. It reuses the same bell the subscribe
 * action uses, so the corner marker and the button read as one subscription signal. The theme-driven
 * container keeps it legible over any artwork. It fades in place with the button morph so the cover
 * and the action settle on the same beat. The description is spoken by accessibility services but
 * never drawn on screen.
 */
@Composable
private fun HomeSubscribedBadge(
    subscribed: Boolean,
    modifier: Modifier = Modifier,
) {
    val fadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    AnimatedVisibility(
        modifier = modifier,
        visible = subscribed,
        enter = fadeIn(fadeSpec),
        exit = fadeOut(fadeSpec),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Icon(
                imageVector = Icons.Outlined.Notifications,
                contentDescription = stringResource(R.string.home_subscribed),
                modifier = Modifier.padding(5.dp).size(14.dp),
            )
        }
    }
}
