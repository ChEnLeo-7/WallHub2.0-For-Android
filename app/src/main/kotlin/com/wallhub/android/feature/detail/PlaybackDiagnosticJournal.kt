package com.wallhub.android.feature.detail

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * One journal per attached player. Only counters, durations, booleans and enum states belong here;
 * callers must never supply content identifiers. Strings are deliberately excluded from fields.
 * All sink work, including opening and closing, runs on [worker]. [close] never waits for disk.
 * A process kill may lose queued records; ordinary detach drains them and appends a loss summary.
 */
internal class PlaybackDiagnosticJournal(
    private val worker: Executor,
    private val sinkFactory: () -> Sink,
    private val clock: () -> Long,
    private val onFailure: (Exception) -> Unit,
    private val queueCapacity: Int = 64,
    private val maxBytes: Int = 1024 * 1024,
) : Closeable {
    internal interface Sink : Closeable {
        fun append(line: String)
    }

    private val lock = Any()
    private val queue = ArrayDeque<String>()
    private var sequence = 0L
    private var queueDropped = 0L
    private var fullDropped = 0L
    private var scheduled = false
    private var closed = false
    private var failed = false
    private var terminal: String? = null

    init {
        require(queueCapacity > 0)
        require(maxBytes >= 1024)
    }

    /**
     * Returns false when closed, invalid, or the bounded queue cannot accept the record.
     * `session_end` closes admission and reserves a terminal slot, surviving queue/file exhaustion.
     * Its encoded fields are capped to keep both terminal record and loss summary within [maxBytes].
     */
    fun record(
        event: String,
        fields: Map<String, Any> = emptyMap(),
    ): Boolean =
        synchronized(lock) {
            if (closed || failed || !IDENTIFIER.matches(event)) return@synchronized false
            val seq = ++sequence
            val isTerminal = event == "session_end"
            if (!isTerminal && queue.size >= queueCapacity) {
                queueDropped++
                return@synchronized false
            }
            val line =
                buildString {
                    append("seq=$seq elapsed_ms=${clock()} event=$event")
                    fields.entries.take(MAX_FIELDS).forEach { (key, value) ->
                        if (IDENTIFIER.matches(key) && key !in RESERVED_FIELDS) {
                            safeValue(value)?.let {
                                // Bound each encoded record, including the dedicated terminal slot.
                                if (length + key.length + it.length + 2 <= MAX_LINE_BYTES - 64) {
                                    append(" $key=$it")
                                }
                            }
                        }
                    }
                    append(" dropped=$queueDropped\n")
                }
            if (isTerminal) {
                terminal = line
                closed = true
            } else {
                queue.addLast(line)
            }
            scheduleLocked()
            !failed
        }

    override fun close() {
        synchronized(lock) {
            if (closed || failed) return
            closed = true
            scheduleLocked()
        }
    }

    private fun scheduleLocked() {
        if (scheduled) return
        scheduled = true
        try {
            worker.execute(::drain)
        } catch (exception: RejectedExecutionException) {
            fail(exception)
        }
    }

    private var sink: Sink? = null
    private var bytesWritten = 0

    private fun drain() {
        try {
            val output = sink ?: sinkFactory().also { sink = it }
            while (true) {
                val line =
                    synchronized(lock) {
                        when {
                            queue.isNotEmpty() -> queue.removeFirst()
                            closed -> null
                            else -> {
                                scheduled = false
                                return
                            }
                        }
                    }
                if (line == null) {
                    val summary =
                        synchronized(lock) {
                            "seq=${++sequence} elapsed_ms=${clock()} event=journal_closed " +
                                "queue_dropped=$queueDropped full_dropped=$fullDropped " +
                                "dropped=${queueDropped + fullDropped}\n"
                        }
                    terminal?.let(output::append)
                    output.append(summary)
                    output.close()
                    sink = null
                    return
                }
                val size = line.toByteArray(Charsets.UTF_8).size
                if (bytesWritten + size > maxBytes - SUMMARY_RESERVE) {
                    synchronized(lock) { fullDropped++ }
                } else {
                    output.append(line)
                    bytesWritten += size
                }
            }
        } catch (exception: IOException) {
            fail(exception)
            try {
                sink?.close()
            } catch (closeException: IOException) {
                onFailure(closeException)
            }
            sink = null
        }
    }

    private fun fail(exception: Exception) {
        synchronized(lock) {
            failed = true
            queue.clear()
        }
        onFailure(exception)
    }

    private companion object {
        const val MAX_FIELDS = 16
        const val MAX_LINE_BYTES = 512
        const val SUMMARY_RESERVE = MAX_LINE_BYTES + 256
        val IDENTIFIER = Regex("[A-Za-z][A-Za-z0-9_]{0,47}")
        val RESERVED_FIELDS = setOf("seq", "elapsed_ms", "event", "dropped", "queue_dropped", "full_dropped")

        fun safeValue(value: Any): String? =
            when (value) {
                is Boolean -> if (value) "1" else "0"
                is Byte, is Short, is Int, is Long -> value.toString()
                is Float -> value.takeIf { it.isFinite() }?.toString()
                is Double -> value.takeIf { it.isFinite() }?.toString()
                is Enum<*> -> value.name.takeIf(IDENTIFIER::matches)
                else -> null
            }
    }
}

/** Debug gate belongs to the caller: pass BuildConfig.DEBUG, never an unconditional true. */
internal object AndroidPlaybackDiagnosticJournal {
    const val TAG = "WallHubPlaybackDiag"

    // One shared serial executor also serializes retention against file opening across attachments.
    private object WriterWorker {
        val executor: Executor =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, TAG).apply { isDaemon = true }
            }
    }

    fun open(
        context: Context,
        enabled: Boolean,
        requireLoggable: Boolean = false,
    ): PlaybackDiagnosticJournal? {
        if (!enabled || (requireLoggable && !Log.isLoggable(TAG, Log.DEBUG))) return null
        val appContext = context.applicationContext
        return PlaybackDiagnosticJournal(
            worker = WriterWorker.executor,
            sinkFactory = { openSink(File(appContext.filesDir, "playback-diagnostics")) },
            clock = SystemClock::elapsedRealtime,
            onFailure = { exception -> Log.w(TAG, "journal_io_failure type=${exception.javaClass.simpleName}") },
        )
    }

    private val files = PlaybackDiagnosticFiles { line -> Log.d(TAG, line.trimEnd()) }

    private fun openSink(directory: File): PlaybackDiagnosticJournal.Sink = files.open(directory)
}

internal class ActiveJournalLimitException : IOException("Active journal limit reached")

/** Called only by the adapter's serial worker; active files are never eligible for retention. */
internal class PlaybackDiagnosticFiles(
    private val onLine: (String) -> Unit = {},
) {
    private val liveFiles = mutableSetOf<File>()

    fun open(directory: File): PlaybackDiagnosticJournal.Sink {
        if (liveFiles.count { it.parentFile == directory } >= MAX_FILES) {
            throw ActiveJournalLimitException()
        }
        val files =
            existingFiles(directory)
                .filter { it.isFile && it.name.startsWith("playback-") && it.extension == "log" }
        val retainedClosed = MAX_FILES - 1 - files.count { it in liveFiles }
        files
            .filterNot { it in liveFiles }
            .sortedByDescending { it.lastModified() }
            .drop(retainedClosed.coerceAtLeast(0))
            .forEach { if (!it.delete()) throw IOException("Cannot prune journal") }
        val journalId = UUID.randomUUID().toString()
        val file = File(directory, "playback-$journalId.log")
        val output = file.outputStream().bufferedWriter(Charsets.UTF_8)
        liveFiles.add(file)
        return FileSink(output, file, journalId, liveFiles, onLine)
    }

    private fun existingFiles(directory: File): Array<File> {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create journal directory")
        return directory.listFiles() ?: throw IOException("Cannot list journal directory")
    }

    private class FileSink(
        private val output: BufferedWriter,
        private val file: File,
        private val journalId: String,
        private val liveFiles: MutableSet<File>,
        private val onLine: (String) -> Unit,
    ) : PlaybackDiagnosticJournal.Sink {
        override fun append(line: String) {
            output.write(line)
            output.flush()
            onLine("journal_id=$journalId $line")
        }

        override fun close() {
            try {
                output.close()
            } finally {
                liveFiles.remove(file)
            }
        }
    }

    private companion object {
        const val MAX_FILES = 4
    }
}
