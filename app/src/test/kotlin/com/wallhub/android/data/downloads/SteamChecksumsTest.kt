package com.wallhub.android.data.downloads

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Rust depot engine replaced [KotlinDepotDownloader]; these checks keep the Adler-32
 * verification contract the engine and the streaming cache share.
 */
class SteamChecksumsTest {
    @Test
    fun `checksum matches the manifest value for known payloads`() {
        val payload = "123456789".toByteArray(Charsets.US_ASCII)

        // SteamKit2 DepotChunk.AdlerHash seeds s1 with 0: RFC 1950 value 0x091E01DE minus
        // the 9 leading A=1 contributions (s1 -1, s2 -9).
        assertEquals(0x091501DDu.toInt(), steamAdler32(payload))
    }

    @Test
    fun `checksum distinguishes intact and corrupted payloads`() {
        val payload = "123456789".toByteArray(Charsets.US_ASCII)
        val corrupted =
            payload.copyOf().also { bytes -> bytes[0] = (bytes[0] + 1).toByte() }

        assertFalse(steamAdler32(payload) == steamAdler32(corrupted))
        assertTrue(steamAdler32(payload) == steamAdler32(payload.copyOf()))
    }
}
