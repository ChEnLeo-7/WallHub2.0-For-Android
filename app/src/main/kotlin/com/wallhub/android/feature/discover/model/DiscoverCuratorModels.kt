package com.wallhub.android.feature.discover.model

interface DiscoverCuratorRepository {
    /** Returns the most recent validated memory or disk snapshot without accessing the network. */
    suspend fun loadCachedMetadata(): DiscoverMetadataSnapshot? = null

    /**
     * Revalidates the curator provider and falls back to the last-known-good snapshot.
     * `fresh` performs the official bare GET: no ETag / If-Modified-Since validators, so the
     * provider's per-request batch rotation is never truncated by a 304.
     */
    suspend fun loadMetadata(fresh: Boolean = false): DiscoverMetadataSnapshot
}

enum class DiscoverCuratorCategory {
    CREATOR,
    KEYWORD,
    COLLECTION,
    GENRE,
    MISC,
    HIGHLIGHT,
}

enum class DiscoverMetadataSource {
    NETWORK,
    MEMORY_CACHE,
    PERSISTED_CACHE,
    GENERIC_FALLBACK,
}

data class DiscoverCuratorDescriptor(
    val stableId: String,
    val category: DiscoverCuratorCategory,
    val itemId: String? = null,
    val keyword: String? = null,
    val queryTypes: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val includeTags: List<String> = emptyList(),
    val excludeTags: List<String> = emptyList(),
    val dependentTags: List<String> = emptyList(),
    val requiredTagGroups: List<List<String>> = emptyList(),
    val exact: Boolean = false,
    val platforms: Set<String> = emptySet(),
    val timestampStart: Long? = null,
    val timestampEnd: Long? = null,
    val priority: Float = 0f,
    val weight: Int = 1,
    val sticky: Boolean = false,
    /** Curated cover item (Workshop id) the official client shows directly on the rail. */
    val coverSubmission: String? = null,
    /** Manifest cover policy: first_result / collection_first_eligible / auto. */
    val coverPolicy: String? = null,
)

data class DiscoverMetadataSnapshot(
    val descriptors: List<DiscoverCuratorDescriptor>,
    val version: String,
    val fetchedAtMillis: Long,
    val expiresAtMillis: Long,
    val source: DiscoverMetadataSource,
    val receivedItemCount: Int,
    val rejectedItemCount: Int,
) {
    fun isExpired(nowMillis: Long): Boolean = nowMillis >= expiresAtMillis
}
