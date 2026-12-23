package com.wallhub.android.feature.discover

import android.util.Log
import com.wallhub.android.core.model.DiscoverFeedbackRepository
import com.wallhub.android.core.model.toDiscoverFeedbackWeight
import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamWorkshopDataSource
import com.wallhub.android.core.model.SteamUnifiedWorkshopRepository
import com.wallhub.android.core.model.WorkshopAuthorPlaceholder
import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopRepository
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import com.wallhub.android.feature.discover.model.DiscoverCuratorCategory
import com.wallhub.android.feature.discover.model.DiscoverMetadataSource
import com.wallhub.android.feature.discover.model.DiscoverCuratorDescriptor
import com.wallhub.android.feature.discover.model.DiscoverCuratorRepository
import java.io.IOException
import java.util.Locale
import java.util.Random
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ln
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

interface DiscoverFeedLoader {
    suspend fun prepareStaticGeneration(generation: Long): DiscoverGeneration

    /** Block six: cache invalidation rides the fresh-manifest flag only, so a refresh
     *  inside the same manifest batch re-queries rails fresh without forcing the
     *  persona and detail caches cold as well. */
    suspend fun invalidateDiscoverCaches(fresh: Boolean)

    suspend fun prepareCachedMetadataGeneration(generation: Long): DiscoverGeneration? = null

    suspend fun prepareMetadataGeneration(generation: Long, fresh: Boolean = false): DiscoverGeneration

    /** B7 sentinel ring: regenerate the ranked assembly with a reshuffled manifest order. */
    suspend fun prepareShuffleRingGeneration(generation: Long, epoch: Long): DiscoverGeneration

    suspend fun loadRail(
        spec: DiscoverRailSpec,
        generation: Long,
        excludedIds: Set<Long>,
    ): DiscoverRailLoadResult

    /** Block two: async author-name resolution for progressive publication patches. */
    suspend fun resolveProfilesFor(
        creatorIds: Set<Long>,
    ): Map<Long, com.wallhub.android.core.model.SteamPublicProfile>

    /** Block six progressive publication hook registration: per resolved focus slot. */
    fun setFeaturedSlotHook(
        hook: ((String, Long, Int, com.wallhub.android.core.model.WorkshopSummary) -> Unit)?,
    ) {
        // Default no-op so loaders without progressive publication keep compiling.
    }
}

@Singleton
class DiscoverFeedCoordinator
    @Inject
    constructor(
        private val metadataRepository: DiscoverCuratorRepository,
        private val queryAdapter: DiscoverQueryAdapter,
        private val collectionResolver: DiscoverCollectionResolver,
        private val pageSource: DiscoverPageSource,
        private val networkBudget: DiscoverNetworkBudget,
        private val workshopRepository: WorkshopRepository,
        private val unifiedWorkshopRepository: SteamUnifiedWorkshopRepository,
        private val metadataResolver: DiscoverMetadataResolver,
        private val feedbackRepository: DiscoverFeedbackRepository,
        private val settingsRepository: SettingsRepository,
    ) : DiscoverFeedLoader {
        /** Block six progressive publication hook: invoked per resolved focus slot. */
        var onFeaturedSlotResolved:
            ((String, Long, Int, com.wallhub.android.core.model.WorkshopSummary) -> Unit)? = null

        override suspend fun resolveProfilesFor(
            creatorIds: Set<Long>,
        ): Map<Long, com.wallhub.android.core.model.SteamPublicProfile> = metadataResolver.resolveProfilesFor(creatorIds)

        override fun setFeaturedSlotHook(
            hook: ((String, Long, Int, com.wallhub.android.core.model.WorkshopSummary) -> Unit)?,
        ) {
            onFeaturedSlotResolved = hook
        }

        override suspend fun prepareStaticGeneration(generation: Long): DiscoverGeneration {
            val preferences = settingsRepository.preferences.first()
            val candidates =
                discoverStaticFallbackSpecs(
                    preferences.steamWorkshopDataSource,
                    preferences.matureContentEnabled,
                ).distinctBy(DiscoverRailSpec::id)
            return rankGeneration(
                generation = generation,
                candidates = candidates,
                metadataSource = DiscoverMetadataSource.GENERIC_FALLBACK,
                metadataVersion = "static",
            )
        }

        override suspend fun invalidateDiscoverCaches(fresh: Boolean) {
            if (!fresh) return
            unifiedWorkshopRepository.invalidateDiscoverCache()
            workshopRepository.invalidateDiscoverCache()
            collectionResolver.invalidateDiscoverCache()
        }

        override suspend fun prepareCachedMetadataGeneration(generation: Long): DiscoverGeneration? {
            val snapshot = metadataRepository.loadCachedMetadata() ?: return null
            return prepareMetadataSnapshot(generation, snapshot)
        }

        override suspend fun prepareMetadataGeneration(generation: Long, fresh: Boolean): DiscoverGeneration =
            prepareMetadataSnapshot(generation, metadataRepository.loadMetadata(fresh))

        /**
         * B7 sentinel ring generation: the official home list reshuffles on every sentinel
         * hit (refreshExplore shuffles the home list and re-scores it) while the manifest
         * batch stays the same. Re-run the ranked assembly over the cached snapshot with a
         * shuffled candidate order so the manifest keyword body reorders each ring cycle;
         * the pool stays bound to the same manifest version, so only the shown slice and
         * the rail order rotate, matching the official instant bottom regeneration.
         */
        override suspend fun prepareShuffleRingGeneration(generation: Long, epoch: Long): DiscoverGeneration {
            val snapshot = metadataRepository.loadCachedMetadata() ?: return prepareStaticGeneration(generation)
            val preferences = settingsRepository.preferences.first()
            val manifestSpecs =
                snapshot.descriptors
                    .flatMap { descriptor ->
                        descriptor.toRailSpecs(preferences.steamWorkshopDataSource, preferences.matureContentEnabled)
                    }.distinctBy(DiscoverRailSpec::id)
            val shuffled = manifestSpecs.shuffled(Random(epoch))
            return rankGeneration(generation, shuffled, snapshot.source, snapshot.version)
        }

        private suspend fun prepareMetadataSnapshot(
            generation: Long,
            snapshot: com.wallhub.android.feature.discover.model.DiscoverMetadataSnapshot,
        ): DiscoverGeneration {
            val preferences = settingsRepository.preferences.first()
            val manifestSpecs =
                snapshot.descriptors
                    .flatMap { descriptor ->
                        descriptor.toRailSpecs(preferences.steamWorkshopDataSource, preferences.matureContentEnabled)
                    }.distinctBy(DiscoverRailSpec::id)
            // Official presentation merges the static rail group under the manifest; the
            // manifest order wins, and static genre/collection rails duplicate to a manifest
            // entry are dropped.
            val manifestGenres =
                snapshot.descriptors
                    .filter { it.category == com.wallhub.android.feature.discover.model.DiscoverCuratorCategory.GENRE || it.category == com.wallhub.android.feature.discover.model.DiscoverCuratorCategory.MISC }
                    .flatMap { it.includeTags + it.tags }
                    .map { it.trim().lowercase(Locale.ROOT) }
                    .toSet()
            val manifestCollectionIds =
                snapshot.descriptors
                    .filter { it.category == com.wallhub.android.feature.discover.model.DiscoverCuratorCategory.COLLECTION }
                    .mapNotNull { it.itemId?.toLongOrNull() }
                    .toSet()
            val staticSpecs =
                discoverStaticFallbackSpecs(preferences.steamWorkshopDataSource, preferences.matureContentEnabled)
                    .filterNot { spec ->
                        spec.category == DiscoverCategory.GENRE &&
                            spec.titleArgument?.trim()?.lowercase(Locale.ROOT) in manifestGenres
                    }.filterNot { spec ->
                        spec.queryPlan.collectionId != null && spec.queryPlan.collectionId in manifestCollectionIds
                    }
            val candidates = (manifestSpecs + staticSpecs).distinctBy(DiscoverRailSpec::id)
            return rankGeneration(generation, candidates, snapshot.source, snapshot.version)
        }

        private suspend fun rankGeneration(
            generation: Long,
            candidates: List<DiscoverRailSpec>,
            metadataSource: DiscoverMetadataSource,
            metadataVersion: String,
        ): DiscoverGeneration {
            val rawCandidates = candidates
            // Manifest position of each keyword rail: the official home list appends
            // manifest keyword rails in descriptor order without client-side rescoring.
            val manifestPosition = rawCandidates.withIndex().associate { (index, spec) -> spec to index }
            val candidates = aggregateCuratorShowcases(rawCandidates)
            val feedbackSnapshot = feedbackRepository.feedback.first()
            val feedbackWeights = candidates.associate { spec ->
                spec.feedbackKey to (feedbackSnapshot[spec.feedbackKey]?.toDiscoverFeedbackWeight() ?: com.wallhub.android.core.model.DiscoverFeedbackWeight())
            }
            val categoryAffinity =
                candidates.groupBy(DiscoverRailSpec::category).mapValues { (_, categorySpecs) ->
                    categorySpecs.sumOf { spec ->
                        feedbackWeights.getValue(spec.feedbackKey).scoreAdjustment.toDouble()
                    }.toFloat() * RELATED_TOPIC_FEEDBACK_FACTOR
                }
            val feedbackAdjustments = candidates.associate { spec ->
                spec.feedbackKey to
                    (feedbackWeights.getValue(spec.feedbackKey).scoreAdjustment + categoryAffinity.getOrDefault(spec.category, 0f))
            }
            val ranked =
                rankSpecs(candidates, feedbackAdjustments, generation)
                    .filterNot { feedbackWeights.getValue(it.feedbackKey).suppressCurrentGeneration }
            // Five-stage official head assembly from the interface script bootstrap:
            // static sticky block (recent > month trend > winter seasonal), then the two
            // sticky highlight rails (creators 0.8 > collections 0.25), then manifest
            // keyword rails in descriptor order, then the remaining ranked static rails.
            val stickyHead =
                ranked
                    .filter { (it.source == DiscoverSpecSource.GENERIC_FALLBACK && it.sticky) || it.category.isFocusShowcase() }
                    .sortedByDescending { it.priority }
            val headIds = stickyHead.mapTo(mutableSetOf()) { it.id }
            val body = ranked.filterNot { it.id in headIds }
            val finalRanked =
                stickyHead +
                    body.withIndex().sortedBy { (index, spec) ->
                        if (spec.source == DiscoverSpecSource.CURATOR_MANIFEST && spec.category == DiscoverCategory.KEYWORD) {
                            manifestPosition[spec] ?: Int.MAX_VALUE
                        } else {
                            Int.MAX_VALUE - index
                        }
                    }.map { it.value }
            // B6 personal session rails removed by product request: the signed-in
            // "我发布的" created_by_user rail no longer joins any generation path
            // (static / cached metadata / online metadata / shuffle ring all assemble
            // through this single ranked return), so no personal rail query is issued.
            return DiscoverGeneration(
                generation = generation,
                metadataSource = metadataSource,
                metadataVersion = metadataVersion,
                specs = finalRanked,
            )
        }



        override suspend fun loadRail(
            spec: DiscoverRailSpec,
            generation: Long,
            excludedIds: Set<Long>,
        ): DiscoverRailLoadResult {
            val startedAt = System.currentTimeMillis()
            if (spec.children.isNotEmpty()) {
                return loadFeaturedRail(
                    spec,
                    generation,
                    excludedIds,
                    startedAt,
                    onPartial = { index, summary ->
                        onFeaturedSlotResolved?.invoke(spec.id, generation, index, summary)
                    },
                )
            }
            var attempts = 0
            var lastFailure: Throwable? = null
            repeat(MAX_RAIL_ATTEMPTS) { attempt ->
                attempts = attempt + 1
                try {
                    // Order of operations: the page loop stops on the full selection's valid
                    // count evaluated dynamically against the current cross-rail set, then
                    // candidates shuffle, quality-filter and dedupe, and the fresh slice is
                    // taken. Sparse pools display sparsely: no tag relaxation, no cross-rail
                    // backfill to pad the target.
                    val pool = loadCandidates(spec, pageSize = DISCOVER_POOL_PAGE_SIZE, excludedIds = excludedIds)
                    val candidates =
                        pool.shuffled(Random(generation xor spec.id.hashCode().toLong()))
                    val selected = selectDiscoverCandidates(spec, candidates, excludedIds)
                    val resolvedTitle =
                        when (spec.category) {
                            DiscoverCategory.CREATOR ->
                                selected
                                    .firstOrNull { it.authorPlaceholder == WorkshopAuthorPlaceholder.NONE }
                                    ?.author
                                    ?.takeIf(String::isNotBlank)
                            DiscoverCategory.COLLECTION -> null
                            else -> spec.titleArgument
                        }
                    val metrics =
                        DiscoverRailMetrics(
                            startedAtMillis = startedAt,
                            durationMillis = System.currentTimeMillis() - startedAt,
                            attempts = attempts,
                            candidateCount = candidates.size,
                            resultCount = selected.size,
                            degradationCount = spec.queryPlan.degradations.size,
                        )
                    Log.i(
                        TAG,
                        "rail=${spec.id} semantic=${spec.semantic} attempts=$attempts candidates=${candidates.size} " +
                            "results=${selected.size} durationMs=${metrics.durationMillis} fidelity=${spec.queryPlan.fidelity}",
                    )
                    return DiscoverRailLoadResult(selected, resolvedTitle, metrics)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    lastFailure = error
                    if (!isTransientDiscoverFailure(error) || attempt + 1 >= MAX_RAIL_ATTEMPTS) {
                        throw DiscoverRailLoadException(attempts, error)
                    }
                    delay(RETRY_BASE_DELAY_MILLIS shl attempt)
                }
            }
            throw DiscoverRailLoadException(attempts, lastFailure)
        }

        private suspend fun loadCandidates(
            spec: DiscoverRailSpec,
            pageSize: Int = DISCOVER_QUERY_PAGE_SIZE,
            excludedIds: Set<Long> = emptySet(),
        ): List<com.wallhub.android.core.model.WorkshopSummary> {
            // Collection plans carry no query; the Discover default runs the light criteria so
            // the collection path's mandatory gate adds no non-official type/rating/NSFW
            // filtering on top of the official collection read.
            // T9: official discover rails carry no language dimension; the locale default
            // would silently narrow the rail pool, so rail queries force language 0.
            val baseQuery =
                (spec.queryPlan.query ?: WorkshopBrowseQuery(discoverLightCriteria = true)).copy(language = 0)
            if (spec.queryPlan.query == null && spec.queryPlan.collectionId == null) return emptyList()
            val recipe =
                DiscoverPageRecipe(
                    query = baseQuery,
                    fallbackQuery = spec.queryPlan.fallbackQuery ?: baseQuery,
                    collectionId = spec.queryPlan.collectionId,
                    clientRequiredTagGroups = spec.queryPlan.clientRequiredTagGroups,
                    fallbackClientRequiredTagGroups = spec.queryPlan.fallbackClientRequiredTagGroups,
                )
            val candidates = mutableListOf<com.wallhub.android.core.model.WorkshopSummary>()
            var fetched = 0
            var hasNext = false
            var pagesUsed = 0
            // Same-condition continuation: the stop point is the full selection's valid count
            // (quality filter + dedupe), evaluated dynamically against the current cross-rail
            // exclusion set - raw filtered counts overstate validity, so paging continues while
            // fresh valid candidates stay below the target and a next page exists. No relaxation.
            for (page in 1..spec.qualityRules.candidatePageCount) {
                val result = pageSource.page(recipe, page, pageSize)
                fetched += result.items.size
                hasNext = result.hasNextPage
                candidates += spec.queryPlan.filter(result.items)
                pagesUsed = page
                val validCount = candidates.distinctBy { it.id }.count { isValidDiscoverCandidate(spec, it) }
                val freshCount = candidates.distinctBy { it.id }.count { isValidDiscoverCandidate(spec, it) && it.id !in excludedIds }
                if (!result.hasNextPage || freshCount >= spec.qualityRules.targetItemCount) break
            }
            Log.i(
                TAG,
                "candidate-pages rail=${spec.id} pagesUsed=$pagesUsed fetched=$fetched " +
                    "filtered=${candidates.size} hasNext=$hasNext budget=${spec.qualityRules.candidatePageCount}",
            )
            return candidates.distinctBy { it.id }
        }

        /** Rail result pool: fetched once per manifest version, sliced per refresh. */
        private suspend fun loadFeaturedRail(
            spec: DiscoverRailSpec,
            generation: Long,
            excludedIds: Set<Long>,
            startedAt: Long,
            onPartial: ((Int, com.wallhub.android.core.model.WorkshopSummary) -> Unit)? = null,
        ): DiscoverRailLoadResult =
            discoverFeaturedRailCore(
                spec = spec,
                generation = generation,
                startedAt = startedAt,
                resolver = metadataResolver,
                onPartial = onPartial,
            )

    companion object {

    /**
     * 焦点创作者轨并行核心：创作者种子资料预取与策展封面批次、逐子项发布同时启动，
     * resolveFeatured 接收预取表后不再内联阻塞资料链；两路最终仍汇合于发布点，
     * 首个封面经 onPartial 渐进发布不受资料链延迟影响。种子仅取合法正 SteamID。
     */
    internal suspend fun discoverFeaturedRailCore(
        spec: DiscoverRailSpec,
        generation: Long,
        startedAt: Long,
        resolver: DiscoverMetadataResolver,
        onPartial: ((Int, com.wallhub.android.core.model.WorkshopSummary) -> Unit)? = null,
    ): DiscoverRailLoadResult = coroutineScope {
        // Official highlight-rail membership is enforced at aggregation time: focus
        // children all carry a curated coversubmission (sticky entries became
        // standalone rails), so the rail resolves exclusively through the batch
        // detail channel with no per-child search fan-out.
        val children = sampleFeaturedChildren(spec.children.filter { it.coverSubmission != null }, generation, spec.id)
        // D5: curator-specified covers (coversubmission) resolve through the shared batch
        // detail channel; the first_result strategy stays the fallback.
        val curatorCoverIds = children.mapNotNull { it.coverSubmission }.distinct()
        // Block three: the curator cover batch resolves in parallel with the per-child
        // searches instead of serially before them, removing the pre-search tail.
        val curatorCoversDeferred =
            async {
                val batchStartedAt = System.currentTimeMillis()
                val resolved =
                    if (curatorCoverIds.isEmpty()) emptyMap() else resolver.resolveCoverSummaries(curatorCoverIds)
                Log.i(
                    TAG,
                    "showcase-batch rail=${spec.id} ids=${curatorCoverIds.size} resolved=${resolved.size} " +
                        "elapsedMs=${System.currentTimeMillis() - batchStartedAt}",
                )
                resolved
            }
        val candidates =
            children
                .mapIndexed { index, child ->
                    async {
                        // Official highlight-rail mechanics: every curator cover
                        // submission resolves through the single batch detail call, so
                        // the per-child search only runs as a fallback for sticky
                        // entries the manifest gave no submission. When submissions
                        // exist the rail publishes from the batch alone - zero
                        // per-child queries.
                        val curatorCovers = curatorCoversDeferred.await()
                        val curatedCover = child.coverSubmission?.let(curatorCovers::get)
                        val cover =
                            curatedCover
                                ?.copy(
                                    title =
                                        curatedCover.title
                                            .takeUnless { it.isBlank() || curatedCover.isTitlePlaceholder }
                                            ?.trim()
                                            ?: child.titleArgument.orEmpty().trim(),
                                    creatorId = curatedCover.creatorId ?: child.queryPlan.query?.creatorId,
                                )
                            // Propagate the descriptor's steam id when the detail
                            // summary omitted the creator, so profile enrichment can
                            // resolve the creator name like the official rail does.
                            val creatorSeed = child.queryPlan.query?.creatorId
                            val resolvedCover =
                                cover?.copy(creatorId = creatorSeed ?: cover.creatorId)
                                    ?: return@async null
                        // Progressive publication - each child commits its resolved
                        // slot as soon as the batch entry lands, mirroring the
                        // official progressive fill instead of one whole-rail publish.
                        onPartial?.invoke(index, resolvedCover)
                        DiscoverFeaturedCandidate(child, resolvedCover)
                    }
                }
        // Official mechanics: no deadline truncation - every committed child slot is
        // kept; unresolved children simply produce no card.
        val collected = candidates.mapNotNull { deferred -> deferred.await() }
        // 焦点创作者轨：封面就绪即提交，作者名留空占位；VM 作者补丁在轨道发布后独立
        // 异步解析资料族并回填，发布关键路径不被资料链耗时阻塞。其余轨道维持原有内联解析。
        val focusShowcase = spec.category == DiscoverCategory.CREATOR_SHOWCASE
        val featured =
            resolver
                .resolveFeatured(
                    collected.distinctBy { it.spec.id },
                    prefetchedProfiles = null,
                    skipInlineProfiles = focusShowcase,
                )
                .take(DISCOVER_FEATURED_ITEM_COUNT)
        val metrics =
                DiscoverRailMetrics(
                    startedAtMillis = startedAt,
                    durationMillis = System.currentTimeMillis() - startedAt,
                    attempts = 1,
                    candidateCount = spec.children.size,
                    resultCount = featured.size,
                )
            Log.i(
                TAG,
                "showcase=${spec.id} pool=${spec.children.size} requested=${children.size} resolved=${featured.size} durationMs=${metrics.durationMillis}",
            )
            Log.i(TAG, "rail=${spec.id} kind=showcase durMs=${metrics.durationMillis}")
            DiscoverRailLoadResult(
                items = featured.map(DiscoverFeaturedItem::cover),
                resolvedTitle = null,
                metrics = metrics,
                featuredItems = featured,
            )
        }
    }

    private fun DiscoverCuratorDescriptor.toRailSpecs(
            dataSource: SteamWorkshopDataSource,
            allowNsfw: Boolean,
        ): List<DiscoverRailSpec> =
            queryAdapter.adapt(this, SteamWorkshopDataSource.CM_WEBSOCKET).mapNotNull { primaryPlan ->
                val fallbackPlan =
                    queryAdapter.adapt(this, dataSource).firstOrNull { it.semantic == primaryPlan.semantic }
                        ?: primaryPlan
                val plan =
                    primaryPlan.copy(
                        query = primaryPlan.query?.copy(allowNsfw = allowNsfw),
                        fallbackQuery = fallbackPlan.query?.copy(allowNsfw = allowNsfw),
                        fallbackClientRequiredTagGroups = fallbackPlan.clientRequiredTagGroups,
                        fidelity = fallbackPlan.fidelity,
                        degradations = fallbackPlan.degradations,
                    )
                if (!plan.isExecutable) return@mapNotNull null
                val category =
                    when (category) {
                        DiscoverCuratorCategory.CREATOR, DiscoverCuratorCategory.HIGHLIGHT -> DiscoverCategory.CREATOR
                        DiscoverCuratorCategory.KEYWORD -> DiscoverCategory.KEYWORD
                        DiscoverCuratorCategory.COLLECTION -> DiscoverCategory.COLLECTION
                        DiscoverCuratorCategory.GENRE -> DiscoverCategory.GENRE
                        DiscoverCuratorCategory.MISC -> DiscoverCategory.GENRE
                    }
                val genreTitle =
                    (includeTags.firstOrNull() ?: tags.firstOrNull())?.takeIf(String::isNotBlank)
                DiscoverRailSpec(
                    id = "$stableId:${plan.semantic}",
                    category = category,
                    semantic = plan.semantic,
                    titleKind =
                        when (category) {
                            DiscoverCategory.CREATOR -> DiscoverTitleKind.CREATOR
                            DiscoverCategory.COLLECTION -> DiscoverTitleKind.COLLECTION
                            DiscoverCategory.GENRE -> DiscoverTitleKind.GENRE
                            else -> DiscoverTitleKind.KEYWORD
                        },
                    titleArgument = keyword ?: genreTitle ?: itemId,
                    coverSubmission = coverSubmission?.toLongOrNull()?.takeIf { it > 0L },
                    coverPolicy = coverPolicy,
                    diversityTags = (tags + includeTags + dependentTags).mapTo(linkedSetOf()) { it.lowercase(Locale.ROOT) },
                    queryPlan = plan,
                    priority = priority.coerceIn(-5f, 10f) + CURATOR_PRIORITY_BONUS,
                    weight = weight.coerceAtLeast(1),
                    sticky = sticky,
                    source = DiscoverSpecSource.CURATOR_MANIFEST,
                    drillDown =
                        when (category) {
                            DiscoverCategory.CREATOR -> DiscoverDrillDown.CREATOR_RESULTS
                            DiscoverCategory.COLLECTION -> DiscoverDrillDown.COLLECTION_RESULTS
                            DiscoverCategory.KEYWORD -> DiscoverDrillDown.KEYWORD_RESULTS
                            else -> DiscoverDrillDown.FULL_QUERY_RESULTS
                        },
                )
            }

        /**
         * Official membership rules transcribed from the interface script's `a` dispatcher
         * and highlight assembly: sticky manifest creator/collection entries become
         * standalone home rails (Ji(e,"home")), never focus-rail children; non-sticky
         * entries join the focus rail only when they carry a coversubmission; and the
         * official always concatenates the hardcoded year-best entries onto the
         * collections highlight items (i.items.concat(getBestOfYearQueries(!0))) before
         * the shared shuffle-and-slice-twenty step.
         */
    }

/** Curator showcase aggregation with stable-id fold: duplicate focus ids collapse to
 *  a single showcase spec so consecutive refreshes never yield two focus rails. */
internal fun aggregateCuratorShowcases(specs: List<DiscoverRailSpec>): List<DiscoverRailSpec> {
    // Fold duplicate ids first: a previous-generation showcase spec re-fed as raw
    // input would otherwise produce a second row with the same fixed focus id.
    val specs = foldDiscoverSpecsByStableId(specs)
    val stickyCreators = specs.filter { it.category == DiscoverCategory.CREATOR && it.sticky }
    val stickyCollections = specs.filter { it.category == DiscoverCategory.COLLECTION && it.sticky }
    val creators = specs.filter { it.category == DiscoverCategory.CREATOR && !it.sticky && it.coverSubmission != null }
    val collections =
        specs.filter { spec ->
            spec.source == DiscoverSpecSource.CURATOR_MANIFEST &&
                ((spec.category == DiscoverCategory.COLLECTION && !spec.sticky && spec.coverSubmission != null) ||
                    spec.category == DiscoverCategory.TOP_YEAR)
        }
    val collectionsWithYears =
        if (collections.isNotEmpty()) collections + collectionsYearSpecs() else collections
    return foldDiscoverSpecsByStableId(
        buildList {
            addAll(specs.filterNot { it in stickyCreators || it in stickyCollections || it in creators || it in collections })
            addAll(stickyCreators)
            addAll(stickyCollections)
            creators.takeIf(List<DiscoverRailSpec>::isNotEmpty)?.let { add(showcaseSpec(DiscoverCategory.CREATOR_SHOWCASE, it)) }
            collectionsWithYears.takeIf(List<DiscoverRailSpec>::isNotEmpty)?.let { add(showcaseSpec(DiscoverCategory.COLLECTION_SHOWCASE, it)) }
        },
    )
}

/** Official hardcoded year-best collection entries (getBestOfYearQueries with
 *  excludeAnimeMmd flag): one top_year entry per year with the year's curated
 *  collection as coversubmission and a Jan-1 to Jan-1 creation window. */
private fun collectionsYearSpecs(): List<DiscoverRailSpec> =
    YEAR_BEST_COLLECTION_IDS.map { (year, collectionId) ->
        val start = java.time.LocalDate.of(year, 1, 1).atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond()
        val end = java.time.LocalDate.of(year + 1, 1, 1).atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond()
        DiscoverRailSpec(
            id = "official:top-year:$year",
            category = DiscoverCategory.TOP_YEAR,
            semantic = "top_year",
            titleKind = DiscoverTitleKind.TOP_YEAR,
            titleArgument = year.toString(),
            queryPlan =
                DiscoverQueryPlan(
                    descriptorId = "official:top-year:$year",
                    semantic = "top_year",
                    query =
                        WorkshopBrowseQuery(
                            discoverLightCriteria = true,
                            language = 0,
                            sort = WorkshopSort.TOP_RATED,
                            excludedTags = setOf("Anime", "MMD", "Unspecified"),
                            createdAfterEpochSeconds = start,
                            createdBeforeEpochSeconds = end,
                        ),
                    fidelity = DiscoverQueryFidelity.EXACT,
                ),
            priority = 0.24f,
            weight = 1,
            sticky = false,
            source = DiscoverSpecSource.GENERIC_FALLBACK,
            drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
            coverSubmission = collectionId,
        )
    }

private fun showcaseSpec(
    category: DiscoverCategory,
    children: List<DiscoverRailSpec>,
): DiscoverRailSpec =
    DiscoverRailSpec(
        id = if (category == DiscoverCategory.CREATOR_SHOWCASE) "curator:focus-creators" else "curator:focus-collections",
        category = category,
        semantic = if (category == DiscoverCategory.CREATOR_SHOWCASE) "creator_showcase" else "collection_showcase",
        titleKind = if (category == DiscoverCategory.CREATOR_SHOWCASE) DiscoverTitleKind.CREATOR else DiscoverTitleKind.COLLECTION,
        diversityTags = children.flatMapTo(linkedSetOf()) { it.diversityTags },
        queryPlan =
            DiscoverQueryPlan(
                descriptorId = "showcase",
                semantic = "showcase",
                query = null,
                fidelity = DiscoverQueryFidelity.UNSUPPORTED,
            ),
        // Official highlight-rail sticky priorities from the interface script:
        // highlighted creators 0.8, highlighted collections 0.25.
        priority = if (category == DiscoverCategory.CREATOR_SHOWCASE) 0.8f else 0.25f,
        weight = children.sumOf(DiscoverRailSpec::weight),
        sticky = true,
        source = DiscoverSpecSource.CURATOR_MANIFEST,
        drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
        children = children,
    )

/**
 * The official static rail group, transcribed from the interface script's
 * getStaticExploreQueries: the four Approved rails (unified portrait-resolution
 * exclusion), the audio-responsive single rail, the 18 genre rails, and the seasonal
 * collection rails injected by the current date. All rails run the Discover light tag
 * criteria; trend rails carry explicit creation windows (D1).
 */
internal fun discoverStaticFallbackSpecs(
    dataSource: SteamWorkshopDataSource,
    allowNsfw: Boolean,
    nowMillis: Long = System.currentTimeMillis(),
): List<DiscoverRailSpec> {
    val portraitExclusions =
        setOf(
            "Portrait Standard Definition",
            "Portrait 720 x 1280",
            "Portrait 1080 x 1920",
            "Portrait 1440 x 2560",
            "Portrait 2160 x 3840",
        )
    // Official trend semantics are the trend window only: days maps straight onto the SDK's
    // WorkshopTrendWindow, so no extra creation-date restriction is stacked on top. Safety
    // tags (Approved include, portrait exclusions, light criteria) stay untouched.
    fun trendQuery(semantic: String, days: Int, excluded: Set<String>): WorkshopBrowseQuery =
        WorkshopBrowseQuery(
            sort = WorkshopSort.TRENDING,
            days = days,
            officialTags = setOf("Approved"),
            excludedTags = excluded,
            discoverLightCriteria = true,
            allowNsfw = allowNsfw,
        )

    val approvedRails =
        listOf(
            DiscoverRailSpec(
                id = "static:recent-approved",
                category = DiscoverCategory.WALLPAPER,
                semantic = "most_recent",
                titleKind = DiscoverTitleKind.RECENT_APPROVED,
                diversityTags = setOf("approved", "recent"),
                queryPlan =
                    DiscoverQueryPlan(
                        descriptorId = "static:recent-approved",
                        semantic = "most_recent",
                        query =
                            WorkshopBrowseQuery(
                                sort = WorkshopSort.MOST_RECENT,
                                officialTags = setOf("Approved"),
                                excludedTags = portraitExclusions,
                                discoverLightCriteria = true,
                                allowNsfw = allowNsfw,
                            ),
                        fidelity = DiscoverQueryFidelity.EXACT,
                    ),
                priority = 1f,
                weight = 1,
                sticky = true,
                source = DiscoverSpecSource.GENERIC_FALLBACK,
                drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
            ),
            DiscoverRailSpec(
                id = "static:trend-month-approved",
                category = DiscoverCategory.WALLPAPER,
                semantic = "trend_month",
                titleKind = DiscoverTitleKind.TRENDING_MONTH,
                diversityTags = setOf("approved", "trending"),
                queryPlan =
                    DiscoverQueryPlan(
                        descriptorId = "static:trend-month-approved",
                        semantic = "trend_month",
                        query = trendQuery("trend_month", 31, portraitExclusions),
                        fidelity = DiscoverQueryFidelity.EXACT,
                    ),
                priority = 0.9f,
                weight = 1,
                sticky = true,
                source = DiscoverSpecSource.GENERIC_FALLBACK,
                drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
            ),
            DiscoverRailSpec(
                id = "static:trend-year-approved",
                category = DiscoverCategory.WALLPAPER,
                semantic = "trend_year",
                titleKind = DiscoverTitleKind.TRENDING_YEAR,
                diversityTags = setOf("approved", "year"),
                queryPlan =
                    DiscoverQueryPlan(
                        descriptorId = "static:trend-year-approved",
                        semantic = "trend_year",
                        query = trendQuery("trend_year", 365, portraitExclusions),
                        fidelity = DiscoverQueryFidelity.EXACT,
                    ),
                priority = 0f,
                weight = 1,
                sticky = false,
                source = DiscoverSpecSource.GENERIC_FALLBACK,
                drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
            ),
            DiscoverRailSpec(
                id = "static:mobile-approved",
                category = DiscoverCategory.WALLPAPER,
                semantic = "most_recent",
                titleKind = DiscoverTitleKind.MOBILE,
                diversityTags = setOf("approved", "mobile"),
                queryPlan =
                    DiscoverQueryPlan(
                        descriptorId = "static:mobile-approved",
                        semantic = "most_recent",
                        query =
                            WorkshopBrowseQuery(
                                sort = WorkshopSort.MOST_RECENT,
                                officialTags = setOf("Approved"),
                                excludedTags = setOf("Unspecified"),
                                requiredTagGroups = listOf(portraitExclusions),
                                discoverLightCriteria = true,
                                allowNsfw = allowNsfw,
                            ),
                        fidelity = DiscoverQueryFidelity.EXACT,
                    ),
                priority = 0.5f,
                weight = 1,
                sticky = false,
                source = DiscoverSpecSource.GENERIC_FALLBACK,
                drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
            ),
            DiscoverRailSpec(
                id = "static:audio-responsive",
                category = DiscoverCategory.WALLPAPER,
                semantic = "trend_year",
                titleKind = DiscoverTitleKind.AUDIO_RESPONSIVE,
                diversityTags = setOf("audio responsive"),
                queryPlan =
                    DiscoverQueryPlan(
                        descriptorId = "static:audio-responsive",
                        semantic = "trend_year",
                        query =
                            WorkshopBrowseQuery(
                                sort = WorkshopSort.TRENDING,
                                days = 365,
                                officialTags = setOf("Audio responsive"),
                                excludedTags = setOf("Relaxing", "Anime", "CGI", "Game"),
                                discoverLightCriteria = true,
                                allowNsfw = allowNsfw,
                            ),
                        fidelity = DiscoverQueryFidelity.EXACT,
                    ),
                priority = 0f,
                weight = 1,
                sticky = false,
                source = DiscoverSpecSource.GENERIC_FALLBACK,
                drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
            ),
        )

    val genreRails =
        OFFICIAL_GENRE_RAILS.map { genre ->
            // "MMD+Anime" is the official dual-tag genre rail.
            val genreTags = genre.split("+").map(String::trim).filter(String::isNotBlank).toSet()
            DiscoverRailSpec(
                id = "static:genre:${genre.lowercase(Locale.ROOT)}",
                category = DiscoverCategory.GENRE,
                semantic = "top_rated",
                titleKind = DiscoverTitleKind.GENRE,
                titleArgument = genre,
                diversityTags = genreTags.mapTo(linkedSetOf()) { it.lowercase(Locale.ROOT) },
                queryPlan =
                    DiscoverQueryPlan(
                        descriptorId = "static:genre:${genre.lowercase(Locale.ROOT)}",
                        semantic = "top_rated",
                        query =
                            WorkshopBrowseQuery(
                                sort = WorkshopSort.TOP_RATED,
                                tags = genreTags,
                                excludedTags = setOf("Unspecified"),
                                discoverLightCriteria = true,
                                allowNsfw = allowNsfw,
                            ),
                        fidelity = DiscoverQueryFidelity.EXACT,
                    ),
                priority = 0f,
                weight = 1,
                sticky = false,
                source = DiscoverSpecSource.GENERIC_FALLBACK,
                drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
            )
        }

    val seasonalRails =
        SEASONAL_COLLECTION_RAILS.filter { it.isActive(nowMillis) }.map { season ->
            DiscoverRailSpec(
                id = "static:season:${season.id}",
                category = DiscoverCategory.COLLECTION,
                semantic = "collection",
                titleKind = season.titleKind,
                diversityTags = setOf("curated", "seasonal"),
                queryPlan =
                    DiscoverQueryPlan(
                        descriptorId = "static:season:${season.id}",
                        semantic = "collection",
                        query = null,
                        collectionId = season.id,
                        fidelity = DiscoverQueryFidelity.EXACT,
                    ),
                coverSubmission = season.id,
                // Head-block priority inferred from the observed official head order
                // (recent > month trend > winter seasonal > highlight rails).
                priority = 0.85f,
                weight = 1,
                sticky = true,
                source = DiscoverSpecSource.GENERIC_FALLBACK,
                drillDown = DiscoverDrillDown.COLLECTION_RESULTS,
            )
        }

    val baseRails = approvedRails + genreRails + seasonalRails
    return baseRails.map { spec ->
        val degradation =
            if (dataSource == SteamWorkshopDataSource.COMMUNITY_HTML && spec.queryPlan.query?.requiredTagGroups?.isNotEmpty() == true) {
                setOf(DiscoverQueryDegradation.COMMUNITY_TAG_GROUPS_CLIENT_FILTERED)
            } else {
                emptySet()
            }
        spec.copy(
            queryPlan =
                spec.queryPlan.copy(
                    clientRequiredTagGroups =
                        if (degradation.isEmpty()) emptyList() else spec.queryPlan.query?.requiredTagGroups.orEmpty(),
                    query =
                        if (degradation.isEmpty()) spec.queryPlan.query else spec.queryPlan.query?.copy(requiredTagGroups = emptyList()),
                    fidelity = if (degradation.isEmpty()) DiscoverQueryFidelity.EXACT else DiscoverQueryFidelity.DEGRADED,
                    degradations = degradation,
                ),
        )
    }
}

private val OFFICIAL_GENRE_RAILS =
    listOf(
        "Abstract", "Animal", "Anime", "Cartoon", "Cyberpunk", "Fantasy", "Game",
        "Landscape", "Medieval", "MMD+Anime", "Nature", "Pixel art", "Retro",
        "Sci-fi", "Sports", "Technology", "Vehicle", "Memes",
    )

private data class SeasonalCollectionRail(
    val id: Long,
    val titleKind: DiscoverTitleKind,
    val fromMonthDay: java.time.MonthDay,
    val toMonthDay: java.time.MonthDay,
) {
    fun isActive(nowMillis: Long): Boolean {
        val date = java.time.Instant.ofEpochMilli(nowMillis).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val today = java.time.MonthDay.of(date.monthValue, date.dayOfMonth)
        return if (fromMonthDay <= toMonthDay) {
            today >= fromMonthDay && today <= toMonthDay
        } else {
            // Winter wraps the year boundary (12/1 - 1/31).
            today >= fromMonthDay || today <= toMonthDay
        }
    }
}

private val SEASONAL_COLLECTION_RAILS =
    listOf(
        SeasonalCollectionRail(1884277090L, DiscoverTitleKind.SEASONAL_SPRING, java.time.MonthDay.of(3, 20), java.time.MonthDay.of(4, 20)),
        SeasonalCollectionRail(1884277844L, DiscoverTitleKind.SEASONAL_SUMMER, java.time.MonthDay.of(6, 19), java.time.MonthDay.of(7, 31)),
        SeasonalCollectionRail(1884263373L, DiscoverTitleKind.SEASONAL_FALL, java.time.MonthDay.of(9, 23), java.time.MonthDay.of(10, 23)),
        SeasonalCollectionRail(1873353144L, DiscoverTitleKind.SEASONAL_HALLOWEEN, java.time.MonthDay.of(10, 24), java.time.MonthDay.of(11, 2)),
        SeasonalCollectionRail(1884258271L, DiscoverTitleKind.SEASONAL_WINTER, java.time.MonthDay.of(12, 1), java.time.MonthDay.of(1, 31)),
    )

/** Single quality gate shared by the page-loop stop point and the rail selection, so the
 *  two never diverge: valid id, preview when required, known type when required. */
internal fun isValidDiscoverCandidate(
    spec: DiscoverRailSpec,
    item: com.wallhub.android.core.model.WorkshopSummary,
): Boolean =
    item.id > 0L &&
        (!spec.qualityRules.requirePreview || !item.previewUrl.isNullOrBlank()) &&
        (!spec.qualityRules.requireKnownType || item.type != WorkshopType.UNKNOWN)

/** Candidate selection in official order: quality-filter and dedupe within the rail first,
 *  then take the fresh slice. Cross-rail duplicates are demoted out of the fresh pool; a
 *  scarce pool displays sparsely instead of padding with already-shown works up to the
 *  target - the official rails were observed showing fewer items when the server pool
 *  itself was short. */
internal fun selectDiscoverCandidates(
    spec: DiscoverRailSpec,
    candidates: List<com.wallhub.android.core.model.WorkshopSummary>,
    excludedIds: Set<Long>,
): List<com.wallhub.android.core.model.WorkshopSummary> {
    val target = spec.qualityRules.targetItemCount.coerceAtLeast(1)
    val valid =
        candidates
            .filter { isValidDiscoverCandidate(spec, it) }
            .distinctBy { it.id }
    val fresh = valid.filter { it.id !in excludedIds }
    val selected = fresh.take(target)
    // Swallowed: selection also runs in plain JVM tests where android.util.Log has no native impl.
    runCatching {
        Log.i(
            TAG,
            "candidate-select rail=${spec.id} pool=${candidates.size} valid=${valid.size} " +
                "fresh=${fresh.size} crossRailDupes=${valid.size - fresh.size} results=${selected.size}",
        )
    }
    return selected
}

internal suspend fun invalidateDiscoverCaches(
    unifiedWorkshopRepository: SteamUnifiedWorkshopRepository,
    workshopRepository: WorkshopRepository,
    collectionResolver: DiscoverCollectionResolver,
) {
    unifiedWorkshopRepository.invalidateDiscoverCache()
    workshopRepository.invalidateDiscoverCache()
    collectionResolver.invalidateDiscoverCache()
}

internal fun DiscoverCategory.isFocusShowcase(): Boolean =
    this == DiscoverCategory.CREATOR_SHOWCASE || this == DiscoverCategory.COLLECTION_SHOWCASE

/** Moves only first-screen showcases past five ordinary rails without disturbing the remaining ranking. */
private fun deferInitialShowcases(specs: List<DiscoverRailSpec>): List<DiscoverRailSpec> {
    val result = specs.toMutableList()
    val deferred = mutableListOf<DiscoverRailSpec>()
    var index = 0
    while (index < DISCOVER_INITIAL_RAIL_COUNT && index < result.size) {
        if (result[index].category.isFocusShowcase()) {
            deferred += result.removeAt(index)
        } else {
            index++
        }
    }
    result.addAll(index, deferred)
    return result
}

/** Official highlight-rail mechanics: shuffle the full member list, then slice the first
 *  twenty cards for the horizontal summary page (interface script: items.shuffle() then
 *  summaryItems = items.slice(0,20)). No six-child oversample cap. */
private fun sampleFeaturedChildren(
    children: List<DiscoverRailSpec>,
    generation: Long,
    railId: String,
): List<DiscoverRailSpec> =
    children
        .shuffled(Random(generation xor railId.hashCode().toLong()))
        .take(DISCOVER_FEATURED_ITEM_COUNT)

private fun rankSpecs(
    specs: List<DiscoverRailSpec>,
    feedbackAdjustments: Map<String, Float>,
    generation: Long,
): List<DiscoverRailSpec> {
    val remaining = specs.toMutableList()
    val selected = mutableListOf<DiscoverRailSpec>()
    val categoryCounts = mutableMapOf<DiscoverCategory, Int>()
    val subjectCounts = mutableMapOf<String, Int>()
    val tagCounts = mutableMapOf<String, Int>()
    val random = Random(generation)
    val jitter = remaining.associateWith { random.nextFloat() * NOVELTY_JITTER }
    while (remaining.isNotEmpty()) {
        val next = remaining.maxByOrNull { spec ->
            val subject = spec.titleArgument?.lowercase(Locale.ROOT)
            val unseenTagCount = spec.diversityTags.count { tagCounts.getOrDefault(it, 0) == 0 }
            val repeatedTagCount = spec.diversityTags.count { tagCounts.getOrDefault(it, 0) > 0 }
            spec.priority +
                // The official table leaves most static priorities unspecified; stickiness is
                // the official pinning signal, so sticky generic rails get a small ranking
                // bonus without touching the documented priority data.
                (if (spec.sticky && spec.source == DiscoverSpecSource.GENERIC_FALLBACK) STICKY_STATIC_RANK_BONUS else 0f) +
                ln(spec.weight.coerceAtLeast(1).toFloat() + 1f) * WEIGHT_FACTOR +
                feedbackAdjustments.getOrDefault(spec.feedbackKey, 0f) +
                (if (categoryCounts.getOrDefault(spec.category, 0) == 0) CATEGORY_COVERAGE_BONUS else 0f) +
                unseenTagCount.coerceAtMost(2) * TAG_COVERAGE_BONUS +
                repeatedTagCount.coerceAtMost(3) * TAG_REPETITION_PENALTY +
                (if (subject != null && subjectCounts.getOrDefault(subject, 0) > 0) SUBJECT_REPETITION_PENALTY else 0f) +
                jitter.getValue(spec)
        } ?: break
        selected += next
        remaining -= next
        categoryCounts[next.category] = categoryCounts.getOrDefault(next.category, 0) + 1
        next.titleArgument?.lowercase(Locale.ROOT)?.let { subject ->
            subjectCounts[subject] = subjectCounts.getOrDefault(subject, 0) + 1
        }
        next.diversityTags.forEach { tag -> tagCounts[tag] = tagCounts.getOrDefault(tag, 0) + 1 }
    }
    return selected
}

private suspend fun <T> discoverOptional(block: suspend () -> T): T? =
    try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Throwable) {
        null
    }

private fun isTransientDiscoverFailure(error: Throwable): Boolean {
    if (error is CancellationException) return false
    val message = error.message?.lowercase(Locale.ROOT).orEmpty()
    if (error is IllegalArgumentException || error is UnsupportedOperationException ||
        "invalidparam" in message || "invalid param" in message || "unsupported" in message
    ) return false
    if (error is IOException) return true
    return error is IllegalStateException &&
        ("session unavailable" in message || "session_unavailable" in message || "refused before it was sent" in message)
}

class DiscoverRailLoadException(
    val attempts: Int,
    cause: Throwable?,
) : RuntimeException(cause?.message ?: "Discover rail load failed", cause)

// Eight initial rails dispatch on first viewport: the five sticky head rails plus the
// manifest keyword rail plus the leading ranked body rails, so the visible head loads
// without scrolling. The signed-in personal rail was removed by product request; the
// count is unchanged so viewport scheduling behaves exactly as before.
const val DISCOVER_INITIAL_RAIL_COUNT = 8

private const val TAG = "DiscoverFeed"
private const val DISCOVER_QUERY_PAGE_SIZE = 20

/** Rail result pool width: fetched once per manifest version, sliced per refresh. */
private const val DISCOVER_POOL_PAGE_SIZE = 60
private const val MAX_RAIL_ATTEMPTS = 3
private const val RETRY_BASE_DELAY_MILLIS = 350L
private const val CURATOR_PRIORITY_BONUS = 5f
private const val WEIGHT_FACTOR = 0.15f
private const val NOVELTY_JITTER = 0.35f
private const val CATEGORY_COVERAGE_BONUS = 5f
private const val TAG_COVERAGE_BONUS = 0.35f
private const val TAG_REPETITION_PENALTY = -0.15f
private const val SUBJECT_REPETITION_PENALTY = -0.75f
private const val RELATED_TOPIC_FEEDBACK_FACTOR = 0.15f
private const val SHOWCASE_PRIORITY_BONUS = 1f
private const val STICKY_STATIC_RANK_BONUS = 2f
// Official highlight rails carry twenty cards per rail: shuffle the full member list,
// slice the first twenty (interface script summaryItems = items.slice(0,20)), and that
// slice is the rail's only truncation.
private const val DISCOVER_FEATURED_ITEM_COUNT = 20

// Official hardcoded year-best collections (getBestOfYearQueries(!0)): year -> curated
// collection workshop id, concatenated onto the collections highlight rail items.
private val YEAR_BEST_COLLECTION_IDS =
    listOf(
        2016 to 818603284L,
        2017 to 932995255L,
        2018 to 1339064732L,
        2019 to 1962375063L,
        2020 to 2292710588L,
        2021 to 2388299037L,
        2022 to 2784382079L,
        2023 to 2944773634L,
        2024 to 3163333989L,
        2025 to 3441873795L,
        2026 to 3696323523L,
    )
