package com.wallhub.android.feature.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.wallhub.android.R
import com.wallhub.android.core.designsystem.localizedTitle
import com.wallhub.android.core.format.formatByteSize
import com.wallhub.android.core.format.formatCompactCount
import com.wallhub.android.core.model.SubscriptionState
import com.wallhub.android.core.model.WorkshopSummary
import kotlinx.coroutines.launch

/**
 * Material 3 replacement for the former absolute-geometry long-press card morph.
 * The sheet owns presentation, motion, scrim and dismiss behavior.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeCardQuickSheet(
    content: HomeCardHostContent,
    itemId: Long,
    onDismiss: () -> Unit,
) {
    val item = content.items.firstOrNull { it.id == itemId } ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val dismissSheet: () -> Unit = {
        scope.launch {
            runCatching { sheetState.hide() }
            onDismiss()
        }
    }
    ModalBottomSheet(
        onDismissRequest = dismissSheet,
        sheetState = sheetState,
    ) {
        HomeCardQuickSheetContent(
            item = item,
            content = content,
            onDismiss = dismissSheet,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun HomeCardQuickSheetContent(
    item: WorkshopSummary,
    content: HomeCardHostContent,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val subscribed = item.subscriptionState == SubscriptionState.SUBSCRIBED
    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),


    ) {
        val coverSize = minOf(maxWidth * 0.48f, maxHeight * 0.26f, 240.dp)
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight),
            contentPadding = PaddingValues(start = 24.dp, top = 2.dp, end = 24.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = homeWorkshopCoverRequest(context, item.previewUrl.orEmpty(), content.coverSizePx),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .size(coverSize)
                                .clip(RoundedCornerShape(24.dp)),
                    )
                }
            }
            item {
                Text(
                    text = item.localizedTitle(),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            item {
                Text(
                    text = stringResource(R.string.home_author_prefixed, item.author),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier =
                        Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable {
                                if (item.author.isNotBlank()) content.onSearchAuthor(item.author)
                            },
                )
            }
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HomeQuickStat(
                        icon = { Icon(Icons.Outlined.PeopleOutline, null, Modifier.size(18.dp)) },
                        value = item.subscriptions?.let(::formatCompactCount) ?: "—",
                    )
                    HomeQuickStat(
                        icon = { Icon(Icons.Outlined.StarBorder, null, Modifier.size(18.dp)) },
                        value = item.favorites?.let(::formatCompactCount) ?: "—",
                    )
                    HomeQuickStat(
                        icon = null,
                        value = item.fileSizeBytes?.let(::formatByteSize) ?: "—",
                    )
                }
            }
            item { HorizontalDivider() }
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.home_project_id),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = item.id.toString(),
                        style = MaterialTheme.typography.bodySmall,
                        modifier =
                            Modifier
                                .clip(MaterialTheme.shapes.small)
                                .clickable {
                                    content.onCopyText(item.id.toString(), R.string.home_project_id_copied)
                                },
                    )
                }
            }
            item {
                OutlinedButton(
                    onClick = {
                        content.onOpenSteam(item.id)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Outlined.OpenInNew, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.home_open_workshop))
                }
            }
            item {
                Button(
                    // The sheet stays open so the state change plays its transition; the ViewModel already
                    // ignores duplicate mutations for the same item while a request is in flight.
                    onClick = { content.onSetSubscribed(item, !subscribed) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    AnimatedContent(
                        targetState = subscribed,
                        transitionSpec = {
                            (fadeIn(tween(180)) + slideInVertically { height -> height / 3 }) togetherWith
                                (fadeOut(tween(120)) + slideOutVertically { height -> -height / 3 })
                        },
                        label = "HomeCardSubscribeState",
                    ) { isSubscribed ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (isSubscribed) Icons.Outlined.Check else Icons.Outlined.Notifications,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                stringResource(
                                    if (isSubscribed) R.string.home_subscribed else R.string.home_subscribe,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeQuickStat(
    icon: (@Composable () -> Unit)?,
    value: String,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.invoke()
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
