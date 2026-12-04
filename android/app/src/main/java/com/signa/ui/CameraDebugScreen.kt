package com.signa.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.signa.camera.AppClock
import com.signa.camera.CameraFrame
import com.signa.camera.Facing
import com.signa.camera.FrameRateMeter
import com.signa.camera.PhoneCameraSource

/**
 * Temporary screen to check [PhoneCameraSource] on a device (M1 §3.2).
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
    var frame by remember { mutableStateOf<CameraFrame?>(null) }
    var fps by remember { mutableStateOf<Double?>(null) }
    var delayMs by remember { mutableStateOf<Double?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(facing) {
        val source = PhoneCameraSource(context, facing)
        val meter = FrameRateMeter()
        frame = null
        error = null
        try {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                source.frames().collect {
                    frame = it
                    fps = meter.onFrame(it.captureTimeUs)
                    delayMs = (AppClock.nowUs() - it.captureTimeUs) / 1_000.0
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error = e.message ?: e.toString()
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val f = frame
            when {
                error != null -> Text("Camera error: $error", color = MaterialTheme.colorScheme.error)
                f == null -> Text("Starting camera…")
                else -> Image(
                    bitmap = f.bitmap.asImageBitmap(),
                    contentDescription = "Camera frame",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        rotationZ = f.rotationDegrees.toFloat()
                        scaleX = if (f.mirrored) -1f else 1f
                    },
                )
            }
        }
        val f = frame
        Text(
            "src=${f?.sourceId ?: "-"}  ${f?.width ?: 0}×${f?.height ?: 0}  rot=${f?.rotationDegrees ?: 0}°\n" +
                "fps=${fps?.let { "%.1f".format(it) } ?: "-"}  capture→UI=${delayMs?.let { "%.0f ms".format(it) } ?: "-"}\n" +
                "timestamp=${f?.timestampQuality ?: "-"}  seq=${f?.seq ?: "-"}",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { facing = if (facing == Facing.FRONT) Facing.BACK else Facing.FRONT }) {
                Text(if (facing == Facing.FRONT) "Use back camera" else "Use front camera")
            }
        }
    }
}
