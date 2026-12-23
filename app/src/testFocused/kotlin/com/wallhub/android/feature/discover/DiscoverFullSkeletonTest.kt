package com.wallhub.android.feature.discover

import android.os.Looper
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
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Full-manifest lightweight skeleton regression: every manifest spec commits as a row from the
 *  start (no 8-rail initial cap, no 25-rail eviction deleting the top rows), only visible rails
 *  dispatch, and a fresh manifest replacement preserves unchanged committed rows by stable id so
 *  the scrolled range never resets and unchanged rails never re-query. */
@RunWith(RobolectricTestRunner::class)
class DiscoverFullSkeletonTest {
    private fun pump() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `full manifest commits every rail and only visible rails dispatch`() {
        val specs = (1..12).map { spec("rail-$it") }
        val loader = FakeLoader(staticSpecs = specs)
        specs.take(3).forEach { loader.gateBySpecId[it.id] = CompletableDeferred() }
        val viewModel = viewModel(loader)
        viewModel.setVisible(true)
        viewModel.setViewport(setOf("rail-1", "rail-2", "rail-3"), anchorIndex = 0)

        viewModel.refresh(freshNetwork = true)
        pump()

        val rails = viewModel.state.value.rails
        // No initial cap: all 12 manifest rows exist in stable order from the start.
        assertEquals(12, rails.size)
        assertEquals(specs.map { it.id }, rails.map { it.spec.id })
        val byId = rails.associateBy { it.spec.id }
        assertEquals(DiscoverRailLoadState.LOADING, byId["rail-1"]?.loadState)
        assertEquals(DiscoverRailLoadState.LOADING, byId["rail-3"]?.loadState)
        assertEquals(DiscoverRailLoadState.QUEUED, byId["rail-4"]?.loadState)
        assertEquals(DiscoverRailLoadState.QUEUED, byId["rail-12"]?.loadState)
        assertEquals(listOf("rail-1", "rail-2", "rail-3"), loader.loadCalls)

        // Settling the visible loads does not dispatch off-screen rows without viewport demand.
        specs.take(3).forEach { loader.gateBySpecId.getValue(it.id).complete(Unit) }
        pump()
        assertEquals(listOf("rail-1", "rail-2", "rail-3"), loader.loadCalls)
        assertEquals(DiscoverRailLoadState.READY, viewModel.state.value.rails[0].loadState)
    }

    @Test
    fun `manifest replacement preserves unchanged ready rows without resetting the range`() {
        val firstSpecs = listOf(spec("rail-a"), spec("rail-b"))
        val freshSpecs = listOf(spec("rail-b"), spec("rail-c"))
        val loader = FakeLoader(staticSpecs = firstSpecs, freshSpecs = freshSpecs)
        loader.gateBySpecId["rail-b"] = CompletableDeferred()
        val viewModel = viewModel(loader)
        viewModel.setVisible(true)
        // Only rail-b is visible, so only it ever queries; rail-a stays off-screen queued.
        viewModel.setViewport(setOf("rail-b"), anchorIndex = 0)

        viewModel.refresh(freshNetwork = true)
        pump()
        assertEquals(listOf("rail-b"), loader.loadCalls)
        loader.gateBySpecId.getValue("rail-b").complete(Unit)
        pump()

        // The fresh manifest replaces the committed range: unchanged rail-b stays ready with
        // its loaded items (no re-query), the new rail-c queues, and the removed rail-a drops.
        viewModel.refresh(freshNetwork = true)
        pump()
        val rails = viewModel.state.value.rails
        assertEquals(listOf("rail-b", "rail-c"), rails.map { it.spec.id })
        assertEquals(DiscoverRailLoadState.READY, rails[0].loadState)
        assertEquals(1, rails[0].items.size)
        assertEquals(DiscoverRailLoadState.QUEUED, rails[1].loadState)
        // rail-c is off-screen and rail-b is unchanged-ready: no additional query fires.
        assertEquals(listOf("rail-b"), loader.loadCalls)
    }

    private fun viewModel(loader: DiscoverFeedLoader) = DiscoverViewModel(
        coordinator = loader,
        feedbackRepository = FakeFeedbackRepository(),
        savedQueryRepository = FakeSavedQueryRepository(),
        settingsRepository = FakeSettingsRepository(),
    )

    private fun spec(id: String) = DiscoverRailSpec(
        id = id,
        category = DiscoverCategory.KEYWORD,
        semantic = id,
        titleKind = DiscoverTitleKind.KEYWORD,
        titleArgument = id,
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
        private val freshSpecs: List<DiscoverRailSpec> = staticSpecs,
    ) : DiscoverFeedLoader {
        val loadCalls = mutableListOf<String>()
        val gateBySpecId = mutableMapOf<String, CompletableDeferred<Unit>>()

        override suspend fun prepareStaticGeneration(generation: Long) =
            DiscoverGeneration(generation, DiscoverMetadataSource.GENERIC_FALLBACK, "static", staticSpecs)

        override suspend fun invalidateDiscoverCaches(fresh: Boolean) = Unit

        override suspend fun prepareMetadataGeneration(generation: Long, fresh: Boolean) =
            DiscoverGeneration(generation, DiscoverMetadataSource.NETWORK, "fresh", freshSpecs)

        override suspend fun prepareShuffleRingGeneration(generation: Long, epoch: Long) =
            DiscoverGeneration(generation, DiscoverMetadataSource.NETWORK, "ring", staticSpecs)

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