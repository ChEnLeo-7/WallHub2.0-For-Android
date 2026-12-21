package com.wallhub.android.data.steamaccess

import com.wallhub.android.core.model.STEAM_ACCESS_DOH_ENDPOINT_LIMIT
import com.wallhub.android.core.model.SteamDohCatalog
import com.wallhub.android.core.model.SteamDohEndpoint
import com.wallhub.android.core.model.SteamDohProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.Call
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val MIN_FOREGROUND_ADDRESSES_PER_AUTHORITY = 1

internal const val DOH_PRODUCTION_INITIAL_ENDPOINTS = 2
internal const val DOH_PRODUCTION_EXPANSION_ENDPOINTS = 2
internal const val DOH_PRODUCTION_MAX_ENDPOINTS = 6

/** The explicit "check routes again" benchmark is bounded as well: concurrency, per-endpoint and total time. */
internal const val DOH_BENCHMARK_CONCURRENCY = 4
internal const val DOH_BENCHMARK_ENDPOINT_TIMEOUT_MS = 5_000L
internal const val DOH_BENCHMARK_TOTAL_BUDGET_MS = 30_000L

/** Enough usable endpoints exist that probing the rest of the catalog cannot change the selection. */
internal const val DOH_BENCHMARK_EARLY_STOP_USABLE = 4

/** Usability sampling: one TCP connect per benchmarked endpoint, short budget. */
internal const val DOH_USABILITY_PROBE_PORT = 443
internal const val DOH_USABILITY_PROBE_TIMEOUT_MS = 1_500

/**
 * Splits the benchmark's endpoints into batches of [DOH_BENCHMARK_CONCURRENCY].
 *
 * The benchmark runs only from an explicit user action or a feedback-triggered re-race, but it still must
 * not open every TLS session at once: batches are serial, the caller stops when the total budget is spent
 * or [DOH_BENCHMARK_EARLY_STOP_USABLE] endpoints proved usable, and every enabled endpoint is covered
 * across the batches rather than truncated to a fixed window.
 */
internal fun steamDohBenchmarkBatches(endpoints: List<SteamDohEndpoint>): List<List<SteamDohEndpoint>> =
    endpoints.distinctBy(SteamDohEndpoint::url).chunked(DOH_BENCHMARK_CONCURRENCY)

/** One request path never submits more DoH queries than this, however many endpoints are configured. */
internal const val MAX_FOREGROUND_QUERIES = 8

/**
 * Splits the ranked endpoint list into the stages production resolution is allowed to use.
 *
 * The first stage is deliberately tiny: two endpoints answer in one round trip for the common case, and
 * the rest of the catalog is only contacted when that stage produced nothing usable.
 */
internal fun steamDohStages(endpoints: List<String>): List<List<String>> {
    val bounded = endpoints.distinct().take(DOH_PRODUCTION_MAX_ENDPOINTS)
    if (bounded.isEmpty()) return emptyList()
    val stages = mutableListOf(bounded.take(DOH_PRODUCTION_INITIAL_ENDPOINTS))
    var index = DOH_PRODUCTION_INITIAL_ENDPOINTS
    while (index < bounded.size) {
        val next = bounded.subList(index, minOf(index + DOH_PRODUCTION_EXPANSION_ENDPOINTS, bounded.size))
        stages += next.toList()
        index += next.size
    }
    return stages
}

internal suspend fun <T> runDohBlockingOperation(block: () -> T): T =
    runInterruptible(Dispatchers.IO, block)

internal data class SteamDohQuery(
    val hostname: String,
    val endpoint: String,
    val recordType: Int,
)

/**
 * One endpoint's verdict in a benchmark run. [available] means the endpoint answered the probe at all;
 * [usable] additionally means at least one returned address completed a TCP connect, which is the signal
 * the selection ranks on - answering fast with unreachable addresses is not a usable line.
 */
internal data class SteamDohEndpointOutcome(
    val endpoint: String,
    val available: Boolean,
    val latencyMs: Long?,
    val usable: Boolean,
)

/** Production resolution answers plus the per-endpoint verdicts that produced them. */
internal data class DohResolution(
    val answers: Map<String, List<InetAddress>>,
    val outcomes: List<SteamDohEndpointOutcome>,
)

private fun foregroundResolutionComplete(
    hostnames: List<String>,
    answers: Map<String, List<InetAddress>>,
): Boolean =
    hostnames.distinct().all { hostname ->
        answers[hostname].orEmpty().distinctBy(InetAddress::getHostAddress).size >= MIN_FOREGROUND_ADDRESSES_PER_AUTHORITY
    }

private fun Map<String, List<InetAddress>>.normalizedDohAnswers(): Map<String, List<InetAddress>> =
    mapValues { (_, addresses) -> addresses.distinctBy(InetAddress::getHostAddress) }

internal class SteamAccessDohResolver(
    private val client: OkHttpClient,
    private val foregroundExecutor: ExecutorService,
    private val benchmarkExecutor: ExecutorService,
) {
    private val bootstrapClients = ConcurrentHashMap<String, OkHttpClient>()

    fun resolve(
        hostnames: List<String>,
        endpoints: List<String>,
        includeIpv6: Boolean,
    ): List<InetAddress> = resolveWithOutcomes(hostnames, endpoints, includeIpv6).answers.values.flatten()

    /**
     * The production path with per-endpoint attribution: every stage's queries report which endpoint
     * answered and with what, so the caller can fold production outcomes back into endpoint scores.
     */
    fun resolveWithOutcomes(
        hostnames: List<String>,
        endpoints: List<String>,
        includeIpv6: Boolean,
    ): DohResolution {
        // Production resolution never fans out across the whole catalog: it starts with a couple of
        // already-ranked endpoints and only widens after every one of them failed.
        val collected = linkedMapOf<String, MutableList<InetAddress>>()
        val outcomes = mutableListOf<SteamDohEndpointOutcome>()
        for (stage in steamDohStages(endpoints)) {
            val (stageAnswers, stageOutcomes) = resolveByHostnameWithOutcomes(hostnames, stage, includeIpv6)
            stageAnswers.forEach { (hostname, addresses) ->
                collected.getOrPut(hostname) { mutableListOf() }.addAll(addresses)
            }
            outcomes += stageOutcomes
            if (foregroundResolutionComplete(hostnames, collected)) break
        }
        return DohResolution(collected, outcomes)
    }

    fun resolveByHostname(
        hostnames: List<String>,
        endpoints: List<String>,
        includeIpv6: Boolean,
    ): Map<String, List<InetAddress>> = resolveByHostnameWithOutcomes(hostnames, endpoints, includeIpv6).first

    /**
     * The same race, but each completed query reports its endpoint's verdict so production outcomes can
     * be folded back into per-endpoint scores. In production a query that yields addresses counts as a
     * usable contribution; a query that yields none counts as an empty one.
     */
    fun resolveByHostnameWithOutcomes(
        hostnames: List<String>,
        endpoints: List<String>,
        includeIpv6: Boolean,
    ): Pair<Map<String, List<InetAddress>>, List<SteamDohEndpointOutcome>> {
        val queries = queryPlan(hostnames, endpoints, includeIpv6)
        if (queries.isEmpty()) return emptyMap<String, List<InetAddress>>() to emptyList()
        val completion = ExecutorCompletionService<Triple<String, List<InetAddress>, String>>(foregroundExecutor)
        val activeCalls = ConcurrentHashMap.newKeySet<Call>()
        val futures =
            queries.map { query ->
                completion.submit {
                    Triple(
                        query.hostname,
                        resolveOne(
                            query.hostname,
                            SteamDohCatalog.endpointFor(query.endpoint),
                            query.recordType,
                            activeCalls,
                        ),
                        query.endpoint,
                    )
                }
            }
        val answers = linkedMapOf<String, MutableList<InetAddress>>()
        val outcomes = mutableListOf<SteamDohEndpointOutcome>()
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(QUERY_BUDGET_MS)
        try {
            repeat(queries.size) {
                val remainingNanos = deadlineNanos - System.nanoTime()
                if (remainingNanos <= 0L) return@repeat
                val completed = completion.poll(remainingNanos, TimeUnit.NANOSECONDS) ?: return@repeat
                val (hostname, addresses, endpointUrl) =
                    runCatching { completed.get() }.getOrNull() ?: return@repeat
                val contributed = addresses.isNotEmpty()
                outcomes += SteamDohEndpointOutcome(endpointUrl, contributed, null, contributed)
                if (contributed) {
                    answers.getOrPut(hostname) { mutableListOf() }.addAll(addresses)
                    if (foregroundResolutionComplete(hostnames, answers)) {
                        return answers.normalizedDohAnswers() to outcomes
                    }
                }
            }
            return answers.normalizedDohAnswers() to outcomes
        } finally {
            activeCalls.forEach(Call::cancel)
            futures.forEach { future -> if (!future.isDone) future.cancel(true) }
        }
    }

    /**
     * Bounded re-race over every enabled endpoint: batches of [DOH_BENCHMARK_CONCURRENCY], per-endpoint
     * budget [DOH_BENCHMARK_ENDPOINT_TIMEOUT_MS], total budget [DOH_BENCHMARK_TOTAL_BUDGET_MS], early stop
     * once [DOH_BENCHMARK_EARLY_STOP_USABLE] endpoints proved usable. Full catalog coverage replaced the
     * old fixed eight-endpoint window that left most enabled endpoints unmeasured.
     */
    suspend fun benchmarkAll(endpoints: List<SteamDohEndpoint>): List<SteamDohEndpointOutcome> =
        runDohBlockingOperation {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DOH_BENCHMARK_TOTAL_BUDGET_MS)
            val outcomes = mutableListOf<SteamDohEndpointOutcome>()
            for (batch in steamDohBenchmarkBatches(endpoints)) {
                val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                if (remainingMs <= 0L) break
                val tasks =
                    batch.map { endpoint ->
                        Callable {
                            val startedAt = System.nanoTime()
                            // Real-target verdict: the alias probe first, the main community host as fallback,
                            // so every line gets an explicit answer about the domains the app actually uses.
                            var addresses =
                                runCatching { resolveOne(BENCHMARK_HOST, endpoint, TYPE_A) }.getOrDefault(emptyList())
                            if (addresses.isEmpty()) {
                                addresses =
                                    runCatching { resolveOne(BENCHMARK_MAIN_HOST, endpoint, TYPE_A) }
                                        .getOrDefault(emptyList())
                            }
                            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                            if (addresses.isEmpty()) {
                                SteamDohEndpointOutcome(endpoint.url, false, null, false)
                            } else {
                                val usable = runCatching { probeUsableAddress(addresses.first()) }.getOrDefault(false)
                                SteamDohEndpointOutcome(endpoint.url, true, elapsedMs, usable)
                            }
                        }
                    }
                val batchBudget = minOf(remainingMs, DOH_BENCHMARK_ENDPOINT_TIMEOUT_MS)
                outcomes +=
                    benchmarkExecutor
                        .invokeAll(tasks, batchBudget, TimeUnit.MILLISECONDS)
                        .mapIndexed { index, future ->
                            runCatching { future.get() }.getOrNull()
                                ?: SteamDohEndpointOutcome(batch[index].url, false, null, false)
                        }
                if (outcomes.count { it.usable } >= DOH_BENCHMARK_EARLY_STOP_USABLE) break
            }
            outcomes
        }

    /** A returned address only counts as usable if a TCP connect to it completes within the budget. */
    private fun probeUsableAddress(address: InetAddress): Boolean {
        val socket = Socket()
        return try {
            socket.connect(InetSocketAddress(address, DOH_USABILITY_PROBE_PORT), DOH_USABILITY_PROBE_TIMEOUT_MS)
            true
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun resolveOne(
        hostname: String,
        endpoint: SteamDohEndpoint,
        type: Int,
        activeCalls: MutableSet<Call>? = null,
    ): List<InetAddress> =
        when (endpoint.protocol) {
            SteamDohProtocol.JSON -> resolveJson(hostname, endpoint, type, activeCalls)
            SteamDohProtocol.WIRE,
            SteamDohProtocol.JSON_AND_WIRE,
            -> resolveWire(hostname, endpoint, type, activeCalls)
            SteamDohProtocol.AUTO ->
                resolveJson(hostname, endpoint, type, activeCalls).ifEmpty {
                    if (Thread.currentThread().isInterrupted) emptyList()
                    else resolveWire(hostname, endpoint, type, activeCalls)
                }
        }

    private fun resolveJson(
        hostname: String,
        endpoint: SteamDohEndpoint,
        type: Int,
        activeCalls: MutableSet<Call>?,
    ): List<InetAddress> {
        val baseUrl = endpoint.url.toHttpUrlOrNull() ?: return emptyList()
        if (!baseUrl.isHttps) return emptyList()
        val url = baseUrl.newBuilder()
            .setQueryParameter("name", hostname)
            .setQueryParameter("type", type.toString())
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/dns-json")
            .build()
        return execute(request, endpoint, activeCalls).use { response ->
            if (!response.isSuccessful) return@use emptyList()
            val body = response.peekBody(MAX_RESPONSE_BYTES).string()
            val json = runCatching { JSONObject(body) }.getOrNull() ?: return@use emptyList()
            if (json.optInt("Status", 0) != 0) return@use emptyList()
            parseAddresses(json, type)
        }
    }

    private fun resolveWire(
        hostname: String,
        endpoint: SteamDohEndpoint,
        type: Int,
        activeCalls: MutableSet<Call>?,
    ): List<InetAddress> {
        val baseUrl = endpoint.url.toHttpUrlOrNull() ?: return emptyList()
        if (!baseUrl.isHttps) return emptyList()
        val id = nextQueryId.getAndIncrement() and 0xffff
        val query = buildWireQuery(hostname, type, id)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(query)
        val url = baseUrl.newBuilder().setQueryParameter("dns", encoded).build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", DNS_MESSAGE_MEDIA_TYPE)
            .build()
        return execute(request, endpoint, activeCalls).use { response ->
            if (!response.isSuccessful) return@use emptyList()
            val declaredLength = response.body.contentLength()
            if (declaredLength > MAX_RESPONSE_BYTES) return@use emptyList()
            parseWireAddresses(response.peekBody(MAX_RESPONSE_BYTES).bytes(), type, id)
        }
    }

    private fun execute(
        request: Request,
        endpoint: SteamDohEndpoint,
        activeCalls: MutableSet<Call>?,
    ): okhttp3.Response {
        val call = clientFor(endpoint).newCall(request)
        activeCalls?.add(call)
        if (Thread.currentThread().isInterrupted) call.cancel()
        return try {
            call.execute()
        } finally {
            activeCalls?.remove(call)
        }
    }

    private fun clientFor(endpoint: SteamDohEndpoint): OkHttpClient {
        if (endpoint.bootstrapAddresses.isEmpty()) return client
        return bootstrapClients.getOrPut(endpoint.url) {
            val endpointHost = endpoint.url.toHttpUrlOrNull()?.host ?: return@getOrPut client
            val addresses = endpoint.bootstrapAddresses.mapNotNull { value ->
                runCatching { InetAddress.getByName(value) }.getOrNull()
            }
            client.newBuilder()
                .dns(
                    Dns { hostname ->
                        if (hostname.equals(endpointHost, ignoreCase = true) && addresses.isNotEmpty()) {
                            addresses
                        } else {
                            Dns.SYSTEM.lookup(hostname)
                        }
                    },
                )
                .build()
        }
    }

    companion object {
        private const val TYPE_A = 1
        private const val TYPE_AAAA = 28
        private const val DNS_MESSAGE_MEDIA_TYPE = "application/dns-message"
        private const val BENCHMARK_HOST = "steamcommunity-a.akamaihd.net"
        private const val BENCHMARK_MAIN_HOST = "steamcommunity.com"
        private const val QUERY_BUDGET_MS = 2_500L
        private const val MAX_RESPONSE_BYTES = 64L * 1024L
        private const val DNS_HEADER_BYTES = 12
        private const val MAX_DNS_NAME_JUMPS = 32
        private val nextQueryId = AtomicInteger(1)

        internal fun queryPlan(
            hostnames: List<String>,
            endpoints: List<String>,
            includeIpv6: Boolean,
        ): List<SteamDohQuery> {
            val recordTypes = if (includeIpv6) listOf(TYPE_A, TYPE_AAAA) else listOf(TYPE_A)
            val boundedEndpoints = endpoints
            return recordTypes
                .flatMap { type ->
                    boundedEndpoints.flatMap { endpoint ->
                        hostnames.map { hostname -> SteamDohQuery(hostname, endpoint, type) }
                    }
                }.take(MAX_FOREGROUND_QUERIES)
        }

        internal fun parseAddresses(
            body: String,
            expectedType: Int,
        ): List<InetAddress> =
            runCatching { JSONObject(body) }.getOrNull()?.let { parseAddresses(it, expectedType) }.orEmpty()

        private fun parseAddresses(
            json: JSONObject,
            expectedType: Int,
        ): List<InetAddress> {
            val answers = json.optJSONArray("Answer") ?: return emptyList()
            return buildList {
                repeat(answers.length()) { index ->
                    val answer = answers.optJSONObject(index) ?: return@repeat
                    if (answer.optInt("type") != expectedType) return@repeat
                    val value = answer.optString("data").substringBefore('%')
                    val looksLikeAddress =
                        when (expectedType) {
                            TYPE_A ->
                                value.matches(Regex("(?:\\d{1,3}\\.){3}\\d{1,3}")) &&
                                    value.split('.').all { part ->
                                        part.toIntOrNull()?.let { octet -> octet in 0..255 } == true
                                    }
                            TYPE_AAAA -> ':' in value
                            else -> false
                        }
                    if (!looksLikeAddress) return@repeat
                    runCatching { InetAddress.getByName(value) }.getOrNull()?.let(::add)
                }
            }.distinctBy(InetAddress::getHostAddress)
        }

        internal fun buildWireQuery(hostname: String, type: Int, id: Int): ByteArray {
            val normalized = hostname.trim().trimEnd('.')
            require(normalized.isNotEmpty()) { "DNS hostname must not be empty" }
            val labels = normalized.split('.')
            require(labels.all { it.isNotEmpty() && it.toByteArray(Charsets.UTF_8).size <= 63 }) {
                "DNS hostname contains an invalid label"
            }
            val output = ByteArrayOutputStream()
            DataOutputStream(output).use { data ->
                data.writeShort(id and 0xffff)
                data.writeShort(0x0100)
                data.writeShort(1)
                data.writeShort(0)
                data.writeShort(0)
                data.writeShort(0)
                labels.forEach { label ->
                    val bytes = label.toByteArray(Charsets.UTF_8)
                    data.writeByte(bytes.size)
                    data.write(bytes)
                }
                data.writeByte(0)
                data.writeShort(type)
                data.writeShort(1)
            }
            return output.toByteArray()
        }

        internal fun parseWireAddresses(
            message: ByteArray,
            expectedType: Int,
            expectedId: Int,
        ): List<InetAddress> {
            if (message.size < DNS_HEADER_BYTES) return emptyList()
            val reader = DnsWireReader(message)
            val id = reader.u16()
            val flags = reader.u16()
            val questionCount = reader.u16()
            val answerCount = reader.u16()
            reader.u16()
            reader.u16()
            if (id != (expectedId and 0xffff) || flags and 0x8000 == 0 || flags and 0x000f != 0) return emptyList()
            repeat(questionCount) {
                reader.skipName()
                reader.skip(4)
            }
            return buildList {
                repeat(answerCount) {
                    reader.skipName()
                    val type = reader.u16()
                    val klass = reader.u16()
                    reader.skip(4)
                    val length = reader.u16()
                    val data = reader.bytes(length)
                    if (klass != 1 || type != expectedType) return@repeat
                    when {
                        type == TYPE_A && data.size == 4 -> runCatching { InetAddress.getByAddress(data) }.getOrNull()?.let(::add)
                        type == TYPE_AAAA && data.size == 16 -> runCatching { InetAddress.getByAddress(data) }.getOrNull()?.let(::add)
                    }
                }
            }.distinctBy(InetAddress::getHostAddress)
        }

        private class DnsWireReader(private val data: ByteArray) {
            private var offset = 0

            fun u16(): Int {
                requireRemaining(2)
                return ((data[offset++].toInt() and 0xff) shl 8) or (data[offset++].toInt() and 0xff)
            }

            fun skip(count: Int) {
                requireRemaining(count)
                offset += count
            }

            fun bytes(count: Int): ByteArray {
                requireRemaining(count)
                return data.copyOfRange(offset, offset + count).also { offset += count }
            }

            fun skipName() {
                var cursor = offset
                var consumed = 0
                var jumped = false
                var jumps = 0
                while (true) {
                    if (cursor !in data.indices) throw IllegalArgumentException("DNS name exceeds response")
                    val length = data[cursor].toInt() and 0xff
                    when {
                        length == 0 -> {
                            if (!jumped) consumed++
                            if (!jumped) offset += consumed
                            return
                        }
                        length and 0xc0 == 0xc0 -> {
                            if (cursor + 1 >= data.size || ++jumps > MAX_DNS_NAME_JUMPS) {
                                throw IllegalArgumentException("Invalid DNS compression pointer")
                            }
                            val pointer = ((length and 0x3f) shl 8) or (data[cursor + 1].toInt() and 0xff)
                            if (pointer >= data.size) throw IllegalArgumentException("DNS compression pointer exceeds response")
                            if (!jumped) {
                                offset += consumed + 2
                                jumped = true
                            }
                            cursor = pointer
                        }
                        length > 63 -> throw IllegalArgumentException("Invalid DNS label length")
                        else -> {
                            if (cursor + 1 + length > data.size) throw IllegalArgumentException("DNS label exceeds response")
                            cursor += 1 + length
                            if (!jumped) consumed += 1 + length
                        }
                    }
                }
            }

            private fun requireRemaining(count: Int) {
                require(count >= 0 && offset + count <= data.size) { "DNS response is truncated" }
            }
        }
    }
}
