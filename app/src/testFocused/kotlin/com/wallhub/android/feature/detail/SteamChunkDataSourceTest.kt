package com.wallhub.android.feature.detail

import android.net.Uri
import androidx.media3.datasource.DataSpec
import com.wallhub.android.core.model.WorkshopVideoPlaybackFeedback
import com.wallhub.android.core.model.WorkshopVideoReadDemand
import com.wallhub.android.core.model.WorkshopVideoStreamSession
import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SteamChunkDataSourceTest {
    @Test
    fun sequentialReadDoesNotTreatMedia3ForwardBufferAsContiguousFileBytes() {
        val stream = RecordingStream()
        val dataSource =
            SteamChunkDataSource(
                stream = stream,
                clockMs = { 1_000L },
                demandThrottle = StreamDemandThrottle(byteInterval = 0L, timeIntervalMs = 0L),
            )
        val startPosition = 4L * 1024L * 1024L

        try {
            dataSource.open(
                DataSpec
                    .Builder()
                    .setUri(Uri.parse("https://example.invalid/video"))
                    .setPosition(startPosition)
                    .setLength(1024L)
                    .build(),
            )
            val bytes = ByteArray(256)
            assertEquals(bytes.size, dataSource.read(bytes, 0, bytes.size))

            val sequentialReadDemand = stream.demands.last()
            assertEquals(startPosition, sequentialReadDemand.position)
            assertEquals(0L, sequentialReadDemand.bufferedBytes)
        } finally {
            dataSource.close()
        }
    }
}

private class RecordingStream : WorkshopVideoStreamSession {
    override val title: String = "test"
    override val fileName: String = "video.bin"
    override val contentLength: Long = 16L * 1024L * 1024L
    val demands = mutableListOf<WorkshopVideoReadDemand>()

    override fun playbackFeedback() =
        WorkshopVideoPlaybackFeedback(
            forwardBufferedBytes = 8L * 1024L * 1024L,
            bitrateBitsPerSecond = 10_000_000L,
            deliveredBytesPerSecond = 4_000_000L,
        )

    override fun updateReadDemand(demand: WorkshopVideoReadDemand) {
        demands += demand
    }

    override suspend fun readAt(
        position: Long,
        destination: ByteArray,
        destinationOffset: Int,
        length: Int,
    ): Int = length

    override fun readAtBlocking(
        position: Long,
        destination: ByteArray,
        destinationOffset: Int,
        length: Int,
    ): Int {
        for (index in destinationOffset until destinationOffset + length) destination[index] = 1
        return length
    }

    override fun close(): Unit = Unit
}
