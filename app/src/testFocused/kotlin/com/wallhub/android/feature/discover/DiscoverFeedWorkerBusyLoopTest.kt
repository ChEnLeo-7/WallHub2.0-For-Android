package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.AccentPreference
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.DiscoverFeedbackRepository
import com.wallhub.android.core.model.DiscoverFeedbackWeight
import com.wallhub.android.core.model.DiscoverRailFeedback
import com.wallhub.android.core.model.DiscoverSavedQuery
import com.wallhub.android.core.model.DiscoverSavedQueryRepository
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.feature.discover.model.DiscoverMetadataSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Regression for the Discover feed busy-loop ANR: a metadata swap re-queues a rail whose
 * spec id is still in flight; the worker loop then re-picks it, the in-flight guard returns
 * immediately without a state change, and the main thread spins until the load settles.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DiscoverFeedWorkerBusyLoopTest {
    /** viewModelScope rides Dispatchers.Main.immediate, which on Robolectric is a handler
     *  queue: pump the looper so posted continuations actually run. */
    private fun pump() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `metadata swap re-queuing an in-flight rail must not spin the worker loop`() {
        val gate = CompletableDeferred<Unit>()
        val loader = FakeLoader(
            staticSpecs = listOf(spec("rail-a", "old"), spec("rail-b", "old")),
            freshSpecs = listOf(spec("rail-a", "new"), spec("rail-b", "new")),
        )
        loader.gateBySpecId["rail-a"] = gate
        val viewModel = viewModel(loader)
        viewModel.setVisible(true)
        pump()

        viewModel.setViewport(setOf("rail-a", "rail-b"), anchorIndex = 0)
        viewModel.refresh(freshNetwork = true)
        pump()
        // The bootstrap generation committed and both rails dispatched: rail-a suspends on
        // the gate while the fresh manifest re-queues both rails. Idle capacity makes
        // rail-b re-dispatch immediately; rail-a re-dispatches once its stale load settles.
        gate.complete(Unit)
        pump()

        val railsById = viewModel.state.value.rails.associateBy { it.spec.id }
        assertEquals(DiscoverRailLoadState.READY, railsById["rail-a"]?.loadState)
        assertEquals(DiscoverRailLoadState.READY, railsById["rail-b"]?.loadState)
        // Bounded calls: each rail loads exactly twice (pre-swap spec + post-swap spec),
        // never thousands of times as the spinning worker would produce.
        assertEquals(
            listOf("rail-a", "rail-b", "rail-b", "rail-a"),
            loader.loadCalls,
        )
    }

    @Test
    fun `hiding and re-showing during a load re-queues without spinning`() {
        val gate = CompletableDeferred<Unit>()
        val specs = listOf(spec("rail-a", "same"), spec("rail-b", "same"))
        val loader = FakeLoader(staticSpecs = specs, freshSpecs = specs)
        loader.gateBySpecId["rail-a"] = gate
        val viewModel = viewModel(loader)
        viewModel.setVisible(true)
        pump()

        viewModel.setViewport(setOf("rail-a", "rail-b"), anchorIndex = 0)
        viewModel.refresh(freshNetwork = true)
        pump()
        // rail-a is suspended mid-load; hide cancels the in-flight job and re-queues it, re-show
        // must dispatch it again once the gate opens.
        viewModel.setVisible(false)
        pump()
        viewModel.setVisible(true)
        pump()
        gate.complete(Unit)
        pump()

        val railsById = viewModel.state.value.rails.associateBy { it.spec.id }
        assertEquals(DiscoverRailLoadState.READY, railsById["rail-a"]?.loadState)
        assertEquals(DiscoverRailLoadState.READY, railsById["rail-b"]?.loadState)
        assertEquals(listOf("rail-a", "rail-b", "rail-a"), loader.loadCalls)
    }

    private fun viewModel(loader: DiscoverFeedLoader) = DiscoverViewModel(
        coordinator = loader,
        feedbackRepository = FakeFeedbackRepository(),
        savedQueryRepository = FakeSavedQueryRepository(),
        settingsRepository = FakeSettingsRepository(),
    )

    private fun spec(id: String, titleArgument: String) = DiscoverRailSpec(
        id = id,
        category = DiscoverCategory.KEYWORD,
        semantic = id,
        titleKind = DiscoverTitleKind.KEYWORD,
        titleArgument = titleArgument,
        queryPlan = DiscoverQueryPlan(
            descriptorId = id,
            semantic = id,
            query = null,
            fidelity = DiscoverQueryFidelity.EXACT,
        ),
        priority = 0f,
        weight = 0,
        sticky = false,
        source = DiscoverSpecSource.CURATOR_MANIFEST,
        drillDown = DiscoverDrillDown.KEYWORD_RESULTS,
    )

    private class FakeLoader(
        private val staticSpecs: List<DiscoverRailSpec>,
        private val freshSpecs: List<DiscoverRailSpec>,
    ) : DiscoverFeedLoader {
        val loadCalls = mutableListOf<String>()
        val gateBySpecId = mutableMapOf<String, CompletableDeferred<Unit>>()

        override suspend fun prepareStaticGeneration(generation: Long) =
            DiscoverGeneration(generation, DiscoverMetadataSource.GENERIC_FALLBACK, "static", staticSpecs)

        override suspend fun invalidateDiscoverCaches(fresh: Boolean) = Unit

        override suspend fun prepareMetadataGeneration(generation: Long, fresh: Boolean) =
            DiscoverGeneration(generation, DiscoverMetadataSource.NETWORK, "fresh", freshSpecs)

        override suspend fun prepareShuffleRingGeneration(generation: Long, epoch: Long) =
            DiscoverGeneration(generation, DiscoverMetadataSource.NETWORK, "ring", freshSpecs)

        override suspend fun loadRail(
            spec: DiscoverRailSpec,
            generation: Long,
            excludedIds: Set<Long>,
        ): DiscoverRailLoadResult {
            loadCalls += spec.id
            gateBySpecId[spec.id]?.await()
            return DiscoverRailLoadResult(
                items = listOf(WorkshopSummary(id = spec.id.hashCode().toLong(), title = "item", author = "author")),
                resolvedTitle = spec.titleArgument,
                metrics = DiscoverRailMetrics(),
            )
        }

        override suspend fun resolveProfilesFor(creatorIds: Set<Long>): Map<Long, com.wallhub.android.core.model.SteamPublicProfile> =
            emptyMap()
    }

    private class FakeFeedbackRepository : DiscoverFeedbackRepository {
        override val feedback = emptyFlow<Map<String, DiscoverRailFeedback>>()
        override suspend fun feedbackFor(railName: String) = DiscoverRailFeedback(railName)
        override suspend fun setLiked(railName: String, liked: Boolean) = Unit
        override suspend fun setDisliked(railName: String, disliked: Boolean) = Unit
        override suspend fun setFavorited(railName: String, favorited: Boolean) = Unit
        override suspend fun weightFor(railName: String) = DiscoverFeedbackWeight()
        override suspend fun weightsFor(railNames: Collection<String>) = emptyMap<String, DiscoverFeedbackWeight>()
        override suspend fun clearFeedback(railName: String) = Unit
        override suspend fun clearAllFeedback() = Unit
    }

    private class FakeSavedQueryRepository : DiscoverSavedQueryRepository {
        override val queries = emptyFlow<List<DiscoverSavedQuery>>()
        override suspend fun upsert(query: DiscoverSavedQuery) = Unit
        override suspend fun remove(queryId: String) = Unit
    }

    private class FakeSettingsRepository : SettingsRepository {
        override val preferences = emptyFlow<AppPreferences>()
        override suspend fun setTheme(theme: ThemePreference) = Unit
        override suspend fun setAccent(accent: AccentPreference, customColor: String?) = Unit
        override suspend fun setHomePreferences(
            pageSize: Int,
            columns: Int,
            multiSelect: Boolean,
            cardAction: HomeCardAction,
            matureContentEnabled: Boolean,
        ) = Unit
        override suspend fun setDownloadPreferences(
            maxConcurrentDownloads: Int,
            chunkDownloadConcurrency: Int,
            proxyUrl: String,
            mediaCacheLimitMb: Int,
        ) = Unit
        override suspend fun setOutputDirectory(treeUri: String, label: String) = Unit
        override suspend fun clearOutputDirectory() = Unit
    }
}