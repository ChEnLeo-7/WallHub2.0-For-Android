@file:Suppress("ktlint:standard:function-naming")

package com.wallhub.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.window.core.layout.WindowHeightSizeClass
import androidx.window.core.layout.WindowWidthSizeClass
import com.wallhub.android.core.designsystem.LocalWallHubAdaptiveLayout
import com.wallhub.android.core.designsystem.LocalWallHubInteractionHaptics
import com.wallhub.android.core.designsystem.WallHubAdaptiveLayout
import com.wallhub.android.core.designsystem.WallHubWindowHeight
import com.wallhub.android.core.designsystem.WallHubWindowLayout
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.designsystem.WallHubAppSurface
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.SteamSessionPhase
import com.wallhub.android.core.model.SteamSessionState
import com.wallhub.android.app.AppNavigationCommand
import com.wallhub.android.app.AppNavigationCommandBus
import com.wallhub.android.app.AppUpdatePrompt
import com.wallhub.android.app.DebugVideoCommandBus
import com.wallhub.android.app.SetupWizardReplayBus
import com.wallhub.android.feature.setup.WallHubSetupWizard
import kotlinx.coroutines.flow.collect

@Composable
fun FormalWallHubApp(
    preferences: AppPreferences,
    steamSession: SteamSessionState,
    onSetupWizardCompleted: () -> Unit,
    onRetrySteamRestore: () -> Unit,
) {
    WallHubTheme(
        preference = preferences.theme,
        accent = preferences.accent,
        customAccentColor = preferences.customAccentColor,
        useSystemMonet = preferences.useSystemMonet,
        visualStyle = preferences.visualStyle,
        schemeStyle = preferences.schemeStyle,
        contrastLevel = preferences.contrastLevel,
        pureBlackInDark = preferences.pureBlackInDark,
    ) {
        AppUpdatePrompt()
        WallHubAppSurface {
            val setupWizardReplayActive by SetupWizardReplayBus.active.collectAsStateWithLifecycle()
            val showSetupWizard = !preferences.setupWizardCompleted || setupWizardReplayActive
            AnimatedContent(
                targetState = showSetupWizard,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    fadeIn(
                        tween(BOTTOM_NAVIGATION_FADE_DURATION_MS, easing = NAVIGATION_EASING),
                    ) togetherWith fadeOut(
                        tween(BOTTOM_NAVIGATION_FADE_DURATION_MS, easing = NAVIGATION_EASING),
                    )
                },
                label = "SetupMainShell",
            ) { showingWizard ->
                if (showingWizard) {
                    WallHubSetupWizard(
                        onComplete = {
                            SetupWizardReplayBus.consume()
                            onSetupWizardCompleted()
                        },
                    )
                    return@AnimatedContent
                }
            val navController = rememberNavController()
        // Downloads is a first-class destination in both appearance modes so the navigation
        // entry count and back-stack policy never depend on the selected visual style.
        val downloadsAreTopLevel = true
        val debugWorkshopId by DebugVideoCommandBus.openWorkshopId.collectAsStateWithLifecycle()
        val navigationCommand by AppNavigationCommandBus.command.collectAsStateWithLifecycle()
        LaunchedEffect(navigationCommand) {
            val command = navigationCommand ?: return@LaunchedEffect
            when (val target = command.target) {
                AppNavigationCommand.Target.Downloads ->
                    if (downloadsAreTopLevel) {
                        navController.navigateToTopLevelDestination(TopLevelDestination.DOWNLOADS)
                    } else {
                        navController.navigate(DownloadsDestination) { launchSingleTop = true }
                    }
                is AppNavigationCommand.Target.Workshop ->
                    navController.navigate(WorkshopDetailDestination(target.workshopId)) { launchSingleTop = true }
            }
            AppNavigationCommandBus.consume(command.id)
        }
        LaunchedEffect(debugWorkshopId) {
            val workshopId = debugWorkshopId ?: return@LaunchedEffect
            navController.navigate(OnlineVideoPlayerDestination(workshopId)) { launchSingleTop = true }
            DebugVideoCommandBus.consumeOpen(workshopId)
        }
        val context = LocalContext.current
        val activity = context.findActivity()
        val windowSizeClass = currentWindowAdaptiveInfo().windowSizeClass
        val windowWidthSizeClass = windowSizeClass.windowWidthSizeClass
        val adaptiveLayout =
            WallHubAdaptiveLayout(
                width =
                    when (windowWidthSizeClass) {
                        WindowWidthSizeClass.MEDIUM -> WallHubWindowLayout.MEDIUM
                        WindowWidthSizeClass.EXPANDED -> WallHubWindowLayout.EXPANDED
                        else -> WallHubWindowLayout.COMPACT
                    },
                height =
                    when (windowSizeClass.windowHeightSizeClass) {
                        WindowHeightSizeClass.COMPACT -> WallHubWindowHeight.COMPACT
                        WindowHeightSizeClass.EXPANDED -> WallHubWindowHeight.EXPANDED
                        else -> WallHubWindowHeight.MEDIUM
                    },
            )
        val currentBackStackEntry by navController.currentBackStackEntryAsState()
        val currentTopLevelDestination =
            currentBackStackEntry?.destination?.topLevelDestinationOrNull(includeDownloads = downloadsAreTopLevel)
        val isTopLevelDestination = currentTopLevelDestination != null
        val isHomeDestination = currentBackStackEntry?.destination?.hasRoute<HomeDestination>() == true
        var showExitConfirmation by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(isHomeDestination) {
            if (!isHomeDestination) showExitConfirmation = false
        }
        BackHandler(enabled = isHomeDestination) {
            showExitConfirmation = true
        }
        if (showExitConfirmation && isHomeDestination) {
            AlertDialog(
                onDismissRequest = { showExitConfirmation = false },
                title = { Text(stringResource(R.string.app_exit_confirmation_title)) },
                text = { Text(stringResource(R.string.app_exit_confirmation_message)) },
                dismissButton = {
                    TextButton(onClick = { showExitConfirmation = false }) {
                        Text(stringResource(R.string.app_exit_confirmation_cancel))
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activity?.finish() }) {
                        Text(stringResource(R.string.app_exit_confirmation_confirm))
                    }
                },
            )
        }
        var homeScrollRequest by rememberSaveable { mutableIntStateOf(0) }
        var homeResetRequest by rememberSaveable { mutableIntStateOf(0) }
        var discoverInteractionRequest by rememberSaveable { mutableIntStateOf(0) }
        var discoverScrollTopRequest by rememberSaveable { mutableIntStateOf(0) }
        var homeContextMenuActive by remember { mutableStateOf(false) }
        var fullscreenPlayback by remember { mutableStateOf(false) }
        var homeBottomNavigationCollapsed by remember { mutableStateOf(false) }
        LaunchedEffect(currentTopLevelDestination, preferences.homeBottomBarAutoHide) {
            if (
                currentTopLevelDestination != TopLevelDestination.HOME ||
                !preferences.homeBottomBarAutoHide
            ) {
                homeBottomNavigationCollapsed = false
            }
        }
        val expiredSessionMessage = stringResource(R.string.app_saved_steam_session_expired)
        var expiredSessionReported by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(steamSession.phase, steamSession.hasStoredSession, expiredSessionMessage) {
            if (shouldReportExpiredPersistedSession(steamSession, expiredSessionReported)) {
                expiredSessionReported = true
                Toast.makeText(context.applicationContext, expiredSessionMessage, Toast.LENGTH_LONG).show()
                navController.navigate(SteamLoginDestination) {
                    launchSingleTop = true
                }
            } else if (
                steamSession.phase == SteamSessionPhase.SIGNED_IN ||
                !steamSession.hasStoredSession
            ) {
                expiredSessionReported = false
            }
        }
        val navigateTo: (TopLevelDestination) -> Unit = { destination ->
            val actualCurrentDestination =
                navController.currentDestination?.topLevelDestinationOrNull(includeDownloads = downloadsAreTopLevel)
            discoverInteractionRequest =
                nextDiscoverRefreshRequest(
                    currentRequest = discoverInteractionRequest,
                    currentDestination = actualCurrentDestination,
                    selectedDestination = destination,
                )
            if (destination == TopLevelDestination.HOME && actualCurrentDestination == TopLevelDestination.HOME) {
                // The detail route belongs to the home graph, so navigating to home is a no-op there.
                // Popping back to the home entry is what returns the user to the feed they left.
                navController.popBackStack(HomeDestination, inclusive = false)
            } else {
                navController.navigateToTopLevelDestination(destination)
            }
        }
        PredictiveBackHandler(
            enabled = isTopLevelDestination && currentTopLevelDestination != TopLevelDestination.HOME,
        ) {
            it.collect()
            navigateTo(TopLevelDestination.HOME)
        }

        CompositionLocalProvider(
            LocalWallHubAdaptiveLayout provides adaptiveLayout,
            LocalWallHubInteractionHaptics provides preferences.interactionHapticsEnabled,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .consumeWindowInsets(WindowInsets.statusBars),
            ) {
                // 横幅隐藏时整列内衬照常生效，顶部留白恒为单层状态栏高度；
                // 内衬不再下沉到内容区，避免竖屏与横屏叠加出双层顶部空白。
                SteamSessionRestoreBanner(
                    session = steamSession,
                    onRetry = onRetrySteamRestore,
                    onOpenSignIn = {
                        navController.navigate(SteamLoginDestination) { launchSingleTop = true }
                    },
                )
                BoxWithConstraints(modifier = Modifier.weight(1f)) {
                    // 横屏手机窄高窗口按可用宽高改走侧边栏分支；竖屏与全屏播放维持原分类。
                    val shellNavigationLayout =
                        wallHubShellNavigationLayout(
                            widthClass = adaptiveLayout.width,
                            widthDp = maxWidth,
                            heightDp = maxHeight,
                            fullscreenPlayback = fullscreenPlayback,
                        )
                    // 方向感知状态栏策略：横屏隐藏状态栏（保留手势/导航栏），竖屏恢复显示；
                    // 全屏播放期间让位给既有沉浸逻辑。隐藏后顶部内衬自动归零无空带。
                    WallHubLandscapeStatusBarEffect(
                        widthDp = maxWidth,
                        heightDp = maxHeight,
                        fullscreenPlayback = fullscreenPlayback,
                    )
                    WallHubAdaptiveNavigationLayout(
                        windowLayout = shellNavigationLayout,
                        isTopLevelDestination = isTopLevelDestination,
                        currentTopLevelDestination = currentTopLevelDestination,
                        homeContextMenuActive = homeContextMenuActive,
                        onHomeContextMenuActiveChanged = { homeContextMenuActive = it },
                        homeBottomNavigationCollapsed = homeBottomNavigationCollapsed,
                        homeBottomBarAutoHideEnabled = preferences.homeBottomBarAutoHide,
                        onHomeBottomNavigationCollapsedChanged = { homeBottomNavigationCollapsed = it },
                        onNavigateTo = navigateTo,
                        onHomeReturn = {
                            if (!navController.popBackStack(HomeDestination, inclusive = false)) {
                                navController.navigateToTopLevelDestination(TopLevelDestination.HOME)
                            }
                            // Re-tapping the home tab while already on home must return the feed to the
                            // top; without the increment the tap is a no-op on the home screen.
                            homeScrollRequest += 1
                        },
                        navController = navController,
                        homeScrollRequest = homeScrollRequest,
                        homeResetRequest = homeResetRequest,
                        onHomeResetRequest = {
                            val popped = navController.popBackStack(HomeDestination, inclusive = false)
                            if (!popped) navController.navigateToTopLevelDestination(TopLevelDestination.HOME)
                            homeResetRequest += 1
                        },
                        discoverInteractionRequest = discoverInteractionRequest,
                        discoverScrollTopRequest = discoverScrollTopRequest,
                        onDiscoverScrollTopRequested = { discoverScrollTopRequest += 1 },
                        fullscreenPlayback = fullscreenPlayback,
                        onFullscreenPlaybackChanged = { fullscreenPlayback = it },
                    )
                }
            }
        }
        }
    }
}
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

internal fun nextDiscoverRefreshRequest(
    currentRequest: Int,
    currentDestination: TopLevelDestination?,
    selectedDestination: TopLevelDestination?,
): Int =
    if (
        selectedDestination == TopLevelDestination.DISCOVER &&
        currentDestination == TopLevelDestination.DISCOVER
    ) {
        currentRequest + 1
    } else {
        currentRequest
    }

@Composable
internal fun SteamSessionRestoreBanner(
    session: SteamSessionState,
    onRetry: () -> Unit,
    onOpenSignIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val busy =
        session.phase == SteamSessionPhase.SIGNING_IN ||
            session.phase == SteamSessionPhase.WAITING_FOR_CODE ||
            session.phase == SteamSessionPhase.WAITING_FOR_DEVICE_CONFIRMATION
    AnimatedVisibility(
        visible = shouldShowSteamSessionRestoreBanner(session),
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.medium,
            tonalElevation = 3.dp,
        ) {
            Column(
                modifier = Modifier.padding(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = session.message ?: stringResource(R.string.backend_steam_restoring_session),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (shouldOpenSteamSignInFromRestoreBanner(session)) {
                        TextButton(onClick = onOpenSignIn) {
                            Text(
                                stringResource(
                                    if (busy) R.string.settings_action_view_sign_in_progress
                                    else R.string.settings_action_sign_in_again_steam,
                                ),
                            )
                        }
                    } else if (!busy) {
                        IconButton(onClick = onRetry) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription =
                                    stringResource(R.string.settings_action_retry_restore_steam_session),
                            )
                        }
                    }
                }
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

// Saved identity without a live transport (RESTORABLE), and recovery in progress, are not failures.
// Keep attention states explicit so normal foreground recovery cannot become a global alarm.
private fun shouldShowSteamSessionRestoreBanner(session: SteamSessionState): Boolean =
    shouldOpenSteamSignInFromRestoreBanner(session) ||
        (session.hasStoredSession && session.phase == SteamSessionPhase.FAILED)

private fun shouldOpenSteamSignInFromRestoreBanner(session: SteamSessionState): Boolean =
    session.phase == SteamSessionPhase.EXPIRED ||
        session.phase == SteamSessionPhase.WAITING_FOR_CODE ||
        session.phase == SteamSessionPhase.WAITING_FOR_DEVICE_CONFIRMATION

private fun shouldReportExpiredPersistedSession(
    session: SteamSessionState,
    alreadyReported: Boolean,
): Boolean =
    !alreadyReported && session.phase == SteamSessionPhase.EXPIRED
