package com.signa.gesture

import com.signa.perception.LandmarkFrame

/**
 * Feeds frames one at a time into a [GestureRecognizer] over a sliding time window, and makes sure
 * each recognition is reported once: frames used by a recognition are never reused, and the same
 * sign is not reported again until [repeatGapUs] has passed (holding a sign is not repeating it).
 * Not thread-safe; call from one coroutine.
 */
class RecognitionStream(
    private val recognizer: GestureRecognizer,
    private val windowUs: Long = 1_000_000,
    private val repeatGapUs: Long = 1_500_000,
) {
    private val frames = ArrayDeque<LandmarkFrame>()
    private var last: Recognition? = null

    fun onFrame(frame: LandmarkFrame): Recognition? {
        if (frames.isNotEmpty() && frame.timestampUs <= frames.last().timestampUs) return null // out of order
        frames.addLast(frame)
        val from = frame.timestampUs - windowUs
        while (frames.isNotEmpty() && frames.first().timestampUs < from) frames.removeFirst()
        val r = recognizer.recognize(frames.toList()) ?: return null
        val prev = last
        // Everything up to the end of this recognition is used up, reported or not.
        while (frames.isNotEmpty() && frames.first().timestampUs <= r.endUs) frames.removeFirst()
        last = r
        if (prev != null && prev.label == r.label && r.startUs - prev.endUs < repeatGapUs) return null
        return r
    }

    fun reset() {
        frames.clear()
        last = null
    }
}
