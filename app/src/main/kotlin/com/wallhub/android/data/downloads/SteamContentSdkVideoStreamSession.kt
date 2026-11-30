package com.wallhub.android.data.downloads

import android.util.Log
import com.wallhub.android.core.model.DiagnosticWorkshopVideoReadSession
import java.io.IOException
import com.wallhub.android.core.model.WorkshopVideoPlaybackFeedback
import com.wallhub.android.core.model.WorkshopVideoReadDemand
import com.wallhub.android.core.model.WorkshopVideoReadKind
import com.wallhub.android.core.model.WorkshopVideoStreamFailure
import com.wallhub.android.core.model.WorkshopVideoStreamFailureException
import com.wallhub.android.core.model.WorkshopVideoStreamSession
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One app playback session over the SDK's bounded rolling range stream. */
internal class SteamContentSdkVideoStreamSession(
    private val sessionLease: SteamContentSdkSessionBroker.Lease,
    private val stream: SteamContentSdkRangeStream,
    override val title: String,
    override val fileName: String,
    override val contentLength: Long,
    private val telemetryLog: StreamTelemetryLog = AndroidStreamTelemetryLog,
    private val clockMs: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val clockNs: () -> Long = System::nanoTime,
) : WorkshopVideoStreamSession, DiagnosticWorkshopVideoReadSession {
    private val closed = AtomicBoolean(false)
    private val activeForegroundReads = AtomicInteger(0)
    private val pendingRebuffer = AtomicBoolean(false)
    private val pendingSeek = AtomicBoolean(false)
    private val latestDemand = AtomicReference<WorkshopVideoReadDemand?>(null)
    private val playbackFeedback = AtomicReference(WorkshopVideoPlaybackFeedback())
    private val demandFailure = AtomicReference<IOException?>(null)
    private val coalescedDemandCount = AtomicLong(0L)
    private val lastProcessedReadId = AtomicLong(0L)
    private val nextDiagnosticReadProbeAtNs = AtomicLong(Long.MIN_VALUE)
    internal val diagnosticCoalescedDemandCount: Long get() = coalescedDemandCount.get()
    internal val diagnosticLatestReadId: Long get() = lastProcessedReadId.get()
    private val demandSignal = Channel<Unit>(Channel.CONFLATED)
    private val demandScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val telemetrySampler = StreamTelemetrySampler(clockMs)

    override val currentCdnProvider: com.wallhub.android.core.model.WorkshopVideoCdnProvider?
        get() = stream.cdnProvider()

    override val currentCdnHost: String?
        get() = stream.currentCdnHost()

    init {
        demandScope.launch {
            while (isActive && !closed.get()) {
                delay(TELEMETRY_SAMPLE_INTERVAL_MS)
                if (!closed.get()) {
                    val requested = latestDemand.get()
                    val snapshot = runCatching { stream.bufferSnapshot() }.getOrNull()
                    sampleTelemetry(requested, snapshot, force = false, event = "heartbeat")
                }
            }
        }
        demandScope.launch {
            for (ignored in demandSignal) {
                val requested = latestDemand.getAndSet(null) ?: continue
                lastProcessedReadId.set(requested.diagnosticReadId)
                if (closed.get()) continue
                val seek = pendingSeek.get() || requested.kind == WorkshopVideoReadKind.SEEK
                val rebuffered = pendingRebuffer.get()
                if (activeForegroundReads.get() > 0 && !seek && !rebuffered) {
                    latestDemand.set(requested)
                    continue
                }
                val demand = requested.toSdkDemand(rebuffered)
                // A backward seek may already be covered by the persistent page cache. Rebuffer must always
                // reach the transport because cached coverage cannot explain a starvation event.
                val cacheCovered =
                    !rebuffered &&
                        runCatching {
                            stream.isCachedWindow(demand.position, demand.bufferedBytes)
                        }.getOrDefault(false)
                if (cacheCovered) {
                    if (seek) pendingSeek.compareAndSet(true, false)
                    sampleTelemetry(requested, null, force = seek, event = "cache_covered")
                    continue
                }
                runCatching { stream.updatePlaybackDemand(demand) }
                    .onSuccess { snapshot ->
                        if (rebuffered) pendingRebuffer.compareAndSet(true, false)
                        if (seek) pendingSeek.compareAndSet(true, false)
                        sampleTelemetry(
                            requested = requested,
                            snapshot = snapshot,
                            force = seek || rebuffered,
                            event = if (seek) "seek" else if (rebuffered) "rebuffer" else "demand",
                        )
                    }
                    .onFailure { error ->
                        demandFailure.set(IOException("SDK playback demand update failed", error))
                        sampleTelemetry(requested, null, force = true, event = "failure")
                        if (telemetryLog.isWarnEnabled()) {
                            telemetryLog.warn(
                                "area=sdk_stream event=demand_failed kind=${requested.kind.name.lowercase()} " +
                                    "failure=${error.javaClass.simpleName.take(48)}",
                            )
                        }
                    }
            }
        }
    }

    override suspend fun readAt(
        position: Long,
        destination: ByteArray,
        destinationOffset: Int,
        length: Int,
    ): Int = withContext(Dispatchers.IO) { readAtBlocking(position, destination, destinationOffset, length) }

    override fun readAtBlocking(
        position: Long,
        destination: ByteArray,
        destinationOffset: Int,
        length: Int,
    ): Int = readAtBlocking(position, destination, destinationOffset, length, diagnosticReadId = 0L)

    override fun readAtBlocking(
        position: Long,
        destination: ByteArray,
        destinationOffset: Int,
        length: Int,
        diagnosticReadId: Long,
    ): Int {
        require(position >= 0L) { "Invalid SDK video read position" }
        require(length >= 0) { "Invalid SDK video read length" }
        require(destinationOffset >= 0 && destinationOffset <= destination.size - length) {
            "Invalid SDK video read destination"
        }
        demandFailure.getAndSet(null)?.let { throw it }
        if (length == 0 || position >= contentLength) return 0
        activeForegroundReads.incrementAndGet()
        val readProbe = beginReadProbe(diagnosticReadId)
        return try {
            stream.readAt(
                position = position,
                destination = destination,
                offset = destinationOffset,
                length = minOf(length.toLong(), contentLength - position).toInt(),
            )
        } catch (failure: WorkshopVideoStreamFailureException) {
            if (failure.failure == WorkshopVideoStreamFailure.SESSION_INVALIDATED) {
                sessionLease.reportSessionLoss()
            }
            throw failure
        } finally {
            readProbe?.let { probe ->
                logSlowReadIfNeeded(diagnosticReadId, position, length, probe)
            }
            if (activeForegroundReads.decrementAndGet() == 0) demandSignal.trySend(Unit)
        }
    }

    private fun beginReadProbe(readId: Long): ReadTelemetryProbe? {
        if (readId <= 0L || !telemetryLog.isDebugEnabled()) return null
        val nowNs = clockNs()
        val nextProbeAtNs = nextDiagnosticReadProbeAtNs.get()
        if (nowNs < nextProbeAtNs || !nextDiagnosticReadProbeAtNs.compareAndSet(nextProbeAtNs, nowNs + READ_DIAGNOSTIC_PROBE_INTERVAL_NS)) {
            return null
        }
        return ReadTelemetryProbe(
            startedAtNs = nowNs,
            telemetry = runCatching { stream.telemetry() }.getOrNull(),
            snapshot = runCatching { stream.bufferSnapshot() }.getOrNull(),
        )
    }

    private fun logSlowReadIfNeeded(
        readId: Long,
        position: Long,
        requested: Int,
        probe: ReadTelemetryProbe,
    ) {
        val elapsedMs = (clockNs() - probe.startedAtNs) / 1_000_000L
        if (elapsedMs < SLOW_READ_DIAGNOSTIC_THRESHOLD_MS || !telemetryLog.isDebugEnabled()) return
        val telemetryAfter = runCatching { stream.telemetry() }.getOrNull() ?: return
        val snapshotAfter = runCatching { stream.bufferSnapshot() }.getOrNull()
        telemetryLog.debug(
            buildString {
                append("area=sdk_stream event=slow_read read_id=").append(readId)
                append(" position=").append(position)
                append(" requested=").append(requested)
                append(" elapsed_ms=").append(elapsedMs)
                probe.snapshot?.let {
                    append(" contiguous_before=").append(it.contiguousCachedBytes)
                    append(" cached_before=").append(it.cachedBytes)
                }
                snapshotAfter?.let {
                    append(" contiguous_after=").append(it.contiguousCachedBytes)
                    append(" cached_after=").append(it.cachedBytes)
                }
                probe.telemetry?.let { before -> appendReadTelemetryDelta(before, telemetryAfter) }
                append(" counters_scope=whole_stream_read_window")
            },
        )
    }

    private fun StringBuilder.appendReadTelemetryDelta(
        before: SteamContentSdkStreamTelemetry,
        after: SteamContentSdkStreamTelemetry,
    ) {
        append(" queue_window_us=").append((after.queueMicros - before.queueMicros).coerceAtLeast(0L))
        append(" decode_window_us=").append((after.decodeMicros - before.decodeMicros).coerceAtLeast(0L))
        append(" fetch_window_us=").append((after.fetchMicros - before.fetchMicros).coerceAtLeast(0L))
        append(" fg_decode_window_us=").append((after.foregroundDecodeMicros - before.foregroundDecodeMicros).coerceAtLeast(0L))
        append(" foreground_waits_delta=").append((after.foregroundWaits - before.foregroundWaits).coerceAtLeast(0L))
        append(" foreground_reused_delta=").append((after.foregroundReused - before.foregroundReused).coerceAtLeast(0L))
        append(" fetch_started_delta=").append((after.fetchStarted - before.fetchStarted).coerceAtLeast(0L))
        append(" fetch_completed_delta=").append((after.fetchCompleted - before.fetchCompleted).coerceAtLeast(0L))
        append(" fetch_failed_delta=").append((after.fetchFailed - before.fetchFailed).coerceAtLeast(0L))
    }

    override fun updateReadDemand(demand: WorkshopVideoReadDemand) {
        if (closed.get() || contentLength <= 0L) return
        val position = demand.position.coerceIn(0L, contentLength)
        if (demand.kind == WorkshopVideoReadKind.SEEK) {
            stream.seek(position)
            pendingSeek.set(true)
        }
        val previous =
            latestDemand.getAndSet(
                demand.copy(
                    position = position,
                    bufferedBytes = demand.bufferedBytes.coerceIn(0L, contentLength - position),
                    bitrateBitsPerSecond = demand.bitrateBitsPerSecond.coerceAtLeast(0L),
                    diagnosticReadId = demand.diagnosticReadId,
                ),
            )
        if (previous != null) coalescedDemandCount.incrementAndGet()
        demandSignal.trySend(Unit)
    }

    private val deliveredBytesToPlayer = AtomicLong(0L)

    override fun playbackFeedback(): WorkshopVideoPlaybackFeedback = playbackFeedback.get()

    override fun updatePlaybackFeedback(feedback: WorkshopVideoPlaybackFeedback) {
        playbackFeedback.set(feedback)
    }

    override fun deliveredBytesToPlayer(): Long = deliveredBytesToPlayer.get()

    override fun reportBytesDeliveredToPlayer(bytes: Int) {
        if (bytes > 0) deliveredBytesToPlayer.addAndGet(bytes.toLong())
    }

    override fun reportPlaybackRebuffer() {
        if (!closed.get()) pendingRebuffer.set(true)
    }

    override fun cancelPendingReads() {
        if (!closed.get()) runCatching { stream.cancel() }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        sampleTelemetry(latestDemand.get(), null, force = true, event = "close")
        latestDemand.set(null)
        demandSignal.close()
        demandScope.cancel()
        runCatching { stream.cancel() }
        runCatching { stream.cancelPlaybackDemand() }
        runCatching { stream.close() }
        runCatching { sessionLease.close() }
    }

    private fun sampleTelemetry(
        requested: WorkshopVideoReadDemand?,
        snapshot: SteamContentSdkBufferSnapshot?,
        force: Boolean,
        event: String,
    ) {
        if (!telemetryLog.isDebugEnabled()) return
        val delta = telemetrySampler.sample(force) { stream.telemetry() } ?: return
        telemetryLog.debug(
            buildString {
                append("area=sdk_stream event=").append(event)
                requested?.let {
                    append(" kind=").append(it.kind.name.lowercase())
                    append(" position=").append(it.position)
                    append(" buffered=").append(it.bufferedBytes)
                    append(" read_id=").append(it.diagnosticReadId)
                }
                snapshot?.let {
                    append(" generation=").append(it.generation)
                    append(" target=").append(it.targetBytes)
                    append(" prefetch_offset=").append(it.prefetchOffset)
                    append(" prefetch_bytes=").append(it.prefetchBytes)
                    append(" cached=").append(it.cachedBytes)
                    append(" contiguous_cached=").append(it.contiguousCachedBytes)
                }
                append(" demand_coalesced=").append(coalescedDemandCount.get())
                append(" fetch_started_delta=").append(delta.fetchStarted)
                append(" fetch_completed_delta=").append(delta.fetchCompleted)
                append(" fetch_failed_delta=").append(delta.fetchFailed)
                append(" deduplicated_delta=").append(delta.deduplicated)
                append(" foreground_waits_delta=").append(delta.foregroundWaits)
                append(" foreground_reused_delta=").append(delta.foregroundReused)
                append(" stale_delta=").append(delta.staleCompletions)
                append(" cancelled_requests_delta=").append(delta.cancelledRequests)
                append(" cancelled_bytes_delta=").append(delta.cancelledBytes)
                append(" fetch_us_delta=").append(delta.fetchMicros)
                append(" queue_us_delta=").append(delta.queueMicros)
                append(" lock_us_delta=").append(delta.lockMicros)
                append(" decode_us_delta=").append(delta.decodeMicros)
                append(" cache_hits_delta=").append(delta.cacheHits)
                append(" cache_misses_delta=").append(delta.cacheMisses)
                append(" evictions_delta=").append(delta.cacheEvictions)
                append(" foreground_fetch_started_delta=").append(delta.foregroundFetchStarted)
                append(" foreground_fetch_completed_delta=").append(delta.foregroundFetchCompleted)
                append(" foreground_fetch_failed_delta=").append(delta.foregroundFetchFailed)
                append(" foreground_fetch_us_delta=").append(delta.foregroundFetchMicros)
                append(" foreground_decode_us_delta=").append(delta.foregroundDecodeMicros)
            },
        )
    }

    private fun WorkshopVideoReadDemand.toSdkDemand(rebuffered: Boolean) =
        SteamContentSdkPlaybackDemand(
            position = position,
            bufferedBytes = bufferedBytes,
            throughputBytesPerSecond = playbackFeedback.get().deliveredBytesPerSecond.coerceAtLeast(0L),
            bitrateBitsPerSecond = playbackFeedback.get().bitrateBitsPerSecond.coerceAtLeast(UNKNOWN_VALID_BITRATE_BITS_PER_SECOND),
            rebuffered = rebuffered,
        )
}

internal interface StreamTelemetryLog {
    fun isDebugEnabled(): Boolean
    fun isWarnEnabled(): Boolean
    fun debug(message: String)
    fun warn(message: String)
}

internal object AndroidStreamTelemetryLog : StreamTelemetryLog {
    override fun isDebugEnabled(): Boolean = runCatching { Log.isLoggable(TELEMETRY_TAG, Log.DEBUG) }.getOrDefault(false)
    override fun isWarnEnabled(): Boolean = runCatching { Log.isLoggable(TELEMETRY_TAG, Log.WARN) }.getOrDefault(false)
    override fun debug(message: String) { Log.d(TELEMETRY_TAG, message) }
    override fun warn(message: String) { Log.w(TELEMETRY_TAG, message) }
}

internal class StreamTelemetrySampler(
    private val clockMs: () -> Long,
    private val intervalMs: Long = TELEMETRY_SAMPLE_INTERVAL_MS,
) {
    private var lastAtMs = Long.MIN_VALUE
    private var previous: SteamContentSdkStreamTelemetry? = null

    @Synchronized
    fun sample(force: Boolean = false, source: () -> SteamContentSdkStreamTelemetry): SteamContentSdkStreamTelemetry? {
        val now = clockMs()
        val elapsed = if (lastAtMs == Long.MIN_VALUE) Long.MAX_VALUE else now - lastAtMs
        if (!force && elapsed < intervalMs) return null
        val current = source()
        val delta = current.deltaFrom(previous)
        previous = current
        lastAtMs = now
        return delta
    }
}

private fun SteamContentSdkStreamTelemetry.deltaFrom(previous: SteamContentSdkStreamTelemetry?) =
    if (previous == null) this else SteamContentSdkStreamTelemetry(
        fetchStarted = (fetchStarted - previous.fetchStarted).coerceAtLeast(0L),
        fetchCompleted = (fetchCompleted - previous.fetchCompleted).coerceAtLeast(0L),
        fetchFailed = (fetchFailed - previous.fetchFailed).coerceAtLeast(0L),
        deduplicated = (deduplicated - previous.deduplicated).coerceAtLeast(0L),
        foregroundWaits = (foregroundWaits - previous.foregroundWaits).coerceAtLeast(0L),
        foregroundReused = (foregroundReused - previous.foregroundReused).coerceAtLeast(0L),
        staleCompletions = (staleCompletions - previous.staleCompletions).coerceAtLeast(0L),
        cancelledRequests = (cancelledRequests - previous.cancelledRequests).coerceAtLeast(0L),
        cancelledBytes = (cancelledBytes - previous.cancelledBytes).coerceAtLeast(0L),
        fetchMicros = (fetchMicros - previous.fetchMicros).coerceAtLeast(0L),
        queueMicros = (queueMicros - previous.queueMicros).coerceAtLeast(0L),
        lockMicros = (lockMicros - previous.lockMicros).coerceAtLeast(0L),
        decodeMicros = (decodeMicros - previous.decodeMicros).coerceAtLeast(0L),
        cacheHits = (cacheHits - previous.cacheHits).coerceAtLeast(0L),
        cacheMisses = (cacheMisses - previous.cacheMisses).coerceAtLeast(0L),
        cacheEvictions = (cacheEvictions - previous.cacheEvictions).coerceAtLeast(0L),
        foregroundFetchStarted = (foregroundFetchStarted - previous.foregroundFetchStarted).coerceAtLeast(0L),
        foregroundFetchCompleted = (foregroundFetchCompleted - previous.foregroundFetchCompleted).coerceAtLeast(0L),
        foregroundFetchFailed = (foregroundFetchFailed - previous.foregroundFetchFailed).coerceAtLeast(0L),
        foregroundFetchMicros = (foregroundFetchMicros - previous.foregroundFetchMicros).coerceAtLeast(0L),
        foregroundDecodeMicros = (foregroundDecodeMicros - previous.foregroundDecodeMicros).coerceAtLeast(0L),
    )

private data class ReadTelemetryProbe(
    val startedAtNs: Long,
    val telemetry: SteamContentSdkStreamTelemetry?,
    val snapshot: SteamContentSdkBufferSnapshot?,
)

private const val READ_DIAGNOSTIC_PROBE_INTERVAL_NS = 1_000_000_000L
private const val SLOW_READ_DIAGNOSTIC_THRESHOLD_MS = 100L
private const val UNKNOWN_VALID_BITRATE_BITS_PER_SECOND = 1L
private const val TELEMETRY_TAG = "WallHubStreamTelemetry"
private const val TELEMETRY_SAMPLE_INTERVAL_MS = 1_000L
