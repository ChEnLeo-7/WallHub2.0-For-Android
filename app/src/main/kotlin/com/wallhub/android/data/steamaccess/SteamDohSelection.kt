package com.wallhub.android.data.steamaccess

import com.wallhub.android.core.model.SteamDohEndpoint
import com.wallhub.android.core.model.SteamDohRegion

/**
 * One endpoint's accumulated production history on a network fingerprint: usable contributions, empty
 * answers and errors. Score ranks endpoints by what they proved useful, not by a single probe latency.
 */
internal data class DohEndpointScore(
    val usable: Int = 0,
    val empty: Int = 0,
    val error: Int = 0,
) {
    val value: Double get() = usable * 2.0 - empty * 1.0 - error * 0.5
}

/**
 * Ranks enabled endpoints by production score first, probe latency second, configured order third, keeps
 * interleaves the regions that actually
 * have usable endpoints, and appends available custom endpoints.
 *
 * Latency alone used to decide: a fast endpoint answering with unreachable addresses outranked a slower
 * endpoint answering with reachable ones. Score-first ordering makes proven usefulness the primary signal.
 */
internal fun selectDohEndpoints(
    orderedEndpoints: List<SteamDohEndpoint>,
    outcomes: List<SteamDohEndpointOutcome>,
    scores: Map<String, DohEndpointScore>,
): List<String> {
    val outcomeByUrl = outcomes.associateBy { it.endpoint }
    fun ranked(region: SteamDohRegion): List<String> =
        orderedEndpoints
            .withIndex()
            .filter { (_, endpoint) -> endpoint.region == region }
            .mapNotNull { (priority, endpoint) ->
                val outcome = outcomeByUrl[endpoint.url] ?: return@mapNotNull null
                if (!outcome.available) return@mapNotNull null
                val score = scores[endpoint.url] ?: DohEndpointScore()
                Triple(endpoint.url, score.value, outcome.latencyMs ?: Long.MAX_VALUE) to priority
            }
            .sortedWith(
                compareBy<Pair<Triple<String, Double, Long>, Int>> { -it.first.second }
                    .thenBy { it.first.third }
                    .thenBy { it.second },
            )
            .map { it.first.first }
    val builtIns =
        interleave(ranked(SteamDohRegion.DOMESTIC), ranked(SteamDohRegion.FOREIGN))
    val custom =
        orderedEndpoints
            .filter { endpoint -> endpoint.region == SteamDohRegion.CUSTOM }
            .filter { endpoint -> outcomeByUrl[endpoint.url]?.available == true }
            .map { it.url }
    return (builtIns + custom).distinct()
}

internal fun fallbackDohEndpoints(orderedEndpoints: List<SteamDohEndpoint>): List<String> =
    interleave(
        orderedEndpoints.filter { it.region == SteamDohRegion.DOMESTIC }
            .map(SteamDohEndpoint::url),
        orderedEndpoints.filter { it.region == SteamDohRegion.FOREIGN }
            .map(SteamDohEndpoint::url),
    ) + orderedEndpoints.filter { it.region == SteamDohRegion.CUSTOM }.take(5).map(SteamDohEndpoint::url)

private fun interleave(first: List<String>, second: List<String>): List<String> = buildList {
    repeat(maxOf(first.size, second.size)) { index ->
        first.getOrNull(index)?.let(::add)
        second.getOrNull(index)?.let(::add)
    }
}