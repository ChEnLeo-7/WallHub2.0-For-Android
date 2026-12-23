package com.wallhub.android.feature.profile

import com.wallhub.android.core.model.AccountWorkshopCounts
import com.wallhub.android.core.model.AccountWorkshopQuery
import com.wallhub.android.core.model.AccountWorkshopRepository
import com.wallhub.android.core.model.SteamAppPlaytime
import com.wallhub.android.core.model.SteamPlaytimeRepository
import com.wallhub.android.core.model.SteamSessionPhase
import com.wallhub.android.core.model.SteamSessionRepository
import com.wallhub.android.core.model.SteamSessionState
import com.wallhub.android.core.model.WorkshopInteraction
import com.wallhub.android.core.model.WorkshopPage
import com.wallhub.android.core.model.WorkshopSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The recorded Wallpaper runtime follows the Steam session identity, not page visibility:
 * it is fetched when a signed-in session first appears, when the authorization generation
 * changes, and when the account switches - never by re-entering the profile page.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileRuntimeRefreshTest {
    @Test
    fun `first signed-in session fetches runtime once without any page visibility`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val sessions = FakeRuntimeSessionRepository(SteamSessionState(phase = SteamSessionPhase.SIGNED_OUT))
                val playtime = FakeRuntimePlaytimeRepository(totalMinutes = 720)
                val viewModel = ProfileViewModel(sessions, FakeRuntimeAccountRepository(), playtime, SteamPlaytimeRuntimeCache())

                advanceUntilIdle()
                assertEquals(0, playtime.requests)
                assertNull(viewModel.runtimeHours.value)

                // Sign-in happens while the profile page has never been composed.
                sessions.mutableSession.value = signedIn("account-a", generation = 7L, updatedAt = 1L)
                advanceUntilIdle()

                assertEquals(1, playtime.requests)
                assertEquals(12, viewModel.runtimeHours.value)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `repeated emissions of the same session never refetch`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val sessions = FakeRuntimeSessionRepository(signedIn("account-a", generation = 7L, updatedAt = 1L))
                val playtime = FakeRuntimePlaytimeRepository(totalMinutes = 720)
                val viewModel = ProfileViewModel(sessions, FakeRuntimeAccountRepository(), playtime, SteamPlaytimeRuntimeCache())
                advanceUntilIdle()
                assertEquals(1, playtime.requests)

                // Profile-only updates and re-published identical sessions keep the same identity.
                sessions.mutableSession.value = signedIn("account-a", generation = 7L, updatedAt = 2L)
                advanceUntilIdle()
                sessions.mutableSession.value =
                    signedIn("account-a", generation = 7L, updatedAt = 3L).copy(personaName = "Persona")
                advanceUntilIdle()

                assertEquals(1, playtime.requests)
                assertEquals(12, viewModel.runtimeHours.value)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `authorization generation change refetches runtime`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val sessions = FakeRuntimeSessionRepository(signedIn("account-a", generation = 7L, updatedAt = 1L))
                val playtime = FakeRuntimePlaytimeRepository(totalMinutes = 720)
                val viewModel = ProfileViewModel(sessions, FakeRuntimeAccountRepository(), playtime, SteamPlaytimeRuntimeCache())
                advanceUntilIdle()
                assertEquals(1, playtime.requests)
                assertEquals(12, viewModel.runtimeHours.value)

                // The same account re-authorizes under a new generation: the runtime must refresh.
                playtime.totalMinutes = 1440
                sessions.mutableSession.value = signedIn("account-a", generation = 8L, updatedAt = 2L)
                advanceUntilIdle()

                assertEquals(2, playtime.requests)
                assertEquals(24, viewModel.runtimeHours.value)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `logout clears runtime without refetching`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val sessions = FakeRuntimeSessionRepository(signedIn("account-a", generation = 7L, updatedAt = 1L))
                val playtime = FakeRuntimePlaytimeRepository(totalMinutes = 720)
                val viewModel = ProfileViewModel(sessions, FakeRuntimeAccountRepository(), playtime, SteamPlaytimeRuntimeCache())
                advanceUntilIdle()
                assertEquals(1, playtime.requests)

                sessions.mutableSession.value = SteamSessionState(phase = SteamSessionPhase.SIGNED_OUT, updatedAt = 2L)
                advanceUntilIdle()

                assertEquals(1, playtime.requests)
                assertNull(viewModel.runtimeHours.value)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `account switch refetches runtime for the new account`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val sessions = FakeRuntimeSessionRepository(signedIn("account-a", generation = 7L, updatedAt = 1L))
                val playtime = FakeRuntimePlaytimeRepository(totalMinutes = 720)
                val viewModel = ProfileViewModel(sessions, FakeRuntimeAccountRepository(), playtime, SteamPlaytimeRuntimeCache())
                advanceUntilIdle()
                assertEquals(1, playtime.requests)
                assertEquals(12, viewModel.runtimeHours.value)

                sessions.mutableSession.value = signedIn("account-b", generation = 7L, updatedAt = 2L)
                advanceUntilIdle()

                assertEquals(2, playtime.requests)
                assertEquals(12, viewModel.runtimeHours.value)
            } finally {
                Dispatchers.resetMain()
            }
        }

    private fun signedIn(
        accountName: String,
        generation: Long,
        updatedAt: Long,
    ) = SteamSessionState(
        phase = SteamSessionPhase.SIGNED_IN,
        accountName = accountName,
        hasStoredSession = true,
        isConnected = true,
        authorizationGeneration = generation,
        updatedAt = updatedAt,
    )
}

private class FakeRuntimeSessionRepository(initial: SteamSessionState) : SteamSessionRepository {
    val mutableSession = MutableStateFlow(initial)
    override val session = mutableSession
    override fun restorePersistedSession() = Unit
    override fun login(accountName: String, password: String) = Unit
    override fun submitSteamGuardCode(code: String) = Unit
    override fun useManualSteamGuardFallback() = Unit
    override fun logout() = Unit
}

private class FakeRuntimeAccountRepository : AccountWorkshopRepository {
    override val collectionCounts = MutableStateFlow(AccountWorkshopCounts())

    override suspend fun browseCollection(query: AccountWorkshopQuery): WorkshopPage =
        WorkshopPage(emptyList(), query.page, false, totalCount = 0)

    override suspend fun resolveAuthorDisplayName(workshopId: Long): String? = null
    override suspend fun getInteraction(workshopId: Long) = WorkshopInteraction()
    override suspend fun setSubscribed(workshopId: Long, subscribed: Boolean, summary: WorkshopSummary?) = WorkshopInteraction()
    override suspend fun setFavorited(workshopId: Long, favorited: Boolean, summary: WorkshopSummary?) = WorkshopInteraction()
    override suspend fun postComment(workshopId: Long, ownerId: String, text: String) = Unit
}

private class FakeRuntimePlaytimeRepository(var totalMinutes: Int) : SteamPlaytimeRepository {
    var requests = 0
    override suspend fun getAppPlaytime(appId: Int): SteamAppPlaytime? {
        requests += 1
        return SteamAppPlaytime(appId = appId, totalMinutes = totalMinutes)
    }
}