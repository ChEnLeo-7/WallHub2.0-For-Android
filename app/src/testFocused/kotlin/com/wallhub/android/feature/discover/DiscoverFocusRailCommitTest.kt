package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.DiscoverFeedbackRepository
import com.wallhub.android.core.model.DiscoverRailFeedback
import com.wallhub.android.core.model.DiscoverSavedQuery
import com.wallhub.android.core.model.DiscoverSavedQueryRepository
import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamPublicProfile
import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverFocusRailCommitTest {
    @Test
    fun `focus result committed after a compatible spec replacement migrates onto the current row`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var viewModel: DiscoverViewModel? = null
            try {
                val specV1 = focusSpec(children = childSpecs(3))
                val specV2 = focusSpec(children = childSpecs(3).reversed())
                val loader = FakeDiscoverFeedLoader(bootstrap = generation(1L, listOf(specV1)))
                loader.metadataGate = CompletableDeferred()
                viewModel = viewModel(loader)
                runCurrent()
                viewModel.setVisible(true)
                runCurrent()
                viewModel.setViewport(setOf(specV1.id), 0)
                runCurrent()
                assertEquals(listOf(specV1), loader.loadCalls)

                loader.metadataGate!!.complete(generation(2L, listOf(specV2)))
                runCurrent()
                assertTrue(
                    viewModel.state.value.rails.single().spec.children.first().id == "child-3",
                    "swapMissing rowChildren=" + viewModel.state.value.rails.single().spec.children.map { it.id } + " loadState=" + viewModel.state.value.rails.single().loadState,
                )
                assertEquals(listOf(specV1), loader.loadCalls)

                // The compatible swap drops the stale cached-generation result; once the
                // stale job settles, the fresh dispatch for the current spec runs.
                loader.gates.getValue(loader.keyOf(specV1)).complete(loadResult(20, "v1"))
                runCurrent()
                assertEquals(listOf(specV1.id, specV2.id), loader.loadCalls.map { it.id }, "rails=" + viewModel.state.value.rails.map { it.spec.id + "/" + it.spec.children.firstOrNull()?.id + "/" + it.loadState })

                loader.gates.getValue(loader.keyOf(specV2)).complete(loadResult(20, "v2"))
                runCurrent()
                val final = viewModel.state.value.rails.single()
                println(
                    "TEST1-DEBUG finalTitles=" + final.items.take(3).map { it.title } +
                        " loadState=" + final.loadState +
                        " rowChildren=" + final.spec.children.map { it.id } +
                        " loadCalls=" + loader.loadCalls.map { it.queryPlan.query?.days } +
                        " gates=" + loader.gates.keys +
                        " gateV1Done=" + loader.gates.getValue(loader.keyOf(specV1)).isCompleted +
                        " gateV2Done=" + loader.gates.getValue(loader.keyOf(specV2)).isCompleted,
                )
                assertEquals(DiscoverRailLoadState.READY, final.loadState)
                assertEquals(20, final.items.size)
                assertTrue(
                    final.items.size == 20,
                    "finalTitles=" + final.items.take(3).map { it.title } +
                        " loadState=" + final.loadState +
                        " rowChildren=" + final.spec.children.map { it.id } +
                        " loadCallsDays=" + loader.loadCalls.map { it.queryPlan.query?.days } +
                        " gates=" + loader.gates.keys +
                        " gateV2Done=" + loader.gates.getValue(loader.keyOf(specV2)).isCompleted,
                )
                assertEquals(20, final.featuredItems.size)
                assertEquals(listOf(specV1.id, specV2.id), loader.loadCalls.map { it.id })
            } finally {
                testScheduler.advanceUntilIdle()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `incompatible spec replacement drops the stale result and re-dispatches the current query`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var viewModel: DiscoverViewModel? = null
            try {
                val specV1 = focusSpec(days = 30, children = childSpecs(2))
                val specV2 = focusSpec(days = 60, children = childSpecs(2))
                val loader = FakeDiscoverFeedLoader(bootstrap = generation(1L, listOf(specV1)))
                loader.metadataGate = CompletableDeferred()
                viewModel = viewModel(loader)
                runCurrent()
                viewModel.setVisible(true)
                runCurrent()
                viewModel.setViewport(setOf(specV1.id), 0)
                runCurrent()

                loader.metadataGate!!.complete(generation(2L, listOf(specV2)))
                runCurrent()
                assertEquals(listOf(specV1), loader.loadCalls)

                // Incompatible contract: the stale result is dropped and the row re-queues;
                // the fresh dispatch for the current query runs once the stale job settles.
                loader.gates.getValue(loader.keyOf(specV1)).complete(loadResult(2, "stale"))
                runCurrent()
                assertEquals(listOf(specV1.id, specV2.id), loader.loadCalls.map { it.id })

                loader.gates.getValue(loader.keyOf(specV2)).complete(loadResult(2, "fresh"))
                runCurrent()
                val final = viewModel.state.value.rails.single()
                assertEquals(DiscoverRailLoadState.READY, final.loadState)
                assertEquals(2, final.items.size)
                assertEquals(2, loader.loadCalls.size)
            } finally {
                testScheduler.advanceUntilIdle()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `progressive focus slots fill items and featured items while the rail is loading`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var viewModel: DiscoverViewModel? = null
            try {
                val spec = focusSpec(children = childSpecs(2))
                val loader = FakeDiscoverFeedLoader(bootstrap = generation(1L, listOf(spec)))
                loader.gates[loader.keyOf(spec)] = CompletableDeferred()
                viewModel = viewModel(loader)
                runCurrent()
                viewModel.setVisible(true)
                runCurrent()
                viewModel.setViewport(setOf(spec.id), 0)
                runCurrent()
                loader.hook?.invoke(spec.id, viewModel.state.value.generation, 0, WorkshopSummary(id = 11L, title = "slot-0", author = "author"))
                runCurrent()
                val loading = viewModel.state.value.rails.single()
                assertEquals(DiscoverRailLoadState.LOADING, loading.loadState, "hook=${loader.hook != null} state=${viewModel.state.value}")
                assertEquals(
                    listOf(11L),
                    loading.items.map { it.id },
                    "hook=${loader.hook != null} loadState=${loading.loadState} items=${loading.items.size} children=${loading.spec.children.size} gen=${viewModel.state.value.generation}",
                )
                assertEquals(1, loading.featuredItems.size)
                assertEquals(11L, loading.featuredItems.single().cover.id)

                loader.gates.getValue(loader.keyOf(spec)).complete(loadResult(2, "final"))
                runCurrent()
                val ready = viewModel.state.value.rails.single()
                assertEquals(DiscoverRailLoadState.READY, ready.loadState)
                assertEquals(2, ready.items.size)
                assertEquals(2, ready.featuredItems.size)
            } finally {
                testScheduler.advanceUntilIdle()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `showcase empty resolution requeues bounded times then viewport reentry reloads`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var viewModel: DiscoverViewModel? = null
            try {
                val spec = focusSpec(children = childSpecs(2))
                val loader = FakeDiscoverFeedLoader(bootstrap = generation(1L, listOf(spec)))
                viewModel = viewModel(loader)
                runCurrent()
                viewModel.setVisible(true)
                runCurrent()
                viewModel.setViewport(setOf(spec.id), 0)
                runCurrent()
                assertEquals(1, loader.loadCalls.size)
                val emptyResult =
                    DiscoverRailLoadResult(
                        items = emptyList(),
                        resolvedTitle = null,
                        metrics = DiscoverRailMetrics(resultCount = 0),
                        featuredItems = emptyList(),
                    )
                loader.gates.getOrPut(loader.keyOf(spec)) { CompletableDeferred() }.complete(emptyResult)
                repeat(4) { runCurrent() }
                val afterEmpty = viewModel.state.value.rails.single()
                assertEquals(DiscoverRailLoadState.EMPTY, afterEmpty.loadState, "loadCalls=" + loader.loadCalls.size)
                assertTrue(loader.loadCalls.size >= 3, "bounded requeue expected, calls=" + loader.loadCalls.size)
                // Deep-scroll re-entry gives the empty focus rail one fresh dispatch cycle.
                viewModel.setViewport(emptySet(), 0)
                runCurrent()
                viewModel.setViewport(setOf(spec.id), 0)
                repeat(3) { runCurrent() }
                assertTrue(loader.loadCalls.size >= 4, "viewport reentry must redispatch, calls=" + loader.loadCalls.size)
                assertEquals(1, viewModel.state.value.rails.size)
            } finally {
                testScheduler.advanceUntilIdle()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `aggregate curator showcases folds duplicate focus ids to one spec`() {
        val dup = focusSpec(children = childSpecs(2))
        val out =
            aggregateCuratorShowcases(
                listOf(dup, dup.copy(children = childSpecs(2).reversed()), childSpecs(1).first()),
            )
        assertEquals(1, out.count { it.id == dup.id })
    }

    @Test
    fun `duplicate focus showcase specs fold into a single rail row`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var viewModel: DiscoverViewModel? = null
            try {
                val focusA = focusSpec(children = childSpecs(2))
                val focusB = focusSpec(children = childSpecs(2).reversed())
                val loader =
                    FakeDiscoverFeedLoader(
                        bootstrap = generation(1L, listOf(focusA, focusB, childSpecs(1).first())),
                    )
                viewModel = viewModel(loader)
                runCurrent()
                val rails = viewModel.state.value.rails
                assertEquals(1, rails.count { it.spec.id == focusA.id })
                assertEquals(rails.size, rails.distinctBy { it.spec.id }.size)
            } finally {
                testScheduler.advanceUntilIdle()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `settings observer refresh and immediate manual refresh collapse into one generation`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var viewModel: DiscoverViewModel? = null
            try {
                val spec = focusSpec(children = childSpecs(2))
                val loader = FakeDiscoverFeedLoader(bootstrap = generation(1L, listOf(spec)))
                viewModel = viewModel(loader)
                runCurrent()
                viewModel.refresh(preserveCommittedRows = false, freshNetwork = true)
                runCurrent()
                assertEquals(1L, viewModel.state.value.generation)
                assertEquals(1, viewModel.state.value.rails.size)
            } finally {
                testScheduler.advanceUntilIdle()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `empty successful focus result commits the empty state`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var viewModel: DiscoverViewModel? = null
            try {
                val spec = focusSpec(children = childSpecs(1))
                val loader = FakeDiscoverFeedLoader(bootstrap = generation(1L, listOf(spec)))
                viewModel = viewModel(loader)
                runCurrent()
                viewModel.setVisible(true)
                runCurrent()
                viewModel.setViewport(setOf(spec.id), 0)
                runCurrent()
                loader.gates.getValue(loader.keyOf(spec)).complete(loadResult(0, "empty"))
                runCurrent()
                val rail = viewModel.state.value.rails.single()
                assertEquals(DiscoverRailLoadState.EMPTY, rail.loadState)
                assertTrue(rail.items.isEmpty())
            } finally {
                testScheduler.advanceUntilIdle()
                Dispatchers.resetMain()
            }
        }

    private fun viewModel(loader: FakeDiscoverFeedLoader): DiscoverViewModel =
        DiscoverViewModel(
            coordinator = loader,
            feedbackRepository = FakeFeedbackRepository(),
            savedQueryRepository = FakeSavedQueryRepository(),
            settingsRepository =
                Proxy.newProxyInstance(
                    SettingsRepository::class.java.classLoader,
                    arrayOf(SettingsRepository::class.java),
                ) { _, method, _ ->
                    if (method.name == "getPreferences") MutableStateFlow(com.wallhub.android.core.model.AppPreferences()) else null
                } as SettingsRepository,
        )

    private fun generation(
        value: Long,
        specs: List<DiscoverRailSpec>,
    ) = DiscoverGeneration(value, com.wallhub.android.feature.discover.model.DiscoverMetadataSource.GENERIC_FALLBACK, "test", specs)

    private fun focusSpec(
        days: Int = 30,
        children: List<DiscoverRailSpec> = emptyList(),
    ) =
        DiscoverRailSpec(
            id = "curator:focus-creators",
            category = DiscoverCategory.CREATOR_SHOWCASE,
            semantic = "creator_showcase",
            titleKind = DiscoverTitleKind.CREATOR,
            queryPlan =
                DiscoverQueryPlan(
                    descriptorId = "showcase",
                    semantic = "creator_showcase",
                    query = WorkshopBrowseQuery(days = days),
                    fidelity = DiscoverQueryFidelity.UNSUPPORTED,
                ),
            priority = 0.8f,
            weight = children.size.coerceAtLeast(1),
            sticky = true,
            source = DiscoverSpecSource.CURATOR_MANIFEST,
            drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
            children = children,
        )

    private fun childSpecs(count: Int) =
        (1..count).map { index ->
            DiscoverRailSpec(
                id = "child-$index",
                category = DiscoverCategory.CREATOR,
                semantic = "creator",
                titleKind = DiscoverTitleKind.CREATOR,
                queryPlan =
                    DiscoverQueryPlan(
                        descriptorId = "child-$index",
                        semantic = "creator",
                        query = WorkshopBrowseQuery(),
                        fidelity = DiscoverQueryFidelity.EXACT,
                    ),
                priority = 0f,
                weight = 1,
                sticky = false,
                source = DiscoverSpecSource.CURATOR_MANIFEST,
                drillDown = DiscoverDrillDown.CREATOR_RESULTS,
                coverSubmission = 100L + index,
            )
        }

    private fun loadResult(
        count: Int,
        tag: String,
    ): DiscoverRailLoadResult {
        val items =
            (1..count).map { index ->
                WorkshopSummary(id = 10L * index + 1L, title = "$tag-$index", author = "author")
            }
        val featured =
            items.map { summary ->
                DiscoverFeaturedItem(
                    spec = focusSpec(children = childSpecs(1)),
                    cover = summary,
                    title = summary.title,
                )
            }
        return DiscoverRailLoadResult(
            items = items,
            resolvedTitle = null,
            metrics = DiscoverRailMetrics(resultCount = items.size),
            featuredItems = featured,
        )
    }

    private class FakeDiscoverFeedLoader(
        bootstrap: DiscoverGeneration,
    ) : DiscoverFeedLoader {
        val loadCalls = mutableListOf<DiscoverRailSpec>()
        val gates = mutableMapOf<String, CompletableDeferred<DiscoverRailLoadResult>>()
        var metadataGate: CompletableDeferred<DiscoverGeneration>? = null
        var hook: ((String, Long, Int, WorkshopSummary) -> Unit)? = null
        private val bootstrapGeneration = bootstrap

        override fun setFeaturedSlotHook(hook: ((String, Long, Int, WorkshopSummary) -> Unit)?) {
            this.hook = hook
        }

        override suspend fun prepareStaticGeneration(generation: Long): DiscoverGeneration = bootstrapGeneration

        override suspend fun invalidateDiscoverCaches(fresh: Boolean) = Unit

        override suspend fun prepareCachedMetadataGeneration(generation: Long): DiscoverGeneration? = null

        override suspend fun prepareMetadataGeneration(
            generation: Long,
            fresh: Boolean,
        ): DiscoverGeneration {
            metadataGate?.let { return it.await() }
            return bootstrapGeneration
        }

        override suspend fun prepareShuffleRingGeneration(
            generation: Long,
            epoch: Long,
        ): DiscoverGeneration = bootstrapGeneration

        override suspend fun loadRail(
            spec: DiscoverRailSpec,
            generation: Long,
            excludedIds: Set<Long>,
        ): DiscoverRailLoadResult {
            loadCalls += spec
            return gates.getOrPut(keyOf(spec)) { CompletableDeferred() }.await()
        }

        fun keyOf(spec: DiscoverRailSpec): String =
            "#"

        override suspend fun resolveProfilesFor(creatorIds: Set<Long>): Map<Long, SteamPublicProfile> = emptyMap()
    }

    private class FakeFeedbackRepository : DiscoverFeedbackRepository {
        override val feedback: Flow<Map<String, DiscoverRailFeedback>> = MutableStateFlow(emptyMap())
        override suspend fun feedbackFor(railName: String): DiscoverRailFeedback = DiscoverRailFeedback(railName.ifBlank { "rail" })
        override suspend fun setLiked(railName: String, liked: Boolean) = Unit
        override suspend fun setDisliked(railName: String, disliked: Boolean) = Unit
        override suspend fun setFavorited(railName: String, favorited: Boolean) = Unit
        override suspend fun weightFor(railName: String) = com.wallhub.android.core.model.DiscoverFeedbackWeight()
        override suspend fun weightsFor(railNames: Collection<String>): Map<String, com.wallhub.android.core.model.DiscoverFeedbackWeight> = emptyMap()
        override suspend fun clearFeedback(railName: String) = Unit
        override suspend fun clearAllFeedback() = Unit
    }

    private class FakeSavedQueryRepository : DiscoverSavedQueryRepository {
        override val queries: Flow<List<DiscoverSavedQuery>> = MutableStateFlow(emptyList())
        override suspend fun upsert(query: DiscoverSavedQuery) = Unit
        override suspend fun remove(queryId: String) = Unit
    }
}