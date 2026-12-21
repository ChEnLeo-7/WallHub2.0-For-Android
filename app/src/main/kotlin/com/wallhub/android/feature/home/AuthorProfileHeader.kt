package com.wallhub.android.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import com.wallhub.android.core.designsystem.LocalWallHubCoverFadeEnabled
import com.wallhub.android.core.designsystem.WallHubCoverImage
import com.wallhub.android.core.designsystem.WallHubEntranceEasing
import com.wallhub.android.core.designsystem.WALLHUB_ENTRANCE_FADE_MILLIS
import com.wallhub.android.R
import com.wallhub.android.core.designsystem.WallHubSpacing
import com.wallhub.android.core.designsystem.WallHubTab
import com.wallhub.android.core.designsystem.WallHubTabBar
import com.wallhub.android.core.format.formatCompactCount
import com.wallhub.android.core.model.AuthorFavoritesStatus
import com.wallhub.android.core.model.AuthorFollowersStatus
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.SubscriptionState
import com.wallhub.android.core.model.WorkshopType

/**
 * 作者专属页头部：头像、昵称、关注者／制作／收藏三项统计与制作／收藏页签。
 * 取不到的数据（私密、暂不可用、非公开）显示明确说明，而非未知错误。
 */
@Composable
internal fun AuthorProfileHeader(
    state: HomeUiState,
    tab: HomeAuthorTab,
    onTabChange: (HomeAuthorTab) -> Unit,
    onBack: (() -> Unit)?,
    createdCount: Int? = null,
    favoritesCount: Int? = null,
    modifier: Modifier = Modifier,
) {
    val firstItem = state.items.firstOrNull()
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (onBack != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.home_back),
                    )
                }
            }
        }
        WallHubCoverImage(
            model = state.authorAvatarUrl ?: firstItem?.authorAvatarUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier =
                Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(width = 3.dp, color = MaterialTheme.colorScheme.primary, shape = CircleShape),
        )
        Spacer(Modifier.height(WallHubSpacing.sm))
        val headerFadeEnabled = LocalWallHubCoverFadeEnabled.current
        val nameText =
            state.authorName
                ?: state.authorDisplayNames[firstItem?.id]
                ?: firstItem?.author.orEmpty()
        var nameRevealed by remember(nameText) { mutableStateOf(!headerFadeEnabled) }
        LaunchedEffect(nameText) { if (nameText.isNotEmpty()) nameRevealed = true }
        val nameAlpha by
            animateFloatAsState(
                targetValue = if (nameRevealed) 1f else 0f,
                animationSpec =
                    tween(durationMillis = WALLHUB_ENTRANCE_FADE_MILLIS, easing = WallHubEntranceEasing),
                label = "AuthorNameFade",
            )
        Text(
            text = nameText,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .padding(horizontal = WallHubSpacing.md)
                    .graphicsLayer { alpha = nameAlpha },
        )
        Spacer(Modifier.height(WallHubSpacing.xs))
        // 被限流时整块隐藏关注者信息：限流窗口内既无新鲜值也无缓存值，展示占位或文案反而噪音。
        if (state.authorFollowersStatus != AuthorFollowersStatus.RATE_LIMITED) {
            // Opacity applies to the real count only: label and status text stay visible for every
            // state, and the count fades in once when it first becomes available (0 included).
            val followersCountAvailable =
                state.authorFollowersStatus == AuthorFollowersStatus.AVAILABLE &&
                    state.authorFollowers != null
            var followersRevealed by remember(state.creatorId) {
                mutableStateOf(!headerFadeEnabled)
            }
            LaunchedEffect(followersCountAvailable) {
                if (followersCountAvailable) followersRevealed = true
            }
            val countAlpha by
                animateFloatAsState(
                    targetValue = if (followersRevealed) 1f else 0f,
                    animationSpec =
                        tween(durationMillis = WALLHUB_ENTRANCE_FADE_MILLIS, easing = WallHubEntranceEasing),
                    label = "AuthorFollowersFade",
                )
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                AuthorStat(
                    value = authorFollowersValue(state),
                    label = stringResource(R.string.home_author_followers),
                    valueAlpha = if (followersCountAvailable) countAlpha else 1f,
                )
            }
        }
        Spacer(Modifier.height(WallHubSpacing.sm))
        WallHubTabBar(
            selectedTabIndex = tab.ordinal,
            modifier = Modifier.fillMaxWidth(),
        ) {
            WallHubTab(
                selected = tab == HomeAuthorTab.CREATED,
                text = tabLabel(stringResource(R.string.home_author_tab_created), createdCount),
                onClick = { onTabChange(HomeAuthorTab.CREATED) },
            )
            WallHubTab(
                selected = tab == HomeAuthorTab.FAVORITES,
                text = tabLabel(stringResource(R.string.home_author_tab_favorites), favoritesCount),
                onClick = { onTabChange(HomeAuthorTab.FAVORITES) },
            )
        }
    }
}

/** 与壁纸详情页一致的页签计数写法：标签后附括号数量。 */
@Composable
private fun tabLabel(
    label: String,
    count: Int?,
): String = if (count != null) "$label ($count)" else label

@Composable
private fun authorFollowersValue(state: HomeUiState): String =
    when (state.authorFollowersStatus) {
        AuthorFollowersStatus.AVAILABLE ->
            state.authorFollowers?.let(::formatCompactCount) ?: stringResource(R.string.home_author_followers_unavailable)
        AuthorFollowersStatus.PRIVATE -> stringResource(R.string.home_author_followers_private)
        AuthorFollowersStatus.RATE_LIMITED -> stringResource(R.string.home_author_followers_rate_limited)
        AuthorFollowersStatus.UNAVAILABLE -> stringResource(R.string.home_author_followers_unavailable)
        AuthorFollowersStatus.LOADING -> "…"
    }

@Composable
private fun AuthorStat(
    value: String,
    label: String,
    valueAlpha: Float = 1f,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer { alpha = valueAlpha },
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

/**
 * 收藏页签内容：未登录显示需要登录的明确提示；登录态显示收藏网格；
 * 空/失败分别显示明确文案，而非未知错误。
 */
@Composable
internal fun AuthorFavoritesContent(
    state: HomeUiState,
    onAction: (HomeAction) -> Unit,
    coverSizePx: Int,
    modifier: Modifier = Modifier,
) {
    when (state.authorFavoritesStatus) {
        AuthorFavoritesStatus.LOADED ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(160.dp),
                modifier = modifier.fillMaxSize(),
                contentPadding = PaddingValues(WallHubSpacing.md),
                horizontalArrangement = Arrangement.spacedBy(WallHubSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(WallHubSpacing.sm),
            ) {
                items(state.authorFavorites, key = { it.id }) { item ->
                    HomeWorkshopCard(
                        item = item,
                        action = state.cardAction,
                        coverSizePx = coverSizePx,
                        onClick = { onAction(HomeAction.OpenDetail(item.id)) },
                        onLongPress = {},
                        onPrimaryAction = {
                            when (state.cardAction) {
                                HomeCardAction.DOWNLOAD -> onAction(HomeAction.RequestDownload(item))
                                HomeCardAction.PLAY_VIDEO ->
                                    if (item.type == WorkshopType.VIDEO) {
                                        onAction(HomeAction.OpenDetail(item.id))
                                    } else {
                                        onAction(HomeAction.RequestDownload(item))
                                    }
                                HomeCardAction.OPEN_STEAM -> onAction(HomeAction.OpenSteam(item.id))
                                HomeCardAction.SUBSCRIBE ->
                                    onAction(
                                        HomeAction.SetSubscribed(
                                            item,
                                            item.subscriptionState != SubscriptionState.SUBSCRIBED,
                                        ),
                                    )
                            }
                        },
                    )
                }
            }
        AuthorFavoritesStatus.NEED_LOGIN ->
            AuthorFavoritesNotice(
                message = R.string.home_author_login_required_to_view,
                modifier = modifier,
            )
        AuthorFavoritesStatus.EMPTY ->
            AuthorFavoritesNotice(
                message = R.string.home_author_favorites_empty,
                modifier = modifier,
            )
        AuthorFavoritesStatus.FAILED ->
            AuthorFavoritesNotice(
                message = R.string.home_author_favorites_unavailable,
                modifier = modifier,
            )
        AuthorFavoritesStatus.LOADING,
        AuthorFavoritesStatus.IDLE,
        -> Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

@Composable
private fun AuthorFavoritesNotice(
    message: Int,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(WallHubSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null,
            modifier = Modifier.size(40.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(WallHubSpacing.sm))
        Text(
            text = stringResource(message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}