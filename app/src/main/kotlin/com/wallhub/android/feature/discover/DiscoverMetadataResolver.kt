package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.CmPublicDetailResult
import com.wallhub.android.core.model.SteamPublicProfile
import com.wallhub.android.core.model.SteamUnifiedWorkshopRepository
import com.wallhub.android.core.model.WorkshopAuthorPlaceholder
import com.wallhub.android.core.model.WorkshopSummary
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Resolves Discover presentation metadata in bounded batches rather than issuing work per card. */
@Singleton
class DiscoverMetadataResolver
    @Inject
    constructor(
        private val unifiedWorkshopRepository: SteamUnifiedWorkshopRepository,
        private val communityWorkshopRepository: com.wallhub.android.core.model.WorkshopRepository,
    ) {
        internal suspend fun enrichWallpapers(items: List<WorkshopSummary>): List<WorkshopSummary> {
            val accountIds =
                items
                    .asSequence()
                    .filter { it.authorPlaceholder != WorkshopAuthorPlaceholder.NONE || it.author.isBlank() }
                    .mapNotNull { it.creatorId.toPositiveAccountIdOrNull() }
                    .toSet()
            if (accountIds.isEmpty()) return items
            val profiles = resolveProfiles(accountIds)
            return items.map { item ->
                if (item.authorPlaceholder != WorkshopAuthorPlaceholder.NONE || item.author.isBlank()) {
                    item.withProfile(profiles[item.creatorId.toPositiveAccountIdOrNull()])
                } else {
                    item
                }
            }
        }

        /** B8-3: author profiles for a rail's creator ids, resolved off the cover barrier. */
        internal suspend fun resolveProfilesFor(accountIds: Set<Long>): Map<Long, SteamPublicProfile> =
            resolveProfiles(accountIds)

        internal suspend fun resolveFeatured(
            candidates: List<DiscoverFeaturedCandidate>,
            prefetchedProfiles: Map<Long, SteamPublicProfile>? = null,
            skipInlineProfiles: Boolean = false,
        ): List<DiscoverFeaturedItem> = coroutineScope {
            if (candidates.isEmpty()) return@coroutineScope emptyList()
            val creatorIds =
                candidates
                    .asSequence()
                    .filter { it.spec.category == DiscoverCategory.CREATOR }
                    .mapNotNull { candidate -> candidate.cover.creatorId.toPositiveAccountIdOrNull() }
                    .toSet()
            val collectionIds =
                candidates
                    .asSequence()
                    .filter { it.spec.category == DiscoverCategory.COLLECTION }
                    .mapNotNull { candidate -> candidate.spec.queryPlan.collectionId }
                    .filter { it > 0L }
                    .distinct()
                    .toList()
            // Profile resolution runs inline as one deduplicated batch unless the caller
            // already prefetched it; the collection-title batch stays inline because it is
            // a single bounded call. The VM's async author backfill remains the retry path
            // for anything the inline batch could not resolve.
            // 焦点创作者轨跳过内联资料解析：卡片先以空作者名提交，资料链由调用方异步
            // 回填，发布关键路径不被资料链耗时阻塞。
            val profiles =
                when {
                    skipInlineProfiles -> emptyMap()
                    prefetchedProfiles != null -> prefetchedProfiles
                    else -> resolveProfiles(creatorIds)
                }
            val collectionsDeferred = async { resolveCollectionTitles(collectionIds) }
            val collectionTitles = collectionsDeferred.await()

            candidates.map { candidate ->
                val accountId = candidate.cover.creatorId.toPositiveAccountIdOrNull()
                val profile = profiles[accountId]
                val enrichedCover = candidate.cover.withProfile(profile)
                val title =
                    when (candidate.spec.category) {
                        // Creator label chain: resolved persona first, then the
                        // channel-supplied author name. A wallpaper title never
                        // impersonates the creator; a digit-only raw id is rejected;
                        // unresolved stays null for the UI's neutral placeholder.
                        DiscoverCategory.CREATOR -> {
                            val personaLabel = profile?.displayName?.normalizedLabel()
                            val channelAuthor =
                                enrichedCover.author
                                    .takeIf { enrichedCover.authorPlaceholder == WorkshopAuthorPlaceholder.NONE }
                                    ?.normalizedLabel()
                            personaLabel?.takeIf { !it.isRawSteamId() }
                                ?: channelAuthor?.takeIf { !it.isRawSteamId() }
                        }
                        DiscoverCategory.COLLECTION ->
                            // The collection-title batch is the only trustworthy label
                            // source: a wallpaper cover title never impersonates the
                            // collection, and an unresolved title stays null for the UI's
                            // explicit unknown state instead of leaking a numeric id.
                            candidate.spec.queryPlan.collectionId?.let(collectionTitles::get)
                        else -> candidate.spec.titleArgument.normalizedLabel()
                    }
                DiscoverFeaturedItem(candidate.spec, enrichedCover, title)
            }
        }

        private suspend fun resolveProfiles(accountIds: Collection<Long>): Map<Long, SteamPublicProfile> {
            if (accountIds.isEmpty()) return emptyMap()
            // Reject real SteamIDs rendered as names (7656... digit strings); legitimate
            // numeric nicknames survive.
            val trustedLabel = { label: String -> label.isNotBlank() && !label.isRawSteamId() }
            val sdkProfiles =
                metadataOrEmpty { unifiedWorkshopRepository.resolvePublicProfiles(accountIds) }
                    .filterValues { trustedLabel(it.displayName) }
            val missing = accountIds.filter { it !in sdkProfiles }
            if (missing.isEmpty()) return sdkProfiles
            // Community persona fallback: the SDK profile channel failed on device while the
            // community author persona lookup keeps working, so names resolve there instead
            // of every card falling back to a creator-id badge.
            // Bounded backfill in batches: every shown creator gets a chance - the previous
            // single take(12) permanently starved the tail of the focus-creators rail. Each
            // batch resolves concurrently (B8-3), batches run sequentially and the total is
            // capped, so the fallback tail stays inside the rail deadline budget. Genuine
            // lookup failures keep the neutral placeholder.
            val fallbackBudget = missing.take(MAX_COMMUNITY_PROFILE_FALLBACK * MAX_COMMUNITY_PROFILE_FALLBACK_BATCHES)
            val communityProfiles =
                mutableMapOf<Long, SteamPublicProfile>()
            fallbackBudget.chunked(MAX_COMMUNITY_PROFILE_FALLBACK).forEach { batch ->
                val batchResolved =
                    coroutineScope {
                        batch
                            .map { id ->
                                async {
                                    runCatching { communityWorkshopRepository.fetchAuthorPersona(id) }
                                        .getOrNull()
                                        ?.takeIf { trustedLabel(it.name) }
                                        ?.let { id to SteamPublicProfile(it.name, it.avatarUrl) }
                                }
                            }.awaitAll().mapNotNull { it }
                    }
                communityProfiles.putAll(batchResolved)
            }
            return sdkProfiles + communityProfiles
        }

        /**
         * D5: resolves curator-specified cover items (coversubmission) through the same
         * bounded batch detail channel the collection titles use, so a featured rail can
         * show the official cover instead of a sub-query's first result.
         */
        internal suspend fun resolveCoverSummaries(workshopIds: List<Long>): Map<Long, WorkshopSummary> {
            val ids = workshopIds.filter { it > 0L }.distinct()
            if (ids.isEmpty()) return emptyMap()
            val batch = metadataOrNull { unifiedWorkshopRepository.getPublicDetailsResult(ids) } ?: return emptyMap()
            var summaries = batch.toSummaryMap()
            // The gateway occasionally refuses a detail chunk outright; one delayed retry
            // keeps the focus rails on the official manifest-direct path instead of
            // falling back to per-child searches.
            if (summaries.size < ids.size) {
                kotlinx.coroutines.delay(800L)
                val retry = metadataOrNull { unifiedWorkshopRepository.getPublicDetailsResult(ids - summaries.keys.toSet()) }
                if (retry != null) summaries = summaries + retry.toSummaryMap()
            }
            return summaries
        }

        private fun com.wallhub.android.core.model.CmPublicDetailsBatch.toSummaryMap(): Map<Long, WorkshopSummary> =
            outcomes.mapNotNull { (id, outcome) ->
                val summary = (outcome as? CmPublicDetailResult.Available)?.detail?.summary ?: return@mapNotNull null
                id to summary
            }.toMap()

        private suspend fun resolveCollectionTitles(collectionIds: List<Long>): Map<Long, String> {
            if (collectionIds.isEmpty()) return emptyMap()
            val batch = metadataOrNull { unifiedWorkshopRepository.getPublicDetailsResult(collectionIds) } ?: return emptyMap()
            return batch.outcomes.mapNotNull { (id, outcome) ->
                val summary = (outcome as? CmPublicDetailResult.Available)?.detail?.summary ?: return@mapNotNull null
                summary.title
                    .takeUnless { summary.isTitlePlaceholder }
                    .normalizedLabel()
                    ?.let { title -> id to title }
            }.toMap()
        }
    }

private fun WorkshopSummary.withProfile(profile: SteamPublicProfile?): WorkshopSummary =
    if (profile == null || profile.displayName.isBlank()) {
        this
    } else {
        copy(
            author = profile.displayName.trim(),
            authorAvatarUrl = profile.avatarUrl ?: authorAvatarUrl,
            authorPlaceholder = WorkshopAuthorPlaceholder.NONE,
        )
    }

private fun String?.toPositiveAccountIdOrNull(): Long? = this?.toLongOrNull()?.takeIf { it > 0L }

/** A display name that is really a raw SteamID (7656... digit string), not a persona. */
internal fun String.isRawSteamId(): Boolean =
    length >= 16 && startsWith("7656") && all { ch -> ch.isDigit() }

private fun String?.normalizedLabel(): String? = this?.trim()?.takeIf(String::isNotBlank)

private suspend fun <K, V> metadataOrEmpty(block: suspend () -> Map<K, V>): Map<K, V> =
    try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        emptyMap()
    }

/** Per-batch community persona fallback lookups when the SDK profile channel fails. */
private const val MAX_COMMUNITY_PROFILE_FALLBACK = 12

/** Batch cap: shown creators beyond this budget keep the neutral placeholder. */
private const val MAX_COMMUNITY_PROFILE_FALLBACK_BATCHES = 3

private suspend fun <T> metadataOrNull(block: suspend () -> T): T? =
    try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }
