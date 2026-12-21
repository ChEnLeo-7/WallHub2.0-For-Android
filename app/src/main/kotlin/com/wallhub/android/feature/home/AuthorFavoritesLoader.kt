package com.wallhub.android.feature.home

import com.wallhub.android.core.model.AuthorFavoritesParsedResult
import com.wallhub.android.core.model.AuthorFavoritesStatus
import com.wallhub.android.core.model.WorkshopSummary

/**
 * Two-stage author-favorites loading used by the home view model: parsed cards are published
 * first, enrichment merges afterwards by id without reordering.
 *
 * The loader is intentionally free of Android and coroutine-scope dependencies so the publish /
 * merge / stale-write contract can be exercised deterministically on the JVM with a gated
 * enrichment source. Every write-back is re-checked against the generation token and the creator
 * identity the load started with, so results of a previous author or a superseded generation can
 * never write back over newer state.
 */
internal class AuthorFavoritesLoader(
    private val fetchParsed: suspend (Long) -> AuthorFavoritesParsedResult,
    private val enrich: suspend (List<WorkshopSummary>) -> List<WorkshopSummary>,
    private val currentCreatorId: () -> String?,
    private val isCurrentGeneration: (Long) -> Boolean,
    private val publishCards: (List<WorkshopSummary>, AuthorFavoritesStatus) -> Unit,
    private val publishMerged: (List<WorkshopSummary>) -> Unit,
) {
    /**
     * Fetches and publishes the parsed cards. Returns the cards when enrichment should proceed,
     * or null when the load stopped early (superseded, login wall, failure, empty page).
     */
    suspend fun parseAndPublish(
        steamId: Long,
        generation: Long,
    ): List<WorkshopSummary>? {
        val parsed = fetchParsed(steamId)
        if (!isCurrentGeneration(generation) || currentCreatorId() != steamId.toString()) return null
        val status =
            when {
                parsed.needsLogin -> AuthorFavoritesStatus.NEED_LOGIN
                parsed.failed -> AuthorFavoritesStatus.FAILED
                parsed.items.isEmpty() -> AuthorFavoritesStatus.EMPTY
                else -> AuthorFavoritesStatus.LOADED
            }
        publishCards(parsed.items, status)
        return if (status == AuthorFavoritesStatus.LOADED) parsed.items else null
    }

    /**
     * Merges enrichment results into the already published cards by id, preserving order.
     * A throwing or stale enrichment never touches the published cards.
     */
    suspend fun enrichAndMerge(
        cards: List<WorkshopSummary>,
        steamId: Long,
        generation: Long,
    ) {
        if (!isCurrentGeneration(generation) || currentCreatorId() != steamId.toString()) return
        val enriched = runCatching { enrich(cards) }.getOrNull() ?: return
        if (!isCurrentGeneration(generation) || currentCreatorId() != steamId.toString()) return
        val byId = enriched.associateBy { it.id }
        publishMerged(cards.map { byId[it.id] ?: it })
    }
}