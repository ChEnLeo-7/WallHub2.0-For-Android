package com.wallhub.android.feature.home

import com.wallhub.android.core.model.AuthorFavoritesStatus
import com.wallhub.android.core.model.AuthorFollowersStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Regression cover for the author-header clobber: the workshop browse commit is built from the
 * state snapshot captured when the request started, so persona/favorites writes that land during
 * the request would be lost when the commit (success or error path) assigns the stale-base copy.
 * The rebase helper restores the author-header and favorites fields from the live state.
 */
class HomeAuthorHeaderCommitTest {

    @Test
    fun `a stale-base commit loses author header fields and the rebase restores them`() {
        val stale = HomeUiState()
        val live =
            stale.copy(
                authorName = "ARZZiO",
                authorAvatarUrl = "https://avatars.fastly.steamstatic.com/example.jpg",
                authorFollowers = 102L,
                authorFollowersStatus = AuthorFollowersStatus.AVAILABLE,
                authorFavoritesStatus = AuthorFavoritesStatus.LOADED,
            )
        // Simulate the browse commit built on the stale snapshot (error/timeout path shape).
        val committed = stale.copy(isInitialLoading = false, errorRes = null)
        assertNull(committed.authorName)
        assertNull(committed.authorFollowers)
        val rebased = committed.withCurrentAuthorHeader(live)
        assertEquals("ARZZiO", rebased.authorName)
        assertEquals("https://avatars.fastly.steamstatic.com/example.jpg", rebased.authorAvatarUrl)
        assertEquals(102L, rebased.authorFollowers)
        assertEquals(AuthorFollowersStatus.AVAILABLE, rebased.authorFollowersStatus)
        assertEquals(AuthorFavoritesStatus.LOADED, rebased.authorFavoritesStatus)
    }

    @Test
    fun `rebase keeps the live author header when the commit is already fresh`() {
        val live =
            HomeUiState().copy(
                authorName = "Periphery",
                authorFollowers = 67_000L,
                authorFollowersStatus = AuthorFollowersStatus.AVAILABLE,
            )
        val committed = live.copy(isPageLoading = false)
        val rebased = committed.withCurrentAuthorHeader(live)
        assertEquals("Periphery", rebased.authorName)
        assertEquals(67_000L, rebased.authorFollowers)
        assertEquals(AuthorFollowersStatus.AVAILABLE, rebased.authorFollowersStatus)
    }

    @Test
    fun `a browse commit that lands after the header write keeps the header on the success path`() =
        runBlocking {
            val holder = StateHolder(HomeUiState())
            val gate = CompletableDeferred<Unit>()
            val browse =
                launch {
                    val requestState = holder.state
                    gate.await()
                    holder.state =
                        requestState.copy(items = emptyList()).withCurrentAuthorHeader(holder.state)
                }
            holder.state =
                holder.state.copy(
                    authorName = "ARZZiO",
                    authorFollowers = 102L,
                    authorFollowersStatus = AuthorFollowersStatus.AVAILABLE,
                )
            gate.complete(Unit)
            browse.join()
            assertEquals("ARZZiO", holder.state.authorName)
            assertEquals(102L, holder.state.authorFollowers)
            assertEquals(AuthorFollowersStatus.AVAILABLE, holder.state.authorFollowersStatus)
        }

    @Test
    fun `a browse error commit that lands after the header write keeps the header and shows the error`() =
        runBlocking {
            val holder = StateHolder(HomeUiState())
            val gate = CompletableDeferred<Unit>()
            val browse =
                launch {
                    val requestState = holder.state
                    gate.await()
                    holder.state =
                        requestState.copy(isInitialLoading = false, errorRes = 1).withCurrentAuthorHeader(holder.state)
                }
            holder.state =
                holder.state.copy(
                    authorName = "Periphery",
                    authorFollowers = 67_000L,
                    authorFollowersStatus = AuthorFollowersStatus.AVAILABLE,
                )
            gate.complete(Unit)
            browse.join()
            assertEquals("Periphery", holder.state.authorName)
            assertEquals(67_000L, holder.state.authorFollowers)
            assertEquals(AuthorFollowersStatus.AVAILABLE, holder.state.authorFollowersStatus)
            assertEquals(1, holder.state.errorRes)
        }

    private class StateHolder(var state: HomeUiState)
}