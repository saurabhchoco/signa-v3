package com.signa.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.signa.camera.AppClock
import com.signa.data.Consent
import com.signa.data.SessionInfo
import com.signa.data.SessionRecorder
import com.signa.data.Verdict
import com.signa.gesture.ConfidencePolicy
import com.signa.gesture.Decision
import com.signa.gesture.RecognitionStream
import com.signa.gesture.Recognition
import com.signa.gesture.SignInfo
import com.signa.gesture.TemplateCapture
import com.signa.gesture.TemplateConfig
import com.signa.gesture.TemplateRecognizer
import com.signa.gesture.TemplateSet
import com.signa.perception.LandmarkFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Latest sign result shown on screen, and whether the user has confirmed/corrected it yet. */
data class SignResult(val recognition: Recognition, val decision: Decision, val labelled: Boolean = false)

/**
 * Wires the gesture engine (M1 §3.5) and session logging (§3.7) to the screen: recording signs,
 * recognizing them, the ✓/✗ labels and exports. Call [onFrame] for every perception result, from
 * one thread. Signs are saved in the app's private files (`templates.json`).
 */
class SignController(context: Context) {
    private val appContext = context.applicationContext
    private val templatesFile = File(appContext.filesDir, "templates.json")
    private val sessionsDir = File(appContext.filesDir, "sessions")
    private val policy = ConfidencePolicy()

    // Declared first: loading templates may set a message.
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val _templates = MutableStateFlow(loadTemplates())
    val templates: StateFlow<TemplateSet> = _templates

    private val _result = MutableStateFlow<SignResult?>(null)
    val result: StateFlow<SignResult?> = _result

    /** Non-null while recording a new sign: its name and how many frames with hands so far. */
    private val _capturing = MutableStateFlow<Pair<String, Int>?>(null)
    val capturing: StateFlow<Pair<String, Int>?> = _capturing

    private val _recorder = MutableStateFlow<SessionRecorder?>(null)
    val recorder: StateFlow<SessionRecorder?> = _recorder

    private var stream = newStream(_templates.value)
    private var captureFrames = mutableListOf<LandmarkFrame>()
    private var captureEndUs = 0L

    @Synchronized
    fun onFrame(frame: LandmarkFrame) {
        _recorder.value?.frame(frame)
        val cap = _capturing.value
        if (cap != null) {
            if (captureEndUs == 0L) captureEndUs = frame.timestampUs + CAPTURE_US
            captureFrames += frame
            _capturing.value = cap.first to captureFrames.count { it.hands.isNotEmpty() }
            if (frame.timestampUs >= captureEndUs) finishCapture(cap.first)
            return
        }
        val r = stream.onFrame(frame) ?: return
        val decision = policy.decide(r, _templates.value.categoryOf(r.label))
        _result.value = SignResult(r, decision)
        _recorder.value?.recognition(AppClock.nowUs(), r.label, r.confidence, r.startUs, r.endUs, decision)
    }

    /** Starts recording [CAPTURE_US] of the sign [name] from the next frame. */
    @Synchronized
    fun startCapture(name: String) {
        val label = name.trim()
        if (label.isEmpty()) { _message.value = "Type the sign's name first"; return }
        captureFrames = mutableListOf()
        captureEndUs = 0L
        _capturing.value = label to 0
        _message.value = null
    }

    private fun finishCapture(label: String) {
        val samples = TemplateCapture.samples(label, captureFrames)
        _capturing.value = null
        captureFrames = mutableListOf()
        if (samples.size < MIN_CAPTURE_SAMPLES) {
            _message.value = "Not saved: hands seen in only ${samples.size} frames. Keep the sign in view and try again."
            return
        }
        val old = _templates.value
        setTemplates(old.plus(SignInfo(label, old.categoryOf(label)), samples))
        _message.value = "Saved ${samples.size} samples for \"$label\""
    }

    @Synchronized
    fun deleteSign(label: String) = setTemplates(_templates.value.without(label))

    /** Records the user's ✓/✗ for the current result. [actual] is the right sign for ✗, if known. */
    @Synchronized
    fun verdict(correct: Boolean, actual: String?) {
        val res = _result.value ?: return
        if (res.labelled) return
        val r = res.recognition
        _recorder.value?.label(AppClock.nowUs(), r.label, r.startUs, r.endUs, Verdict(correct, actual))
        _result.value = res.copy(labelled = true)
    }

    /** Starts a logged session. Returns false (with a message) if consent doesn't allow logging. */
    @Synchronized
    fun startLogging(consent: Consent): Boolean {
        if (!consent.allowsLogging) {
            _message.value = if (consent.minor && !consent.guardianConsent) "A minor needs guardian consent before logging." else "No consent: nothing is logged."
            return false
        }
        stopLogging()
        val id = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val version = appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "?"
        val info = SessionInfo(id, version, "${Build.MANUFACTURER} ${Build.MODEL}", Build.VERSION.SDK_INT, AppClock.nowUs(), consent)
        _recorder.value = SessionRecorder.start(sessionsDir, info)
        _message.value = "Logging session $id (landmarks only, no video)"
        return true
    }

    @Synchronized
    fun stopLogging() {
        _recorder.value?.close()
        _recorder.value = null
    }

    /** Share-sheet intent for the most recent session log, or null if there is none. */
    @Synchronized
    fun shareLatestSession(): Intent? {
        val file = sessionsDir.listFiles { f -> f.name.endsWith(".jsonl") }?.maxByOrNull { it.lastModified() } ?: run {
            _message.value = "No session logs yet"
            return null
        }
        _recorder.value?.let { if (it.file == file) stopLogging() } // share a complete file
        return share(file, "application/x-ndjson")
    }

    fun shareTemplates(): Intent {
        val dir = File(appContext.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "signa-templates.json")
        file.writeText(_templates.value.toJson())
        return share(file, "application/json")
    }

    /** Replaces the signs with those in [uri]. Keeps the current ones if the file is not valid. */
    @Synchronized
    fun importTemplates(uri: Uri) {
        try {
            val text = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                ?: throw IllegalStateException("can't read the file")
            val set = TemplateSet.fromJson(text)
            setTemplates(set)
            _message.value = "Imported ${set.signs.size} signs"
        } catch (e: Exception) {
            _message.value = "Import failed: ${e.message}"
        }
    }

    fun clearMessage() { _message.value = null }

    private fun setTemplates(set: TemplateSet) {
        _templates.value = set
        stream = newStream(set)
        _result.value = null
        val tmp = File(templatesFile.parentFile, templatesFile.name + ".tmp")
        tmp.writeText(set.toJson())
        tmp.renameTo(templatesFile)
    }

    private fun loadTemplates(): TemplateSet = try {
        if (templatesFile.exists()) TemplateSet.fromJson(templatesFile.readText()) else TemplateSet.EMPTY
    } catch (e: Exception) {
        _message.value = "Saved signs could not be loaded: ${e.message}"
        TemplateSet.EMPTY
    }

    private fun newStream(set: TemplateSet) = RecognitionStream(TemplateRecognizer(set.samples, TemplateConfig()))

    private fun share(file: File, mime: String): Intent {
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, file.name)
    }

    companion object {
        const val CAPTURE_US = 2_000_000L
        const val MIN_CAPTURE_SAMPLES = 5
    }
}
