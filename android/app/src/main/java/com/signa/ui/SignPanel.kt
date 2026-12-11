package com.signa.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.signa.data.Consent
import com.signa.gesture.Decision

/**
 * Sign tools for M1 §3.5 / §3.7 on the debug screen: record a sign, see the recognition (or
 * "Not sure — please repeat", rule 7), ✓/✗ it, log a session with consent, share/import files.
 * Temporary until the real UI (M1 §3.8).
 */
@Composable
fun SignPanel(signs: SignController, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val templates by signs.templates.collectAsState()
    val result by signs.result.collectAsState()
    val capturing by signs.capturing.collectAsState()
    val recorder by signs.recorder.collectAsState()
    val message by signs.message.collectAsState()
    var name by remember { mutableStateOf("") }
    var showConsent by remember { mutableStateOf(false) }
    var pickActual by remember { mutableStateOf(false) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) signs.importTemplates(uri)
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Current result, large: this is what the hearing partner would hear.
        val res = result
        val cap = capturing
        val shown = res != null && cap == null
        Text(
            when {
                cap != null -> "Recording \"${cap.first}\"… hands in ${cap.second} frames"
                templates.signs.isEmpty() -> "No signs yet: type a name and tap Record"
                res == null -> "Sign something…"
                res.decision == Decision.REPEAT -> "Not sure — please repeat"
                else -> res.recognition.label
            },
            style = if (shown) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyLarge,
            fontWeight = if (shown) FontWeight.Bold else FontWeight.Normal,
        )
        if (res != null && cap == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "best: ${res.recognition.label} ${"%.2f".format(res.recognition.confidence)}" +
                        if (res.labelled) "  ✓ saved" else "",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (!res.labelled) {
                    OutlinedButton(onClick = { signs.verdict(true, null) }) { Text("✓ Correct") }
                    Column {
                        OutlinedButton(onClick = { pickActual = true }) { Text("✗ Wrong") }
                        DropdownMenu(expanded = pickActual, onDismissRequest = { pickActual = false }) {
                            templates.signs.filter { it.label != res.recognition.label }.forEach { s ->
                                DropdownMenuItem(text = { Text(s.label) }, onClick = { pickActual = false; signs.verdict(false, s.label) })
                            }
                            DropdownMenuItem(text = { Text("None of these") }, onClick = { pickActual = false; signs.verdict(false, null) })
                        }
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text("Sign name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { signs.startCapture(name) }, enabled = cap == null) { Text("Record 2 s") }
        }
        Text(
            templates.signs.joinToString { "${it.label} (${templates.sampleCount(it.label)})" }.ifEmpty { "Signs: none" },
            style = MaterialTheme.typography.bodySmall,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            if (recorder == null) {
                OutlinedButton(onClick = { showConsent = true }) { Text("Log session") }
            } else {
                Button(onClick = { signs.stopLogging() }) { Text("Stop log") }
            }
            OutlinedButton(onClick = { signs.shareLatestSession()?.let(context::startActivity) }) { Text("Share log") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { context.startActivity(signs.shareTemplates()) }, enabled = templates.signs.isNotEmpty()) { Text("Share signs") }
            OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("Import signs") }
        }
        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }

    if (showConsent) {
        ConsentDialog(
            onDismiss = { showConsent = false },
            onStart = { consent -> if (signs.startLogging(consent)) showConsent = false },
        )
    }
}

/**
 * Records consent before a logged session (AGENTS.md §7, P1 §7). The session runner fills it in
 * after explaining it to the participant; this is the record, not the explanation.
 */
@Composable
private fun ConsentDialog(onDismiss: () -> Unit, onStart: (Consent) -> Unit) {
    var participant by remember { mutableStateOf("") }
    var landmarks by remember { mutableStateOf(false) }
    var training by remember { mutableStateOf(false) }
    var minor by remember { mutableStateOf(false) }
    var guardian by remember { mutableStateOf(false) }
    val ok = participant.isNotBlank() && landmarks && (!minor || guardian)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Consent for this session") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Only hand/face landmark points are saved. No video, no photos.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = participant,
                    onValueChange = { v -> participant = v.filter { it.isLetterOrDigit() || it == '-' }.take(20) },
                    label = { Text("Participant code (not a name)") },
                    singleLine = true,
                )
                CheckRow("Participant agrees to landmark logging", landmarks) { landmarks = it }
                CheckRow("Data may be used to train recognition", training) { training = it }
                CheckRow("Participant is under 18", minor) { minor = it }
                if (minor) CheckRow("Guardian has given consent", guardian) { guardian = it }
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = { onStart(Consent(landmarks, training, minor, guardian, participant)) }) { Text("Start logging") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}
