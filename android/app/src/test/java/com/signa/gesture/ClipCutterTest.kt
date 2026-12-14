package com.signa.gesture

import com.signa.camera.TimestampQuality
import com.signa.perception.Hand
import com.signa.perception.HandSide
import com.signa.perception.Landmark
import com.signa.perception.LandmarkFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Task D1 §4.3 and §6 step 3: synthetic hand-presence sequences at about 12.5 fps. */
class ClipCutterTest {
    private val step = 80_000L // 12.5 fps, close to the measured glasses perception rate
    private val arm = 1_000_000L

    private fun frame(t: Long, hands: Boolean) = LandmarkFrame(
        timestampUs = t, sourceId = "test", timestampQuality = TimestampQuality.DEVICE_CAPTURE,
        imageWidth = 640, imageHeight = 480,
        hands = if (hands) listOf(Hand(HandSide.RIGHT, 0.9f, List(21) { Landmark(0.5f, 0.5f, 0f) })) else emptyList(),
    )

    /** Feeds frames from [arm] on; [pattern] says, per frame, whether hands are present. Returns the cut and its frame time. */
    private fun run(cutter: ClipCutter, pattern: List<Boolean>): Pair<CutClip, Long>? {
        cutter.arm(arm)
        for ((i, hands) in pattern.withIndex()) {
            val t = arm + i * step
            cutter.onFrame(frame(t, hands))?.let { return it to t }
        }
        return null
    }

    private fun absent(n: Int) = List(n) { false }
    private fun present(n: Int) = List(n) { true }

    @Test
    fun normalSignIsKeptWithPreAndPostRoll() {
        // rest 1 s, sign 1.6 s, rest
        val (clip, _) = run(ClipCutter(), absent(12) + present(20) + absent(20))!!
        val firstHands = arm + 12 * step
        val lastHands = arm + 31 * step
        assertEquals(ClipStatus.KEPT, clip.status)
        assertEquals(firstHands - 300_000, clip.startUs)
        assertEquals(lastHands + 200_000, clip.endUs)
    }

    @Test
    fun clipEndsAboutHalfASecondAfterHandsLeave() {
        val (_, decidedAt) = run(ClipCutter(), absent(5) + present(15) + absent(20))!!
        val lastHands = arm + 19 * step
        assertTrue(decidedAt - lastHands in 500_000..(500_000 + step))
    }

    @Test
    fun briefDropoutMidSignDoesNotEndTheClip() {
        // hands lost for 3 frames (0.24 s, under the 0.5 s gap) in the middle of the sign
        val (clip, _) = run(ClipCutter(), absent(5) + present(10) + absent(3) + present(10) + absent(20))!!
        assertEquals(ClipStatus.KEPT, clip.status)
        assertEquals(arm + 5 * step - 300_000, clip.startUs)
        assertEquals(arm + 27 * step + 200_000, clip.endUs)
    }

    @Test
    fun neverStartsIsMissedAfterSixSeconds() {
        val (clip, t) = run(ClipCutter(), absent(100))!!
        assertEquals(ClipStatus.MISSED, clip.status)
        assertEquals(0L, clip.startUs)
        assertTrue(t - arm in 6_000_000..(6_000_000 + step))
    }

    @Test
    fun missedAlsoWhenFramesStop() {
        val c = ClipCutter()
        c.arm(arm)
        c.onFrame(frame(arm, false))
        assertNull(c.onTime(arm + 5_000_000))
        assertEquals(ClipStatus.MISSED, c.onTime(arm + 6_000_000)!!.status)
    }

    @Test
    fun shortFlickerIsNotASign() {
        // one 2-frame flicker (0.16 s, under 0.3 s of presence), then a real sign
        val (clip, _) = run(ClipCutter(), absent(5) + present(2) + absent(10) + present(15) + absent(20))!!
        assertEquals(ClipStatus.KEPT, clip.status)
        assertEquals(arm + 17 * step - 300_000, clip.startUs)
    }

    @Test
    fun alternatingFlickerTimesOutAsMissed() {
        val (clip, _) = run(ClipCutter(), List(100) { it % 2 == 0 }.let { listOf(false) + it })!!
        assertEquals(ClipStatus.MISSED, clip.status)
    }

    @Test
    fun handsAlreadyInViewIsNotAtRest() {
        val (clip, t) = run(ClipCutter(), present(30))!!
        assertEquals(ClipStatus.NOT_AT_REST, clip.status)
        assertEquals(arm, t)
    }

    @Test
    fun tooLongSignIsCutAtSixSeconds() {
        val (clip, t) = run(ClipCutter(), absent(3) + present(120))!!
        val start = arm + 3 * step
        assertEquals(ClipStatus.TOO_LONG, clip.status)
        assertEquals(start - 300_000, clip.startUs)
        assertEquals(t, clip.endUs)
        assertTrue(t - start in 6_000_000..(6_000_000 + step))
    }

    @Test
    fun framesBeforeArmingAreIgnored() {
        val c = ClipCutter()
        c.arm(arm)
        assertNull(c.onFrame(frame(arm - step, true))) // countdown frame with hands: ignored
        assertFalse(c.isRecording)
        assertNull(c.onFrame(frame(arm, false)))
    }

    @Test
    fun idleCutterDoesNothing() {
        val c = ClipCutter()
        assertNull(c.onFrame(frame(arm, true)))
        assertNull(c.onTime(arm + 10_000_000))
        assertFalse(c.isArmed)
    }
}
