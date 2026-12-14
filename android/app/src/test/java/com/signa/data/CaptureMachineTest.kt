package com.signa.data

import com.signa.camera.TimestampQuality
import com.signa.gesture.ClipStatus
import com.signa.gesture.CutClip
import com.signa.perception.Hand
import com.signa.perception.HandSide
import com.signa.perception.Landmark
import com.signa.perception.LandmarkFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Task D1 §4.2: the guided session's prompt order, redo, pause and round breaks. */
class CaptureMachineTest {
    private class Log : CaptureSink {
        val lines = mutableListOf<String>()
        val prompts = mutableListOf<Prompt>()
        val clips = mutableListOf<Pair<Prompt, CutClip>>()
        override fun prompt(shownUs: Long, prompt: Prompt) { prompts += prompt; lines += "prompt ${prompt.id} ${prompt.sign}" }
        override fun clip(atUs: Long, prompt: Prompt, clip: CutClip) { clips += prompt to clip; lines += "clip ${prompt.id} ${clip.status}" }
        override fun mark(atUs: Long, promptId: Int, mark: String) { lines += "mark $promptId $mark" }
    }

    private var t = 0L
    private val step = 80_000L

    private fun frame(hands: Boolean) = LandmarkFrame(
        t, "test", TimestampQuality.DEVICE_CAPTURE, 640, 480,
        if (hands) listOf(Hand(HandSide.RIGHT, 0.9f, List(21) { Landmark(0.5f, 0.5f, 0f) })) else emptyList(),
    )

    /** Advances time frame by frame for [us], with hands present or not. */
    private fun run(m: CaptureMachine, us: Long, hands: Boolean) {
        val end = t + us
        while (t < end) {
            t += step
            m.tick(t)
            m.onFrame(frame(hands))
        }
    }

    /** Countdown, then one clean sign (rest, 1 s of hands, rest until the result is shown and passes). */
    private fun signOnce(m: CaptureMachine) {
        run(m, 3_000_000, false) // countdown
        run(m, 400_000, false)
        run(m, 1_000_000, true)
        run(m, 2_200_000, false) // 0.5 s end gap + 1.5 s result
    }

    private fun machine(signs: List<String>, repeats: Int, log: Log) =
        CaptureMachine(CaptureSettings(signs, repeats), log, Random(1)).also { it.start(t) }

    @Test
    fun everySignOncePerRoundThenBreakThenDone() {
        val log = Log()
        val m = machine(listOf("water", "toilet", "help"), 2, log)
        repeat(3) { signOnce(m) }
        assertEquals(CapturePhase.RoundBreak(1, 2), m.phase)
        assertEquals(setOf("water", "toilet", "help"), log.prompts.map { it.sign }.toSet())
        m.press(t) // continue
        repeat(3) { signOnce(m) }
        assertEquals(CapturePhase.Done, m.phase)
        assertEquals(6, m.keptCount)
        assertTrue(log.clips.all { it.second.status == ClipStatus.KEPT })
        assertEquals((1..6).toList(), log.prompts.map { it.id })
        assertEquals(listOf(1, 1, 1, 2, 2, 2), log.prompts.map { it.repeat })
    }

    @Test
    fun missedSignIsAskedAgainLaterInTheRound() {
        val log = Log()
        val m = machine(listOf("water", "toilet"), 1, log)
        val first = (m.phase as CapturePhase.Countdown).prompt.sign
        run(m, 3_000_000 + 6_200_000, false) // countdown, then nothing for 6 s
        assertEquals(ClipStatus.MISSED, log.clips.single().second.status)
        run(m, 1_600_000, false) // result screen
        signOnce(m)
        signOnce(m)
        assertEquals(CapturePhase.Done, m.phase)
        assertEquals(first, log.prompts[2].sign) // missed sign came back at the end
        assertEquals(2, m.keptCount)
    }

    @Test
    fun redoMarksTheLastKeptClipAndRepeatsItsSign() {
        val log = Log()
        val m = machine(listOf("water", "toilet"), 1, log)
        run(m, 3_000_000 + 400_000, false)
        run(m, 1_000_000, true)
        run(m, 700_000, false) // clip kept, result showing
        val kept = log.clips.single().first
        assertEquals("redo \"${kept.sign}\"", m.press(t))
        assertEquals(null, m.press(t)) // only once per kept clip
        run(m, 1_600_000, false)
        signOnce(m)
        signOnce(m)
        assertEquals(CapturePhase.Done, m.phase)
        assertTrue("mark ${kept.id} redo" in log.lines)
        assertEquals(kept.sign, log.prompts.last().sign)
        assertEquals(2, m.keptCount) // 3 kept clips, one redone
        assertEquals(1, log.prompts.last().repeat) // the redone clip doesn't count as a repeat
    }

    @Test
    fun pauseDuringSigningDropsThatPromptAndShowsItAgain() {
        val log = Log()
        val m = machine(listOf("water"), 1, log)
        run(m, 3_000_000 + 200_000, false)
        m.togglePause(t)
        assertEquals(CapturePhase.Paused, m.phase)
        run(m, 10_000_000, true) // hands while paused: nothing happens
        assertTrue(log.clips.isEmpty())
        m.togglePause(t)
        assertTrue(m.phase is CapturePhase.Countdown)
        assertEquals(listOf("water", "water"), log.prompts.map { it.sign })
        assertEquals(2, log.prompts[1].id)
        signOnce(m)
        assertEquals(CapturePhase.Done, m.phase)
    }

    @Test
    fun handsUpAtCountdownEndIsNotAtRest() {
        val log = Log()
        val m = machine(listOf("water"), 1, log)
        run(m, 3_000_000, true)
        run(m, 200_000, true)
        assertEquals(ClipStatus.NOT_AT_REST, log.clips.single().second.status)
    }

    @Test
    fun threeMissesInARowPauseTheSession() {
        val log = Log()
        val m = machine(listOf("water", "toilet"), 1, log)
        repeat(3) { run(m, 3_000_000 + 6_000_000 + 1_600_000, false) } // nobody signs
        assertEquals(3, log.clips.count { it.second.status == ClipStatus.MISSED })
        assertEquals(CapturePhase.Paused, m.phase)
        assertTrue(m.autoPaused)
        run(m, 30_000_000, false) // stays paused, no more prompts
        assertEquals(3, log.prompts.size)
        m.togglePause(t)
        assertTrue(m.phase is CapturePhase.Countdown)
        assertEquals(false, m.autoPaused)
    }

    @Test
    fun wordListParsing() {
        assertEquals(listOf("water", "thank you", "help"), CaptureSettings.parseWordList(" water\n\nthank you \nhelp\nwater\n"))
    }
}
