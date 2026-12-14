package com.signa.data

import com.signa.gesture.Decision
import com.signa.perception.HandSide
import com.signa.perception.LandmarkFrame
import java.io.BufferedWriter
import java.io.File
import kotlin.math.roundToLong

/**
 * Consent recorded for one session (AGENTS.md §7, pilot doc §7). Landmark logging needs
 * [landmarks]; a minor also needs [guardianConsent].
 *
 * @property participantId a pseudonym chosen by the session runner, never a real name.
 * @property frames "save raw camera frames for this session" (task D1 §4.6), asked separately and
 *   off by default. Never allowed for a minor until the data policy for minors exists.
 */
data class Consent(
    val landmarks: Boolean,
    val trainingUse: Boolean,
    val minor: Boolean,
    val guardianConsent: Boolean,
    val participantId: String,
    val frames: Boolean = false,
) {
    /** True if this consent allows landmark logging at all. */
    val allowsLogging: Boolean get() = landmarks && (!minor || guardianConsent)

    /** True if raw frames may be saved: logging allowed, frames ticked, and not a minor (D1 §4.6). */
    val allowsFrames: Boolean get() = allowsLogging && frames && !minor
}

/** Session details written as the first line of the log. */
data class SessionInfo(
    val sessionId: String,
    val appVersion: String,
    val deviceModel: String,
    val androidVersion: Int,
    val startedUs: Long,
    val consent: Consent,
    /** Capture-session details (task D1 §4.7: camera side, lighting…); empty for ordinary sessions. */
    val details: Map<String, Any?> = emptyMap(),
)

/** The user's ✓/✗ on a recognition. [actual] is the right sign when the verdict is wrong, if known. */
data class Verdict(val correct: Boolean, val actual: String?)

/**
 * Session log format (M1 §3.7, v2 from task D1 §4.5): JSON Lines, one session per file. Line types:
 * - `session`: first line; app/device details, schema versions, consent, optional capture details.
 * - `frame`: landmarks of one frame, capture time on the app timeline (`t_us`). No pixels.
 * - `recognition`: a recognizer output and the decision taken.
 * - `label`: the user's confirm/correct for a recognition's time window.
 * - v2, guided capture (D1): `prompt` (a sign shown to the signer), `clip` (the cut-out sign for a
 *   prompt and its status), `mark` (a later redo/bad mark on a prompt's clip), `jpeg` (byte range of
 *   one raw frame in the session's `glasses.jpgs`), `end` (last line of a capture session, totals).
 *   A v1 reader that skips unknown line types reads v2 files.
 *
 * Coordinates are MediaPipe's (fractions of the upright image, z relative to the wrist), rounded to
 * 5 decimals; normalization is not applied, so logs stay useful if normalization changes.
 */
object SessionLogFormat {
    const val SCHEMA = "signa.session/2"

    fun session(info: SessionInfo): String = Json.write(
        linkedMapOf<String, Any?>(
            "type" to "session",
            "schema" to SCHEMA,
            "session_id" to info.sessionId,
            "app_version" to info.appVersion,
            "device_model" to info.deviceModel,
            "android_sdk" to info.androidVersion,
            "protocol_version" to com.signa.protocol.Protocol.VERSION,
            "started_us" to info.startedUs,
            "consent" to linkedMapOf(
                "landmarks" to info.consent.landmarks,
                "video" to info.consent.allowsFrames,
                "training_use" to info.consent.trainingUse,
                "minor" to info.consent.minor,
                "guardian_consent" to info.consent.guardianConsent,
                "participant" to info.consent.participantId,
            ),
        ).apply { if (info.details.isNotEmpty()) put("details", info.details) },
    )

    fun frame(f: LandmarkFrame): String = Json.write(
        linkedMapOf(
            "type" to "frame",
            "t_us" to f.timestampUs,
            "src" to f.sourceId,
            "ts_quality" to f.timestampQuality.name,
            "w" to f.imageWidth,
            "h" to f.imageHeight,
            "hands" to f.hands.map { h ->
                linkedMapOf(
                    "side" to sideName(h.side),
                    "score" to r(h.score),
                    "lm" to h.landmarks.map { listOf(r(it.x), r(it.y), r(it.z)) },
                )
            },
            "face" to f.face?.let { face ->
                linkedMapOf("t_us" to face.timestampUs, "lm" to face.landmarks.map { listOf(r(it.x), r(it.y), r(it.z)) })
            },
        ),
    )

    fun recognition(atUs: Long, label: String, confidence: Float, startUs: Long, endUs: Long, decision: Decision): String =
        Json.write(
            linkedMapOf(
                "type" to "recognition",
                "t_us" to atUs,
                "label" to label,
                "confidence" to r(confidence),
                "start_us" to startUs,
                "end_us" to endUs,
                "decision" to decision.name.lowercase(),
            ),
        )

    fun label(atUs: Long, predicted: String, startUs: Long, endUs: Long, verdict: Verdict): String = Json.write(
        linkedMapOf(
            "type" to "label",
            "t_us" to atUs,
            "start_us" to startUs,
            "end_us" to endUs,
            "predicted" to predicted,
            "verdict" to if (verdict.correct) "correct" else "wrong",
            "actual" to if (verdict.correct) predicted else verdict.actual,
        ),
    )

    /** A sign shown to the signer. [id] is unique in the session and names the clip that follows. */
    fun prompt(shownUs: Long, id: Int, sign: String, round: Int, repeat: Int): String = Json.write(
        linkedMapOf("type" to "prompt", "t_us" to shownUs, "id" to id, "sign" to sign, "round" to round, "repeat" to repeat),
    )

    /** The clip cut for prompt [promptId]. [startUs]/[endUs] are 0 when no sign was found (missed, not at rest). */
    fun clip(atUs: Long, promptId: Int, sign: String, startUs: Long, endUs: Long, status: String): String = Json.write(
        linkedMapOf(
            "type" to "clip", "t_us" to atUs, "prompt" to promptId, "sign" to sign,
            "start_us" to startUs, "end_us" to endUs, "status" to status,
        ),
    )

    /** A later mark on prompt [promptId]'s clip: `redo` (signer asked to repeat it) or `bad` (review). */
    fun mark(atUs: Long, promptId: Int, mark: String): String = Json.write(
        linkedMapOf("type" to "mark", "t_us" to atUs, "prompt" to promptId, "mark" to mark),
    )

    /** One raw frame: bytes [offset] until [offset]+[length] of `glasses.jpgs`, captured at [captureUs]. */
    fun jpeg(captureUs: Long, seq: Long, src: String, offset: Long, length: Int): String = Json.write(
        linkedMapOf("type" to "jpeg", "t_us" to captureUs, "seq" to seq, "src" to src, "off" to offset, "len" to length),
    )

    /** Last line of a capture session: lets tools check the session is complete (D1 §4.5). */
    fun end(atUs: Long, prompts: Int, clipsKept: Int, jpegFrames: Long, jpegBytes: Long): String = Json.write(
        linkedMapOf(
            "type" to "end", "t_us" to atUs, "prompts" to prompts, "clips_kept" to clipsKept,
            "jpeg_frames" to jpegFrames, "jpeg_bytes" to jpegBytes,
        ),
    )

    private fun sideName(s: HandSide) = when (s) {
        HandSide.LEFT -> "Left"
        HandSide.RIGHT -> "Right"
        HandSide.UNKNOWN -> "Unknown"
    }

    private fun r(v: Float): Double = (v * 100_000.0).roundToLong() / 100_000.0
}

/**
 * Writes one session to `dir/session-<id>.jsonl`. Refuses to start without logging consent.
 * Thread-safe; writes are buffered and flushed on [recognition], [label] and [close].
 */
class SessionRecorder private constructor(val file: File, private val out: BufferedWriter) {

    fun frame(f: LandmarkFrame) = line(SessionLogFormat.frame(f), flush = false)

    fun recognition(atUs: Long, label: String, confidence: Float, startUs: Long, endUs: Long, decision: Decision) =
        line(SessionLogFormat.recognition(atUs, label, confidence, startUs, endUs, decision), flush = true)

    fun label(atUs: Long, predicted: String, startUs: Long, endUs: Long, verdict: Verdict) =
        line(SessionLogFormat.label(atUs, predicted, startUs, endUs, verdict), flush = true)

    fun prompt(shownUs: Long, id: Int, sign: String, round: Int, repeat: Int) =
        line(SessionLogFormat.prompt(shownUs, id, sign, round, repeat), flush = true)

    fun clip(atUs: Long, promptId: Int, sign: String, startUs: Long, endUs: Long, status: String) =
        line(SessionLogFormat.clip(atUs, promptId, sign, startUs, endUs, status), flush = true)

    fun mark(atUs: Long, promptId: Int, mark: String) = line(SessionLogFormat.mark(atUs, promptId, mark), flush = true)

    fun jpeg(captureUs: Long, seq: Long, src: String, offset: Long, length: Int) =
        line(SessionLogFormat.jpeg(captureUs, seq, src, offset, length), flush = false)

    fun end(atUs: Long, prompts: Int, clipsKept: Int, jpegFrames: Long, jpegBytes: Long) =
        line(SessionLogFormat.end(atUs, prompts, clipsKept, jpegFrames, jpegBytes), flush = true)

    /** Writes buffered lines to disk; capture sessions call it about once a second (D1 §4.5). */
    @Synchronized
    fun flush() {
        if (!closed) out.flush()
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        out.close()
    }

    private var closed = false

    @Synchronized
    private fun line(json: String, flush: Boolean) {
        if (closed) return
        out.write(json)
        out.write("\n")
        if (flush) out.flush()
    }

    companion object {
        /** Throws [IllegalStateException] if [info]'s consent does not allow landmark logging. */
        fun start(dir: File, info: SessionInfo, fileName: String = "session-${info.sessionId}.jsonl"): SessionRecorder {
            check(info.consent.allowsLogging) { "no consent for landmark logging" }
            require(info.sessionId.matches(Regex("[A-Za-z0-9_-]+"))) { "session id must be file-name safe" }
            dir.mkdirs()
            val file = File(dir, fileName)
            check(!file.exists()) { "session file already exists" }
            val out = file.bufferedWriter()
            out.write(SessionLogFormat.session(info))
            out.write("\n")
            out.flush()
            return SessionRecorder(file, out)
        }
    }
}
