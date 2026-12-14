package com.signa.perception

/**
 * Settings for [HandPerception]. Confidence values are MediaPipe's own defaults (0.5);
 * SIGNĀ's "never guess" rule is applied later, in the gesture engine, not here.
 */
data class PerceptionConfig(
    val numHands: Int = 2,
    val minHandDetectionConfidence: Float = 0.5f,
    val minHandPresenceConfidence: Float = 0.5f,
    val minTrackingConfidence: Float = 0.5f,
    /** Run MediaPipe Face Landmarker too, for logging face data later. Off by default. */
    val faceEnabled: Boolean = false,
    /**
     * Try the GPU first, fall back to CPU if it can't be created. Off by default: on the Galaxy A12
     * (SM-A125F), glasses QVGA, no hands in view, the CPU gave 11.4-12.5 perception fps at
     * 80-122 ms per frame vs GPU 9.3-10.6 fps at 110-190 ms (measured 2026-12-11). Faster phones
     * may do better on GPU; re-measure on the pilot phone.
     */
    val preferGpu: Boolean = false,
    val handModelAsset: String = HAND_MODEL_ASSET,
    val faceModelAsset: String = FACE_MODEL_ASSET,
) {
    companion object {
        /** See docs/decisions/EDL-006 for source and version. */
        const val HAND_MODEL_ASSET = "hand_landmarker.task"
        const val FACE_MODEL_ASSET = "face_landmarker.task"
    }
}

enum class ComputeDelegate { GPU, CPU }
