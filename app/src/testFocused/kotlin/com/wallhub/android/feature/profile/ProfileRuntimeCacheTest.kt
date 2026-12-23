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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * “我的”页运行时长会话级缓存的回归保护：
 * 顶层页签切换重建“我的”页时直接显示上次成功取到的时长，不重复请求；
 * 授权代或账号变化时重新请求；登出后缓存清空，换账号不串值。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileRuntimeCacheTest {
    private class FakeSessionRepository(initial: SteamSessionState) : SteamSessionRepository {
        override val session = MutableStateFlow(initial)
        override fun restorePersistedSession() = Unit
        override fun login(accountName: String, password: String) = Unit
        override fun submitSteamGuardCode(code: String) = Unit
        override fun useManualSteamGuardFallback() = Unit
        override fun logout() = Unit
    }

    private class FakeAccountRepository : AccountWorkshopRepository {
        override val collectionCounts = MutableStateFlow(AccountWorkshopCounts())
        override suspend fun browseCollection(query: AccountWorkshopQuery) =
            WorkshopPage(items = emptyList(), page = 1, hasNextPage = false)

        override suspend fun resolveAuthorDisplayName(workshopId: Long): String? = null
        override suspend fun getInteraction(workshopId: Long) = WorkshopInteraction()
        override suspend fun setSubscribed(workshopId: Long, subscribed: Boolean, summary: WorkshopSummary?) = WorkshopInteraction()
        override suspend fun setFavorited(workshopId: Long, favorited: Boolean, summary: WorkshopSummary?) = WorkshopInteraction()
        override suspend fun postComment(workshopId: Long, ownerId: String, text: String) = Unit
    }

    private class FakePlaytimeRepository : SteamPlaytimeRepository {
        var calls = 0

        override suspend fun getAppPlaytime(appId: Int): SteamAppPlaytime {
            calls += 1
            return SteamAppPlaytime(appId = appId, totalMinutes = 10_500)
        }
    }

    private val cache = SteamPlaytimeRuntimeCache()

    private fun runProfileTest(block: suspend TestScope.() -> Unit) =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            try {
                block()
            } finally {
                Dispatchers.resetMain()
            }
        }

    private fun signedInState(
        account: String,
        generation: Long,
    ) = SteamSessionState(
        phase = SteamSessionPhase.SIGNED_IN,
        isConnected = true,
        accountName = account,
        authorizationGeneration = generation,
    )

    @Test
    fun `first signed-in profile fetches runtime once`() =
        runProfileTest {
            val playtime = FakePlaytimeRepository()
            val vm =
                ProfileViewModel(
                    sessionRepository = FakeSessionRepository(signedInState("u1", 1L)),
                    accountRepository = FakeAccountRepository(),
                    playtimeRepository = playtime,
                    runtimeCache = cache,
                )
            advanceUntilIdle()
            assertEquals(175, vm.runtimeHours.value)
            assertEquals(1, playtime.calls)
        }

    @Test
    fun `recreated profile page seeds cached hours without refetch`() =
        runProfileTest {
            val playtime = FakePlaytimeRepository()
            val first =
                ProfileViewModel(
                    sessionRepository = FakeSessionRepository(signedInState("u1", 1L)),
                    accountRepository = FakeAccountRepository(),
                    playtimeRepository = playtime,
                    runtimeCache = cache,
                )
            advanceUntilIdle()
            assertEquals(1, playtime.calls)

            // 顶层页签切换重建 ViewModel：会话相同、缓存命中，立即显示且不再请求
            val second =
                ProfileViewModel(
                    sessionRepository = FakeSessionRepository(signedInState("u1", 1L)),
                    accountRepository = FakeAccountRepository(),
                    playtimeRepository = playtime,
                    runtimeCache = cache,
                )
            advanceUntilIdle()
            assertEquals(175, second.runtimeHours.value)
            assertEquals(1, playtime.calls)
            assertEquals(175, first.runtimeHours.value)
        }

    @Test
    fun `authorization generation change refetches`() =
        runProfileTest {
            val playtime = FakePlaytimeRepository()
            ProfileViewModel(
                sessionRepository = FakeSessionRepository(signedInState("u1", 1L)),
                accountRepository = FakeAccountRepository(),
                playtimeRepository = playtime,
                runtimeCache = cache,
            )
            advanceUntilIdle()
            val refreshed =
                ProfileViewModel(
                    sessionRepository = FakeSessionRepository(signedInState("u1", 2L)),
                    accountRepository = FakeAccountRepository(),
                    playtimeRepository = playtime,
                    runtimeCache = cache,
                )
            advanceUntilIdle()
            assertEquals(175, refreshed.runtimeHours.value)
            assertEquals(2, playtime.calls)
        }

    @Test
    fun `sign-out clears cache and next sign-in refetches`() =
        runProfileTest {
            val playtime = FakePlaytimeRepository()
            ProfileViewModel(
                sessionRepository = FakeSessionRepository(signedInState("u1", 1L)),
                accountRepository = FakeAccountRepository(),
                playtimeRepository = playtime,
                runtimeCache = cache,
            )
            advanceUntilIdle()
            assertEquals(1, playtime.calls)

            ProfileViewModel(
                sessionRepository =
                    FakeSessionRepository(
                        SteamSessionState(phase = SteamSessionPhase.SIGNED_OUT),
                    ),
                accountRepository = FakeAccountRepository(),
                playtimeRepository = playtime,
                runtimeCache = cache,
            )
            advanceUntilIdle()
            assertNull(cache.peek("u1#1"))

            val signedInAgain =
                ProfileViewModel(
                    sessionRepository = FakeSessionRepository(signedInState("u2", 3L)),
                    accountRepository = FakeAccountRepository(),
                    playtimeRepository = playtime,
                    runtimeCache = cache,
                )
            advanceUntilIdle()
            assertEquals(175, signedInAgain.runtimeHours.value)
            assertEquals(2, playtime.calls)
        }

    @Test
    fun `account switch does not leak cached hours`() =
        runProfileTest {
            val playtime = FakePlaytimeRepository()
            ProfileViewModel(
                sessionRepository = FakeSessionRepository(signedInState("u1", 1L)),
                accountRepository = FakeAccountRepository(),
                playtimeRepository = playtime,
                runtimeCache = cache,
            )
            advanceUntilIdle()
            val other =
                ProfileViewModel(
                    sessionRepository = FakeSessionRepository(signedInState("u2", 9L)),
                    accountRepository = FakeAccountRepository(),
                    playtimeRepository = playtime,
                    runtimeCache = cache,
                )
            advanceUntilIdle()
            assertEquals(175, other.runtimeHours.value)
            assertEquals(2, playtime.calls)
            // 单条缓存已被新账号替换，旧账号键不会再命中
            assertNull(cache.peek("u1#1"))
        }
}