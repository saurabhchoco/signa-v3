package com.signa.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.signa.camera.AppClock
import com.signa.data.CapturePhase
import com.signa.data.CaptureSettings
import com.signa.data.Consent
import com.signa.gesture.ClipStatus
import com.signa.perception.PerceptionOutput
import kotlinx.coroutines.delay

/**
 * Session start dialog for guided capture (task D1 §4.2 step 1, §4.6, §4.7). Session details are
 * remembered from the last session; consent boxes always start unticked.
 *
 * @param auto details the app knows itself (glasses resolution, firmware), added to the log.
 */
@Composable
fun CaptureSetupDialog(capture: CaptureController, auto: Map<String, Any?>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("capture_setup", Context.MODE_PRIVATE) }
    fun pref(k: String, d: String) = prefs.getString(k, d) ?: d

    var participant by remember { mutableStateOf(pref("participant", "lead")) }
    var landmarks by remember { mutableStateOf(false) }
    var training by remember { mutableStateOf(false) }
    var minor by remember { mutableStateOf(false) }
    var guardian by remember { mutableStateOf(false) }
    var frames by remember { mutableStateOf(false) }
    val details = remember {
        DETAIL_CHOICES.keys.associateWith { k -> mutableStateOf(pref(k, DETAIL_CHOICES.getValue(k).first())) }
    }
    var tilt by remember { mutableStateOf(pref("camera_tilt_deg", "30")) }
    var place by remember { mutableStateOf(pref("place", "")) }
    var note by remember { mutableStateOf("") }
    var words by remember { mutableStateOf(pref("words", "")) }
    var repeats by remember { mutableStateOf(pref("repeats", "5")) }
    var error by remember { mutableStateOf<String?>(null) }
    val freeGb = remember { capture.freeBytes() / 1e9 }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New capture session") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Free space: ${"%.1f".format(freeGb)} GB" + if (freeGb < 2) "  — low, pull old sessions first" else "",
                    color = if (freeGb < 2) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                OutlinedTextField(participant, { participant = it.filter { c -> c.isLetterOrDigit() || c == '_' || c == '-' } },
                    label = { Text("Signer pseudonym (never a real name)") }, singleLine = true)
                Text("Consent (for this session)", fontWeight = FontWeight.Bold)
                Check("Record hand landmarks", landmarks) { landmarks = it }
                Check("Data may be used for training", training) { training = it }
                Check("Signer is a minor", minor) { minor = it; if (it) frames = false }
                if (minor) Check("Guardian consent given", guardian) { guardian = it }
                Check("Save raw camera frames for this session", frames, enabled = !minor) { frames = it }
                if (minor) Text("Raw frames can't be saved for a minor yet (no data policy for minors).", style = MaterialTheme.typography.bodySmall)
                Text("Session details", fontWeight = FontWeight.Bold)
                DETAIL_CHOICES.forEach { (k, options) ->
                    Choice(DETAIL_LABELS.getValue(k), options, details.getValue(k).value) { details.getValue(k).value = it }
                }
                OutlinedTextField(tilt, { tilt = it.filter(Char::isDigit).take(2) }, label = { Text("Camera tilt down (degrees, estimate)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(place, { place = it }, label = { Text("Place (e.g. home, office)") }, singleLine = true)
                OutlinedTextField(note, { note = it }, label = { Text("Note") })
                Text("Signs", fontWeight = FontWeight.Bold)
                OutlinedTextField(words, { words = it }, label = { Text("One sign per line") }, minLines = 4)
                OutlinedTextField(repeats, { repeats = it.filter(Char::isDigit).take(2) }, label = { Text("Repeats per sign") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = landmarks && participant.isNotBlank() && (!minor || guardian), onClick = {
                val settings = try {
                    CaptureSettings(CaptureSettings.parseWordList(words), repeats.toIntOrNull() ?: 0)
                } catch (e: IllegalArgumentException) {
                    error = e.message
                    return@TextButton
                }
                prefs.edit().apply {
                    putString("participant", participant); putString("camera_tilt_deg", tilt); putString("place", place)
                    putString("words", words); putString("repeats", repeats)
                    details.forEach { (k, v) -> putString(k, v.value) }
                }.apply()
                val all = linkedMapOf<String, Any?>("signer" to participant)
                details.forEach { (k, v) -> all[k] = v.value }
                all["camera_tilt_deg"] = tilt.toIntOrNull()
                all["place"] = place
                all["note"] = note
                all.putAll(auto)
                if (capture.start(Consent(landmarks, training, minor, guardian, participant, frames), all, settings)) onDismiss()
                else error = capture.message.value
            }) { Text("Start") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The capture screen (task D1 §4.2 steps 2–6): the sign to make in large text, a silent countdown,
 * a small preview so the signer can see the hands are in view, and the review list at the end.
 */
@Composable
fun CaptureView(capture: CaptureController, preview: PerceptionOutput?, modifier: Modifier = Modifier) {
    val phase by capture.phase.collectAsState()
    val stats by capture.stats.collectAsState()
    val message by capture.message.collectAsState()
    val lastKey by capture.lastKey.collectAsState()
    var now by remember { mutableLongStateOf(AppClock.nowUs()) }
    LaunchedEffect(Unit) { while (true) { now = AppClock.nowUs(); delay(100) } }
    // The remote/clicker arrives as key events (D1 §4.4). The screen holds focus and sees keys
    // before any child (onPreviewKeyEvent), so a focused button can't swallow Enter or Space.
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Column(
        modifier.fillMaxSize().focusRequester(focus).focusable()
            .onPreviewKeyEvent { capture.onKey(it.nativeKeyEvent) }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(
                "Round ${stats.round}/${stats.rounds} · ${stats.leftInRound} left in round · kept ${stats.kept}\n" +
                    (if (stats.savingFrames) "raw glasses frames ${stats.jpegFrames} (${"%.0f".format(stats.jpegBytes / 1e6)} MB), not saved ${stats.jpegGaps}\n" else "landmarks only\n") +
                    "remote: ${lastKey ?: "no key yet"} · tap or press = redo, hold 1 s = pause",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
            )
            preview?.let { Preview(it, Modifier.width(160.dp)) }
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            when (val p = phase) {
                is CapturePhase.Countdown -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Big(p.prompt.sign)
                    val left = ((p.endsUs - now + 999_999) / 1_000_000).coerceAtLeast(0)
                    Text(if (left > 0) "$left" else "now", fontSize = 64.sp, color = MaterialTheme.colorScheme.primary)
                }
                is CapturePhase.Signing -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Big(p.prompt.sign)
                    Text(if (p.recording) "● recording" else "sign now", fontSize = 32.sp, color = MaterialTheme.colorScheme.error)
                }
                is CapturePhase.Result -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Big(p.prompt.sign)
                    Text(statusText(p.status), fontSize = 28.sp, textAlign = TextAlign.Center)
                }
                is CapturePhase.RoundBreak -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Big("Break")
                    Text("Round ${p.roundDone} of ${p.rounds} done. Press the remote or tap Continue.", textAlign = TextAlign.Center)
                }
                CapturePhase.Paused -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Big("Paused")
                    if (stats.autoPaused) Text("No sign seen 3 times in a row. Hold the remote 1 s or tap Resume to go on.", textAlign = TextAlign.Center)
                }
                CapturePhase.Done -> Review(capture, Modifier.fillMaxSize())
                CapturePhase.NotStarted, null -> Text("Starting…")
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (phase) {
                is CapturePhase.RoundBreak -> Button(onClick = { capture.press() }) { Text("Continue") }
                CapturePhase.Done -> Unit
                else -> {
                    OutlinedButton(onClick = { capture.press() }) { Text("Redo last") }
                    OutlinedButton(onClick = { capture.togglePause() }) { Text(if (phase == CapturePhase.Paused) "Resume" else "Pause") }
                }
            }
            Button(onClick = { capture.finish() }) { Text(if (phase == CapturePhase.Done) "Finish session" else "End early") }
        }
    }
}

/** Review list (D1 §4.2 step 6): every clip, with a mark-bad button. Nothing is deleted. */
@Composable
private fun Review(capture: CaptureController, modifier: Modifier) {
    val clips by capture.reviewClips.collectAsState()
    Column(modifier) {
        Text("All rounds done. Mark any clip that went wrong, then Finish.", fontWeight = FontWeight.Bold)
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(clips, key = { it.prompt.id }) { c ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "#${c.prompt.id} ${c.prompt.sign} (round ${c.prompt.round}) — ${c.status.logName}" +
                            (if (c.status == ClipStatus.KEPT) ", ${"%.1f".format(c.durationUs / 1e6)} s" else "") +
                            (if (c.marks.isNotEmpty()) " [${c.marks.joinToString()}]" else ""),
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    )
                    if (c.status == ClipStatus.KEPT && c.marks.isEmpty()) TextButton(onClick = { capture.markBad(c.prompt.id) }) { Text("Bad") }
                }
            }
        }
    }
}

@Composable
private fun Big(text: String) = Text(text, fontSize = 72.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 80.sp)

@Composable
private fun Preview(out: PerceptionOutput, modifier: Modifier) {
    Image(
        bitmap = out.image.asImageBitmap(), contentDescription = "Camera preview", contentScale = ContentScale.Fit,
        modifier = modifier.aspectRatio(out.image.width.toFloat() / out.image.height),
    )
    // Hands count under the preview is enough to see the hands are in view; the skeleton is on the debug screen.
}

@Composable
private fun Check(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    // The whole row toggles, not only the small box.
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, null, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Choice(label: String, options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { o ->
                if (o == selected) Button(onClick = {}) { Text(o) } else OutlinedButton(onClick = { onSelect(o) }) { Text(o) }
            }
        }
    }
}

private fun statusText(s: ClipStatus) = when (s) {
    ClipStatus.KEPT -> "✓ kept"
    ClipStatus.MISSED -> "No sign seen — it comes again later"
    ClipStatus.TOO_LONG -> "Too long — it comes again later"
    ClipStatus.NOT_AT_REST -> "Hands were up before the start — rest first; it comes again later"
}

/** Choice details of D1 §4.7 (first option is the default). */
private val DETAIL_CHOICES = linkedMapOf(
    "dominant_hand" to listOf("right", "left"),
    "camera_side" to listOf("right", "left"),
    "lens" to listOf("standard", "wide"),
    "lighting" to listOf("daylight", "tube", "dim", "mixed"),
    "posture" to listOf("sitting", "standing"),
    "sleeves" to listOf("short", "long"),
    "remounted" to listOf("yes", "no"),
)

private val DETAIL_LABELS = mapOf(
    "dominant_hand" to "Dominant hand",
    "camera_side" to "Camera on temple",
    "lens" to "Lens",
    "lighting" to "Lighting",
    "posture" to "Posture",
    "sleeves" to "Sleeves",
    "remounted" to "Glasses taken off and put back since last session",
)
