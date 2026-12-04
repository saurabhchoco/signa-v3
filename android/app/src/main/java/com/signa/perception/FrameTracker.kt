package com.signa.perception

/**
 * Bookkeeping between camera frames and MediaPipe LIVE_STREAM results, which only carry a
 * millisecond timestamp and must be fed strictly increasing timestamps.
 *
 * Not thread-safe; callers synchronize.
 */
class FrameTracker(private val maxPending: Int = 8) {

    data class Pending(val captureTimeUs: Long, val submittedAtUs: Long)

    private var lastMs = Long.MIN_VALUE
    private val pending = LinkedHashMap<Long, Pending>()

    /**
     * Registers a frame about to be sent to MediaPipe.
     * @return its MediaPipe timestamp (ms), or null if the frame must be skipped because its
     *   millisecond is not later than the previous frame's.
     */
    fun admit(captureTimeUs: Long, nowUs: Long): Long? {
        val ms = Math.floorDiv(captureTimeUs, 1_000L)
        if (ms <= lastMs) return null
        lastMs = ms
        pending[ms] = Pending(captureTimeUs, nowUs)
        while (pending.size > maxPending) pending.remove(pending.keys.first())
        return ms
    }

    /**
     * Matches a result back to its frame. Frames older than [ms] are forgotten: MediaPipe
     * dropped them, and results never arrive out of order.
     */
    fun complete(ms: Long): Pending? {
        val match = pending.remove(ms)
        pending.keys.removeAll { it < ms }
        return match
    }

    val pendingCount: Int get() = pending.size
}
