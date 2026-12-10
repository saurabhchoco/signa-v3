package com.signa.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class TimeSyncTest {

    /** Device clock = app clock + 7 s, optionally drifting. */
    private fun deviceAt(appUs: Long, offsetUs: Long = 7_000_000L, driftPpm: Double = 0.0) =
        appUs + offsetUs + (appUs * driftPpm / 1e6).toLong()

    private fun exchange(sync: TimeSync, t0: Long, up: Long, down: Long, driftPpm: Double = 0.0) {
        val t1 = deviceAt(t0 + up, driftPpm = driftPpm)
        sync.add(TimeSync.Sample(t0, t1, t0 + up + down))
    }

    @Test
    fun `no estimate before the first burst, so frames are dropped not guessed`() {
        val s = TimeSync()
        assertNull(s.toAppUs(123))
        assertFalse(s.finishBurst())
        assertNull(s.estimate)
    }

    @Test
    fun `symmetric delay gives the exact offset`() {
        val s = TimeSync()
        exchange(s, t0 = 1_000_000, up = 2_000, down = 2_000)
        assertTrue(s.finishBurst())
        assertEquals(7_000_000L, s.estimate!!.offsetUs)
        assertEquals(1_000_000L + 2_000, s.toAppUs(deviceAt(1_002_000)))
    }

    @Test
    fun `lowest-RTT sample wins and error stays within half its RTT`() {
        val s = TimeSync()
        val rnd = Random(42)
        repeat(8) { i ->
            // Asymmetric, queue-heavy delays; one sample is fast.
            val up = if (i == 5) 1_500L else 2_000L + rnd.nextLong(40_000)
            val down = if (i == 5) 900L else 1_000L + rnd.nextLong(40_000)
            exchange(s, t0 = 10_000_000L + i * 30_000L, up = up, down = down)
        }
        s.finishBurst()
        val e = s.estimate!!
        assertEquals(1_200L, e.errorBoundUs) // (1500 + 900) / 2
        assertTrue(abs(e.offsetUs - 7_000_000L) <= e.errorBoundUs)
    }

    @Test
    fun `negative RTT samples are ignored`() {
        val s = TimeSync()
        s.add(TimeSync.Sample(appSendUs = 100, deviceUs = 5, appReceiveUs = 50))
        assertFalse(s.finishBurst())
    }

    @Test
    fun `drift is measured between bursts`() {
        val s = TimeSync()
        exchange(s, t0 = 0, up = 1_000, down = 1_000, driftPpm = 50.0)
        s.finishBurst()
        assertNull(s.estimate!!.driftPpm)
        exchange(s, t0 = 100_000_000, up = 1_000, down = 1_000, driftPpm = 50.0)
        s.finishBurst()
        assertEquals(50.0, s.estimate!!.driftPpm!!, 0.5)
    }

    @Test
    fun `reset forgets the estimate (new connection, device may have rebooted)`() {
        val s = TimeSync()
        exchange(s, 0, 1_000, 1_000)
        s.finishBurst()
        s.reset()
        assertNull(s.toAppUs(1))
    }
}
