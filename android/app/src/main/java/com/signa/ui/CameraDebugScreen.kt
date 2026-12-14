package com.signa.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.collectAsState
import com.signa.camera.CameraSource
import com.signa.camera.Facing
import com.signa.camera.GlassesCameraSource
import com.signa.device.GlassesLinkState
import com.signa.device.GlassesServer
import com.signa.camera.FrameRateMeter
import com.signa.camera.PhoneCameraSource
import com.signa.perception.ComputeDelegate
import com.signa.perception.HandPerception
import com.signa.perception.HandSide
import com.signa.perception.PerceptionConfig
import com.signa.perception.PerceptionOutput
import kotlinx.coroutines.flow.onEach

/** Which camera feeds perception. */
enum class DebugSource { PHONE, GLASSES }

/**
 * Temporary screen to check the camera (M1 §3.2), perception (§3.3) and the glasses stream (M2.1)
 * on a device. Replaced by the real UI in M1 §3.8.
 */
@Composable
fun CameraDebugScreen(glasses: GlassesServer, signs: SignController, capture: CaptureController, modifier: Modifier = Modifier) {
    var source by remember { mutableStateOf(DebugSource.PHONE) }
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DebugSource.entries.forEach { s ->
                Button(onClick = { source = s }, enabled = source != s) { Text(if (s == DebugSource.PHONE) "Phone camera" else "Glasses") }
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // Only the phone camera needs the permission: glasses alone must work (AGENTS.md rule 3).
            if (source == DebugSource.GLASSES || granted) {
                CameraDebugContent(source, glasses, signs, capture)
            } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("SIGNĀ needs the camera to see signs.")
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) {
                    Text("Allow camera")
                }
            }
        }
        }
    }
}

@Composable
private fun CameraDebugContent(sourceKind: DebugSource, glasses: GlassesServer, signs: SignController, capture: CaptureController) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var facing by remember { mutableStateOf(Facing.FRONT) }
    var faceEnabled by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf<PerceptionOutput?>(null) }
    var cameraFps by remember { mutableStateOf<Double?>(null) }
    var perceptionFps by remember { mutableStateOf<Double?>(null) }
    var delegate by remember { mutableStateOf<ComputeDelegate?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var glassesRotation by remember { mutableStateOf(0) }
    val link by glasses.state.collectAsState()
    val gStats by glasses.stats.collectAsState()
    val capturePhase by capture.phase.collectAsState()
    var showCaptureSetup by remember { mutableStateOf(false) }

    LaunchedEffect(sourceKind, facing, faceEnabled, glassesRotation) {
        val source: CameraSource = when (sourceKind) {
            DebugSource.PHONE -> PhoneCameraSource(context, facing)
            DebugSource.GLASSES -> GlassesCameraSource(glasses, glassesRotation)
        }
        val perception = HandPerception(context, PerceptionConfig(faceEnabled = faceEnabled))
        val cameraMeter = FrameRateMeter()
        val perceptionMeter = FrameRateMeter()
        output = null
        error = null
        try {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val frames = source.frames().onEach { cameraFps = cameraMeter.onFrame(it.captureTimeUs) }
                perception.process(frames).collect {
                    signs.onFrame(it.landmarks)
                    capture.onFrame(it.landmarks)
                    output = it
                    perceptionFps = perceptionMeter.onFrame(it.landmarks.timestampUs)
                    delegate = perception.delegate.value
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error = generateSequence<Throwable>(e) { it.cause }.joinToString(" ← ") { it.message ?: it.javaClass.simpleName }
        }
    }

    // Guided capture (task D1) takes the whole screen while a session is open; perception keeps running above.
    if (capturePhase != null) {
        CaptureView(capture, output)
        return
    }
    if (showCaptureSetup) {
        val gConfig = glasses.config.collectAsState().value
        val auto = linkedMapOf<String, Any?>("source" to if (sourceKind == DebugSource.GLASSES) "glasses_cam" else "phone_cam")
        if (sourceKind == DebugSource.GLASSES) {
            auto["resolution"] = gConfig.resolution
            auto["glasses_rotation_deg"] = glassesRotation
            (link as? GlassesLinkState.Connected)?.info?.let { auto["glasses_fw"] = it.fwVersion; auto["glasses_board"] = it.board }
        }
        CaptureSetupDialog(capture, auto) { showCaptureSetup = false }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val out = output
            when {
                error != null -> Text("Error: $error", color = MaterialTheme.colorScheme.error)
                out == null && sourceKind == DebugSource.GLASSES -> Text(glassesWaitText(link))
                out == null -> Text("Starting camera and perception…")
                else -> LandmarkView(out)
            }
        }
        val out = output
        val lm = out?.landmarks
        Column(
            Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
        SignPanel(signs, Modifier.fillMaxWidth())
        Text(
            "src=${lm?.sourceId ?: "-"}  ${out?.image?.width ?: 0}×${out?.image?.height ?: 0}  delegate=${delegate ?: "-"}\n" +
                "camera fps=${fmt(cameraFps)}  perception fps=${fmt(perceptionFps)}\n" +
                "MediaPipe=${ms(out?.processingUs)}  capture→result=${ms(out?.captureToResultUs)}\n" +
                "hands=${lm?.hands?.joinToString { "${it.side} ${"%.2f".format(it.score)}" }?.ifEmpty { "none" } ?: "-"}\n" +
                "face=${lm?.face?.landmarks?.size?.let { "$it pts" } ?: if (faceEnabled) "none" else "off"}  timestamp=${lm?.timestampQuality ?: "-"}" +
                if (sourceKind == DebugSource.GLASSES) "\n" + glassesStatsText(link, gStats) else "",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (sourceKind == DebugSource.PHONE) {
                Button(onClick = { facing = if (facing == Facing.FRONT) Facing.BACK else Facing.FRONT }) {
                    Text(if (facing == Facing.FRONT) "Back camera" else "Front camera")
                }
            } else {
                Button(onClick = { glassesRotation = (glassesRotation + 90) % 360 }) { Text("Rotate ${glassesRotation}°") }
                val gConfig by glasses.config.collectAsState()
                Button(onClick = {
                    glasses.updateConfig(gConfig.copy(resolution = if (gConfig.resolution == "VGA") "QVGA" else "VGA"))
                }) { Text(gConfig.resolution) }
            }
            Button(onClick = { showCaptureSetup = true }) { Text("Capture…") }
            Text("Face", style = MaterialTheme.typography.bodySmall)
            Switch(checked = faceEnabled, onCheckedChange = { faceEnabled = it })
        }
        }
    }
}

/** Upright frame with hand skeletons drawn on top; mirrored together for the front camera. */
@Composable
private fun LandmarkView(out: PerceptionOutput) {
    val image = out.image
    Box(
        Modifier
            .aspectRatio(image.width.toFloat() / image.height)
            .graphicsLayer { scaleX = if (out.mirrored) -1f else 1f },
    ) {
        Image(
            bitmap = image.asImageBitmap(),
            contentDescription = "Camera frame",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(Modifier.fillMaxSize()) {
            out.landmarks.face?.landmarks?.forEach {
                drawCircle(Color.White.copy(alpha = 0.5f), radius = 1.5f, center = Offset(it.x * size.width, it.y * size.height))
            }
            out.landmarks.hands.forEach { hand ->
                val color = when (hand.side) {
                    HandSide.LEFT -> Color(0xFF00C853)
                    HandSide.RIGHT -> Color(0xFF2962FF)
                    HandSide.UNKNOWN -> Color.Gray
                }
                val pts = hand.landmarks.map { Offset(it.x * size.width, it.y * size.height) }
                HAND_CONNECTIONS.forEach { (a, b) -> drawLine(color, pts[a], pts[b], strokeWidth = 4f) }
                pts.forEach { drawCircle(Color.Red, radius = 5f, center = it) }
            }
        }
    }
}

private fun glassesWaitText(link: GlassesLinkState) = when (link) {
    is GlassesLinkState.Waiting -> "Waiting for glasses on port ${link.port}…"
    is GlassesLinkState.Connected -> if (link.synced) "Glasses connected, waiting for frames…" else "Glasses connected, syncing clocks…"
    is GlassesLinkState.Failed -> "Glasses server failed: ${link.reason}"
    GlassesLinkState.Stopped -> "Glasses server stopped"
}

private fun glassesStatsText(link: GlassesLinkState, s: com.signa.device.GlassesStats): String {
    val who = (link as? GlassesLinkState.Connected)?.info?.let { "${it.board} ${it.fwVersion} @${it.remote}" } ?: link.javaClass.simpleName
    val st = s.status
    return "glasses: $who\n" +
        "rx frames=${s.framesReceived} pre-sync drop=${s.framesBeforeSync} glasses drop=${st["frames_dropped"] ?: "-"} " +
        "glasses fps=${st["fps_actual"] ?: "-"} rssi=${st["rssi_dbm"] ?: "-"} temp=${st["temp_c"] ?: "-"}°C\n" +
        "capture→rx median=${ms(s.captureToReceived?.medianUs)} p95=${ms(s.captureToReceived?.p95Us)}  " +
        "sync ±${s.sync?.errorBoundUs?.let { "%.1f ms".format(it / 1000.0) } ?: "-"} drift=${s.sync?.driftPpm?.let { "%.0f ppm".format(it) } ?: "-"}"
}

private fun fmt(v: Double?) = v?.let { "%.1f".format(it) } ?: "-"
private fun ms(us: Long?) = us?.let { "%.0f ms".format(it / 1_000.0) } ?: "-"

/** MediaPipe hand topology: pairs of landmark indices to connect. */
private val HAND_CONNECTIONS = listOf(
    0 to 1, 1 to 2, 2 to 3, 3 to 4,
    0 to 5, 5 to 6, 6 to 7, 7 to 8,
    5 to 9, 9 to 10, 10 to 11, 11 to 12,
    9 to 13, 13 to 14, 14 to 15, 15 to 16,
    13 to 17, 0 to 17, 17 to 18, 18 to 19, 19 to 20,
)
