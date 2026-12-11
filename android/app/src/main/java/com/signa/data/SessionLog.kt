package com.signa.data

import com.signa.perception.HandSide
import com.signa.perception.LandmarkFrame
import java.io.BufferedWriter
import java.io.File
import kotlin.math.roundToLong

/**
 * Consent recorded for one session (AGENTS.md §7, pilot doc §7). Landmark logging needs
 * [landmarks]; a minor also needs [guardianConsent]. This app never stores raw video, so there is
 * no video flag here: video recording would be a separate feature with its own consent.
 *
 * @property participantId a pseudonym chosen by the session runner, never a real name.
 */
data class Consent(
    val landmarks: Boolean,
    val trainingUse: Boolean,
    val minor: Boolean,
    val guardianConsent: Boolean,
    val participantId: String,
) {
    /** True if this consent allows landmark logging at all. */
    val allowsLogging: Boolean get() = landmarks && (!minor || guardianConsent)
}

/** Session details written as the first line of the log. */
data class SessionInfo(
    val sessionId: String,
    val appVersion: String,
    val deviceModel: String,
    val androidVersion: Int,
    val startedUs: Long,
    val consent: Consent,
)

/** What the app did with a recognition: spoke it, or asked to repeat (rule 7). */
enum class Decision { ACCEPT, REPEAT }

/** The user's ✓/✗ on a recognition. [actual] is the right sign when the verdict is wrong, if known. */
data class Verdict(val correct: Boolean, val actual: String?)

/**
 * Session log format (M1 §3.7): JSON Lines, one session per file. Line types:
 * - `session`: first line; app/device details, schema versions, consent.
 * - `frame`: landmarks of one frame, capture time on the app timeline (`t_us`). No pixels.
 * - `recognition`: a recognizer output and the decision taken.
 * - `label`: the user's confirm/correct for a recognition's time window.
 *
 * Coordinates are MediaPipe's (fractions of the upright image, z relative to the wrist), rounded to
 * 5 decimals; normalization is not applied, so logs stay useful if normalization changes.
 */
object SessionLogFormat {
    const val SCHEMA = "signa.session/1"

    fun session(info: SessionInfo): String = Json.write(
        linkedMapOf(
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
                "video" to false,
                "training_use" to info.consent.trainingUse,
                "minor" to info.consent.minor,
                "guardian_consent" to info.consent.guardianConsent,
                "participant" to info.consent.participantId,
            ),
        ),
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
        fun start(dir: File, info: SessionInfo): SessionRecorder {
            check(info.consent.allowsLogging) { "no consent for landmark logging" }
            require(info.sessionId.matches(Regex("[A-Za-z0-9_-]+"))) { "session id must be file-name safe" }
            dir.mkdirs()
            val file = File(dir, "session-${info.sessionId}.jsonl")
            check(!file.exists()) { "session file already exists" }
            val out = file.bufferedWriter()
            out.write(SessionLogFormat.session(info))
            out.write("\n")
            out.flush()
            return SessionRecorder(file, out)
        }
    }
}
