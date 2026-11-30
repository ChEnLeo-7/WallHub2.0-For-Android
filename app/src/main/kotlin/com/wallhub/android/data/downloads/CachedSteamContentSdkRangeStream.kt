package com.wallhub.android.data.downloads

import android.util.Log
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore

/** Adds a bounded persistent page cache without taking ownership of Steam transport or decryption. */
internal class CachedSteamContentSdkRangeStream(
    private val delegate: SteamContentSdkRangeStream,
    private val cache: SteamVideoStreamCache,
    private val contentLength: Long,
    private val pageSize: Int = PAGE_SIZE_BYTES,
) : SteamContentSdkRangeStream {
    private val generation = AtomicLong(0L)
    private val generationLock = Any()
    private val commitScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val commitSlots = Semaphore(MAX_PENDING_COMMITS)
    /** Bounds temporary page ByteArrays across concurrent Media3 read calls. */
    private val pageBufferSlots = Semaphore(MAX_ACTIVE_PAGE_BUFFERS)
    private val commitJobs = mutableSetOf<Job>()
    private var closed = false
    private val pageHits = AtomicLong()
    private val pageMisses = AtomicLong()
    private val skippedCommits = AtomicLong()
    private val committedPages = AtomicLong()
    private val commitElapsedMicros = AtomicLong()
    private val maxCommitElapsedMicros = AtomicLong()

    init {
        require(pageSize > 0)
    }

    override fun readAt(
        position: Long,
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        require(position >= 0L)
        require(length >= 0)
        require(offset >= 0 && offset <= destination.size - length)
        if (length == 0 || position >= contentLength) return 0

        val readGeneration = generation.get()
        var cursor = position
        val boundedLength = minOf(length.toLong(), contentLength - position).toInt()
        var destinationOffset = offset
        var remaining = boundedLength
        var totalRead = 0
        val protectedOffsets = mutableSetOf<Long>()
        try {
            while (remaining > 0) {
                if (generation.get() != readGeneration) throw CancellationException("SDK range read superseded by seek")
                val pageOffset = cursor / pageSize * pageSize
                val pageSliceOffset = (cursor - pageOffset).toInt()
                val pageLength = minOf(pageSize.toLong(), contentLength - pageOffset).toInt()
                val requested = minOf(remaining, pageLength - pageSliceOffset)
                runBlocking(Dispatchers.IO) { cache.protectChunkOffset(pageOffset) }
                protectedOffsets += pageOffset
                val cached =
                    runCatching {
                        runBlocking(Dispatchers.IO) {
                            cache.readPageSliceInto(
                                pageOffset = pageOffset,
                                pageLength = pageLength,
                                pageSliceOffset = pageSliceOffset,
                                destination = destination,
                                destinationOffset = destinationOffset,
                                length = requested,
                            )
                        }
                    }.getOrDefault(false)

                if (generation.get() != readGeneration) throw CancellationException("SDK range read superseded by seek")
                val copied =
                    if (cached) {
                        pageHits.incrementAndGet()
                        requested
                    } else {
                        pageMisses.incrementAndGet()
                        readUncachedPage(
                            readGeneration = readGeneration,
                            pageOffset = pageOffset,
                            pageLength = pageLength,
                            pageSliceOffset = pageSliceOffset,
                            destination = destination,
                            destinationOffset = destinationOffset,
                            requested = requested,
                        )
                    }
                if (generation.get() != readGeneration) throw CancellationException("SDK range read superseded by seek")
                if (copied > 0) {
                    cursor += copied
                    destinationOffset += copied
                    remaining -= copied
                    totalRead += copied
                }
                if (copied != requested) remaining = 0
            }
            logCacheStatsIfDue()
            return totalRead
        } finally {
            protectedOffsets.forEach { pageOffset -> cache.unprotectChunkOffset(pageOffset) }
        }
    }

    /**
     * Reports whether the verified page cache already covers the complete requested window.
     *
     * Coverage probing is bounded for latency. A request larger than the probe limit is conservatively
     * reported as uncached so the SDK can keep its rolling prefetch active instead of mistaking a cached
     * prefix for a complete window.
     */
    override fun isCachedWindow(
        position: Long,
        length: Long,
    ): Boolean {
        if (position < 0L || position >= contentLength) return false
        val remaining = contentLength - position
        val pageBytes = pageSize.toLong()
        val requested = maxOf(length, pageBytes)
        val probeLimit = pageBytes * MAX_COVERAGE_PAGES
        if (requested > probeLimit) return false
        val wanted = requested.coerceAtMost(remaining)
        return wanted > 0L && contiguousCoverage(position, wanted) >= wanted
    }

    private fun contiguousCoverage(
        from: Long,
        maxLength: Long,
    ): Long {
        val end = minOf(from + maxLength, contentLength)
        var cursor = from
        var pages = 0
        while (cursor < end && pages < MAX_COVERAGE_PAGES) {
            val pageOffset = cursor / pageSize * pageSize
            val pageLength = minOf(pageSize.toLong(), contentLength - pageOffset).toInt()
            val sliceOffset = (cursor - pageOffset).toInt()
            val cached =
                runCatching {
                    runBlocking(Dispatchers.IO) { cache.hasVerifiedPage(pageOffset, pageLength) }
                }.getOrDefault(false)
            if (!cached) break
            cursor += pageLength - sliceOffset
            pages += 1
        }
        return cursor - from
    }

    private fun readUncachedPage(
        readGeneration: Long,
        pageOffset: Long,
        pageLength: Int,
        pageSliceOffset: Int,
        destination: ByteArray,
        destinationOffset: Int,
        requested: Int,
    ): Int {
        // A foreground read may be invoked concurrently by Media3. Keep page-sized temporary buffers bounded
        // independently of the SDK decoded cache so read bursts cannot exhaust the Java heap.
        runBlocking(Dispatchers.IO) { pageBufferSlots.acquire() }
        try {
            val page = ByteArray(pageLength)
            var filled = 0
            // still this file offset's bytes. Keep them and let the commit below persist a full page:
            // otherwise the position the viewer just left is fetched again when they come back.
            while (filled < pageLength && generation.get() == readGeneration) {
                val read = delegate.readAt(pageOffset + filled, page, filled, pageLength - filled)
                if (read <= 0) break
                filled += read
            }
            if (filled == pageLength) enqueueCommit(readGeneration, pageOffset, page)
            if (generation.get() != readGeneration) throw CancellationException("SDK range read superseded by seek")
            if (pageSliceOffset >= filled) return 0
            val copied = minOf(requested, filled - pageSliceOffset)
            System.arraycopy(page, pageSliceOffset, destination, destinationOffset, copied)
            return copied
        } finally {
            pageBufferSlots.release()
        }
    }

    private fun enqueueCommit(
        readGeneration: Long,
        pageOffset: Long,
        page: ByteArray,
    ) {
        synchronized(generationLock) {
            if (closed || generation.get() != readGeneration || !commitSlots.tryAcquire()) {
                skippedCommits.incrementAndGet()
                return
            }
            val job =
                commitScope.launch(start = CoroutineStart.LAZY) {
                    try {
                        // close() joins this job before cache.close(), so a page read before the stream
                        // ended still reaches the disk instead of being dropped at teardown.
                        val commitStartedNs = System.nanoTime()
                        try {
                            cache.commitPage(pageOffset, page)
                            committedPages.incrementAndGet()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Cache persistence is best-effort; the delegate remains authoritative.
                        } finally {
                            val elapsedUs = (System.nanoTime() - commitStartedNs).coerceAtLeast(0L) / 1_000L
                            commitElapsedMicros.addAndGet(elapsedUs)
                            maxCommitElapsedMicros.updateAndGet { previous -> maxOf(previous, elapsedUs) }
                            if (CacheLog.isDebugEnabled() && (committedPages.get() % 32L == 0L || elapsedUs >= 100_000L)) {
                                CacheLog.debug(
                                    "area=page_cache event=commit_timing offset=$pageOffset bytes=${page.size} " +
                                        "elapsed_us=$elapsedUs committed_pages=${committedPages.get()} " +
                                        "total_us=${commitElapsedMicros.get()} max_us=${maxCommitElapsedMicros.get()}",
                                )
                            }
                        }
                    } finally {
                        commitSlots.release()
                    }
                }
            commitJobs += job
            job.invokeOnCompletion { synchronized(generationLock) { commitJobs.remove(job) } }
            job.start()
        }
    }

    private fun logCacheStatsIfDue() {
        if (!CacheLog.isDebugEnabled()) return
        val events = pageHits.get() + pageMisses.get()
        if (events == 0L || events % CACHE_LOG_INTERVAL_EVENTS != 0L) return
        CacheLog.debug(
            "area=page_cache event=stats hits=${pageHits.get()} misses=${pageMisses.get()} " +
                "skipped_commits=${skippedCommits.get()} generation=${generation.get()}",
        )
    }

    private fun logCacheClose() {
        if (!CacheLog.isDebugEnabled()) return
        CacheLog.debug(
            "area=page_cache event=close hits=${pageHits.get()} misses=${pageMisses.get()} " +
                "skipped_commits=${skippedCommits.get()} committed_pages=${committedPages.get()} " +
                "commit_total_us=${commitElapsedMicros.get()} commit_max_us=${maxCommitElapsedMicros.get()}",
        )
    }

    override fun updatePlaybackDemand(demand: SteamContentSdkPlaybackDemand): SteamContentSdkBufferSnapshot =
        delegate.updatePlaybackDemand(demand)

    override fun bufferSnapshot(): SteamContentSdkBufferSnapshot = delegate.bufferSnapshot()

    override fun telemetry(): SteamContentSdkStreamTelemetry = delegate.telemetry()

    override fun cdnProvider() = delegate.cdnProvider()

    override fun currentCdnHost(): String? = delegate.currentCdnHost()

    override fun seek(position: Long): Long =
        synchronized(generationLock) {
            generation.incrementAndGet()
            delegate.seek(position)
        }

    override fun cancelPlaybackDemand() = delegate.cancelPlaybackDemand()

    override fun cancel() {
        generation.incrementAndGet()
        delegate.cancel()
    }

    override fun close() {
        val pending =
            synchronized(generationLock) {
                if (closed) return
                closed = true
                generation.incrementAndGet()
                commitJobs.toList()
            }
        try {
            delegate.close()
        } finally {
            runBlocking {
                pending.joinAll()
                commitScope.cancel()
            }
            logCacheClose()
            cache.close()
        }
    }

    private companion object {
        // Keep temporary Java allocations below the Media3/decoder heap budget. The SDK still coalesces
        // transport chunks underneath this page layer; this is only the persistent-cache copy granularity.
        const val PAGE_SIZE_BYTES = 64 * 1024
        const val MAX_ACTIVE_PAGE_BUFFERS = 1
        const val MAX_PENDING_COMMITS = 1

        /** How far [isCachedWindow] probes before treating a verified prefix as covered (2 MiB). */
        const val MAX_COVERAGE_PAGES = 32
        const val CACHE_LOG_INTERVAL_EVENTS = 64L
    }
}

private object CacheLog {
    private const val TAG = "WallHubStreamCache"

    fun isDebugEnabled(): Boolean = runCatching { Log.isLoggable(TAG, Log.DEBUG) }.getOrDefault(false)

    fun debug(message: String) {
        Log.d(TAG, message)
    }
}
