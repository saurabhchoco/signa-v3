package com.signa.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameRateMeterTest {

    @Test
    fun needsTwoFrames() {
        val m = FrameRateMeter()
        assertNull(m.onFrame(1_000_000))
    }

    @Test
    fun steadyThirtyFps() {
        val m = FrameRateMeter(windowSize = 10)
        var fps: Double? = null
        for (i in 0 until 20) fps = m.onFrame(i * 33_333L)
        assertEquals(30.0, fps!!, 0.01)
    }

    @Test
    fun windowForgetsOldFrames() {
        val m = FrameRateMeter(windowSize = 5)
        var t = 0L
        repeat(10) { t += 100_000; m.onFrame(t) } // 10 fps
        var fps: Double? = null
        repeat(5) { t += 50_000; fps = m.onFrame(t) } // 20 fps fills the window
        assertEquals(20.0, fps!!, 0.01)
    }

    @Test
    fun timeGoingBackwardsResets() {
        val m = FrameRateMeter()
        m.onFrame(1_000_000)
        m.onFrame(1_100_000)
        assertNull(m.onFrame(500_000))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTinyWindow() {
        FrameRateMeter(windowSize = 1)
    }
}
