package com.signa.device

/** Median and 95th percentile over the last [windowSize] values (e.g. capture → received, µs). */
class LatencyStats(private val windowSize: Int = 200) {
    private val values = ArrayDeque<Long>(windowSize)

    @Synchronized
    fun add(us: Long) {
        values.addLast(us)
        if (values.size > windowSize) values.removeFirst()
    }

    @Synchronized
    fun snapshot(): Summary? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        fun pct(p: Double) = sorted[((sorted.size - 1) * p).toInt()]
        return Summary(medianUs = pct(0.5), p95Us = pct(0.95), count = sorted.size)
    }

    @Synchronized
    fun clear() = values.clear()

    data class Summary(val medianUs: Long, val p95Us: Long, val count: Int)
}
