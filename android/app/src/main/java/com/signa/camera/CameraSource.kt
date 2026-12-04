package com.signa.camera

import kotlinx.coroutines.flow.Flow

/**
 * A source of camera frames: phone camera, glasses (M2), counter camera (later).
 *
 * Keep this interface stable (AGENTS.md §5). Perception depends only on this,
 * never on a concrete source, so the app works with any subset of cameras.
 */
interface CameraSource {

    /** Stable id written to logs as `src`, e.g. `phone_cam`, `glasses_cam`. */
    val sourceId: String

    /**
     * Cold flow of frames. Collecting starts capture; cancelling the collector stops it.
     *
     * - Every frame carries its **capture** time on the app timeline ([AppClock]), not its arrival time.
     * - Latest frame wins: a slow collector gets the newest frame, older ones are dropped, never queued.
     * - Fails with [CameraUnavailableException] if the camera cannot be opened.
     */
    fun frames(): Flow<CameraFrame>
}

class CameraUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)
