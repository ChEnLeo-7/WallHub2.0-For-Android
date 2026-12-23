@file:Suppress("ktlint:standard:function-naming")

package com.wallhub.android

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.wallhub.android.core.designsystem.LocalWallHubOverlayBottomClearance
import com.wallhub.android.core.designsystem.WallHubSizeTokens
import com.wallhub.android.core.designsystem.WallHubWindowLayout
import com.wallhub.android.core.designsystem.floatingNavigationSystemInset
import com.wallhub.android.core.designsystem.wallHubOverlayBottomClearance
import com.wallhub.android.core.designsystem.wallHubStyle
import com.wallhub.android.core.designsystem.wallHubTapHaptic

private val FLOATING_NAVIGATION_SIDE_PADDING = 17.dp
private val FLOATING_NAVIGATION_VERTICAL_PADDING = WallHubSizeTokens.floatingNavigationOuterPadding
private val FLOATING_NAVIGATION_CONTAINER_PADDING = WallHubSizeTokens.floatingNavigationContainerPadding
private val FLOATING_NAVIGATION_ITEM_HORIZONTAL_INSET = 2.dp
private val FLOATING_NAVIGATION_ITEM_HEIGHT = WallHubSizeTokens.floatingNavigationItemHeight
private val FLOATING_NAVIGATION_ICON_SIZE = 22.dp
private val FLOATING_NAVIGATION_ICON_LABEL_SPACE = 2.dp

private data class MovableNavHostParams(
    val modifier: Modifier,
    val navController: NavHostController,
    val homeScrollRequest: Int,
    val homeResetRequest: Int,
    val discoverInteractionRequest: Int,
    val discoverScrollTopRequest: Int,
    val onDiscoverScrollTopRequested: () -> Unit,
    val onHomeContextMenuActiveChanged: (Boolean) -> Unit,
    val onHomeBottomNavigationCollapsedChanged: (Boolean) -> Unit,
    val homeFloatingBottomBarAutoHideActive: Boolean,
    val animateTopLevelTransitions: Boolean,
)

@Composable
internal fun WallHubAdaptiveNavigationLayout(
    windowLayout: WallHubWindowLayout,
    isTopLevelDestination: Boolean,
    currentTopLevelDestination: TopLevelDestination?,
    homeContextMenuActive: Boolean,
    onHomeContextMenuActiveChanged: (Boolean) -> Unit,
    homeBottomNavigationCollapsed: Boolean,
    homeBottomBarAutoHideEnabled: Boolean,
    onHomeBottomNavigationCollapsedChanged: (Boolean) -> Unit,
    onNavigateTo: (TopLevelDestination) -> Unit,
    onHomeReturn: () -> Unit,
    navController: NavHostController,
    homeScrollRequest: Int,
    homeResetRequest: Int,
    onHomeResetRequest: () -> Unit,
    discoverInteractionRequest: Int,
    discoverScrollTopRequest: Int,
    onDiscoverScrollTopRequested: () -> Unit,
    fullscreenPlayback: Boolean,
    onFullscreenPlaybackChanged: (Boolean) -> Unit,
) {
    val navigationStyle = wallHubStyle()
    val showAdaptiveNavigation = shouldShowAdaptiveNavigation(isTopLevelDestination, fullscreenPlayback)
    val destinations = topLevelDestinations(includeDownloads = true)
    val movableHost = remember {
        movableContentOf<MovableNavHostParams> { params ->
            WallHubNavHost(
                modifier = params.modifier,
                navController = params.navController,
                homeScrollRequest = params.homeScrollRequest,
                homeResetRequest = params.homeResetRequest,
                discoverRefreshRequest = params.discoverInteractionRequest,
                discoverScrollTopRequest = params.discoverScrollTopRequest,
                onDiscoverScrollTopRequested = params.onDiscoverScrollTopRequested,
                onHomeContextMenuActiveChanged = params.onHomeContextMenuActiveChanged,
                onHomeBottomNavigationCollapsedChanged = params.onHomeBottomNavigationCollapsedChanged,
                homeFloatingBottomBarAutoHideActive = params.homeFloatingBottomBarAutoHideActive,
                homeFloatingNavigation = {},
                animateTopLevelTransitions = params.animateTopLevelTransitions,
                onFullscreenPlaybackChanged = onFullscreenPlaybackChanged,
            )
        }
    }
    val host: @Composable (Modifier, Boolean, Boolean) -> Unit = { modifier, floating, animate ->
        movableHost(
            MovableNavHostParams(
                modifier,
                navController,
                homeScrollRequest,
                homeResetRequest,
                discoverInteractionRequest,
                discoverScrollTopRequest,
                onDiscoverScrollTopRequested,
                onHomeContextMenuActiveChanged,
                onHomeBottomNavigationCollapsedChanged,
                floating,
                animate,
            ),
        )
    }
    when (windowLayout) {
        WallHubWindowLayout.MEDIUM,
        WallHubWindowLayout.EXPANDED,
        -> {
            if (fullscreenPlayback) {
                host(Modifier.fillMaxSize(), false, false)
            } else {
                Row(modifier = Modifier.fillMaxSize()) {
                    WallHubPadNavigationSidebar(
                    destinations = destinations,
                    currentDestination = currentTopLevelDestination,
                    expanded = true,
                    // A card scene can still be settling while its detail route is on top; on a non top-level
                    // destination the quick sheet cannot be open, so the rail must stay interactive.
                    enabled = !homeContextMenuActive || !isTopLevelDestination,
                    onExpandedChange = {},
                    onNavigateTo = onNavigateTo,
                    onHomeReturn = onHomeReturn,
                    onHomeReset = { onHomeResetRequest() },
                )
                    host(Modifier.weight(1f).fillMaxHeight(), false, true)
                }
            }
        }

        WallHubWindowLayout.COMPACT -> {
            val showNavigation =
                showAdaptiveNavigation && shouldShowFloatingBottomNavigation(
                    isTopLevelDestination = isTopLevelDestination,
                    currentTopLevelDestination = currentTopLevelDestination,
                    autoHideEnabled = homeBottomBarAutoHideEnabled,
                    homeBottomNavigationCollapsed = homeBottomNavigationCollapsed,
                ) && !homeContextMenuActive
            if (navigationStyle.navigation.floating) {
                // The floating surface is an overlay: content keeps the full height so cards scroll
                // behind the pill, and `LocalWallHubOverlayBottomClearance` carries the space the
                // screens must reserve so the last row can clear it.
                val navigationInset = floatingNavigationSystemInset()
                val overlayClearance = wallHubOverlayBottomClearance(navigationInset, showNavigation)
                Box(modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(
                        LocalWallHubOverlayBottomClearance provides overlayClearance,
                    ) {
                        host(
                            Modifier
                                .fillMaxSize()
                                .consumeWindowInsets(WindowInsets.navigationBars),
                            homeBottomBarAutoHideEnabled,
                            true,
                        )
                    }
                    AnimatedVisibility(
                        visible = showNavigation,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        enter =
                            slideInVertically(initialOffsetY = { it }, animationSpec = tween(240)) +
                                fadeIn(animationSpec = tween(160)),
                        exit =
                            slideOutVertically(targetOffsetY = { it }, animationSpec = tween(200)) +
                                fadeOut(animationSpec = tween(120)),
                    ) {
                        WallHubFloatingNavigationBar(
                            destinations = destinations,
                            currentTopLevelDestination = currentTopLevelDestination,
                            onNavigateTo = onNavigateTo,
                            onHomeReturn = onHomeReturn,
                        )
                    }
                }
            } else {
                Scaffold(
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        AnimatedVisibility(
                            visible = showNavigation,
                            enter =
                                slideInVertically(initialOffsetY = { it }, animationSpec = tween(240)) +
                                    fadeIn(animationSpec = tween(160)),
                            exit =
                                slideOutVertically(targetOffsetY = { it }, animationSpec = tween(200)) +
                                    fadeOut(animationSpec = tween(120)),
                        ) {
                            StandardBottomNavigation(
                                destinations = destinations,
                                currentTopLevelDestination = currentTopLevelDestination,
                                onNavigateTo = onNavigateTo,
                                onHomeReturn = onHomeReturn,
                            )
                        }
                    },
                ) { padding ->
                    host(
                        Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
                        homeBottomBarAutoHideEnabled,
                        true,
                    )
                }
            }
        }
    }
}

/**
 * A soft, two-part drop shadow aligned with the Bettbox floating bar: a wide blurred halo plus a
 * tight contact layer, each following a Gaussian falloff so the edge never shows a hard step.
 * Compose's elevation shadow cannot express blur radius or a downward offset, so the floating bar
 * paints its own shadow: stacked translucent rounded rects whose per-layer opacity is solved from
 * the target Gaussian profile. Dark theme triples the strength, mirroring Bettbox's dark-mode
 * multiplier.
 */
private fun Modifier.softFloatingNavigationShadow(
    cornerRadius: Dp,
    isDark: Boolean,
): Modifier =
    drawBehind {
        val strength = if (isDark) 3f else 1f
        drawGaussianDropShadow(
            spread = 24.dp,
            offsetY = 8.dp,
            peakAlpha = 0.08f * strength,
            cornerRadius = cornerRadius,
        )
        drawGaussianDropShadow(
            spread = 3.dp,
            offsetY = 1.dp,
            peakAlpha = 0.04f * strength,
            cornerRadius = cornerRadius,
        )
    }

/** Standard normal CDF via the Abramowitz & Stegun 7.1.26 erf approximation. */
private fun gaussianEdgeFalloff(x: Float): Float {
    val sign = if (x < 0f) -1f else 1f
    val u = kotlin.math.abs(x) * 0.70710678f
    val t = 1f / (1f + 0.3275911f * u)
    val erf =
        1f -
            (((((1.061405429f * t - 1.453152027f) * t + 1.421413741f) * t - 0.284496736f) * t +
                        0.254829592f) *
                        t) *
                kotlin.math.exp(-u * u)
    return (1f + sign * erf) / 2f
}

private fun DrawScope.drawGaussianDropShadow(
    spread: Dp,
    offsetY: Dp,
    peakAlpha: Float,
    cornerRadius: Dp,
) {
    val steps = 16
    val spreadPx = spread.toPx()
    val offsetYPx = offsetY.toPx()
    val radiusPx = cornerRadius.toPx()
    val sigma = spreadPx / 2f
    val band = spreadPx / steps
    var outerTransmittance = 1f
    for (layer in steps downTo 1) {
        val progress = layer / steps.toFloat()
        val d = spreadPx * progress
        val mid = d - band / 2f
        val opacity = peakAlpha * gaussianEdgeFalloff(-mid / sigma)
        val transmittance = 1f - opacity
        val alpha = (1f - transmittance / outerTransmittance).coerceIn(0f, 1f)
        outerTransmittance = transmittance
        drawRoundRect(
            color = Color.Black.copy(alpha = alpha),
            topLeft = Offset(-d, offsetYPx * (1f - progress) - d),
            size = Size(size.width + 2f * d, size.height + 2f * d),
            cornerRadius = CornerRadius(radiusPx + d),
        )
    }
}

/**
 * The floating bottom navigation: an M3 `Surface` pill that holds one selectable slot per
 * destination. The selected destination is a full-height capsule behind its icon and label, so the
 * indicator hugs both instead of the 64x32 icon-only box that `NavigationBarItem` draws. The
 * highlight is one shared capsule that slides between slots with the M3 Expressive spatial motion,
 * and the slots deliberately draw no ripple: a nav destination is a state switch, not an action.
 * The pill carries no border; a soft layered drop shadow separates it from the page.
 */
@Composable
internal fun WallHubFloatingNavigationBar(
    destinations: List<TopLevelDestination>,
    currentTopLevelDestination: TopLevelDestination?,
    onNavigateTo: (TopLevelDestination) -> Unit,
    onHomeReturn: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val style = wallHubStyle()
    val tapHaptic = wallHubTapHaptic()
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(bottom = floatingNavigationSystemInset())
                .padding(
                    horizontal = FLOATING_NAVIGATION_SIDE_PADDING,
                    vertical = FLOATING_NAVIGATION_VERTICAL_PADDING,
                )
                .then(
                    if (style.navigation.floating) {
                        Modifier.softFloatingNavigationShadow(
                            cornerRadius = 30.dp,
                            isDark = style.isDark,
                        )
                    } else {
                        Modifier
                    },
                ),
        shape = style.shapes.navigation,
        color = style.navigation.container,
        shadowElevation = 0.dp,
    ) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(FLOATING_NAVIGATION_CONTAINER_PADDING)
                    .height(FLOATING_NAVIGATION_ITEM_HEIGHT)
                    .selectableGroup(),
        ) {
            val slotWidth = maxWidth / destinations.size
            val selectedIndex = destinations.indexOf(currentTopLevelDestination)
            if (selectedIndex >= 0) {
                val indicatorOffset by
                    animateDpAsState(
                        targetValue = slotWidth * selectedIndex,
                        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Dp>(),
                        label = "floating-navigation-indicator",
                    )
                Box(
                    modifier =
                        Modifier
                            .offset(x = indicatorOffset)
                            .width(slotWidth)
                            .fillMaxHeight()
                            .padding(horizontal = FLOATING_NAVIGATION_ITEM_HORIZONTAL_INSET)
                            .clip(CircleShape)
                            .background(style.selection.container),
                )
            }
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                destinations.forEach { destination ->
                    FloatingNavigationItem(
                        destination = destination,
                        selected = currentTopLevelDestination == destination,
                        onClick = {
                            tapHaptic()
                            // The home item must behave like the standard bar's home item: re-tapping
                            // it while already home returns the feed to the top instead of doing nothing.
                            if (destination == TopLevelDestination.HOME) onHomeReturn() else onNavigateTo(destination)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.FloatingNavigationItem(
    destination: TopLevelDestination,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val style = wallHubStyle()
    // M3 Expressive effects motion: the content tint cross-fades instead of cutting, and the role
    // comes from the style seam so accents and dark mode stay in step.
    val contentColor by
        animateColorAsState(
            targetValue = if (selected) style.selection.content else style.navigation.content,
            animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>(),
            label = "floating-navigation-content",
        )
    Column(
        modifier =
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .selectable(
                    selected = selected,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Tab,
                    onClick = onClick,
                ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = if (selected) destination.selectedIcon else destination.icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(FLOATING_NAVIGATION_ICON_SIZE),
        )
        Spacer(Modifier.height(FLOATING_NAVIGATION_ICON_LABEL_SPACE))
        Text(
            text = stringResource(destination.labelRes),
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StandardBottomNavigation(
    destinations: List<TopLevelDestination>,
    currentTopLevelDestination: TopLevelDestination?,
    onNavigateTo: (TopLevelDestination) -> Unit,
    onHomeReturn: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val style = wallHubStyle()
    NavigationBar(
        modifier = modifier,
        containerColor = style.navigation.container,
        windowInsets = NavigationBarDefaults.windowInsets,
    ) {
        destinations.forEach { destination ->
            val selected = currentTopLevelDestination == destination
            val label = stringResource(destination.labelRes)
            NavigationBarItem(
                selected = selected,
                onClick = {
                    if (destination == TopLevelDestination.HOME) onHomeReturn() else onNavigateTo(destination)
                },
                icon = {
                    Icon(
                        imageVector = if (selected) destination.selectedIcon else destination.icon,
                        contentDescription = label,
                    )
                },
                label = { Text(label) },
                colors =
                    NavigationBarItemDefaults.colors(
                        selectedIconColor = style.navigation.selectedContent,
                        selectedTextColor = style.navigation.selectedContent,
                        indicatorColor = style.navigation.selectedContainer,
                    ),
            )
        }
    }
}

@Composable
internal fun WallHubPadNavigationSidebar(
    destinations: List<TopLevelDestination>,
    currentDestination: TopLevelDestination?,
    expanded: Boolean,
    enabled: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onNavigateTo: (TopLevelDestination) -> Unit,
    onHomeReturn: () -> Unit,
    onHomeReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val navigationStyle = wallHubStyle()
    // 横屏窄高窗口下导航栏可用高度有限：高度不足时依次去掉文字标签与顶部标识，
    // 保证纵向导航条目完整可见、不溢出裁切；竖屏与宽屏不受影响。
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val showRailHeader = screenHeightDp >= 400
    val showRailLabels = screenHeightDp >= 380
    NavigationRail(
        modifier = modifier.width(80.dp).fillMaxHeight(),
        containerColor = navigationStyle.navigation.railContainer,
        // 外壳已处理状态栏内衬；导航栏内部不再消费水平安全区（横屏左侧手势区等），
        // 避免 80dp 固定宽度内再扣左边距导致内容右贴边裁切。
        windowInsets = WindowInsets(0, 0, 0, 0),
        header = {
            if (showRailHeader) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    IconButton(
                        onClick = onHomeReset,
                        enabled = enabled,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.wallhub_logo),
                            contentDescription = stringResource(R.string.home_reset),
                            modifier = Modifier.size(40.dp).clip(MaterialTheme.shapes.medium),
                        )
                    }
                }
            }
        },
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        destinations.forEach { destination ->
            val selected = currentDestination == destination
            val label = stringResource(destination.labelRes)
            NavigationRailItem(
                selected = selected,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    if (destination == TopLevelDestination.HOME) onHomeReturn() else onNavigateTo(destination)
                },
                icon = {
                    Icon(
                        imageVector = if (selected) destination.selectedIcon else destination.icon,
                        contentDescription = label,
                    )
                },
                label = {
                    if (showRailLabels) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                colors =
                    NavigationRailItemDefaults.colors(
                        selectedIconColor = navigationStyle.navigation.drawerSelectedContent,
                        selectedTextColor = navigationStyle.navigation.drawerSelectedContent,
                        indicatorColor = navigationStyle.navigation.selectedContainer,
                    ),
            )
        }
    }
}

internal fun shouldShowAdaptiveNavigation(
    isTopLevelDestination: Boolean,
    fullscreenPlayback: Boolean,
): Boolean = isTopLevelDestination && !fullscreenPlayback

/**
 * 应用外壳导航分支按可用尺寸选择：横屏窗口（宽>高）即使宽度不足 600dp 紧凑阈值，
 * 也走左侧边栏分支；竖屏（高>宽）始终保留紧凑底部导航；全屏播放保持紧凑分支以维持沉浸。
 * 仅作用于外壳导航分支，不改动全局宽度分类（其他页面仍按原尺寸类取用）。
 */
/**
 * 方向感知状态栏策略纯判定：横屏窗口（宽>高）隐藏状态栏、竖屏恢复显示；
 * 全屏播放期间交由既有播放沉浸逻辑独占，避免策略冲突。
 */
internal fun wallHubStatusBarHiddenByOrientation(
    widthDp: Dp,
    heightDp: Dp,
    fullscreenPlayback: Boolean,
): Boolean = !fullscreenPlayback && widthDp > heightDp

/**
 * 横屏隐藏状态栏时采用瞬态行为（边缘下拉唤出后超时自动回隐）；
 * 竖屏返回 null 表示恢复进入横屏前保存的既有行为，避免污染播放沉浸配置。
 */
internal fun wallHubStatusBarBehaviorForOrientation(hidden: Boolean): Int? =
    if (hidden) WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE else null

/**
 * 横屏隐藏状态栏（仅状态栏，保留导航/手势栏）、竖屏恢复显示；尺寸变化实时响应。
 * 跟随项目既有 WindowCompat/WindowInsetsControllerCompat 沉浸式模式。
 */
@Composable
internal fun WallHubLandscapeStatusBarEffect(
    widthDp: Dp,
    heightDp: Dp,
    fullscreenPlayback: Boolean,
) {
    val activity = LocalContext.current as? android.app.Activity
    val hidden = wallHubStatusBarHiddenByOrientation(widthDp, heightDp, fullscreenPlayback)
    // 进入横屏策略前保存既有 systemBarsBehavior，退出横屏时恢复，避免污染后续播放沉浸配置。
    var savedBarsBehavior by remember { mutableStateOf<Int?>(null) }
    // 键含 fullscreenPlayback 与 activity：进出全屏播放、Activity 重建时重新应用方向策略；
    // 系统 transient 显隐事件不改变这些键，不会触发重复 hide 造成闪烁。
    LaunchedEffect(hidden, fullscreenPlayback, activity) {
        if (fullscreenPlayback) return@LaunchedEffect
        val window = activity?.window ?: return@LaunchedEffect
        val decor = window.decorView as? android.view.ViewGroup ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, decor)
        if (hidden) {
            // 瞬态行为：边缘下拉唤出的状态栏超时自动回隐，维持沉浸。
            val current = controller.systemBarsBehavior
            if (current != WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE && savedBarsBehavior == null) {
                savedBarsBehavior = current
            }
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            savedBarsBehavior?.let { controller.systemBarsBehavior = it }
            savedBarsBehavior = null
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
    }
}

internal fun wallHubShellNavigationLayout(
    widthClass: WallHubWindowLayout,
    widthDp: Dp,
    heightDp: Dp,
    fullscreenPlayback: Boolean,
): WallHubWindowLayout =
    when {
        widthClass != WallHubWindowLayout.COMPACT -> widthClass
        widthDp > heightDp && !fullscreenPlayback -> WallHubWindowLayout.MEDIUM
        else -> widthClass
    }

internal fun shouldShowFloatingBottomNavigation(
    isTopLevelDestination: Boolean,
    currentTopLevelDestination: TopLevelDestination?,
    autoHideEnabled: Boolean,
    homeBottomNavigationCollapsed: Boolean,
): Boolean =
    isTopLevelDestination &&
        !(
            currentTopLevelDestination == TopLevelDestination.HOME &&
                autoHideEnabled &&
                homeBottomNavigationCollapsed
        )

@Composable
internal fun WallHubFloatingNavigationLayer(
    modalContentActive: Boolean,
    content: @Composable BoxScope.() -> Unit,
    navigation: @Composable BoxScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), content = content)
        Box(Modifier.fillMaxSize(), content = navigation)
    }
}
