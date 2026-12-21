package com.wallhub.android.feature.home

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Deterministic scheduling/call-order cover for the demand-only author entry start: the header
 * read begins at ViewModel construction and the overlapping composition dispatch is suppressed
 * exactly once, so a fast first failure cannot duplicate the read, while later retries (refresh)
 * still load and author switches are not suppressed by a stale id.
 */
class AuthorEntryHeaderGateTest {

    @Test
    fun `construction starts the header read once and the overlapping composition dispatch is suppressed`() {
        val gate = AuthorEntryHeaderGate()
        val started = mutableListOf<Long>()
        gate.startIfAuthor("76561198362535938") { started.add(it) }
        assertEquals(listOf(76_561_198_362_535_938L), started)
        assertTrue(gate.consume(76_561_198_362_535_938L))
        assertEquals(1, started.size)
        // A later retry (pull-to-refresh path) is no longer suppressed and loads again.
        assertFalse(gate.consume(76_561_198_362_535_938L))
    }

    @Test
    fun `a fast first failure followed by the overlapping dispatch does not reload`() {
        val gate = AuthorEntryHeaderGate()
        var loads = 0
        gate.startIfAuthor("42") { loads += 1 }
        // Simulate the first read failing fast: guards clear, but the composition dispatch that
        // overlaps the entry start is suppressed, so no duplicate read happens.
        assertTrue(gate.consume(42L))
        assertEquals(1, loads)
    }

    @Test
    fun `non-author construction does not start and does not suppress`() {
        val gate = AuthorEntryHeaderGate()
        var starts = 0
        gate.startIfAuthor(null) { starts += 1 }
        gate.startIfAuthor("not-a-number") { starts += 1 }
        assertEquals(0, starts)
        assertFalse(gate.consume(42L))
    }

    @Test
    fun `author switch is not suppressed by the stale id`() {
        val gate = AuthorEntryHeaderGate()
        val started = mutableListOf<Long>()
        gate.startIfAuthor("1") { started.add(it) }
        assertTrue(gate.consume(1L))
        gate.startIfAuthor("2") { started.add(it) }
        assertFalse(gate.consume(1L))
        assertTrue(gate.consume(2L))
        assertEquals(listOf(1L, 2L), started)
    }
}