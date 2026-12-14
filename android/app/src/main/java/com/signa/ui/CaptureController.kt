package com.signa.ui

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import com.signa.camera.AppClock
import com.signa.data.CaptureMachine
import com.signa.data.CapturePhase
import com.signa.data.CaptureSettings
import com.signa.data.CaptureSink
import com.signa.data.Consent
import com.signa.data.JpegStore
import com.signa.data.Prompt
import com.signa.data.SessionInfo
import com.signa.data.SessionRecorder
import com.signa.device.GlassesServer
import com.signa.gesture.ClipStatus
import com.signa.gesture.CutClip
import com.signa.perception.LandmarkFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One clip of the running session, for the review list (task D1 §4.2 step 6). */
data class CapturedClip(val prompt: Prompt, val status: ClipStatus, val durationUs: Long, val marks: Set<String>)

/** Live numbers for the capture screen. */
data class CaptureStats(
    val sessionId: String = "",
    val promptsShown: Int = 0,
    val kept: Int = 0,
    val leftInRound: Int = 0,
    val round: Int = 0,
    val rounds: Int = 0,
    val jpegFrames: Long = 0,
    val jpegBytes: Long = 0,
    /** Glasses frames that arrived but weren't saved (gaps in the frame index while saving). */
    val jpegGaps: Long = 0,
    /** True if raw frames are being saved (frames consent, glasses source). */
    val savingFrames: Boolean = false,
    val autoPaused: Boolean = false,
)

/**
 * Runs guided capture sessions (task D1): the [CaptureMachine], the session log, and the raw-frame
 * file. Raw JPEGs are taken from [GlassesServer.frames] directly, so every received frame is saved
 * even when perception skips some (D1 rev 2: no change to `CameraFrame` needed).
 *
 * Sessions go to `Android/data/com.signa/files/capture/<id>/` (D1 §4.5), pulled with `adb pull`.
 * [onFrame] is called from the perception collector; the rest from the UI thread.
 */
class CaptureController(context: Context, private val glasses: GlassesServer) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var scope: CoroutineScope? = null

    private var machine: CaptureMachine? = null
    private var recorder: SessionRecorder? = null
    private var jpegs: JpegStore? = null
    private var dir: File? = null
    private var lastJpegIndex = -1L
    private var jpegGaps = 0L
    private val clips = mutableListOf<CapturedClip>()
    private var keyDownAt = 0L

    private val _phase = MutableStateFlow<CapturePhase?>(null)
    /** Null when no capture session is open. */
    val phase: StateFlow<CapturePhase?> = _phase

    private val _stats = MutableStateFlow(CaptureStats())
    val stats: StateFlow<CaptureStats> = _stats

    private val _clips = MutableStateFlow<List<CapturedClip>>(emptyList())
    val reviewClips: StateFlow<List<CapturedClip>> = _clips

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val _lastKey = MutableStateFlow<String?>(null)
    /** Last key received on the capture screen, so any remote can be checked (D1 §4.4). */
    val lastKey: StateFlow<String?> = _lastKey

    val isOpen: Boolean get() = _phase.value != null

    /** Where sessions are written (app-specific external storage), or null if it isn't available. */
    val captureRoot: File? get() = appContext.getExternalFilesDir(null)?.let { File(it, "capture") }

    /** Free space for new sessions, in bytes (shown in the session dialog; warning under 2 GB). */
    fun freeBytes(): Long = captureRoot?.let { it.mkdirs(); it.usableSpace } ?: 0

    /** Opens a session and shows the first prompt. Returns false (with a message) if it can't start. */
    fun start(consent: Consent, details: Map<String, Any?>, settings: CaptureSettings): Boolean = synchronized(lock) start@{
        if (!consent.allowsLogging) {
            _message.value = if (consent.minor && !consent.guardianConsent) "A minor needs guardian consent." else "No consent: nothing is recorded."
            return@start false
        }
        val root = captureRoot ?: run { _message.value = "Storage not available"; return@start false }
        val id = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val sessionDir = File(root, id)
        val version = appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "?"
        val now = AppClock.nowUs()
        val info = SessionInfo(id, version, "${Build.MANUFACTURER} ${Build.MODEL}", Build.VERSION.SDK_INT, now, consent,
            details + mapOf("signs" to settings.signs, "repeats" to settings.repeats))
        val rec = SessionRecorder.start(sessionDir, info, fileName = "session.jsonl")
        val store = if (consent.allowsFrames) JpegStore.create(sessionDir, consent) else null
        val m = CaptureMachine(settings, Sink(rec))
        recorder = rec
        jpegs = store
        dir = sessionDir
        machine = m
        clips.clear()
        _clips.value = emptyList()
        lastJpegIndex = -1
        jpegGaps = 0
        m.start(now)
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = s
        s.launch { ticker() }
        if (store != null) s.launch { saveJpegs(rec, store) }
        _message.value = "Session $id: " + if (store != null) "landmarks, and raw frames when the glasses stream" else "landmarks only"
        publish()
        true
    }

    fun onFrame(frame: LandmarkFrame) {
        synchronized(lock) {
            val m = machine ?: return
            recorder?.frame(frame)
            m.onFrame(frame)
            publish()
        }
    }

    /**
     * Key from the remote/clicker/keyboard (D1 §4.4). Returns true if the capture screen used it.
     * Short press: redo the last clip (or continue after a round break). Hold for 1 s: pause/resume.
     */
    fun onKey(event: KeyEvent): Boolean {
        if (!isOpen || event.keyCode !in CONTROL_KEYS) return false
        _lastKey.value = KeyEvent.keyCodeToString(event.keyCode)
        // Hold time measured on arrival with our own clock: some senders put wrong times in the event
        // (seen 2026-12-14: an injected ACTION_UP carried its key-down time as its event time).
        val arrived = SystemClock.uptimeMillis()
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) keyDownAt = arrived
        if (event.action == KeyEvent.ACTION_UP) {
            val held = if (keyDownAt > 0) arrived - keyDownAt else 0
            keyDownAt = 0
            synchronized(lock) {
                val m = machine ?: return true
                val now = AppClock.nowUs()
                if (held >= HOLD_MS) m.togglePause(now) else m.press(now)?.let { _message.value = it }
                publish()
            }
        }
        return true
    }

    fun press() = synchronized(lock) { machine?.press(AppClock.nowUs())?.let { _message.value = it }; publish() }

    fun togglePause() = synchronized(lock) { machine?.togglePause(AppClock.nowUs()); publish() }

    /** Review mark: the clip of [promptId] is bad (D1 §4.2 step 6). Nothing is deleted. */
    fun markBad(promptId: Int) {
        synchronized(lock) {
            val rec = recorder ?: return
            val i = clips.indexOfFirst { it.prompt.id == promptId }
            if (i < 0 || "bad" in clips[i].marks) return
            rec.mark(AppClock.nowUs(), promptId, "bad")
            clips[i] = clips[i].copy(marks = clips[i].marks + "bad")
            _clips.value = clips.toList()
        }
    }

    /** Ends the session: writes the `end` line, closes the files. */
    fun finish() {
        val s: CoroutineScope?
        synchronized(lock) {
            val m = machine ?: return
            m.stop()
            s = scope
            scope = null
        }
        s?.cancel()
        synchronized(lock) {
            val m = machine!!
            val store = jpegs
            store?.close() // first, so no frame is appended after the totals are read
            recorder?.end(AppClock.nowUs(), m.promptsShown, m.keptCount, store?.frames ?: 0, store?.totalBytes ?: 0)
            recorder?.close()
            _message.value = "Saved to ${dir?.absolutePath}"
            machine = null
            recorder = null
            jpegs = null
            _phase.value = null
        }
    }

    private suspend fun ticker() {
        var lastFlush = 0L
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            delay(TICK_MS)
            synchronized(lock) {
                val m = machine ?: return
                val now = AppClock.nowUs()
                m.tick(now)
                if (now - lastFlush >= 1_000_000) {
                    recorder?.flush()
                    jpegs?.flush()
                    lastFlush = now
                }
                publish()
            }
        }
    }

    private suspend fun saveJpegs(rec: SessionRecorder, store: JpegStore) {
        glasses.frames.collect { f ->
            val offset = store.append(f.jpeg)
            if (offset < 0) return@collect
            rec.jpeg(f.captureTimeUs, f.index, "glasses_cam", offset, f.jpeg.size)
            synchronized(lock) {
                if (lastJpegIndex >= 0 && f.index > lastJpegIndex + 1) jpegGaps += f.index - lastJpegIndex - 1
                lastJpegIndex = f.index
            }
        }
    }

    /** Copies machine state to the flows. Call with [lock] held. */
    private fun publish() {
        val m = machine ?: return
        _phase.value = m.phase
        val round = (m.phase as? CapturePhase.RoundBreak)?.roundDone
            ?: (m.phase as? CapturePhase.Countdown)?.prompt?.round
            ?: (m.phase as? CapturePhase.Signing)?.prompt?.round
            ?: (m.phase as? CapturePhase.Result)?.prompt?.round
            ?: _stats.value.round
        _stats.value = CaptureStats(
            sessionId = dir?.name ?: "", promptsShown = m.promptsShown, kept = m.keptCount, leftInRound = m.leftInRound,
            round = round, rounds = m.rounds, jpegFrames = jpegs?.frames ?: 0, jpegBytes = jpegs?.totalBytes ?: 0, jpegGaps = jpegGaps,
            savingFrames = jpegs != null, autoPaused = m.autoPaused,
        )
    }

    /** Writes the machine's output to the log and keeps the review list. */
    private inner class Sink(private val rec: SessionRecorder) : CaptureSink {
        override fun prompt(shownUs: Long, prompt: Prompt) = rec.prompt(shownUs, prompt.id, prompt.sign, prompt.round, prompt.repeat)

        override fun clip(atUs: Long, prompt: Prompt, clip: CutClip) {
            rec.clip(atUs, prompt.id, prompt.sign, clip.startUs, clip.endUs, clip.status.logName)
            clips += CapturedClip(prompt, clip.status, clip.endUs - clip.startUs, emptySet())
            _clips.value = clips.toList()
        }

        override fun mark(atUs: Long, promptId: Int, mark: String) {
            rec.mark(atUs, promptId, mark)
            val i = clips.indexOfFirst { it.prompt.id == promptId }
            if (i >= 0) clips[i] = clips[i].copy(marks = clips[i].marks + mark)
            _clips.value = clips.toList()
        }
    }

    companion object {
        private const val TICK_MS = 50L
        private const val HOLD_MS = 1_000L

        /** Remote/clicker/keyboard keys the capture screen uses (D1 §4.4). */
        val CONTROL_KEYS = setOf(
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_VOLUME_UP,
        )
    }
}
