package com.signa.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureTimeMapperTest {

    @Test
    fun realtimeBaseUsesSensorTimeExactly() {
        val m = CaptureTimeMapper(SensorTimestampBase.REALTIME)
        assertEquals(TimestampQuality.DEVICE_CAPTURE, m.quality)
        // Arrival time is ignored: capture time is the sensor's own.
        assertEquals(5_000_123L, m.toAppTimeUs(sensorTimestampNs = 5_000_123_456L, arrivalNs = 9_999_999_999L))
    }

    @Test
    fun unknownBaseFirstFrameMapsToArrival() {
        val m = CaptureTimeMapper(SensorTimestampBase.UNKNOWN)
        assertEquals(TimestampQuality.ESTIMATED, m.quality)
        assertEquals(2_000_000L, m.toAppTimeUs(sensorTimestampNs = 100_000_000L, arrivalNs = 2_000_000_000L))
    }

    @Test
    fun unknownBaseKeepsSmallestDelayAndExactIntervals() {
        val m = CaptureTimeMapper(SensorTimestampBase.UNKNOWN)
        // Sensor frames every 66 ms; arrival delay 40 ms, then 25 ms (new minimum), then 60 ms.
        val t0 = m.toAppTimeUs(0L, 1_000_000_000L + 40_000_000L)
        val s1 = 66_000_000L
        val t1 = m.toAppTimeUs(s1, 1_000_000_000L + s1 + 25_000_000L)
        val s2 = 132_000_000L
        val t2 = m.toAppTimeUs(s2, 1_000_000_000L + s2 + 60_000_000L)
        // After the 25 ms minimum is seen, frames 1 and 2 are exactly 66 ms apart.
        assertEquals(66_000L, t2 - t1)
        assertTrue("never goes backwards", t1 > t0 && t2 > t1)
    }

    @Test
    fun unknownBaseNeverMapsLaterThanArrival() {
        val m = CaptureTimeMapper(SensorTimestampBase.UNKNOWN)
        val delays = listOf(50L, 30L, 80L, 20L, 45L).map { it * 1_000_000 }
        delays.forEachIndexed { i, d ->
            val sensor = 7_000_000_000L + i * 33_000_000L
            val arrival = 90_000_000_000L + i * 33_000_000L + d
            val mapped = m.toAppTimeUs(sensor, arrival)
            assertTrue("frame $i mapped after arrival", mapped <= arrival / 1_000)
        }
    }

    @Test
    fun unknownBaseIsMonotonicWhenOffsetShrinks() {
        val m = CaptureTimeMapper(SensorTimestampBase.UNKNOWN)
        var last = Long.MIN_VALUE
        // Delay drops (new minimum) several times; frames still arrive in capture order.
        val delays = listOf(60L, 40L, 70L, 45L, 30L).map { it * 1_000_000 }
        delays.forEachIndexed { i, d ->
            val sensor = i * 33_000_000L
            val t = m.toAppTimeUs(sensor, 50_000_000_000L + sensor + d)
            assertTrue("frame $i went backwards", t > last)
            last = t
        }
    }

    @Test
    fun realtimeClaimThatIsInTheFutureFallsBackToEstimate() {
        val m = CaptureTimeMapper(SensorTimestampBase.REALTIME)
        // Honest frame: captured 30 ms before arrival.
        assertEquals(1_000_000L, m.toAppTimeUs(1_000_000_000L, 1_030_000_000L))
        assertEquals(TimestampQuality.DEVICE_CAPTURE, m.quality)
        // Bogus frame: "captured" 18 ms after it arrived (what the emulator does).
        val t = m.toAppTimeUs(1_066_000_000L + 18_000_000L, 1_066_000_000L)
        assertEquals(TimestampQuality.ESTIMATED, m.quality)
        assertTrue("estimate must not be after arrival", t <= 1_066_000L)
        // Stays estimated even if a later timestamp looks plausible again.
        m.toAppTimeUs(1_100_000_000L, 1_200_000_000L)
        assertEquals(TimestampQuality.ESTIMATED, m.quality)
    }

    @Test
    fun realtimeWithinToleranceIsStillTrusted() {
        val m = CaptureTimeMapper(SensorTimestampBase.REALTIME, toleranceNs = 1_000_000)
        m.toAppTimeUs(1_000_500_000L, 1_000_000_000L) // 0.5 ms "ahead": clock jitter
        assertEquals(TimestampQuality.DEVICE_CAPTURE, m.quality)
    }
}
