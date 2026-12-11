package com.signa.perception

import com.signa.camera.TimestampQuality

/**
 * One landmark. [x] and [y] are normalized to the **upright** image (0..1, origin top-left,
 * not mirrored). [z] is depth relative to the wrist (hands) or face centre, same scale as x.
 */
data class Landmark(val x: Float, val y: Float, val z: Float)

/** Which of the signer's hands, as MediaPipe reports it for an un-mirrored image. */
enum class HandSide {
    LEFT, RIGHT, UNKNOWN;

    companion object {
        /** MediaPipe category names are "Left" / "Right". Anything else is [UNKNOWN]. */
        fun fromMediaPipe(categoryName: String?): HandSide = when (categoryName?.lowercase()) {
            "left" -> LEFT
            "right" -> RIGHT
            else -> UNKNOWN
        }
    }
}

/** A detected hand: 21 landmarks in MediaPipe order (0 = wrist). */
data class Hand(
    val side: HandSide,
    /** Handedness classification score, 0..1. */
    val score: Float,
    val landmarks: List<Landmark>,
) {
    init {
        require(landmarks.size == LANDMARK_COUNT) { "a hand has $LANDMARK_COUNT landmarks, got ${landmarks.size}" }
    }

    companion object {
        const val LANDMARK_COUNT = 21
    }
}

/**
 * Face landmarks (optional, off by default). Face results run on their own and may come from a
 * slightly different frame than the hands, so they carry their own capture time.
 */
data class Face(val timestampUs: Long, val landmarks: List<Landmark>)

/**
 * Perception output for one camera frame: the input to the gesture engine and the data logger.
 *
 * @property timestampUs capture time of the frame, app timeline (see `AppClock`).
 * @property imageWidth width in pixels of the upright image the landmarks refer to.
 * @property imageHeight height in pixels of that image. x and y are fractions of these two
 *   (different) lengths, so use both to measure distances or angles (see `HandNormalizer`).
 * @property hands 0..numHands hands; empty when none were found.
 * @property face latest face result, or null when face tracking is off or found nothing.
 */
data class LandmarkFrame(
    val timestampUs: Long,
    val sourceId: String,
    val timestampQuality: TimestampQuality,
    val imageWidth: Int,
    val imageHeight: Int,
    val hands: List<Hand>,
    val face: Face? = null,
)
