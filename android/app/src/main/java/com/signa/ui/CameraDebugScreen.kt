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
import com.signa.camera.Facing
import com.signa.camera.FrameRateMeter
import com.signa.camera.PhoneCameraSource
import com.signa.perception.ComputeDelegate
import com.signa.perception.HandPerception
import com.signa.perception.HandSide
import com.signa.perception.PerceptionConfig
import com.signa.perception.PerceptionOutput
import kotlinx.coroutines.flow.onEach

/**
 * Temporary screen to check the camera (M1 §3.2) and perception (§3.3) on a device.
 * Replaced by the real UI in M1 §3.8.
 */
@Composable
fun CameraDebugScreen(modifier: Modifier = Modifier) {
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

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (granted) {
            CameraDebugContent()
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

@Composable
private fun CameraDebugContent() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var facing by remember { mutableStateOf(Facing.FRONT) }
    var faceEnabled by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf<PerceptionOutput?>(null) }
    var cameraFps by remember { mutableStateOf<Double?>(null) }
    var perceptionFps by remember { mutableStateOf<Double?>(null) }
    var delegate by remember { mutableStateOf<ComputeDelegate?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(facing, faceEnabled) {
        val source = PhoneCameraSource(context, facing)
        val perception = HandPerception(context, PerceptionConfig(faceEnabled = faceEnabled))
        val cameraMeter = FrameRateMeter()
        val perceptionMeter = FrameRateMeter()
        output = null
        error = null
        try {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val frames = source.frames().onEach { cameraFps = cameraMeter.onFrame(it.captureTimeUs) }
                perception.process(frames).collect {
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

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val out = output
            when {
                error != null -> Text("Error: $error", color = MaterialTheme.colorScheme.error)
                out == null -> Text("Starting camera and perception…")
                else -> LandmarkView(out)
            }
        }
        val out = output
        val lm = out?.landmarks
        Text(
            "src=${lm?.sourceId ?: "-"}  ${out?.image?.width ?: 0}×${out?.image?.height ?: 0}  delegate=${delegate ?: "-"}\n" +
                "camera fps=${fmt(cameraFps)}  perception fps=${fmt(perceptionFps)}\n" +
                "MediaPipe=${ms(out?.processingUs)}  capture→result=${ms(out?.captureToResultUs)}\n" +
                "hands=${lm?.hands?.joinToString { "${it.side} ${"%.2f".format(it.score)}" }?.ifEmpty { "none" } ?: "-"}\n" +
                "face=${lm?.face?.landmarks?.size?.let { "$it pts" } ?: if (faceEnabled) "none" else "off"}  timestamp=${lm?.timestampQuality ?: "-"}",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { facing = if (facing == Facing.FRONT) Facing.BACK else Facing.FRONT }) {
                Text(if (facing == Facing.FRONT) "Back camera" else "Front camera")
            }
            Text("Face", style = MaterialTheme.typography.bodySmall)
            Switch(checked = faceEnabled, onCheckedChange = { faceEnabled = it })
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
