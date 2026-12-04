package com.signa.perception

import org.junit.Assert.assertEquals
import org.junit.Test

class LandmarksTest {

    @Test
    fun handSideFromMediaPipe() {
        assertEquals(HandSide.LEFT, HandSide.fromMediaPipe("Left"))
        assertEquals(HandSide.RIGHT, HandSide.fromMediaPipe("Right"))
        assertEquals(HandSide.UNKNOWN, HandSide.fromMediaPipe(null))
        assertEquals(HandSide.UNKNOWN, HandSide.fromMediaPipe("Both"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun handNeeds21Landmarks() {
        Hand(HandSide.LEFT, 0.9f, List(20) { Landmark(0f, 0f, 0f) })
    }

    @Test
    fun uprightSizeSwapsForQuarterTurns() {
        assertEquals(640 to 480, uprightSize(640, 480, 0))
        assertEquals(480 to 640, uprightSize(640, 480, 90))
        assertEquals(640 to 480, uprightSize(640, 480, 180))
        assertEquals(480 to 640, uprightSize(640, 480, 270))
        assertEquals(480 to 640, uprightSize(640, 480, -90))
    }

    @Test(expected = IllegalArgumentException::class)
    fun uprightSizeRejectsOddAngles() {
        uprightSize(640, 480, 45)
    }
}
