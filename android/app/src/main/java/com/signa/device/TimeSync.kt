package com.signa.device

/**
 * Maps a device's clock (e.g. glasses `esp_timer`, µs since boot) onto the app timeline (protocol §6).
 *
 * The app sends its time `t0`, the device replies with `t0` and its time `t1`, the app receives at `t2`:
 * `rtt = t2 − t0`, `offset = t1 − (t0 + rtt/2)`, so `appTime = deviceTime − offset`.
 * Samples are grouped in bursts; each burst keeps its **lowest-RTT** sample (least queueing delay),
 * and drift is tracked between bursts. Thread-safe.
 */
class TimeSync {

    data class Sample(val appSendUs: Long, val deviceUs: Long, val appReceiveUs: Long) {
        val rttUs: Long get() = appReceiveUs - appSendUs
        val offsetUs: Long get() = deviceUs - (appSendUs + rttUs / 2)
    }

    /** Result of the latest burst. [errorBoundUs] = rtt/2: the true offset is within ± this. */
    data class Estimate(val offsetUs: Long, val errorBoundUs: Long, val atAppUs: Long, val driftPpm: Double?)

    private val burst = mutableListOf<Sample>()

    @Volatile
    var estimate: Estimate? = null
        private set

    @Synchronized
    fun add(sample: Sample) {
        if (sample.rttUs < 0) return // clock went backwards or a mismatched reply: unusable
        burst += sample
    }

    /** Closes the current burst. Returns false (and keeps the previous estimate) if it had no samples. */
    @Synchronized
    fun finishBurst(): Boolean {
        val best = burst.minByOrNull { it.rttUs } ?: return false
        burst.clear()
        val previous = estimate
        val drift = previous?.let {
            val dt = best.appSendUs - it.atAppUs
            if (dt > 0) (best.offsetUs - it.offsetUs) * 1e6 / dt else null
        }
        estimate = Estimate(best.offsetUs, best.rttUs / 2, best.appSendUs, drift)
        return true
    }

    @Synchronized
    fun reset() {
        burst.clear()
        estimate = null
    }

    /** Device time → app time, or null before the first sync (callers drop the frame, never guess). */
    fun toAppUs(deviceUs: Long): Long? = estimate?.let { deviceUs - it.offsetUs }
}
