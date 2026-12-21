package com.wallhub.android.data.steamaccess

import com.wallhub.android.core.model.SteamDohEndpoint
import com.wallhub.android.core.model.SteamDohProtocol
import com.wallhub.android.core.model.SteamDohRegion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The full DoH benchmark covers every enabled endpoint in serial batches of [DOH_BENCHMARK_CONCURRENCY];
 * it never fans out all sessions at once, and duplicates are removed before batching.
 */
class SteamDohBenchmarkBudgetTest {
    private fun endpoints(count: Int): List<SteamDohEndpoint> =
        (1..count).map { index ->
            SteamDohEndpoint(
                provider = "doh$index",
                url = "https://doh$index.example/dns-query",
                region = SteamDohRegion.FOREIGN,
                protocol = SteamDohProtocol.AUTO,
            )
        }

    @Test
    fun `every enabled endpoint is covered, in serial batches`() {
        val configured = endpoints(30)

        val batches = steamDohBenchmarkBatches(configured)

        assertEquals(configured, batches.flatten())
        assertTrue(batches.all { it.size <= DOH_BENCHMARK_CONCURRENCY })
        assertEquals((30 + DOH_BENCHMARK_CONCURRENCY - 1) / DOH_BENCHMARK_CONCURRENCY, batches.size)
    }

    @Test
    fun `duplicates are removed and an empty catalog plans no work`() {
        assertEquals(emptyList(), steamDohBenchmarkBatches(emptyList()))
        val single = endpoints(1).first()
        assertEquals(listOf(listOf(single)), steamDohBenchmarkBatches(listOf(single, single)))
    }

    @Test
    fun `a single endpoint still produces exactly one batch`() {
        val single = endpoints(1)

        assertEquals(listOf(single), steamDohBenchmarkBatches(single))
    }
}