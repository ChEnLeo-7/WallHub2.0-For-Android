package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.DiscoverRailFeedback
import com.wallhub.android.core.model.WorkshopAuthorPlaceholder
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.feature.discover.model.DiscoverMetadataSource

/** Unified discover author-name gate: reject existing placeholder markers, bare
 *  numeric SteamIDs (7656119... and plain digit runs), and "Author <digits>"
 *  pseudonyms; legitimate persona names - including short numeric nicknames -
 *  survive. Shared by the async profile patch and the rail cards so both apply
 *  the same rule. */
internal fun String.isTrustworthyAuthorDisplayName(): Boolean {
    val trimmed = trim()
    if (trimmed.isBlank()) return false
    if (trimmed.matches(Regex("^7656119\\d{10}$"))) return false
    if (trimmed.matches(Regex("^\\d{6,}$"))) return false
    if (trimmed.matches(Regex("(?i)^author\\s*\\d+$"))) return false
    return true
}

internal fun WorkshopSummary.hasTrustworthyAuthorName(): Boolean =
    authorPlaceholder == WorkshopAuthorPlaceholder.NONE && author.isTrustworthyAuthorDisplayName()

enum class DiscoverCategory {
    WALLPAPER,
    CREATOR,
    COLLECTION,
    KEYWORD,
    GENRE,
    TOP_YEAR,
    HIGHLIGHT,
    CREATOR_SHOWCASE,
    COLLECTION_SHOWCASE,
}

enum class DiscoverSpecSource {
    CURATOR_MANIFEST,
    GENERIC_FALLBACK,
    DERIVED_FROM_CANDIDATES,
    USER_CUSTOM,
}

enum class DiscoverDrillDown {
    DETAIL,
    CREATOR_RESULTS,
    COLLECTION_RESULTS,
    KEYWORD_RESULTS,
    FULL_QUERY_RESULTS,
}

enum class DiscoverTitleKind {
    RECENT_APPROVED,
    TRENDING_MONTH,
    TRENDING_YEAR,
    MOBILE,
    AUDIO_RESPONSIVE,
    GENRE,
    CREATOR,
    COLLECTION,
    KEYWORD,
    TOP_YEAR,
    SEASONAL_SPRING,
    SEASONAL_SUMMER,
    SEASONAL_FALL,
    SEASONAL_HALLOWEEN,
    SEASONAL_WINTER,
    FRIEND_FAVORITES,
    FRIEND_CREATED,
}

data class DiscoverQualityRules(
    val requirePreview: Boolean = true,
    val requireKnownType: Boolean = true,
    val targetItemCount: Int = 20,
    val candidatePageCount: Int = 4,
)

data class DiscoverRailSpec(
    val id: String,
    val category: DiscoverCategory,
    val semantic: String,
    val titleKind: DiscoverTitleKind,
    val titleArgument: String? = null,
    val diversityTags: Set<String> = emptySet(),
    val queryPlan: DiscoverQueryPlan,
    val priority: Float,
    val weight: Int,
    val sticky: Boolean,
    val source: DiscoverSpecSource,
    val drillDown: DiscoverDrillDown,
    val qualityRules: DiscoverQualityRules = DiscoverQualityRules(),
    val children: List<DiscoverRailSpec> = emptyList(),
    /** Curated cover Workshop id the official client shows directly on the rail (coversubmission). */
    val coverSubmission: Long? = null,
    /** Manifest cover policy: first_result / collection_first_eligible / auto. */
    val coverPolicy: String? = null,
) {
    val feedbackKey: String
        get() = id
}

/** Stable-id rail generations may swap the spec object between dispatch and commit.
 *  A cached-generation result may migrate onto the current row only when the query
 *  contract is unchanged: same stable id, category, semantic and query params.
 *  Anything else means the old result would answer a different question. */
/** Stable-id fold: keeps the first occurrence of each spec id so a duplicated
 *  curator showcase (fixed id) or repeated manifest entry never yields two rows. */
internal fun foldDiscoverSpecsByStableId(specs: List<DiscoverRailSpec>): List<DiscoverRailSpec> =
    specs.distinctBy { it.id }

internal fun DiscoverRailSpec.isQueryCompatibleWith(other: DiscoverRailSpec): Boolean =
    id == other.id &&
        category == other.category &&
        semantic == other.semantic &&
        queryPlan.query == other.queryPlan.query &&
        queryPlan.collectionId == other.queryPlan.collectionId

enum class DiscoverRailLoadState {
    QUEUED,
    LOADING,
    READY,
    EMPTY,
    FAILED_RETRYABLE,
    FAILED_FINAL,
    EVICTED,
}

data class DiscoverRailMetrics(
    val startedAtMillis: Long? = null,
    val durationMillis: Long? = null,
    val attempts: Int = 0,
    val candidateCount: Int = 0,
    val resultCount: Int = 0,
    val degradationCount: Int = 0,
)

data class DiscoverRailState(
    val spec: DiscoverRailSpec,
    val loadState: DiscoverRailLoadState = DiscoverRailLoadState.QUEUED,
    val items: List<WorkshopSummary> = emptyList(),
    val resolvedTitle: String? = null,
    val error: String? = null,
    val metrics: DiscoverRailMetrics = DiscoverRailMetrics(),
    val featuredItems: List<DiscoverFeaturedItem> = emptyList(),
    val partialMissingCount: Int = 0,
)

data class DiscoverFeaturedItem(
    val spec: DiscoverRailSpec,
    val cover: WorkshopSummary,
    /** Null means Steam did not return a trustworthy display label; the UI renders its explicit unknown state. */
    val title: String?,
)

internal data class DiscoverFeaturedCandidate(
    val spec: DiscoverRailSpec,
    val cover: WorkshopSummary,
)

data class DiscoverFeedState(
    val rails: List<DiscoverRailState> = emptyList(),
    val feedback: Map<String, DiscoverRailFeedback> = emptyMap(),
    val isPreparing: Boolean = false,
    val isRefreshing: Boolean = false,
    val generation: Long = 0L,
    val metadataSource: DiscoverMetadataSource? = null,
    val metadataVersion: String? = null,
    val hasMore: Boolean = true,
    val error: String? = null,
) {
    val isLoading: Boolean
        get() = isPreparing || rails.any { it.loadState == DiscoverRailLoadState.QUEUED || it.loadState == DiscoverRailLoadState.LOADING }

    val partialMissingCount: Int
        get() = rails.sumOf(DiscoverRailState::partialMissingCount)
}

data class DiscoverGeneration(
    val generation: Long,
    val metadataSource: DiscoverMetadataSource,
    val metadataVersion: String,
    val specs: List<DiscoverRailSpec>,
)

data class DiscoverRailLoadResult(
    val items: List<WorkshopSummary>,
    val resolvedTitle: String?,
    val metrics: DiscoverRailMetrics,
    val featuredItems: List<DiscoverFeaturedItem> = emptyList(),
    val partialMissingCount: Int = 0,
)

internal fun DiscoverFeedState.beginDiscoverRefresh(preserveCommittedRows: Boolean): DiscoverFeedState {
    val retainedRows = if (preserveCommittedRows) rails else emptyList()
    return copy(
        rails = retainedRows,
        isPreparing = retainedRows.isEmpty(),
        isRefreshing = retainedRows.isNotEmpty(),
        generation = generation + 1L,
        hasMore = true,
        error = null,
    )
}

internal fun DiscoverFeedState.finishDiscoverRefreshFailure(
    expectedGeneration: Long,
    message: String,
): DiscoverFeedState =
    if (generation != expectedGeneration) {
        this
    } else {
        copy(
            isPreparing = false,
            isRefreshing = false,
            hasMore = false,
            error = message,
        )
    }

internal fun DiscoverFeedState.updateRailIfCurrent(
    expectedGeneration: Long,
    railId: String,
    transform: (DiscoverRailState) -> DiscoverRailState,
): DiscoverFeedState {
    if (generation != expectedGeneration || rails.none { it.spec.id == railId }) return this
    return copy(rails = rails.map { rail -> if (rail.spec.id == railId) transform(rail) else rail })
}
