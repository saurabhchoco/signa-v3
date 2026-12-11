package com.signa.gesture

/** One frame's best match: [label] null when nothing matched well enough (or no hands). */
data class FrameMatch(val timestampUs: Long, val label: String?, val confidence: Float)

/**
 * How many frames must agree before a sign is accepted (M1 §3.5). Never a single frame: both
 * rules need at least 2 agreeing frames.
 */
sealed interface WindowRule {
    /** Accept a label seen in at least [frames] consecutive frames. The most recent such run wins. */
    data class Consecutive(val frames: Int = 6) : WindowRule {
        init {
            require(frames >= 2) { "a sign needs at least 2 consecutive frames" }
        }
    }

    /**
     * Accept the label seen in at least [fraction] of the window's frames and at least [minFrames]
     * frames. Frames with no match count against it. A tie between two labels accepts neither.
     */
    data class Majority(val fraction: Float = 0.6f, val minFrames: Int = 6) : WindowRule {
        init {
            require(minFrames >= 2) { "a sign needs at least 2 agreeing frames" }
            require(fraction > 0.5f && fraction <= 1f) { "fraction must be a real majority (0.5, 1]" }
        }
    }
}

/**
 * Applies [rule] to per-frame matches (oldest first). Returns the accepted label's frames as a
 * [Recognition]: confidence is the mean over the agreeing frames, start/end their capture times.
 */
fun WindowRule.apply(matches: List<FrameMatch>): Recognition? = when (this) {
    is WindowRule.Consecutive -> {
        var best: List<FrameMatch>? = null
        var run = mutableListOf<FrameMatch>()
        for (m in matches) {
            if (m.label != null && run.isNotEmpty() && run.last().label == m.label) {
                run += m
            } else {
                run = if (m.label != null) mutableListOf(m) else mutableListOf()
            }
            if (run.size >= frames) best = run.toList()
        }
        best?.toRecognition()
    }
    is WindowRule.Majority -> {
        val counts = matches.mapNotNull { it.label }.groupingBy { it }.eachCount()
        val top = counts.maxByOrNull { it.value }
        when {
            top == null -> null
            counts.count { it.value == top.value } > 1 -> null // tie: not sure
            top.value < minFrames -> null
            top.value < fraction * matches.size -> null
            else -> matches.filter { it.label == top.key }.toRecognition()
        }
    }
}

private fun List<FrameMatch>.toRecognition() =
    Recognition(first().label!!, (sumOf { it.confidence.toDouble() } / size).toFloat(), first().timestampUs, last().timestampUs)
