package com.signa.gesture

import com.signa.fusion.ImuSample
import com.signa.perception.LandmarkFrame

/**
 * A recognized sign over a time window (M1 §3.5). Times are capture times on the app timeline.
 *
 * @property confidence 0..1. How it is computed is up to the recognizer, but higher must mean more
 *   certain; [ConfidencePolicy] decides what is good enough to speak.
 */
data class Recognition(val label: String, val confidence: Float, val startUs: Long, val endUs: Long)

/**
 * Every sign recognizer implements this (AGENTS.md rule 5: model-agnostic). The template matcher,
 * and later learned models, plug in here without changes elsewhere.
 */
interface GestureRecognizer {
    /** Short id for logs, e.g. "template-nn/1". */
    val id: String

    /**
     * @param window landmark frames in capture-time order, oldest first.
     * @param imu wristband samples covering the same time, oldest first; empty when no wristband
     *   (AGENTS.md rule 3). Unused in M1.
     * @return a recognition only when the recognizer's own evidence rule is met; never from a single frame.
     */
    fun recognize(window: List<LandmarkFrame>, imu: List<ImuSample> = emptyList()): Recognition?
}

/** What the app does with a recognition: speak it, or ask the signer to repeat (rule 7). */
enum class Decision { ACCEPT, REPEAT }

/** Signs whose mistakes cost more need more confidence (rule 7: numbers, names, prices, medical). */
enum class SignCategory { GENERAL, NUMBER, NAME, PRICE, MEDICAL }

/**
 * Rule 7: low confidence asks for clarification; it never fills the gap with a guess.
 * Thresholds are starting values, **not tuned on data**; the pilot (P1 §5) measures them.
 */
data class ConfidencePolicy(val general: Float = 0.5f, val strict: Float = 0.75f) {
    init {
        require(general in 0f..1f && strict in general..1f) { "need 0 ≤ general ≤ strict ≤ 1" }
    }

    fun decide(r: Recognition, category: SignCategory): Decision {
        val need = if (category == SignCategory.GENERAL) general else strict
        return if (r.confidence >= need) Decision.ACCEPT else Decision.REPEAT
    }
}
