package com.signa.camera

/**
 * Frames per second over the last [windowSize] capture timestamps.
 * Uses capture times, so it measures what the camera delivers, not UI refresh.
 */
class FrameRateMeter(private val windowSize: Int = 30) {

    init {
        require(windowSize >= 2) { "windowSize must be at least 2" }
    }

    private val times = ArrayDeque<Long>(windowSize)

    /** Records a frame and returns the current rate, or null until two frames have been seen. */
    fun onFrame(captureTimeUs: Long): Double? {
        if (times.isNotEmpty() && captureTimeUs <= times.last()) times.clear()
        times.addLast(captureTimeUs)
        if (times.size > windowSize) times.removeFirst()
        return fps
    }

    val fps: Double?
        get() {
            if (times.size < 2) return null
            val spanUs = times.last() - times.first()
            return (times.size - 1) * 1_000_000.0 / spanUs
        }
}
