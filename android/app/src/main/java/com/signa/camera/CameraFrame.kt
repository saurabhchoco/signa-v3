package com.signa.camera

import android.graphics.Bitmap

/**
 * One frame from a [CameraSource].
 *
 * @property sourceId the [CameraSource.sourceId] that produced it.
 * @property seq per-collection counter, starts at 0; gaps mean frames were dropped upstream.
 * @property captureTimeUs capture time on the app timeline ([AppClock]), microseconds.
 * @property timestampQuality whether [captureTimeUs] is the device's own capture time or an estimate.
 * @property bitmap ARGB_8888 pixels in **sensor orientation** (not rotated, not mirrored).
 * @property rotationDegrees clockwise rotation (0/90/180/270) that makes [bitmap] upright.
 * @property mirrored true if the image should be shown mirrored (front camera), for display only.
 */
class CameraFrame(
    val sourceId: String,
    val seq: Long,
    val captureTimeUs: Long,
    val timestampQuality: TimestampQuality,
    val bitmap: Bitmap,
    val rotationDegrees: Int,
    val mirrored: Boolean,
) {
    val width: Int get() = bitmap.width
    val height: Int get() = bitmap.height
}
