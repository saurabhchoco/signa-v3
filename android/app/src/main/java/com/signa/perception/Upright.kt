package com.signa.perception

import android.graphics.Bitmap
import android.graphics.Matrix

/** Width and height of an image after rotating it by [rotationDegrees] (multiple of 90). */
fun uprightSize(width: Int, height: Int, rotationDegrees: Int): Pair<Int, Int> {
    require(rotationDegrees % 90 == 0) { "rotation must be a multiple of 90, got $rotationDegrees" }
    val quarterTurns = Math.floorMod(rotationDegrees / 90, 4)
    return if (quarterTurns % 2 == 0) width to height else height to width
}

/**
 * Rotates [bitmap] clockwise by [rotationDegrees] so it is upright. Never mirrors: MediaPipe
 * handedness is correct only for un-mirrored images. Returns [bitmap] itself when no rotation is needed.
 */
fun uprightBitmap(bitmap: Bitmap, rotationDegrees: Int): Bitmap {
    if (Math.floorMod(rotationDegrees, 360) == 0) return bitmap
    val m = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
}
