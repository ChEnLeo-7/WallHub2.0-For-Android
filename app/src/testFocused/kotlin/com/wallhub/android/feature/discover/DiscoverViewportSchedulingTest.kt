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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import android.os.Looper
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Regression for true viewport-driven rail dispatch: nothing dispatches before the screen
 * reports visible rails; visible queued rails fill idle capacity immediately on a viewport
 * change; a settled viewport releases the furthest off-screen in-flight load when visible
 * queued rails need capacity; off-screen rails never dispatch; and with nothing executable
 * the scheduler returns without spinning.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DiscoverViewportSchedulingTest {
    private fun pump() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(VIEWPORT_DEBOUNCE_SETTLE_MS))
    }

    @Test
    fun `viewport arrival dispatches visible rails and settles releases off-screen loads`() {
        val gates =
            listOf("rail-far0", "rail-far1", "rail-far2", "rail-near").associateWith { CompletableDeferred<Unit>() }
        val loader = FakeLoader(staticSpecs = listOf(spec("rail-far0"), spec("rail-far1"), spec("rail-far2"), spec("rail-near")))
        loader.gateBySpecId.putAll(gates)
        val viewModel = viewModel(loader)
        viewModel.setVisible(true)
        pump()

        viewModel.refresh(freshNetwork = true)
        pump()
        // No viewport reported yet: nothing may dispatch on its own.
        assertTrue(loader.loadCalls.isEmpty())
        assertEquals(4, viewModel.state.value.rails.count { it.loadState == DiscoverRailLoadState.QUEUED })

        // Three visible rails fill all capacity immediately, no viewport settle needed.
        viewModel.setViewport(setOf("rail-far0", "rail-far1", "rail-far2"), anchorIndex = 0)
        pump()
        assertEquals(listOf("rail-far0", "rail-far1", "rail-far2"), loader.loadCalls)

        // The viewport settles on the nearest rail: capacity is full, so after the debounce
        // window the furthest off-screen load is released and the visible rail takes its slot.
        viewModel.setViewport(setOf("rail-near"), anchorIndex = 3)
        settle()
        pump()

        val railsById = viewModel.state.value.rails.associateBy { it.spec.id }
        assertEquals(DiscoverRailLoadState.LOADING, railsById["rail-near"]?.loadState)
        assertEquals(DiscoverRailLoadState.QUEUED, railsById["rail-far0"]?.loadState)
        assertEquals(DiscoverRailLoadState.LOADING, railsById["rail-far1"]?.loadState)
        assertEquals(DiscoverRailLoadState.LOADING, railsById["rail-far2"]?.loadState)
        assertEquals(listOf("rail-far0", "rail-far1", "rail-far2", "rail-near"), loader.loadCalls)

        // Settling the visible rail and the retained off-screen loads; the released far rail
        // is now off-screen again and must not re-dispatch.
        gates.getValue("rail-near").complete(Unit)
        gates.getValue("rail-far1").complete(Unit)
        gates.getValue("rail-far2").complete(Unit)
        pump()

        val settled = viewModel.state.value.rails.associateBy { it.spec.id }
        assertEquals(DiscoverRailLoadState.READY, settled["rail-near"]?.loadState)
        assertEquals(DiscoverRailLoadState.READY, settled["rail-far1"]?.loadState)
        assertEquals(DiscoverRailLoadState.READY, settled["rail-far2"]?.loadState)
        assertEquals(DiscoverRailLoadState.QUEUED, settled["rail-far0"]?.loadState)
        assertEquals(1, loader.loadCalls.count { it == "rail-near" })
    }

    @Test
    fun `off-screen queued rails never dispatch and nothing is released without visible demand`() {
        val gateFar = CompletableDeferred<Unit>()
        val loader = FakeLoader(staticSpecs = listOf(spec("rail-far"), spec("rail-near")))
        loader.gateBySpecId["rail-far"] = gateFar
        val viewModel = viewModel(loader)
        viewModel.setVisible(true)
        pump()

        viewModel.setViewport(setOf("rail-far"), anchorIndex = 0)
        viewModel.refresh(freshNetwork = true)
        pump()
        // Only the visible rail dispatches; the off-screen queued rail waits for its viewport.
        assertEquals(listOf("rail-far"), loader.loadCalls)

        // A settled viewport with no visible queued rail must not cancel anything.
        settle()
        pump()
        assertEquals(listOf("rail-far"), loader.loadCalls)

        gateFar.complete(Unit)
        pump()
        val settled = viewModel.state.value.rails.associateBy { it.spec.id }
        assertEquals(DiscoverRailLoadState.READY, settled["rail-far"]?.loadState)
        assertEquals(DiscoverRailLoadState.QUEUED, settled["rail-near"]?.loadState)
    }

    @Test
    fun `without viewport input nothing dispatches and each viewport switch drives dispatch`() {
        val gateFirst = CompletableDeferred<Unit>()
        val loader = FakeLoader(staticSpecs = listOf(spec("rail-first"), spec("rail-second")))
        loader.gateBySpecId["rail-first"] = gateFirst
        val viewModel = viewModel(loader)
        viewModel.setVisible(true)
        pump()

        viewModel.refresh(freshNetwork = true)
        pump()
        // Legacy adaptation: no viewport reported means no dispatch at all.
        assertTrue(loader.loadCalls.isEmpty())

        viewModel.setViewport(setOf("rail-second"), anchorIndex = 1)
        pump()
        assertEquals(listOf("rail-second"), loader.loadCalls)

        viewModel.setViewport(setOf("rail-first"), anchorIndex = 0)
        pump()
        // Idle capacity existed while rail-second was gated, so the newly visible rail
        // dispatches immediately instead of waiting for the in-flight load to settle.
        assertEquals(listOf("rail-second", "rail-first"), loader.loadCalls)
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
    ) : DiscoverFeedLoader {
        val loadCalls = mutableListOf<String>()
        val gateBySpecId = mutableMapOf<String, CompletableDeferred<Unit>>()

        override suspend fun prepareStaticGeneration(generation: Long) =
            DiscoverGeneration(generation, DiscoverMetadataSource.GENERIC_FALLBACK, "static", staticSpecs)

        override suspend fun invalidateDiscoverCaches(fresh: Boolean) = Unit

        override suspend fun prepareMetadataGeneration(generation: Long, fresh: Boolean) =
            DiscoverGeneration(generation, DiscoverMetadataSource.NETWORK, "fresh", staticSpecs)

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

    companion object {
        private const val VIEWPORT_DEBOUNCE_SETTLE_MS = 500L
    }
}