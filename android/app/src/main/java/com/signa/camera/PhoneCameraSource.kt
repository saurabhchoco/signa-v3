package com.signa.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

/** Which phone camera to use. */
enum class Facing { FRONT, BACK }

/**
 * The phone's own camera via CameraX `ImageAnalysis`.
 *
 * Requests 640×480 (4:3); the camera may pick the closest size it supports, so read the
 * actual size from [CameraFrame.width]/[CameraFrame.height]. Needs the CAMERA permission
 * granted before [frames] is collected. To switch cameras, create a new source.
 */
class PhoneCameraSource(
    context: Context,
    val facing: Facing,
) : CameraSource {

    override val sourceId: String = SOURCE_ID

    private val appContext = context.applicationContext

    override fun frames(): Flow<CameraFrame> = callbackFlow {
        val selector = when (facing) {
            Facing.FRONT -> CameraSelector.DEFAULT_FRONT_CAMERA
            Facing.BACK -> CameraSelector.DEFAULT_BACK_CAMERA
        }
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            TARGET_SIZE,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "signa-phone-camera") }
        val lifecycleOwner = SessionLifecycleOwner()

        val (provider, camera) = withContext(Dispatchers.Main.immediate) {
            val provider = try {
                ProcessCameraProvider.awaitInstance(appContext)
            } catch (e: Exception) {
                throw CameraUnavailableException("Camera provider unavailable", e)
            }
            if (!provider.hasCamera(selector)) {
                throw CameraUnavailableException("No ${facing.name.lowercase()} camera on this phone")
            }
            lifecycleOwner.start()
            val camera = try {
                provider.bindToLifecycle(lifecycleOwner, selector, analysis)
            } catch (e: Exception) {
                lifecycleOwner.destroy()
                throw CameraUnavailableException("Could not open the ${facing.name.lowercase()} camera", e)
            }
            provider to camera
        }

        val mapper = CaptureTimeMapper(timestampBase(camera))
        val mirrored = facing == Facing.FRONT
        var seq = 0L
        analysis.setAnalyzer(executor) { image ->
            image.use {
                val arrivalNs = AppClock.nowNs()
                val captureTimeUs = mapper.toAppTimeUs(it.imageInfo.timestamp, arrivalNs)
                val frame = CameraFrame(
                    sourceId = sourceId,
                    seq = seq++,
                    captureTimeUs = captureTimeUs,
                    timestampQuality = mapper.quality,
                    bitmap = it.toBitmap(),
                    rotationDegrees = it.imageInfo.rotationDegrees,
                    mirrored = mirrored,
                )
                trySend(frame)
            }
        }

        awaitClose {
            analysis.clearAnalyzer()
            ContextCompat.getMainExecutor(appContext).execute {
                provider.unbind(analysis)
                lifecycleOwner.destroy()
            }
            executor.shutdown()
        }
    }.buffer(Channel.CONFLATED)

    // Camera2CameraInfo is deprecated in CameraX 1.7 in favour of "CameraInfo extension
    // properties (cameraInfo.cameraCharacteristics)". Still works; switch when that API is confirmed.
    @Suppress("DEPRECATION")
    @OptIn(ExperimentalCamera2Interop::class)
    private fun timestampBase(camera: Camera): SensorTimestampBase {
        val source = Camera2CameraInfo.from(camera.cameraInfo)
            .getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)
        return if (source == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME) {
            SensorTimestampBase.REALTIME
        } else {
            SensorTimestampBase.UNKNOWN
        }
    }

    /** Lifecycle owned by one collection of [frames], so the camera runs exactly while collected. */
    private class SessionLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry

        fun start() {
            registry.currentState = Lifecycle.State.STARTED
        }

        fun destroy() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    companion object {
        const val SOURCE_ID = "phone_cam"
        val TARGET_SIZE = Size(640, 480)
    }
}
