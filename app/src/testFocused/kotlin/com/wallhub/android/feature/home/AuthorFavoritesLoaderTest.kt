package com.wallhub.android.feature.home

import com.wallhub.android.core.model.AuthorFavoritesParsedResult
import com.wallhub.android.core.model.AuthorFavoritesStatus
import com.wallhub.android.core.model.WorkshopSummary
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Deterministic JVM coverage of the two-stage favorites contract: parsed cards publish before a
 * gated enrichment response, the merge preserves order by id, and stale or failed enrichment never
 * writes back over the published cards.
 */
class AuthorFavoritesLoaderTest {
    private val cards =
        listOf(
            card(11L, "First Row"),
            card(22L, "Second Row"),
        )

    @Test
    fun `parsed cards publish before gated enrichment and merge keeps order`() =
        runTest {
            val gate = CompletableDeferred<List<WorkshopSummary>>()
            val published = mutableListOf<List<WorkshopSummary>>()
            val merged = mutableListOf<List<WorkshopSummary>>()
            val loader =
                AuthorFavoritesLoader(
                    fetchParsed = { AuthorFavoritesParsedResult(items = cards) },
                    enrich = { gate.await() },
                    currentCreatorId = { "76561198000000123" },
                    isCurrentGeneration = { true },
                    publishCards = { items, _ -> published += items },
                    publishMerged = { merged += it },
                )
            val result = loader.parseAndPublish(76561198000000123L, 1L)
            assertEquals(cards, result)
            assertEquals(listOf(cards), published)
            assertTrue(merged.isEmpty())
            val enrichJob = launch { loader.enrichAndMerge(cards, 76561198000000123L, 1L) }
            runCurrent()
            assertTrue(merged.isEmpty())
            gate.complete(
                listOf(
                    card(22L, "Second Row").copy(favorites = 9L),
                    card(11L, "First Row").copy(favorites = 7L),
                ),
            )
            enrichJob.join()
            assertEquals(
                listOf(
                    card(11L, "First Row").copy(favorites = 7L),
                    card(22L, "Second Row").copy(favorites = 9L),
                ),
                merged.single(),
            )
        }

    @Test
    fun `stale creator switch blocks merged write-back`() =
        runTest {
            val gate = CompletableDeferred<List<WorkshopSummary>>()
            var creatorId: String? = "76561198000000123"
            val published = mutableListOf<List<WorkshopSummary>>()
            val merged = mutableListOf<List<WorkshopSummary>>()
            val loader =
                AuthorFavoritesLoader(
                    fetchParsed = { AuthorFavoritesParsedResult(items = cards) },
                    enrich = { gate.await() },
                    currentCreatorId = { creatorId },
                    isCurrentGeneration = { true },
                    publishCards = { items, _ -> published += items },
                    publishMerged = { merged += it },
                )
            loader.parseAndPublish(76561198000000123L, 1L)
            val enrichJob = launch { loader.enrichAndMerge(cards, 76561198000000123L, 1L) }
            runCurrent()
            creatorId = "76561198000000456"
            gate.complete(listOf(card(11L, "First Row").copy(favorites = 7L)))
            enrichJob.join()
            assertEquals(1, published.size)
            assertTrue(merged.isEmpty())
        }

    @Test
    fun `superseded generation blocks both phases`() =
        runTest {
            val published = mutableListOf<List<WorkshopSummary>>()
            val merged = mutableListOf<List<WorkshopSummary>>()
            val loader =
                AuthorFavoritesLoader(
                    fetchParsed = { AuthorFavoritesParsedResult(items = cards) },
                    enrich = { cards },
                    currentCreatorId = { "76561198000000123" },
                    isCurrentGeneration = { false },
                    publishCards = { items, _ -> published += items },
                    publishMerged = { merged += it },
                )
            assertEquals(null, loader.parseAndPublish(76561198000000123L, 2L))
            loader.enrichAndMerge(cards, 76561198000000123L, 2L)
            assertTrue(published.isEmpty())
            assertTrue(merged.isEmpty())
        }

    @Test
    fun `failed enrichment keeps published cards untouched`() =
        runTest {
            val published = mutableListOf<List<WorkshopSummary>>()
            val merged = mutableListOf<List<WorkshopSummary>>()
            val loader =
                AuthorFavoritesLoader(
                    fetchParsed = { AuthorFavoritesParsedResult(items = cards) },
                    enrich = { throw IllegalStateException("batches down") },
                    currentCreatorId = { "76561198000000123" },
                    isCurrentGeneration = { true },
                    publishCards = { items, _ -> published += items },
                    publishMerged = { merged += it },
                )
            assertEquals(cards, loader.parseAndPublish(76561198000000123L, 1L))
            loader.enrichAndMerge(cards, 76561198000000123L, 1L)
            assertEquals(listOf(cards), published)
            assertTrue(merged.isEmpty())
        }

    @Test
    fun `login wall and empty page publish without enrichment`() =
        runTest {
            val statuses = mutableListOf<AuthorFavoritesStatus>()
            val loader =
                AuthorFavoritesLoader(
                    fetchParsed = { AuthorFavoritesParsedResult(needsLogin = true) },
                    enrich = { cards },
                    currentCreatorId = { "76561198000000123" },
                    isCurrentGeneration = { true },
                    publishCards = { _, status -> statuses += status },
                    publishMerged = { error("must not merge") },
                )
            assertEquals(null, loader.parseAndPublish(76561198000000123L, 1L))
            assertEquals(listOf(AuthorFavoritesStatus.NEED_LOGIN), statuses)
        }

    private fun card(
        id: Long,
        title: String,
    ) = WorkshopSummary(
        id = id,
        title = title,
        previewUrl = null,
        author = "",
        creatorId = "76561198000000123",
    )
}