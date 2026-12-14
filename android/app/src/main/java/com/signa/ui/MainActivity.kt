package com.signa.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import com.signa.device.GlassesServer

/** Entry point. Shows the camera debug screen until the M1 UI (§3.8) is built. */
class MainActivity : ComponentActivity() {
    /** Always listening, so glasses can connect any time; the app works without them (rule 3). */
    private val glasses = GlassesServer()

    /** Signs, recognition and session logging; kept here so they survive recomposition. */
    private val signs by lazy { SignController(this) }

    /** Guided capture sessions (task D1). */
    private val capture by lazy { CaptureController(this, glasses) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        glasses.start()
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
                    CameraDebugScreen(glasses, signs, capture, Modifier.padding(padding))
                }
            }
        }
    }

    override fun onDestroy() {
        capture.finish()
        signs.stopLogging()
        glasses.stop()
        super.onDestroy()
    }
}
