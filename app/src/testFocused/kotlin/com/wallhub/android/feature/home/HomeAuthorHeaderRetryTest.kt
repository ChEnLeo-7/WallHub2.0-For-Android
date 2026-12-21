package com.wallhub.android.feature.home

import androidx.lifecycle.SavedStateHandle
import com.wallhub.android.core.model.AccountWorkshopRepository
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.AuthorFollowersOutcome
import com.wallhub.android.core.model.AuthorFollowersStatus
import com.wallhub.android.core.model.AuthorPersona
import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamAccessRepository
import com.wallhub.android.core.model.SteamSessionRepository
import com.wallhub.android.core.model.SteamSessionState
import com.wallhub.android.core.model.WorkshopDownloads
import com.wallhub.android.core.model.WorkshopPage
import com.wallhub.android.core.model.WorkshopRepository
import com.wallhub.android.data.steam.SubscribedWorkshopIndex
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Regression cover for the author-page header read guards, driven through the real action path the
 * screen uses (entry loads, then the pull-to-refresh Retry action). The bug this locks down: a failed
 * persona/followers read used to stay sticky for the whole ViewModel lifetime, so an in-page refresh
 * could never recover the header. Successful reads must remain sticky and never be repeated.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeAuthorHeaderRetryTest {

    @Test
    fun `failed persona and follower reads retry through the refresh action path`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            var personaAttempts = 0
            var followerAttempts = 0
            val workshop =
                proxy<WorkshopRepository> { method ->
                    when (method.name) {
                        "browse" -> WorkshopPage(items = emptyList(), page = 1, hasNextPage = false)
                        "fetchAuthorPersona" -> {
                            personaAttempts += 1
                            if (personaAttempts == 1) {
                                null
                            } else {
                                AuthorPersona("Resolved Author", "https://avatars.example/resolved.jpg")
                            }
                        }
                        "fetchAuthorFollowers" -> {
                            followerAttempts += 1
                            if (followerAttempts == 1) {
                                AuthorFollowersOutcome()
                            } else {
                                AuthorFollowersOutcome(followers = 4_321L)
                            }
                        }
                        else -> null
                    }
                }
            val viewModel = viewModel(workshop)
            advanceUntilIdle()

            // The author screen fires these actions when creatorId first appears.
            viewModel.onAction(HomeAction.LoadAuthorPersona(AUTHOR_ID))
            viewModel.onAction(HomeAction.LoadAuthorFollowers(AUTHOR_ID))
            advanceUntilIdle()

            assertNull(viewModel.uiState.value.authorName)
            assertEquals(AuthorFollowersStatus.UNAVAILABLE, viewModel.uiState.value.authorFollowersStatus)
            assertEquals(1, personaAttempts)
            assertEquals(1, followerAttempts)

            // Pull-to-refresh on the author page must retry exactly the failed reads.
            viewModel.onAction(HomeAction.Refresh)
            advanceUntilIdle()

            assertEquals("Resolved Author", viewModel.uiState.value.authorName)
            assertEquals("https://avatars.example/resolved.jpg", viewModel.uiState.value.authorAvatarUrl)
            assertEquals(AuthorFollowersStatus.AVAILABLE, viewModel.uiState.value.authorFollowersStatus)
            assertEquals(4_321L, viewModel.uiState.value.authorFollowers)
            assertEquals(2, personaAttempts)
            assertEquals(2, followerAttempts)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `successful reads stay sticky and a refresh does not repeat them`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            var personaAttempts = 0
            var followerAttempts = 0
            val workshop =
                proxy<WorkshopRepository> { method ->
                    when (method.name) {
                        "browse" -> WorkshopPage(items = emptyList(), page = 1, hasNextPage = false)
                        "fetchAuthorPersona" -> {
                            personaAttempts += 1
                            AuthorPersona("Resolved Author", "https://avatars.example/resolved.jpg")
                        }
                        "fetchAuthorFollowers" -> {
                            followerAttempts += 1
                            AuthorFollowersOutcome(followers = 999L)
                        }
                        else -> null
                    }
                }
            val viewModel = viewModel(workshop)
            advanceUntilIdle()

            viewModel.onAction(HomeAction.LoadAuthorPersona(AUTHOR_ID))
            viewModel.onAction(HomeAction.LoadAuthorFollowers(AUTHOR_ID))
            advanceUntilIdle()
            assertEquals("Resolved Author", viewModel.uiState.value.authorName)
            assertEquals(AuthorFollowersStatus.AVAILABLE, viewModel.uiState.value.authorFollowersStatus)

            viewModel.onAction(HomeAction.Refresh)
            advanceUntilIdle()

            // The list reloads, but the already-successful header reads are not requested again.
            assertEquals(1, personaAttempts)
            assertEquals(1, followerAttempts)
            assertEquals("Resolved Author", viewModel.uiState.value.authorName)
            assertEquals(999L, viewModel.uiState.value.authorFollowers)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun viewModel(
        workshop: WorkshopRepository,
    ): HomeViewModel =
        HomeViewModel(
            applicationContext = RuntimeEnvironment.getApplication(),
            workshopRepository = workshop,
            accountWorkshopRepository = proxy(),
            subscribedWorkshopIndex = SubscribedWorkshopIndex(proxy<AccountWorkshopRepository>()),
            steamSessionRepository =
                proxy<SteamSessionRepository> { method ->
                    if (method.name == "getSession") MutableStateFlow(SteamSessionState()) else null
                },
            settingsRepository =
                proxy<SettingsRepository> { method ->
                    if (method.name == "getPreferences") MutableStateFlow(AppPreferences()) else null
                },
            steamAccessRepository = proxy<SteamAccessRepository>(),
            downloadTaskRepository = proxy<WorkshopDownloads>(),
            savedStateHandle = SavedStateHandle(mapOf(HOME_AUTHOR_SEARCH_CREATOR_ARGUMENT to AUTHOR_ID_TEXT)),
        )

    private inline fun <reified T> proxy(noinline answer: (java.lang.reflect.Method) -> Any? = { null }): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            answer(method)
        } as T

    private companion object {
        const val AUTHOR_ID = 76_561_198_000_001_234L
        const val AUTHOR_ID_TEXT = "76561198000001234"
    }
}