package com.wallhub.android.feature.discover

import com.wallhub.android.TopLevelDestination
import com.wallhub.android.core.model.AccentPreference
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.DiscoverFeedbackRepository
import com.wallhub.android.core.model.DiscoverFeedbackWeight
import com.wallhub.android.core.model.DiscoverRailFeedback
import com.wallhub.android.core.model.DiscoverSavedQuery
import com.wallhub.android.core.model.DiscoverSavedQueryRepository
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamPublicProfile
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.feature.discover.model.DiscoverMetadataSource
import com.wallhub.android.nextDiscoverRefreshRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Regression cover for the two recording-2026-12-23 Discover defects: repeated top taps
 *  stacking refresh generations, and duplicate focus showcase headings. */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverInteractionRegressionTest {
    private val mainDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun topTapsDuringInFlightManualRefreshMergeIntoOneFollowUpRound() = runTest(mainDispatcher) {
        val initGate = CompletableDeferred<Unit>()
        val manualGate = CompletableDeferred<Unit>()
        val loader = FakeLoader(initGate, manualGate)
        val viewModel =
            DiscoverViewModel(loader, FakeFeedbackRepository(), FakeSavedQueryRepository(), FakeSettingsRepository())
        runCurrent()
        initGate.complete(Unit)
        runCurrent()
        assertEquals(1L, viewModel.state.value.generation)

        // Three top taps while the first manual generation is still suspended: exactly one
        // generation total; later taps are ignored, never stacked, never a follow-up round.
        viewModel.manualRefresh()
        viewModel.manualRefresh()
        viewModel.manualRefresh()
        runCurrent()
        assertEquals(2L, viewModel.state.value.generation)

        // The sentinel shuffle ring must not rebuild the feed while a manual generation owns it.
        viewModel.loadMore()
        runCurrent()
        assertEquals(2L, viewModel.state.value.generation)

        manualGate.complete(Unit)
        runCurrent()
        // Settling clears the in-flight flag without scheduling any extra round.
        assertEquals(2L, viewModel.state.value.generation)

        // Once settled, a fresh top tap is valid again.
        viewModel.manualRefresh()
        runCurrent()
        assertEquals(3L, viewModel.state.value.generation)
    }

    @Test
    fun topOfFeedDecisionAcceptsOnlyIndexZeroWithZeroOffset() {
        assertTrue(discoverInteractionAtTop(0, 0))
        assertFalse(discoverInteractionAtTop(3, 0))
        assertFalse(discoverInteractionAtTop(0, 12))
        assertFalse(discoverInteractionAtTop(1, 1))
    }

    @Test
    fun refreshRequestTrackerConsumesFirstAndDistinctNonZeroRequestsOnly() {
        val tracker = DiscoverRefreshRequestTracker()
        assertFalse(tracker.consume(0))
        assertTrue(tracker.consume(1))
        assertFalse(tracker.consume(1))
        assertTrue(tracker.consume(2))
        assertFalse(tracker.consume(2))
        assertTrue(tracker.consume(3))
    }

    @Test
    fun discoverTapCounterIncrementsOnlyWhenAlreadyOnDiscover() {
        assertEquals(
            3,
            nextDiscoverRefreshRequest(
                currentRequest = 2,
                currentDestination = TopLevelDestination.DISCOVER,
                selectedDestination = TopLevelDestination.DISCOVER,
            ),
        )
        assertEquals(
            2,
            nextDiscoverRefreshRequest(
                currentRequest = 2,
                currentDestination = TopLevelDestination.HOME,
                selectedDestination = TopLevelDestination.DISCOVER,
            ),
        )
    }

    @Test
    fun focusShowcaseFoldKeepsOneRailPerFocusCategory() {
        val rows =
            listOf(
                DiscoverRailState(spec = focusSpec("curator:focus-creators", DiscoverCategory.CREATOR_SHOWCASE)),
                DiscoverRailState(spec = focusSpec("curator:focus-creators-dup", DiscoverCategory.CREATOR_SHOWCASE)),
                DiscoverRailState(spec = focusSpec("curator:focus-collections", DiscoverCategory.COLLECTION_SHOWCASE)),
                DiscoverRailState(spec = focusSpec("wallpaper:trending", DiscoverCategory.WALLPAPER)),
            )
        val folded = foldFocusShowcases(rows)
        assertEquals(3, folded.size)
        assertEquals(1, folded.count { it.spec.category == DiscoverCategory.CREATOR_SHOWCASE })
        assertEquals(1, folded.count { it.spec.category == DiscoverCategory.COLLECTION_SHOWCASE })
    }

    private class FakeLoader(
        private val initGate: CompletableDeferred<Unit>,
        private val manualGate: CompletableDeferred<Unit>,
    ) : DiscoverFeedLoader {
        override suspend fun prepareStaticGeneration(generation: Long): DiscoverGeneration {
            if (generation == 1L) initGate.await() else manualGate.await()
            return generation(generation)
        }

        override suspend fun invalidateDiscoverCaches(fresh: Boolean) = Unit

        override suspend fun prepareMetadataGeneration(generation: Long, fresh: Boolean): DiscoverGeneration =
            generation(generation)

        override suspend fun prepareShuffleRingGeneration(generation: Long, epoch: Long): DiscoverGeneration =
            generation(generation)

        override suspend fun loadRail(
            spec: DiscoverRailSpec,
            generation: Long,
            excludedIds: Set<Long>,
        ): DiscoverRailLoadResult =
            DiscoverRailLoadResult(items = emptyList(), resolvedTitle = null, metrics = DiscoverRailMetrics())

        override suspend fun resolveProfilesFor(creatorIds: Set<Long>): Map<Long, SteamPublicProfile> = emptyMap()

        private fun generation(generation: Long) =
            DiscoverGeneration(
                generation = generation,
                metadataSource = DiscoverMetadataSource.GENERIC_FALLBACK,
                metadataVersion = "test",
                specs = listOf(focusSpec("wallpaper:trending", DiscoverCategory.WALLPAPER)),
            )
    }

    private class FakeFeedbackRepository : DiscoverFeedbackRepository {
        override val feedback: Flow<Map<String, DiscoverRailFeedback>> = MutableStateFlow(emptyMap())

        override suspend fun feedbackFor(railName: String) = DiscoverRailFeedback(railName)

        override suspend fun setLiked(railName: String, liked: Boolean) = Unit

        override suspend fun setDisliked(railName: String, disliked: Boolean) = Unit

        override suspend fun setFavorited(railName: String, favorited: Boolean) = Unit

        override suspend fun weightFor(railName: String) = DiscoverFeedbackWeight()

        override suspend fun weightsFor(railNames: Collection<String>): Map<String, DiscoverFeedbackWeight> = emptyMap()

        override suspend fun clearFeedback(railName: String) = Unit

        override suspend fun clearAllFeedback() = Unit
    }

    private class FakeSavedQueryRepository : DiscoverSavedQueryRepository {
        override val queries: Flow<List<DiscoverSavedQuery>> = MutableStateFlow(emptyList())

        override suspend fun upsert(query: DiscoverSavedQuery) = Unit

        override suspend fun remove(queryId: String) = Unit
    }

    private class FakeSettingsRepository : SettingsRepository {
        override val preferences: Flow<AppPreferences> = MutableStateFlow(AppPreferences())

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

private fun focusSpec(id: String, category: DiscoverCategory) =
    DiscoverRailSpec(
        id = id,
        category = category,
        semantic = id,
        titleKind = DiscoverTitleKind.CREATOR,
        queryPlan =
            DiscoverQueryPlan(
                descriptorId = id,
                semantic = id,
                query = null,
                fidelity = DiscoverQueryFidelity.EXACT,
            ),
        priority = 1f,
        weight = 1,
        sticky = false,
        source = DiscoverSpecSource.CURATOR_MANIFEST,
        drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
    )