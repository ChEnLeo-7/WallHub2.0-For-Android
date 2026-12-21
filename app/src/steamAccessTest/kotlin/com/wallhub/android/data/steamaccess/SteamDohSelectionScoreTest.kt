package com.wallhub.android.data.steamaccess

import com.wallhub.android.core.model.SteamDohEndpoint
import com.wallhub.android.core.model.SteamDohProtocol
import com.wallhub.android.core.model.SteamDohRegion
import kotlin.test.Test
import kotlin.test.assertEquals

/** Selection ranks proven usefulness first, probe latency second, configured order third. */
class SteamDohSelectionScoreTest {
    private fun endpoint(provider: String, url: String, region: SteamDohRegion): SteamDohEndpoint =
        SteamDohEndpoint(provider, url, region, SteamDohProtocol.AUTO)

    @Test
    fun `proven usable endpoints outrank faster but empty ones`() {
        val fastEmpty = endpoint("fast", "https://fast.example/dns-query", SteamDohRegion.DOMESTIC)
        val slowUsable = endpoint("slow", "https://slow.example/dns-query", SteamDohRegion.DOMESTIC)
        val outcomes =
            listOf(
                SteamDohEndpointOutcome(fastEmpty.url, true, 30L, false),
                SteamDohEndpointOutcome(slowUsable.url, true, 300L, true),
            )
        val scores =
            mapOf(
                fastEmpty.url to DohEndpointScore(empty = 3),
                slowUsable.url to DohEndpointScore(usable = 2),
            )

        val selected = selectDohEndpoints(listOf(fastEmpty, slowUsable), outcomes, scores)

        assertEquals(listOf(slowUsable.url, fastEmpty.url), selected)
    }

    @Test
    fun `regions without usable endpoints do not take slots`() {
        val domestic = endpoint("dom", "https://dom.example/dns-query", SteamDohRegion.DOMESTIC)
        val foreign = endpoint("for", "https://for.example/dns-query", SteamDohRegion.FOREIGN)
        val outcomes = listOf(SteamDohEndpointOutcome(foreign.url, true, 200L, true))

        val selected = selectDohEndpoints(listOf(domestic, foreign), outcomes, emptyMap())

        assertEquals(listOf(foreign.url), selected)
    }
}