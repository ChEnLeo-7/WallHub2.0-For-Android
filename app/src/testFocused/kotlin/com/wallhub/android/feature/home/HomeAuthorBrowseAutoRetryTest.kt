package com.wallhub.android.feature.home

import androidx.lifecycle.SavedStateHandle
import com.wallhub.android.core.model.AccountWorkshopRepository
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamAccessRepository
import com.wallhub.android.core.model.SteamSessionRepository
import com.wallhub.android.core.model.SteamSessionState
import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopCommentPage
import com.wallhub.android.core.model.WorkshopDetail
import com.wallhub.android.core.model.WorkshopDownloads
import com.wallhub.android.core.model.WorkshopPage
import com.wallhub.android.core.model.WorkshopRepository
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.data.steam.SubscribedWorkshopIndex
import java.io.EOFException
import java.io.IOException
import java.lang.reflect.Proxy
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Cover for the author entry's bounded auto-recovery on first load (device evidence 0.9.89: a
 * transient lane failure ended in the error state and needed a manual tap). One automatic retry,
 * transport-class failures only, same request version; semantic and ownership failures stay
 * fail-closed and the error state still converges. A hand-written fake implements the repository
 * interface directly: the reflective proxy used elsewhere would wrap these checked exceptions and
 * hide the failure classes under test.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeAuthorBrowseAutoRetryTest {

    @Test
    fun `transient transport failure on the author first load retries once and renders without a manual action`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                var browseAttempts = 0
                val workshop =
                    FakeWorkshopRepository { attempt ->
                        browseAttempts = attempt
                        if (attempt == 1) throw SocketTimeoutException("failed to connect to lane candidate")
                        page(3844234486L)
                    }
                val viewModel = viewModel(workshop)
                advanceUntilIdle()

                assertEquals(AUTHOR_ID_TEXT, viewModel.uiState.value.creatorId)
                assertEquals(2, browseAttempts)
                assertEquals(listOf(3844234486L), viewModel.uiState.value.items.map { it.id })
                assertNull(viewModel.uiState.value.errorRes)
                assertTrue(!viewModel.uiState.value.isInitialLoading)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `silent close on the author first load also retries once`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            var browseAttempts = 0
            val workshop =
                FakeWorkshopRepository { attempt ->
                    browseAttempts = attempt
                    if (attempt == 1) throw EOFException("unexpected end of stream")
                    page(3844234487L)
                }
            val viewModel = viewModel(workshop)
            advanceUntilIdle()

            assertEquals(2, browseAttempts)
            assertEquals(listOf(3844234487L), viewModel.uiState.value.items.map { it.id })
            assertNull(viewModel.uiState.value.errorRes)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `expired attempt deadline on the author first load retries once and renders`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            var browseAttempts = 0
            val workshop =
                FakeWorkshopRepository { attempt ->
                    browseAttempts = attempt
                    if (attempt == 1) {
                        // Outlive the per-attempt 8s deadline so withTimeout raises its
                        // timeout cancellation for real (constructor is internal to coroutines).
                        delay(9_000)
                    }
                    page(3844234488L)
                }
            val viewModel = viewModel(workshop)
            advanceUntilIdle()

            assertEquals(2, browseAttempts)
            assertEquals(listOf(3844234488L), viewModel.uiState.value.items.map { it.id })
            assertNull(viewModel.uiState.value.errorRes)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `a superseded author load does not auto-retry the expired attempt`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            var browseAttempts = 0
            val holder = arrayOfNulls<HomeViewModel>(1)
            val workshop =
                FakeWorkshopRepository { attempt ->
                    browseAttempts = attempt
                    if (attempt == 1) {
                        // Supersede the in-flight load before it fails, the way a refresh does:
                        // the stale catch must not retry. Outlive the attempt deadline first.
                        holder[0]?.onAction(HomeAction.Refresh)
                        delay(9_000)
                    }
                    page(3844234489L)
                }
            val viewModel = viewModel(workshop)
            holder[0] = viewModel
            advanceUntilIdle()

            // One stale attempt plus the refreshed load: no third (stale retry) attempt.
            assertEquals(2, browseAttempts)
            assertEquals(listOf(3844234489L), viewModel.uiState.value.items.map { it.id })
            assertNull(viewModel.uiState.value.errorRes)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `http semantic failure on the author first load fails closed without a retry`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            var browseAttempts = 0
            val workshop =
                FakeWorkshopRepository { attempt ->
                    browseAttempts = attempt
                    throw IOException("Steam Workshop browse request failed: HTTP 403")
                }
            val viewModel = viewModel(workshop)
            advanceUntilIdle()

            assertEquals(1, browseAttempts)
            assertTrue(viewModel.uiState.value.items.isEmpty())
            assertNotNull(viewModel.uiState.value.errorRes)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `ownership verification failure on the author first load fails closed without a retry`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            var browseAttempts = 0
            val workshop =
                FakeWorkshopRepository { attempt ->
                    browseAttempts = attempt
                    throw IllegalStateException("author workshop fallback unavailable: page owner unverified")
                }
            val viewModel = viewModel(workshop)
            advanceUntilIdle()

            assertEquals(1, browseAttempts)
            assertTrue(viewModel.uiState.value.items.isEmpty())
            assertNotNull(viewModel.uiState.value.errorRes)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun page(id: Long) =
        WorkshopPage(
            items = listOf(WorkshopSummary(id = id, title = "Auto Loaded", author = "Author")),
            page = 1,
            hasNextPage = false,
        )

    private class FakeWorkshopRepository(
        private val browseBehavior: suspend (Int) -> WorkshopPage,
    ) : WorkshopRepository {
        var browseAttempts = 0
            private set

        override suspend fun browse(query: WorkshopBrowseQuery): WorkshopPage {
            browseAttempts += 1
            return browseBehavior(browseAttempts)
        }

        override suspend fun getDetail(workshopId: Long): WorkshopDetail = TODO()

        override suspend fun getComments(
            workshopId: Long,
            start: Int,
            count: Int,
            ownerId: String?,
        ): WorkshopCommentPage = TODO()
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
        const val AUTHOR_ID_TEXT = "76561198000001234"
    }
}