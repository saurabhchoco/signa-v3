package com.signa.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WindowRuleTest {

    /** Builds frame matches 100 ms apart from labels; "-" = no match. */
    private fun m(vararg labels: String, conf: Float = 0.8f) =
        labels.mapIndexed { i, l -> FrameMatch(i * 100_000L, l.takeIf { it != "-" }, conf) }

    @Test
    fun singleMatchingFrameNeverTriggers() {
        assertNull(WindowRule.Consecutive(2).apply(m("a")))
        assertNull(WindowRule.Majority(0.6f, 2).apply(m("a")))
        assertNull(WindowRule.Consecutive(3).apply(m("-", "a", "-", "a", "-", "a")))
    }

    @Test
    fun rulesNeedAtLeastTwoFrames() {
        assertThrows(IllegalArgumentException::class.java) { WindowRule.Consecutive(1) }
        assertThrows(IllegalArgumentException::class.java) { WindowRule.Majority(0.6f, 1) }
        assertThrows(IllegalArgumentException::class.java) { WindowRule.Majority(0.5f, 3) }
    }

    @Test
    fun consecutiveRunIsAccepted() {
        val r = WindowRule.Consecutive(3).apply(m("-", "a", "a", "a", "-"))!!
        assertEquals("a", r.label)
        assertEquals(100_000L, r.startUs)
        assertEquals(300_000L, r.endUs)
        assertEquals(0.8f, r.confidence, 1e-6f)
    }

    @Test
    fun consecutiveInterruptedRunIsNot() {
        assertNull(WindowRule.Consecutive(3).apply(m("a", "a", "b", "a", "a")))
        assertNull(WindowRule.Consecutive(3).apply(m("a", "a", "-", "a", "a")))
    }

    @Test
    fun consecutiveMostRecentRunWins() {
        val r = WindowRule.Consecutive(2).apply(m("a", "a", "a", "b", "b"))!!
        assertEquals("b", r.label)
    }

    @Test
    fun confidenceIsMeanOfAgreeingFrames() {
        val frames = listOf(
            FrameMatch(0, "a", 0.2f), FrameMatch(1, "a", 0.6f), FrameMatch(2, "b", 1f), FrameMatch(3, "a", 1f),
        )
        val r = WindowRule.Majority(0.6f, 3).apply(frames)!!
        assertEquals(0.6f, r.confidence, 1e-6f)
        assertEquals(0L, r.startUs)
        assertEquals(3L, r.endUs)
    }

    @Test
    fun majorityNeedsFractionAndCount() {
        assertEquals("a", WindowRule.Majority(0.6f, 3).apply(m("a", "a", "b", "a", "-"))!!.label)
        // 3 of 6 is not 60%; no-match frames count against.
        assertNull(WindowRule.Majority(0.6f, 3).apply(m("a", "a", "a", "-", "-", "-")))
        // 2 of 2 is 100% but fewer than minFrames.
        assertNull(WindowRule.Majority(0.6f, 3).apply(m("a", "a")))
    }

    @Test
    fun majorityTieIsNotSure() {
        assertNull(WindowRule.Majority(0.51f, 2).apply(m("a", "b", "a", "b")))
    }

    @Test
    fun emptyWindow() {
        assertNull(WindowRule.Consecutive(2).apply(emptyList()))
        assertNull(WindowRule.Majority().apply(emptyList()))
    }
}
