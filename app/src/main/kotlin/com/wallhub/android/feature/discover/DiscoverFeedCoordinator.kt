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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

interface DiscoverFeedLoader {
    suspend fun prepareStaticGeneration(generation: Long): DiscoverGeneration

    suspend fun prepareCachedMetadataGeneration(generation: Long): DiscoverGeneration? = null

    suspend fun prepareMetadataGeneration(generation: Long): DiscoverGeneration

    suspend fun loadRail(
        spec: DiscoverRailSpec,
        generation: Long,
        excludedIds: Set<Long>,
    ): DiscoverRailLoadResult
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

        override suspend fun prepareCachedMetadataGeneration(generation: Long): DiscoverGeneration? {
            unifiedWorkshopRepository.invalidateDiscoverCache()
            workshopRepository.invalidateDiscoverCache()
            collectionResolver.invalidateDiscoverCache()
            val snapshot = metadataRepository.loadCachedMetadata() ?: return null
            return prepareMetadataSnapshot(generation, snapshot)
        }

        override suspend fun prepareMetadataGeneration(generation: Long): DiscoverGeneration =
            prepareMetadataSnapshot(generation, metadataRepository.loadMetadata())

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
                deferInitialShowcases(
                    rankSpecs(candidates, feedbackAdjustments, generation)
                        .filterNot { feedbackWeights.getValue(it.feedbackKey).suppressCurrentGeneration },
                )
            return DiscoverGeneration(
                generation = generation,
                metadataSource = metadataSource,
                metadataVersion = metadataVersion,
                specs = ranked,
            )
        }

        override suspend fun loadRail(
            spec: DiscoverRailSpec,
            generation: Long,
            excludedIds: Set<Long>,
        ): DiscoverRailLoadResult {
            val startedAt = System.currentTimeMillis()
            if (spec.children.isNotEmpty()) {
                return loadFeaturedRail(spec, generation, excludedIds, startedAt)
            }
            var attempts = 0
            var lastFailure: Throwable? = null
            repeat(MAX_RAIL_ATTEMPTS) { attempt ->
                attempts = attempt + 1
                try {
                    val rawCandidates = loadCandidates(spec)
                    // D10: keyword rails (and the genre rails they share semantics with) are
                    // shuffled whole and the top slice is shown, the official presentation.
                    // D7: creator rails carry the official randomize semantics client-side.
                    val candidates =
                        when (spec.category) {
                            DiscoverCategory.CREATOR ->
                                // D7 fallback: when the transport carried vote counts (the
                                // backup channel does), re-sort by votes descending; the
                                // official randomize semantics otherwise apply client-side.
                                if (rawCandidates.isNotEmpty() && rawCandidates.all { it.votes != null }) {
                                    rawCandidates.sortedByDescending { it.votes }
                                } else {
                                    rawCandidates.shuffled(Random(generation xor spec.id.hashCode().toLong()))
                                }
                            DiscoverCategory.KEYWORD,
                            DiscoverCategory.GENRE,
                            -> rawCandidates.shuffled(Random(generation xor spec.id.hashCode().toLong()))
                            else -> rawCandidates
                        }
                    val selected =
                        metadataResolver.enrichWallpapers(
                            selectDiscoverCandidates(spec, candidates, excludedIds),
                        )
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

        private suspend fun loadCandidates(spec: DiscoverRailSpec): List<com.wallhub.android.core.model.WorkshopSummary> {
            // Collection plans carry no query; the Discover default runs the light criteria so
            // the collection path's mandatory gate adds no non-official type/rating/NSFW
            // filtering on top of the official collection read.
            val baseQuery = spec.queryPlan.query ?: WorkshopBrowseQuery(discoverLightCriteria = true)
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
            for (page in 1..spec.qualityRules.candidatePageCount) {
                val result = pageSource.page(recipe, page, DISCOVER_QUERY_PAGE_SIZE)
                candidates += spec.queryPlan.filter(result.items)
                if (!result.hasNextPage || candidates.size >= spec.qualityRules.targetItemCount) break
            }
            return candidates.distinctBy { it.id }
        }

        private suspend fun loadFeaturedRail(
            spec: DiscoverRailSpec,
            generation: Long,
            excludedIds: Set<Long>,
            startedAt: Long,
        ): DiscoverRailLoadResult = coroutineScope {
            val children = sampleFeaturedChildren(spec.children, generation, spec.id)
            // D5: curator-specified covers (coversubmission) resolve through the shared batch
            // detail channel; the first_result strategy stays the fallback.
            val curatorCoverIds = children.mapNotNull { it.coverSubmission }.distinct()
            val curatorCovers =
                if (curatorCoverIds.isEmpty()) emptyMap() else metadataResolver.resolveCoverSummaries(curatorCoverIds)
            val candidates =
                children
                    .map { child ->
                        async {
                            val items = discoverOptional { loadCandidates(child) }.orEmpty()
                            val curatedCover =
                                child.coverSubmission
                                    ?.takeIf { child.coverPolicy != "first_result" }
                                    ?.let(curatorCovers::get)
                            val cover =
                                curatedCover
                                    ?: items.firstOrNull { candidate ->
                                        candidate.id !in excludedIds &&
                                            (!child.qualityRules.requirePreview || !candidate.previewUrl.isNullOrBlank()) &&
                                            (!child.qualityRules.requireKnownType || candidate.type != WorkshopType.UNKNOWN)
                                    } ?: return@async null
                            DiscoverFeaturedCandidate(child, cover)
                        }
                    }.awaitAll()
                    .filterNotNull()
                    .distinctBy { it.spec.id }
            val featured =
                metadataResolver
                    .resolveFeatured(candidates)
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
            DiscoverRailLoadResult(
                items = featured.map(DiscoverFeaturedItem::cover),
                resolvedTitle = null,
                metrics = metrics,
                featuredItems = featured,
            )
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

        private fun aggregateCuratorShowcases(specs: List<DiscoverRailSpec>): List<DiscoverRailSpec> {
            val creators = specs.filter { it.category == DiscoverCategory.CREATOR && !it.sticky }
            val collections =
                specs.filter { spec ->
                    spec.category == DiscoverCategory.COLLECTION ||
                        spec.category == DiscoverCategory.TOP_YEAR
                }
            return buildList {
                addAll(specs.filterNot { it in creators || (it in collections && !it.sticky) })
                creators.takeIf(List<DiscoverRailSpec>::isNotEmpty)?.let { add(showcaseSpec(DiscoverCategory.CREATOR_SHOWCASE, it)) }
                collections.takeIf(List<DiscoverRailSpec>::isNotEmpty)?.let { add(showcaseSpec(DiscoverCategory.COLLECTION_SHOWCASE, it)) }
            }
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
                priority = children.maxOf(DiscoverRailSpec::priority) + SHOWCASE_PRIORITY_BONUS,
                weight = children.sumOf(DiscoverRailSpec::weight),
                sticky = true,
                source = DiscoverSpecSource.CURATOR_MANIFEST,
                drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
                children = children,
            )

    }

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
    val nowSeconds = nowMillis / 1_000L
    fun trendQuery(semantic: String, days: Int, excluded: Set<String>): WorkshopBrowseQuery =
        WorkshopBrowseQuery(
            sort = WorkshopSort.TRENDING,
            days = days,
            officialTags = setOf("Approved"),
            excludedTags = excluded,
            createdAfterEpochSeconds = nowSeconds - days * 86_400L,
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
                                createdAfterEpochSeconds = nowSeconds - 365 * 86_400L,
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
                priority = 0f,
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

private fun selectDiscoverCandidates(
    spec: DiscoverRailSpec,
    candidates: List<com.wallhub.android.core.model.WorkshopSummary>,
    excludedIds: Set<Long>,
): List<com.wallhub.android.core.model.WorkshopSummary> =
    candidates
        .asSequence()
        .filter { it.id > 0L && it.id !in excludedIds }
        .filter { !spec.qualityRules.requirePreview || !it.previewUrl.isNullOrBlank() }
        .filter { !spec.qualityRules.requireKnownType || it.type != WorkshopType.UNKNOWN }
        .take(spec.qualityRules.targetItemCount)
        .toList()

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

internal fun initialDiscoverRailCount(specs: List<DiscoverRailSpec>): Int =
    DISCOVER_INITIAL_RAIL_COUNT.coerceAtMost(specs.size)

/** One focus rail resolves a bounded oversample, then publishes at most one horizontal page. */
private fun sampleFeaturedChildren(
    children: List<DiscoverRailSpec>,
    generation: Long,
    railId: String,
): List<DiscoverRailSpec> =
    children
        .shuffled(Random(generation xor railId.hashCode().toLong()))
        .take(DISCOVER_FEATURED_RESOLUTION_COUNT)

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

const val DISCOVER_INITIAL_RAIL_COUNT = 5
const val DISCOVER_APPEND_RAIL_COUNT = 5
const val DISCOVER_MAX_NON_STICKY_RAILS = 25

private const val TAG = "DiscoverFeed"
private const val DISCOVER_QUERY_PAGE_SIZE = 20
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
private const val DISCOVER_FEATURED_ITEM_COUNT = 8
private const val DISCOVER_FEATURED_RESOLUTION_COUNT = 8
