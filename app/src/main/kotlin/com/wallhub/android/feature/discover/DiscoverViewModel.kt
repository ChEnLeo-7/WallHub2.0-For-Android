package com.wallhub.android.feature.discover

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wallhub.android.core.model.DiscoverFeedbackRepository
import com.wallhub.android.core.model.DiscoverSavedQuery
import com.wallhub.android.core.model.DiscoverSavedQueryCategory
import com.wallhub.android.core.model.DiscoverSavedQueryRepository
import com.wallhub.android.core.model.DiscoverSavedQuerySource
import com.wallhub.android.core.model.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlin.math.absoluteValue
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@HiltViewModel
class DiscoverViewModel
    @Inject
    constructor(
        private val coordinator: DiscoverFeedLoader,
        private val feedbackRepository: DiscoverFeedbackRepository,
        private val savedQueryRepository: DiscoverSavedQueryRepository,
        settingsRepository: SettingsRepository,
    ) : ViewModel() {
        private val mutableState = MutableStateFlow(DiscoverFeedState())
        val state: StateFlow<DiscoverFeedState> = mutableState.asStateFlow()

        private var generationSpecs: List<DiscoverRailSpec> = emptyList()
        private var nextSpecIndex = 0
        // Viewport-driven dispatch: the set of rail ids intersecting the viewport (derived
        // from LazyList keys by the screen) gets first pick among queued rails; the last
        // visible row index only breaks distance ties for pending specs not committed yet.
        private var viewportAnchorIndex = 0
        private var visibleRailIds: Set<String> = emptySet()
        private var viewportReleaseJob: Job? = null
        private val loadJobs = mutableMapOf<String, Job>()
        private val emptyShowcaseAttempts = mutableMapOf<String, Int>()
        // Blocks completion-driven reschedules while jobs are being cancelled and cleared,
        // so a synchronous cache-hit completion cannot dispatch into a half-cleared pool.
        private var dispatchSuppressed = false
        private val dispatchedSpecIds = mutableSetOf<String>()
        private var generationJob: Job? = null
        private var metadataJob: Job? = null
        private var visible = false
        private var generationStartedAtMillis = 0L
        private var firstReadyLogged = false
        private val suppressedFeedbackKeys = mutableSetOf<String>()
        private val refreshRequests = DiscoverRefreshRequestTracker()
        private var manualRefreshInFlight = false
        private var manualRefreshGeneration = Long.MIN_VALUE

        init {
            viewModelScope.launch {
                feedbackRepository.feedback.collect { feedback ->
                    mutableState.value = mutableState.value.copy(feedback = feedback)
                }
            }
            viewModelScope.launch {
                var previousMatureContentEnabled: Boolean? = null
                settingsRepository.preferences
                    .map { it.steamWorkshopDataSource to it.matureContentEnabled }
                    .distinctUntilChanged()
                    .collect { policy ->
                        val policyTightened = previousMatureContentEnabled == true && !policy.second
                        previousMatureContentEnabled = policy.second
                        refresh(preserveCommittedRows = !policyTightened)
                    }
            }
        }

        /** Consumes a bottom-navigation request once for this restored Discover back-stack entry. */
        fun consumeRefreshRequest(request: Int): Boolean = refreshRequests.consume(request)

        private var lastRefreshAtMillis = 0L

        /** Top-level Discover tap with the feed committed at top: one manual fresh generation.
         *  Taps arriving while a manual generation is still in flight are ignored outright:
         *  the user already asked for a refresh and must not stack extra requests before it
         *  lands. After settling, a new tap refreshes again. */
        fun manualRefresh() {
            if (manualRefreshInFlight) return
            startManualRefresh()
        }

        private fun startManualRefresh() {
            manualRefreshInFlight = true
            val before = mutableState.value.generation
            refresh(preserveCommittedRows = false, freshNetwork = true)
            if (mutableState.value.generation == before) {
                // Settling window or policy collapsed the request; do not stay in flight.
                manualRefreshInFlight = false
            } else {
                manualRefreshGeneration = mutableState.value.generation
            }
        }

        /** Manual-refresh lifecycle: the metadata/bootstrap round owns the in-flight flag;
         *  when it settles for the generation that requested it, clear the flag so the next
         *  top tap is a fresh manual request. */
        private fun settleManualRefreshIfCurrent() {
            if (mutableState.value.generation != manualRefreshGeneration) return
            manualRefreshInFlight = false
        }

        fun refresh(preserveCommittedRows: Boolean = true, freshNetwork: Boolean = false) {
            // Launch-time settings emissions can fire twice within seconds; a second
            // generation inside the settling window only duplicates every rail load,
            // so collapse them into the first generation while the feed is still fresh.
            val nowMillis = System.currentTimeMillis()
            if (!freshNetwork &&
                mutableState.value.rails.isNotEmpty() &&
                nowMillis - lastRefreshAtMillis < 6_000L
            ) {
                return
            }
            // Launch-time settings refresh plus a manual fresh-network tap inside the
            // settling window are one user intent: collapse into a single generation
            // while the feed has not committed content yet, empty rails included.
            if (
                freshNetwork &&
                mutableState.value.rails.isEmpty() &&
                nowMillis - lastRefreshAtMillis < 6_000L
            ) {
                return
            }
            lastRefreshAtMillis = nowMillis
            // Block six: caches go cold only with a fresh manifest round-trip.
            viewModelScope.launch { coordinator.invalidateDiscoverCaches(freshNetwork) }
            // Suppress completion-driven reschedules while the old pool is torn down:
            // cancelling a suspended load runs its cancellation branch inline, and a
            // synchronous reschedule there would dispatch into the half-reset feed.
            dispatchSuppressed = true
            try {
                generationJob?.cancel()
                metadataJob?.cancel()
                loadJobs.values.forEach(Job::cancel)
                viewportReleaseJob?.cancel()
                viewportReleaseJob = null
                loadJobs.clear()
            } finally {
                dispatchSuppressed = false
            }
            generationSpecs = emptyList()
            nextSpecIndex = 0
            dispatchedSpecIds.clear()
            val previous = mutableState.value
            val retainedRows = if (preserveCommittedRows) previous.rails else emptyList()
            val refreshState = previous.beginDiscoverRefresh(preserveCommittedRows)
            val generation = refreshState.generation
            generationStartedAtMillis = System.currentTimeMillis()
            firstReadyLogged = false
            emptyShowcaseAttempts.clear()
            mutableState.value = refreshState
            var bootstrapPrepared: DiscoverGeneration? = null
            val bootstrapJob =
                viewModelScope.launch {
                    try {
                        val cached = coordinator.prepareCachedMetadataGeneration(generation)
                        val prepared = cached ?: coordinator.prepareStaticGeneration(generation)
                        if (mutableState.value.generation != generation) return@launch
                        bootstrapPrepared = prepared
                        // Block one: the bootstrap generation (validated LKG or static head)
                        // commits immediately so the first screen renders while the fresh
                        // manifest round-trip is still in flight; the fresh generation then
                        // swaps in once without re-querying rails that stayed ready.
                        commitGeneration(prepared, preserveCommittedRows = retainedRows.isNotEmpty())
                        runCatching {
                            android.util.Log.i(
                                "DiscoverFeed",
                                "bootstrap commit cached=${cached != null} durMs=${System.currentTimeMillis() - generationStartedAtMillis}",
                            )
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        mutableState.value =
                            mutableState.value.finishDiscoverRefreshFailure(
                                expectedGeneration = generation,
                                message = error.message ?: "discover_prepare_failed",
                            )
                    } finally {
                        settleManualRefreshIfCurrent()
                    }
                }
            generationJob = bootstrapJob
            // Delayed safety net: when the fresh manifest round-trip stalls on a blocked
            // or hijacked host, commit the prepared bootstrap generation after three
            // seconds so the feed never stays skeletoned indefinitely.
            viewModelScope.launch {
                delay(1200)
                if (mutableState.value.generation == generation && mutableState.value.rails.isEmpty()) {
                    bootstrapPrepared?.let { commitGeneration(it, preserveCommittedRows = retainedRows.isNotEmpty()) }
                }
            }
            metadataJob =
                viewModelScope.launch {
                    try {
                        // Bootstrap prefers the validated LKG; only a device without one sees generic rails.
                        // Revalidation then atomically replaces that generation without flashing an empty feed.
                        val refreshed = coordinator.prepareMetadataGeneration(generation, fresh = freshNetwork)
                        bootstrapJob.join()
                        if (mutableState.value.generation != generation) return@launch
                        if (refreshed.specs.isNotEmpty()) {
                            replaceMetadataGeneration(refreshed)
                        } else {
                            // Empty manifest payload must not leave the feed skeletoned:
                            // commit the prepared bootstrap generation only when nothing
                            // has been committed yet (the immediate bootstrap commit in
                            // block one already filled the first screen otherwise).
                            val fallback = bootstrapPrepared
                            if (fallback != null && fallback.specs.isNotEmpty() && mutableState.value.rails.isEmpty()) {
                                commitGeneration(fallback, preserveCommittedRows = retainedRows.isNotEmpty())
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        // The fresh round-trip failed: the immediate bootstrap commit already
                        // filled the screen; a fallback swap is needed only when still empty.
                        val fallback = bootstrapPrepared
                        if (fallback != null && mutableState.value.generation == generation && mutableState.value.rails.isEmpty()) {
                            commitGeneration(fallback, preserveCommittedRows = retainedRows.isNotEmpty())
                        }
                    } finally {
                        settleManualRefreshIfCurrent()
                    }
                }
        }

        fun setViewport(visibleIds: Set<String>, anchorIndex: Int) {
            viewportAnchorIndex = anchorIndex
            if (visibleIds == visibleRailIds) return
            visibleRailIds = visibleIds
            // Deep-scroll re-entry: a focus rail that committed empty gets one fresh
            // dispatch opportunity per viewport entry instead of a permanent empty card.
            mutableState.value =
                mutableState.value.copy(
                    rails =
                        mutableState.value.rails.map { rail ->
                            if (rail.loadState == DiscoverRailLoadState.EMPTY &&
                                rail.spec.id in visibleIds &&
                                rail.spec.id !in loadJobs
                            ) {
                                rail.copy(loadState = DiscoverRailLoadState.QUEUED)
                            } else {
                                rail
                            }
                        },
                )
            runCatching {
                Log.i(
                    TAG,
                    "viewport-switch visible=${visibleIds.size} anchor=$anchorIndex " +
                        "queued=${mutableState.value.rails.count { it.loadState == DiscoverRailLoadState.QUEUED }} " +
                        "inFlight=${loadJobs.size}",
                )
            }
            // Immediate: newly visible queued rails fill idle capacity right away, without
            // waiting for in-flight loads to settle.
            scheduleDispatch()
            // Debounce: a fling sweeps many viewports per second; only a settled viewport
            // releases off-screen loads, otherwise every frame would cancel in-flight work.
            viewportReleaseJob?.cancel()
            viewportReleaseJob =
                viewModelScope.launch {
                    delay(VIEWPORT_RELEASE_DEBOUNCE_MS)
                    releaseOffscreenLoads()
                }
        }

        /** Event-driven dispatcher: fills idle load capacity with queued rails whose id is
         *  currently visible, nearest the viewport anchor first. Rails outside the viewport
         *  never dispatch, sticky included; with nothing executable the call returns and
         *  nothing spins - the next event (viewport change, load completion, retry) decides. */
        private fun scheduleDispatch() {
            // Hidden feed never dispatches: cancelling in-flight loads fires completion
            // reschedules, and without this guard the re-queued rails would relaunch behind
            // the user's back. dispatchSuppressed guards the same window during refresh.
            if (!visible || dispatchSuppressed) return
            val current = mutableState.value
            val candidates =
                current.rails
                    .filter {
                        it.loadState == DiscoverRailLoadState.QUEUED &&
                            it.spec.id !in loadJobs &&
                            // Before the list composes (full-page skeleton after a manual
                            // refresh) the viewport emits nothing: prime the manifest head
                            // so the first screen fills and the viewport can start dispatching.
                            (it.spec.id in visibleRailIds || visibleRailIds.isEmpty())
                    }
                    .sortedBy { (generationSpecs.indexOf(it.spec) - viewportAnchorIndex).absoluteValue }
            if (candidates.isEmpty()) {
                // Nothing executable: settle the refreshing flag and return; the next event
                // (viewport change, load completion, retry) decides again. No loop, no spin.
                if (loadJobs.isEmpty() && current.rails.isNotEmpty() && current.isRefreshing) {
                    mutableState.value = current.copy(isRefreshing = false)
                }
                return
            }
            val capacity = DISCOVER_RAIL_CONCURRENCY - loadJobs.size
            if (capacity <= 0) return
            for (rail in candidates.take(capacity)) {
                dispatchRail(rail.spec)
            }
        }

        /** One independent, cancellable job per rail: completion reschedules the pool, and
         *  a viewport release can cancel the furthest off-screen load at any moment. Logs
         *  carry the stable generation index only - raw rail ids may contain private ids.
         *  The job is registered before it starts (lazy launch): a synchronous cache-hit
         *  load then completes inside start(), and the completion reschedule re-checks
         *  live state and capacity instead of trusting stale pre-launch snapshots. */
        private fun dispatchRail(spec: DiscoverRailSpec) {
            if (spec.id in loadJobs || dispatchSuppressed) return
            val generation = mutableState.value.generation
            val idx = generationSpecs.indexOf(spec)
            val anchorDist = if (idx >= 0) (idx - viewportAnchorIndex).absoluteValue else -1
            runCatching { Log.i(TAG, "rail-dispatch idx=$idx visible=true anchorDist=$anchorDist inFlight=${loadJobs.size}") }
            val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                loadRail(spec, generation)
            }
            loadJobs[spec.id] = job
            job.invokeOnCompletion {
                if (loadJobs[spec.id] === job) loadJobs.remove(spec.id)
                scheduleDispatch()
            }
            job.start()
        }

        /** A settled viewport cancels the furthest off-screen in-flight loads while visible
         *  queued rails need capacity, keeping enough running loads to cover visible demand.
         *  A cancelled load re-queues itself through its cancellation branch; the completion
         *  reschedule then picks visible rails first. */
        private fun releaseOffscreenLoads() {
            val current = mutableState.value
            val visibleQueued =
                current.rails.count {
                    it.loadState == DiscoverRailLoadState.QUEUED && it.spec.id in visibleRailIds
                }
            if (visibleQueued == 0) return
            val offscreen =
                current.rails
                    .filter { it.loadState == DiscoverRailLoadState.LOADING && it.spec.id !in visibleRailIds }
                    .sortedByDescending {
                        (generationSpecs.indexOf(it.spec) - viewportAnchorIndex).absoluteValue
                    }
            val keep = (DISCOVER_RAIL_CONCURRENCY - visibleQueued).coerceAtLeast(0)
            // Snapshot the release set up front: cancelled jobs leave loadJobs only when
            // they complete, so counting size minus released would double-decrement.
            val budget = (loadJobs.size - keep).coerceAtLeast(0)
            for (rail in offscreen.take(budget)) {
                val job = loadJobs[rail.spec.id] ?: continue
                job.cancel()
                val idx = generationSpecs.indexOf(rail.spec)
                runCatching { Log.i(TAG, "viewport-release idx=$idx anchorDist=${(idx - viewportAnchorIndex).absoluteValue} visibleQueued=$visibleQueued") }
            }
            scheduleDispatch()
        }

        init {
            // Block six: focus slots commit progressively as each batch detail lands. The
            // hook writes both publication shapes: items drives the rail's content gate and
            // featuredItems drives the featured carousel, so a partially filled rail shows
            // the cards that already resolved instead of staying empty until the whole
            // rail commits. The final whole-rail commit replaces this provisional fill.
            coordinator.setFeaturedSlotHook { specId, slotGeneration, index, summary ->
                updateRail(specId, slotGeneration) { rail ->
                    if (rail.loadState != DiscoverRailLoadState.LOADING) return@updateRail rail
                    val child = rail.spec.children.getOrNull(index) ?: return@updateRail rail
                    val items =
                        if (index < rail.items.size) {
                            rail.items.mapIndexed { i, item -> if (i == index) summary else item }
                        } else {
                            rail.items + summary
                        }
                    val provisional = DiscoverFeaturedItem(child, summary, null)
                    val featuredItems =
                        if (index < rail.featuredItems.size) {
                            rail.featuredItems.mapIndexed { i, item -> if (i == index) provisional else item }
                        } else {
                            rail.featuredItems + provisional
                        }
                    rail.copy(items = items, featuredItems = featuredItems)
                }
            }
        }

        fun loadMore() {
            if (mutableState.value.isPreparing) return
            // Full skeleton: every manifest spec already owns a row, so the bottom sentinel
            // only regenerates the batch order when the user truly reaches the end. The
            // distinct-until-changed sentinel plus the cooldown keep it once per arrival.
            maybeTriggerShuffleRing()
        }

        /** Replaces a disliked-and-removed rail with the next uncommitted manifest spec so
         *  the full skeleton never shows a permanent hole where the removed row used to be. */
        private fun refillFromManifest() {
            val current = mutableState.value
            val committedIds = current.rails.mapTo(hashSetOf()) { it.spec.id }
            val next = generationSpecs.firstOrNull { it.id !in committedIds } ?: return
            // Insert at the manifest position so the skeleton order stays stable.
            val rails = current.rails.toMutableList()
            rails.add(generationSpecs.indexOf(next).coerceIn(0, rails.size), DiscoverRailState(next))
            mutableState.value = current.copy(rails = rails)
            scheduleDispatch()
        }

        private var ringJob: Job? = null
        private var lastShuffleRingAt = 0L
        private var shuffleRingEpoch = 0L

        private fun maybeTriggerShuffleRing() {
            val now = System.currentTimeMillis()
            if (now - lastShuffleRingAt < SHUFFLE_RING_COOLDOWN_MS) return
            // A manual generation owns the feed right now; the sentinel ring must not rebuild it.
            if (manualRefreshInFlight) return
            if (mutableState.value.rails.isEmpty()) return
            // The official ring only fires when nothing is in flight; a loading rail means
            // the bottom sentinel hit during an active page load and must not regenerate.
            if (mutableState.value.rails.any { it.loadState == DiscoverRailLoadState.LOADING }) return
            lastShuffleRingAt = now
            shuffleRingEpoch += 1
            ringJob?.cancel()
            ringJob =
                viewModelScope.launch {
                    try {
                        val generation = mutableState.value.generation + 1
                        val ring = coordinator.prepareShuffleRingGeneration(generation, shuffleRingEpoch)
                        if (mutableState.value.generation != generation - 1) return@launch
                        replaceMetadataGeneration(ring)
                        mutableState.value = mutableState.value.copy(generation = generation)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        // A failed ring keeps the exhausted feed intact; the next sentinel
                        // hit retries after the cooldown.
                    }
                }
        }

        fun setVisible(visible: Boolean) {
            this.visible = visible
            if (!visible) {
                dispatchSuppressed = true
                try {
                    loadJobs.values.forEach(Job::cancel)
                    loadJobs.clear()
                    mutableState.value =
                        mutableState.value.copy(
                            rails = mutableState.value.rails.map { rail ->
                                if (rail.loadState == DiscoverRailLoadState.LOADING) rail.copy(loadState = DiscoverRailLoadState.QUEUED) else rail
                            },
                        )
                } finally {
                    dispatchSuppressed = false
                }
                return
            }
            scheduleDispatch()
        }

        fun retryRail(railId: String) {
            if (mutableState.value.rails.none { it.spec.id == railId }) return
            updateRail(railId) { it.copy(loadState = DiscoverRailLoadState.QUEUED, error = null) }
            scheduleDispatch()
        }

        fun toggleLike(railId: String) {
            val feedback = mutableState.value.feedback[railId]
            viewModelScope.launch { feedbackRepository.setLiked(railId, feedback?.liked != true) }
        }

        fun toggleDislike(railId: String) {
            val feedback = mutableState.value.feedback[railId]
            viewModelScope.launch {
                val disliked = feedback?.disliked != true
                if (disliked) suppressedFeedbackKeys += railId else suppressedFeedbackKeys -= railId
                feedbackRepository.setDisliked(railId, disliked)
                if (disliked) {
                    loadJobs.remove(railId)?.cancel()
                    mutableState.value = mutableState.value.copy(rails = mutableState.value.rails.filterNot { it.spec.id == railId })
                    refillFromManifest()
                }
            }
        }

        fun toggleFavorite(
            rail: DiscoverRailState,
            title: String,
        ) {
            val feedback = mutableState.value.feedback[rail.spec.feedbackKey]
            viewModelScope.launch {
                val favorited = feedback?.favorited != true
                if (favorited) savedQueryRepository.upsert(rail.toSavedQuery(title)) else savedQueryRepository.remove(rail.spec.feedbackKey)
                feedbackRepository.setFavorited(rail.spec.feedbackKey, favorited)
            }
        }

        private suspend fun loadRail(
            spec: DiscoverRailSpec,
            generation: Long,
        ) {
            updateRail(spec.id, generation) {
                it.copy(
                    loadState = DiscoverRailLoadState.LOADING,
                    metrics = it.metrics.copy(startedAtMillis = System.currentTimeMillis()),
                )
            }
            try {
                val excludedIds =
                    mutableState.value.rails
                        .takeWhile { it.spec.id != spec.id }
                        .flatMapTo(linkedSetOf()) { row -> row.items.map { it.id } }
                val loaded = coordinator.loadRail(spec, generation, excludedIds)
                val stateAtCommit = mutableState.value
                if (stateAtCommit.generation != generation) {
                    logDiscoverCommitReject("generation-stale", spec, generation, stateAtCommit.generation)
                    return
                }
                val currentRail = stateAtCommit.rails.firstOrNull { it.spec.id == spec.id }
                if (currentRail == null) {
                    logDiscoverCommitReject("rail-missing", spec, generation, stateAtCommit.generation)
                    return
                }
                // The manifest revalidation may have swapped this rail's spec object between
                // dispatch and commit. A compatible query contract migrates the successful
                // result onto the current row; an incompatible one drops the stale answer and
                // re-queues the row under the current spec so the fresh query dispatches
                // instead of the row hanging in LOADING or showing a stale answer.
                val committedSpec = currentRail.spec
                if (committedSpec != spec) {
                    if (!spec.isQueryCompatibleWith(committedSpec)) {
                        updateRail(spec.id, generation) { rail ->
                            rail.copy(loadState = DiscoverRailLoadState.QUEUED, error = null)
                        }
                        logDiscoverCommitReject("spec-query-changed-requeued", spec, generation, stateAtCommit.generation)
                        scheduleDispatch()
                        return
                    }
                    // The swap already re-queued this row under the current spec, so the
                    // fresh dispatch is pending or in flight and will commit its own result.
                    // Drop the cached-generation answer instead of stacking it on the row.
                    logDiscoverCommitReject("spec-replaced-rerun", spec, generation, stateAtCommit.generation)
                    return
                }
                if (loaded.items.isNotEmpty() && !firstReadyLogged) {
                    firstReadyLogged = true
                    runCatching { Log.i(TAG, "generation=$generation firstRailReadyMs=${System.currentTimeMillis() - generationStartedAtMillis}") }
                }
                // Showcase rails resolving zero covers after a fresh cache invalidation are
                // a transient batch miss, not genuine emptiness: requeue a bounded number of
                // times so viewport re-entry can retry before the permanent empty card lands.
                val showcaseEmpty =
                    spec.children.isNotEmpty() && loaded.items.isEmpty() && loaded.featuredItems.isEmpty()
                if (showcaseEmpty) {
                    val emptyAttempts = (emptyShowcaseAttempts[spec.id] ?: 0) + 1
                    emptyShowcaseAttempts[spec.id] = emptyAttempts
                    if (emptyAttempts <= SHOWCASE_EMPTY_REQUEUE_LIMIT) {
                        updateRail(spec.id, generation) {
                            it.copy(loadState = DiscoverRailLoadState.QUEUED, error = null)
                        }
                        logDiscoverCommitReject("showcase-empty-requeue", spec, generation, stateAtCommit.generation)
                        scheduleDispatch()
                        return
                    }
                } else {
                    emptyShowcaseAttempts.remove(spec.id)
                }
                updateRail(spec.id, generation) { rail ->
                    rail.copy(
                        loadState = if (loaded.items.isEmpty()) DiscoverRailLoadState.EMPTY else DiscoverRailLoadState.READY,
                        items = loaded.items,
                        resolvedTitle = loaded.resolvedTitle,
                        error = null,
                        metrics = loaded.metrics,
                        featuredItems = loaded.featuredItems,
                        partialMissingCount = loaded.partialMissingCount,
                    )
                }
                // Author names patch asynchronously after publication, mirroring the
                // official demand-driven pollSteamUserInfo path that never blocks the
                // rail publish. featuredItems is a non-null list, so an Elvis fallback
                // to items would never fire: union both publication shapes' creator ids.
                val patchCreatorIds =
                    buildSet {
                        // Collection and year-best cards carry no creator persona worth
                        // polling: skip their covers so the profile budget goes to the
                        // creator rails and wallpaper items actually on display.
                        loaded.featuredItems.forEach { featured ->
                            if (featured.spec.category == DiscoverCategory.COLLECTION ||
                                featured.spec.category == DiscoverCategory.TOP_YEAR
                            ) {
                                return@forEach
                            }
                            // 仅焦点创作者轨去重：协调层预取已解析出可信作者名的封面不再重复请求资料族；
                            // 其余轨道保持原有全量补丁语义不变。
                            val showcaseResolved =
                                spec.category == DiscoverCategory.CREATOR_SHOWCASE &&
                                    featured.cover.author.isNotBlank() &&
                                    featured.cover.authorPlaceholder ==
                                        com.wallhub.android.core.model.WorkshopAuthorPlaceholder.NONE
                            if (!showcaseResolved) {
                                featured.spec.queryPlan.query?.creatorId?.toLongOrNull()?.let(::add)
                                featured.cover.creatorId?.toLongOrNull()?.let(::add)
                            }
                        }
                        // The collections showcase's items are collection/year covers;
                        // their creator persona adds no value on display.
                        if (spec.category != DiscoverCategory.COLLECTION_SHOWCASE) {
                            loaded.items.forEach { item ->
                                // 焦点创作者轨跳过已解析封面；其余轨道维持全量补丁。
                                val showcaseResolved =
                                    spec.category == DiscoverCategory.CREATOR_SHOWCASE &&
                                        item.author.isNotBlank() &&
                                        item.authorPlaceholder ==
                                            com.wallhub.android.core.model.WorkshopAuthorPlaceholder.NONE
                                if (!showcaseResolved) {
                                    item.creatorId?.toLongOrNull()?.let(::add)
                                }
                            }
                        }
                    }
                if (patchCreatorIds.isNotEmpty()) {
                    viewModelScope.launch {
                        val patchStartedAt = System.currentTimeMillis()
                        val profiles =
                            runCatching { coordinator.resolveProfilesFor(patchCreatorIds) }.getOrNull().orEmpty()
                        // Unified gate: reject placeholder-style pseudonyms (bare
                        // SteamIDs and "Author <digits>"), keep legitimate names
                        // including short numeric nicknames.
                        val trusted =
                            profiles.mapNotNull { (accountId, profile) ->
                                profile
                                    .takeIf { it.displayName.isTrustworthyAuthorDisplayName() }
                                    ?.let { accountId to it }
                            }.toMap()
                        if (trusted.isNotEmpty() && mutableState.value.generation == generation) {
                            updateRail(spec.id, generation) { rail ->
                                if (rail.spec != committedSpec) return@updateRail rail
                                val patchedItems =
                                    rail.items.map { item ->
                                        val resolved = item.creatorId?.toLongOrNull()?.let(trusted::get) ?: return@map item
                                        item.copy(
                                            author = resolved.displayName,
                                            authorAvatarUrl = resolved.avatarUrl ?: item.authorAvatarUrl,
                                            authorPlaceholder =
                                                com.wallhub.android.core.model.WorkshopAuthorPlaceholder.NONE,
                                        )
                                    }
                                val patchedFeatured =
                                    rail.featuredItems.map { featured ->
                                        // Match by the manifest creator id first, then the
                                        // cover's own creator id; collection titles stay untouched.
                                        val resolved =
                                            featured.spec.queryPlan.query?.creatorId?.toLongOrNull()?.let(trusted::get)
                                                ?: featured.cover.creatorId?.toLongOrNull()?.let(trusted::get)
                                                ?: return@map featured
                                        featured.copy(
                                            cover = featured.cover.copy(
                                                author = resolved.displayName,
                                                authorAvatarUrl = resolved.avatarUrl ?: featured.cover.authorAvatarUrl,
                                            ),
                                            title =
                                                if (featured.spec.category == DiscoverCategory.CREATOR) {
                                                    resolved.displayName
                                                } else {
                                                    featured.title
                                                },
                                        )
                                    }
                                rail.copy(items = patchedItems, featuredItems = patchedFeatured)
                            }
                            runCatching {
                                Log.i(
                                    TAG,
                                    "author-patch idx=${generationSpecs.indexOfFirst { it.id == spec.id }} " +
                                        "category=${spec.category} count=${trusted.size} " +
                                        "delayMs=${System.currentTimeMillis() - patchStartedAt}",
                                )
                            }
                        }
                    }
                }
                // Empty rails keep their row as a compact empty state: the full skeleton
                // never drops rows, so the manifest order and scroll range stay stable.
            } catch (error: CancellationException) {
                updateRail(spec.id, generation) { rail ->
                    if (rail.loadState == DiscoverRailLoadState.LOADING) {
                        rail.copy(loadState = DiscoverRailLoadState.QUEUED)
                    } else {
                        rail
                    }
                }
                throw error
            } catch (error: Throwable) {
                if (mutableState.value.generation == generation) {
                    val attempts = (error as? DiscoverRailLoadException)?.attempts ?: 1
                    updateRail(spec.id, generation) { rail ->
                        if (rail.spec != spec) return@updateRail rail
                        rail.copy(
                            loadState = DiscoverRailLoadState.FAILED_FINAL,
                            error = error.message ?: "discover_rail_failed",
                            metrics = rail.metrics.copy(
                                durationMillis = rail.metrics.startedAtMillis?.let { System.currentTimeMillis() - it },
                                attempts = attempts,
                                degradationCount = spec.queryPlan.degradations.size,
                            ),
                        )
                    }
                }
            }
        }

        /** Full-manifest lightweight skeleton: every spec owns a row in stable manifest
         *  order from the start; the lazy list only composes near-viewport rows and the
         *  viewport scheduler decides what actually queries. Committed rows survive a
         *  replacement by stable id, so the scrolled range never resets. */
        private fun commitGeneration(
            prepared: DiscoverGeneration,
            preserveCommittedRows: Boolean,
        ) {
            val previousById =
                if (preserveCommittedRows) mutableState.value.rails.associateBy { it.spec.id } else emptyMap()
            val rows =
                prepared.specs.map { spec ->
                    val existing = previousById[spec.id]
                    when {
                        existing == null -> DiscoverRailState(spec)
                        existing.spec == spec -> existing
                        else -> existing.copy(spec = spec, loadState = DiscoverRailLoadState.QUEUED, error = null)
                    }
                }.distinctBy { it.spec.id }.let(::foldFocusShowcases)
            logDiscoverRailsCommitted("commit", rows.map { it.spec.id })
            generationSpecs = prepared.specs
            dispatchedSpecIds.clear()
            dispatchedSpecIds += rows.mapTo(linkedSetOf()) { it.spec.id }
            mutableState.value =
                mutableState.value.copy(
                    rails = rows,
                    isPreparing = false,
                    isRefreshing = preserveCommittedRows && rows.isNotEmpty(),
                    metadataSource = prepared.metadataSource,
                    metadataVersion = prepared.metadataVersion,
                    hasMore = true,
                    error = null,
                )
            scheduleDispatch()
        }

        private fun replaceMetadataGeneration(prepared: DiscoverGeneration) {
            val currentRows = mutableState.value.rails.associateBy { it.spec.id }
            val feedback = mutableState.value.feedback
            val specs =
                prepared.specs.filterNot { spec ->
                    spec.feedbackKey in suppressedFeedbackKeys || feedback[spec.feedbackKey]?.disliked == true
                }
            val rows =
                specs.map { spec ->
                    val existing = currentRows[spec.id]
                    when {
                        existing == null -> DiscoverRailState(spec)
                        existing.spec == spec && existing.loadState == DiscoverRailLoadState.READY ->
                            // Block one: rails whose spec survived the fresh manifest unchanged
                            // stay ready instead of being re-queued and re-queried.
                            existing
                        existing.spec == spec && existing.loadState == DiscoverRailLoadState.LOADING ->
                            // Same-generation unchanged rails keep their in-flight LOADING
                            // state: re-queuing would duplicate the query chain.
                            existing
                        else -> existing.copy(spec = spec, loadState = DiscoverRailLoadState.QUEUED, error = null)
                    }
                }.distinctBy { it.spec.id }.let(::foldFocusShowcases)
            logDiscoverRailsCommitted("replace", rows.map { it.spec.id })
            generationSpecs = specs
            dispatchedSpecIds.clear()
            dispatchedSpecIds += rows.mapTo(linkedSetOf()) { it.spec.id }
            mutableState.value =
                mutableState.value.copy(
                    rails = rows,
                    isPreparing = false,
                    isRefreshing = rows.isNotEmpty(),
                    metadataSource = prepared.metadataSource,
                    metadataVersion = prepared.metadataVersion,
                    hasMore = true,
                    error = null,
                )
            scheduleDispatch()
        }

        private fun updateRail(
            railId: String,
            expectedGeneration: Long = mutableState.value.generation,
            transform: (DiscoverRailState) -> DiscoverRailState,
        ) {
            val current = mutableState.value
            if (current.generation != expectedGeneration || current.rails.none { it.spec.id == railId }) {
                logDiscoverCommitReject("guard", specForRailId(railId), expectedGeneration, current.generation)
            }
            mutableState.value = current.updateRailIfCurrent(expectedGeneration, railId, transform)
        }

        /** Commit-rejection trace: stable skeleton index and category only, never raw rail ids. */
        private fun logDiscoverCommitReject(
            reason: String,
            spec: DiscoverRailSpec?,
            expectedGeneration: Long,
            stateGeneration: Long,
        ) {
            val idx = spec?.let { generationSpecs.indexOfFirst { candidate -> candidate.id == it.id } } ?: -1
            runCatching {
                Log.i(
                    TAG,
                    "commit-reject reason=$reason idx=$idx category=${spec?.category} " +
                        "expectedGeneration=$expectedGeneration stateGeneration=$stateGeneration",
                )
            }
        }

        /** Rails-count evidence: skeleton row count and stable ids after each commit fold. */
        private fun logDiscoverRailsCommitted(stage: String, ids: List<String>) {
            runCatching {
                Log.i(TAG, "rails-committed stage=$stage size=${ids.size} ids=${ids.joinToString(",")}")
            }
        }

        private fun specForRailId(railId: String): DiscoverRailSpec? =
            generationSpecs.firstOrNull { it.id == railId }
                ?: mutableState.value.rails.firstOrNull { it.spec.id == railId }?.spec
    }

private fun DiscoverRailState.toSavedQuery(title: String): DiscoverSavedQuery {
    val query = spec.queryPlan.query
    return DiscoverSavedQuery(
        id = spec.feedbackKey,
        title = title,
        category =
            when (spec.category) {
                DiscoverCategory.CREATOR -> DiscoverSavedQueryCategory.CREATOR
                DiscoverCategory.COLLECTION -> DiscoverSavedQueryCategory.COLLECTION
                DiscoverCategory.KEYWORD -> DiscoverSavedQueryCategory.KEYWORD
                else -> DiscoverSavedQueryCategory.TOPIC
            },
        source = DiscoverSavedQuerySource.FAVORITE,
        semantic = spec.semantic,
        searchText = query?.searchText.orEmpty(),
        creatorId = query?.creatorId,
        collectionId = spec.queryPlan.collectionId,
        tags = query?.tags.orEmpty(),
        excludedTags = query?.excludedTags.orEmpty(),
        officialTags = query?.officialTags.orEmpty(),
        excludedOfficialTags = query?.excludedOfficialTags.orEmpty(),
        requiredTagGroups = query?.requiredTagGroups.orEmpty() + spec.queryPlan.clientRequiredTagGroups,
        types = query?.types.orEmpty(),
        ratings = query?.ratings.orEmpty(),
        genres = query?.genres.orEmpty(),
        resolutions = query?.resolutions.orEmpty(),
        sort = query?.sort ?: com.wallhub.android.core.model.WorkshopSort.TRENDING,
        days = query?.days ?: 30,
        exactPhrase = query?.exactPhrase == true,
        allowNsfw = query?.allowNsfw == true,
        mobileCompatibleOnly = query?.mobileCompatibleOnly == true,
        previewUrl = featuredItems.firstOrNull()?.cover?.previewUrl ?: items.firstOrNull()?.previewUrl,
    )
}

private const val TAG = "DiscoverFeed"

/** Block two: concurrent rail-load workers; the Steam queue still backs off on limits. */
private const val DISCOVER_RAIL_CONCURRENCY = 3
private const val SHOWCASE_EMPTY_REQUEUE_LIMIT = 2

/** A settled viewport only releases off-screen loads after this quiet window, so fling
 *  jitter cannot cancel in-flight work frame by frame. */
private const val VIEWPORT_RELEASE_DEBOUNCE_MS = 350L

/** B7: the sentinel ring cooldown between two bottom regenerations, standing in for the
 *  official five-round per-key countdown without inventing a countdown state machine. */
private const val SHUFFLE_RING_COOLDOWN_MS = 5_000L

/** Tracks explicit bottom-navigation refresh requests for the lifetime of one Discover ViewModel. */
internal class DiscoverRefreshRequestTracker {
    private var handledRequest: Int? = null

    fun consume(request: Int): Boolean {
        val previous = handledRequest
        handledRequest = request
        return request != 0 && previous != request
    }
}

/** Display title collision key: showcase categories and plain creator/collection rails with
 *  children render the same fixed focus heading in the rail header, so they collide. */
internal fun DiscoverRailState.focusTitleKey(): String =
    when (spec.category) {
        DiscoverCategory.CREATOR_SHOWCASE -> "focus-creators"
        DiscoverCategory.COLLECTION_SHOWCASE -> "focus-collections"
        DiscoverCategory.CREATOR -> if (spec.children.isNotEmpty()) "focus-creators" else spec.id
        DiscoverCategory.COLLECTION -> if (spec.children.isNotEmpty()) "focus-collections" else spec.id
        else -> spec.id
    }

/** One focus rail per display title per generation: a duplicate heading must never sit above
 *  an empty-text row while the resolved showcase already carries content. Showcase categories
 *  win over plain creator/collection variants when both commit. */
internal fun foldFocusShowcases(rows: List<DiscoverRailState>): List<DiscoverRailState> {
    val keptIndexByKey = mutableMapOf<String, Int>()
    val out = mutableListOf<DiscoverRailState>()
    rows.forEach { row ->
        val key = row.focusTitleKey()
        val existing = keptIndexByKey[key]
        if (existing == null) {
            keptIndexByKey[key] = out.size
            out += row
            return@forEach
        }
        val prev = out[existing]
        val prevShowcase =
            prev.spec.category == DiscoverCategory.CREATOR_SHOWCASE ||
                prev.spec.category == DiscoverCategory.COLLECTION_SHOWCASE
        val rowShowcase =
            row.spec.category == DiscoverCategory.CREATOR_SHOWCASE ||
                row.spec.category == DiscoverCategory.COLLECTION_SHOWCASE
        if (rowShowcase && !prevShowcase) out[existing] = row
    }
    return out
}
