package com.signa.gesture

import com.signa.perception.LandmarkFrame

/** Thresholds for [ClipCutter] (task D1 §4.3). First guesses, to be tuned on the first sessions. */
data class ClipCutterConfig(
    /** Hands must be present this long in total before a clip counts as started (filters flickers). */
    val minPresenceUs: Long = 300_000,
    /** Hands absent this long ends the clip (and cancels a start that wasn't confirmed yet). */
    val endGapUs: Long = 500_000,
    /** Kept before the first frame with hands. */
    val preRollUs: Long = 300_000,
    /** Kept after the last frame with hands. */
    val postRollUs: Long = 200_000,
    /** No confirmed start this long after arming: the prompt is missed. */
    val startTimeoutUs: Long = 6_000_000,
    /** A clip longer than this is cut and marked too long. */
    val maxClipUs: Long = 6_000_000,
)

/** How a clip ended. Names are written to the session log's `clip` lines. */
enum class ClipStatus(val logName: String) {
    KEPT("kept"),
    MISSED("missed"),
    TOO_LONG("too_long"),
    NOT_AT_REST("not_at_rest"),
}

/** Result of one armed cut. [startUs]/[endUs] are 0 when no sign was found. */
data class CutClip(val status: ClipStatus, val startUs: Long, val endUs: Long)

/**
 * Finds **when** a sign happened, from hand presence alone (task D1 §4.3). From the wearer's view the
 * rest position is hands out of the picture, so a sign starts when hands enter and ends when they
 * leave. **Which** sign it was comes from the prompt; this never labels anything (rule 7).
 *
 * Use: [arm] when the countdown ends, then feed every perception frame to [onFrame] (and the time to
 * [onTime] when frames may stop, e.g. the stream drops); a non-null result ends the cut. Pure logic,
 * timestamps only, one thread.
 */
class ClipCutter(private val config: ClipCutterConfig = ClipCutterConfig()) {
    private enum class State { IDLE, ARMED, RECORDING }

    private var state = State.IDLE
    private var armUs = 0L
    private var firstFrameSeen = false
    private var candidateStartUs = -1L // first frame with hands of the current candidate start
    private var presenceUs = 0L // hands-present time accumulated since candidateStartUs
    private var lastFrameUs = -1L
    private var lastHandsUs = -1L
    private var startUs = 0L

    val isArmed: Boolean get() = state != State.IDLE

    /** True once a start has been confirmed (the signer is signing). */
    val isRecording: Boolean get() = state == State.RECORDING

    /** Starts a new cut at [atUs] (when the countdown ended). Cancels any cut in progress. */
    fun arm(atUs: Long) {
        state = State.ARMED
        armUs = atUs
        firstFrameSeen = false
        candidateStartUs = -1
        presenceUs = 0
        lastFrameUs = -1
        lastHandsUs = -1
        startUs = 0
    }

    fun cancel() {
        state = State.IDLE
    }

    fun onFrame(frame: LandmarkFrame): CutClip? = step(frame.timestampUs, frame.hands.isNotEmpty())

    /** Advances time without a frame; ends the cut on timeouts. */
    fun onTime(nowUs: Long): CutClip? {
        if (state == State.IDLE) return null
        return checkTimeouts(nowUs)
    }

    private fun step(t: Long, hands: Boolean): CutClip? {
        if (state == State.IDLE || t < armUs) return null
        if (!firstFrameSeen) {
            firstFrameSeen = true
            if (hands) return finish(CutClip(ClipStatus.NOT_AT_REST, 0, 0))
        }
        val dt = if (lastFrameUs >= 0) t - lastFrameUs else 0
        when (state) {
            State.ARMED -> if (hands) {
                if (candidateStartUs < 0) {
                    candidateStartUs = t
                    presenceUs = 0
                } else if (lastHandsUs == lastFrameUs) {
                    presenceUs += dt // present on both frames: count the interval
                }
                lastHandsUs = t
                if (presenceUs >= config.minPresenceUs) {
                    state = State.RECORDING
                    startUs = candidateStartUs
                }
            }
            State.RECORDING -> if (hands) lastHandsUs = t
            State.IDLE -> Unit
        }
        lastFrameUs = t
        return checkTimeouts(t)
    }

    private fun checkTimeouts(now: Long): CutClip? = when (state) {
        State.ARMED -> when {
            now - armUs >= config.startTimeoutUs -> finish(CutClip(ClipStatus.MISSED, 0, 0))
            candidateStartUs >= 0 && now - lastHandsUs >= config.endGapUs -> { // a flicker, not a sign
                candidateStartUs = -1
                presenceUs = 0
                null
            }
            else -> null
        }
        State.RECORDING -> when {
            now - lastHandsUs >= config.endGapUs ->
                finish(CutClip(ClipStatus.KEPT, startUs - config.preRollUs, minOf(lastHandsUs + config.postRollUs, now)))
            now - startUs >= config.maxClipUs -> finish(CutClip(ClipStatus.TOO_LONG, startUs - config.preRollUs, now))
            else -> null
        }
        State.IDLE -> null
    }

    private fun finish(clip: CutClip): CutClip {
        state = State.IDLE
        return clip
    }
}
