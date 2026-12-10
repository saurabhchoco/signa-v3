package com.signa.camera

/** Time base of a camera's sensor timestamps (Camera2 `SENSOR_INFO_TIMESTAMP_SOURCE`). */
enum class SensorTimestampBase {
    /** Same base as `elapsedRealtimeNanos()`: exact capture time on the app timeline. */
    REALTIME,

    /** Monotonic, but not comparable to any other clock (Camera2 docs). */
    UNKNOWN,
}

/** How far a frame's capture time can be trusted. */
enum class TimestampQuality {
    /** The device's own start-of-exposure time, in the app time base. */
    DEVICE_CAPTURE,

    /**
     * Sensor time shifted onto the app timeline using the smallest arrival delay seen so far.
     * Intervals between frames are exact; the absolute time is late by the camera pipeline's
     * minimum latency (unknown, not measured).
     */
    ESTIMATED,

    /**
     * Another device's capture time (e.g. glasses), converted to the app timeline with protocol
     * time sync (§6). Accurate to about half the best round-trip time of the last sync.
     */
    DEVICE_SYNCED,
}

/**
 * Converts sensor timestamps (ns) to the app timeline (µs). One instance per camera session:
 * sensor timestamps from different sessions or cameras must not share a mapper.
 *
 * **Estimated mode** keeps `offset = min(arrival − sensor)` over all frames. The offset only
 * shrinks, so mapped times never exceed arrival time and, because frames arrive in capture
 * order, never go backwards.
 *
 * **Claimed REALTIME is checked, not trusted.** A capture time later than its own arrival is
 * impossible, so if one is seen (beyond [toleranceNs]) the camera's claim is wrong (seen on the
 * Android emulator) and the mapper switches to estimated mode for the rest of the session.
 * That switch can make one frame's time go backwards, once.
 */
class CaptureTimeMapper(
    claimedBase: SensorTimestampBase,
    private val toleranceNs: Long = 1_000_000,
) {

    private var trustRealtime = claimedBase == SensorTimestampBase.REALTIME
    private var offsetNs: Long? = null

    /** Quality of the most recent mapping (changes to ESTIMATED if REALTIME proves false). */
    val quality: TimestampQuality
        get() = if (trustRealtime) TimestampQuality.DEVICE_CAPTURE else TimestampQuality.ESTIMATED

    /**
     * @param sensorTimestampNs the frame's sensor timestamp.
     * @param arrivalNs [AppClock.nowNs] when the frame reached the app.
     */
    fun toAppTimeUs(sensorTimestampNs: Long, arrivalNs: Long): Long {
        if (trustRealtime) {
            if (sensorTimestampNs <= arrivalNs + toleranceNs) return sensorTimestampNs / 1_000
            trustRealtime = false
        }
        val candidate = arrivalNs - sensorTimestampNs
        val offset = offsetNs?.let { minOf(it, candidate) } ?: candidate
        offsetNs = offset
        return (sensorTimestampNs + offset) / 1_000
    }
}
