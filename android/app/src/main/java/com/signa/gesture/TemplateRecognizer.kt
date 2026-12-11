package com.signa.gesture

import com.signa.fusion.ImuSample
import com.signa.perception.LandmarkFrame

/**
 * Hand shape of one frame for template matching: normalized points per hand, and where the left
 * wrist is relative to the right one (in palm sizes) when both hands are present.
 */
data class HandShapes(val right: List<Vec3>?, val left: List<Vec3>?, val leftFromRight: Vec3?) {
    val hasHands: Boolean get() = right != null || left != null

    companion object {
        fun of(f: NormalizedFrame): HandShapes {
            val r = f.right
            val l = f.left
            val offset = if (r != null && l != null) (l.wrist - r.wrist) / ((r.palmSize + l.palmSize) / 2f) else null
            return HandShapes(r?.points, l?.points, offset)
        }
    }
}

/** One recorded example of a sign. A sign usually has many samples (frames of a recording). */
data class TemplateSample(val label: String, val shapes: HandShapes)

/** Tuning for [TemplateRecognizer]. Starting values, **not tuned on data** (P1 §5 measures them). */
data class TemplateConfig(
    /** Above this distance (mean landmark distance, in palm sizes) a frame matches nothing. */
    val maxDistance: Float = 0.5f,
    /** Weight of the two-hand placement difference (in palm sizes) added to the distance. */
    val placementWeight: Float = 0.2f,
    val rule: WindowRule = WindowRule.Majority(),
)

/**
 * Baseline recognizer (M1 §3.5): nearest-neighbour over recorded hand shapes, frame by frame, then
 * a window rule so one matching frame never triggers a sign.
 *
 * Per-frame confidence is the margin between the best sign and the next-best *different* sign:
 * `(d2 − d1) / d2`, with `d2` capped at [TemplateConfig.maxDistance] (so a lone sign still needs to
 * be close). It compares shapes, not motion, so it suits static or slowly moving signs; it is a
 * baseline and test harness, not the pilot recognizer (P1 §8). Not thread-safe.
 */
class TemplateRecognizer(
    samples: List<TemplateSample>,
    private val config: TemplateConfig = TemplateConfig(),
) : GestureRecognizer {
    override val id = "template-nn/1"

    private val samples = samples.filter { it.shapes.hasHands }

    // Per-frame matches, keyed by capture time but only reused for the very same frame object:
    // consecutive windows overlap almost entirely, so most frames are matched once.
    private val cache = HashMap<Long, Pair<LandmarkFrame, FrameMatch>>()

    override fun recognize(window: List<LandmarkFrame>, imu: List<ImuSample>): Recognition? {
        if (samples.isEmpty() || window.isEmpty()) return null
        val matches = window.map { f ->
            cache[f.timestampUs]?.takeIf { it.first === f }?.second
                ?: match(f.timestampUs, HandShapes.of(HandNormalizer.normalize(f))).also { cache[f.timestampUs] = f to it }
        }
        val keep = window.mapTo(HashSet()) { it.timestampUs }
        cache.keys.retainAll(keep)
        return config.rule.apply(matches)
    }

    /** Best match for one frame's shapes. */
    fun match(timestampUs: Long, shapes: HandShapes): FrameMatch {
        if (!shapes.hasHands) return FrameMatch(timestampUs, null, 0f)
        var d1 = Float.POSITIVE_INFINITY
        var best: String? = null
        val bestPerLabel = HashMap<String, Float>()
        for (s in samples) {
            val d = distance(shapes, s.shapes)
            if (d < (bestPerLabel[s.label] ?: Float.POSITIVE_INFINITY)) bestPerLabel[s.label] = d
            if (d < d1) { d1 = d; best = s.label }
        }
        if (best == null || d1 > config.maxDistance) return FrameMatch(timestampUs, null, 0f)
        val d2 = minOf(bestPerLabel.filterKeys { it != best }.values.minOrNull() ?: Float.POSITIVE_INFINITY, config.maxDistance)
        val confidence = if (d2 <= 0f) 0f else ((d2 - d1) / d2).coerceIn(0f, 1f)
        return FrameMatch(timestampUs, best, confidence)
    }

    /** Mean landmark distance over the hands present, plus placement; infinite if different hands are present. */
    fun distance(a: HandShapes, b: HandShapes): Float {
        if ((a.right == null) != (b.right == null) || (a.left == null) != (b.left == null)) return Float.POSITIVE_INFINITY
        var sum = 0f
        var hands = 0
        if (a.right != null && b.right != null) { sum += meanPointDistance(a.right, b.right); hands++ }
        if (a.left != null && b.left != null) { sum += meanPointDistance(a.left, b.left); hands++ }
        if (hands == 0) return Float.POSITIVE_INFINITY
        var d = sum / hands
        if (a.leftFromRight != null && b.leftFromRight != null) d += config.placementWeight * a.leftFromRight.distanceTo(b.leftFromRight)
        return d
    }

    private fun meanPointDistance(a: List<Vec3>, b: List<Vec3>): Float {
        var s = 0f
        for (i in a.indices) s += a[i].distanceTo(b[i])
        return s / a.size
    }
}

/**
 * Turns a recording of one sign into template samples: frames with hands, evenly thinned to at most
 * [maxSamples] so a long recording doesn't outweigh other signs.
 */
object TemplateCapture {
    fun samples(label: String, frames: List<LandmarkFrame>, maxSamples: Int = 20): List<TemplateSample> {
        require(label.isNotBlank()) { "a sign needs a name" }
        require(maxSamples >= 1)
        val withHands = frames.map { HandShapes.of(HandNormalizer.normalize(it)) }.filter { it.hasHands }
        if (withHands.size <= maxSamples) return withHands.map { TemplateSample(label, it) }
        return List(maxSamples) { i -> TemplateSample(label, withHands[i * withHands.size / maxSamples]) }
    }
}
