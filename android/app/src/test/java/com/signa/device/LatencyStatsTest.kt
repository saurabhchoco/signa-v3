package com.signa.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatencyStatsTest {
    @Test
    fun `empty has no summary`() = assertNull(LatencyStats().snapshot())

    @Test
    fun `median and p95 of 1 to 100`() {
        val s = LatencyStats()
        (1L..100L).shuffled().forEach(s::add)
        assertEquals(LatencyStats.Summary(medianUs = 50, p95Us = 95, count = 100), s.snapshot())
    }

    @Test
    fun `keeps only the window`() {
        val s = LatencyStats(windowSize = 3)
        listOf(1000L, 1L, 2L, 3L).forEach(s::add)
        assertEquals(LatencyStats.Summary(2, 2, 3), s.snapshot())
    }
}
