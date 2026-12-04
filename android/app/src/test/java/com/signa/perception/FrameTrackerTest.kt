package com.signa.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameTrackerTest {

    @Test
    fun admitsStrictlyIncreasingMilliseconds() {
        val t = FrameTracker()
        assertEquals(1_000L, t.admit(1_000_123L, nowUs = 1_010_000L))
        assertEquals(1_033L, t.admit(1_033_999L, nowUs = 1_040_000L))
    }

    @Test
    fun skipsFrameInSameOrEarlierMillisecond() {
        val t = FrameTracker()
        t.admit(5_000_100L, 0)
        assertNull("same ms", t.admit(5_000_900L, 0))
        assertNull("earlier", t.admit(4_999_000L, 0))
    }

    @Test
    fun completeReturnsFullPrecisionCaptureTime() {
        val t = FrameTracker()
        val ms = t.admit(7_000_456L, nowUs = 7_020_000L)!!
        val p = t.complete(ms)!!
        assertEquals(7_000_456L, p.captureTimeUs)
        assertEquals(7_020_000L, p.submittedAtUs)
        assertNull("completed only once", t.complete(ms))
    }

    @Test
    fun completingForgetsOlderDroppedFrames() {
        val t = FrameTracker()
        val a = t.admit(1_000_000L, 0)!!
        t.admit(1_033_000L, 0)
        val c = t.admit(1_066_000L, 0)!!
        t.complete(c) // MediaPipe dropped a and b
        assertEquals(0, t.pendingCount)
        assertNull(t.complete(a))
    }

    @Test
    fun pendingIsBounded() {
        val t = FrameTracker(maxPending = 3)
        for (i in 1..10) t.admit(i * 1_000_000L, 0)
        assertEquals(3, t.pendingCount)
    }

    @Test
    fun negativeTimesFloorCorrectly() {
        val t = FrameTracker()
        assertEquals(-1L, t.admit(-1L, 0))
    }
}
