package com.signa.perception

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.signa.camera.AppClock
import com.signa.camera.CameraFrame
import com.signa.camera.TimestampQuality
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One perception result plus diagnostics for the debug panel.
 *
 * @property image the upright frame the landmarks refer to (for drawing; not stored or logged).
 * @property mirrored show [image] and landmarks mirrored (front camera); display only.
 * @property processingUs time from handing the frame to MediaPipe until its result.
 * @property captureToResultUs time from capture until the result (end-to-end so far).
 */
class PerceptionOutput(
    val landmarks: LandmarkFrame,
    val image: Bitmap,
    val mirrored: Boolean,
    val processingUs: Long,
    val captureToResultUs: Long,
)

/**
 * MediaPipe Hand Landmarker (LIVE_STREAM, up to 2 hands), plus Face Landmarker when enabled.
 *
 * This is SIGNĀ's perception layer only (AGENTS.md rule 4): it turns frames into timestamped
 * landmarks. It does not normalize, segment or classify.
 */
class HandPerception(
    context: Context,
    private val config: PerceptionConfig = PerceptionConfig(),
) {
    private val appContext = context.applicationContext

    private val _delegate = MutableStateFlow<ComputeDelegate?>(null)

    /** Delegate actually in use while [process] is collected; null before start. */
    val delegate: StateFlow<ComputeDelegate?> = _delegate

    /**
     * Runs perception on [frames]. Latest result wins; frames MediaPipe is too busy for are dropped.
     * Fails with [PerceptionException] if a model can't be loaded or MediaPipe reports an error.
     */
    fun process(frames: Flow<CameraFrame>): Flow<PerceptionOutput> = callbackFlow {
        val tracker = FrameTracker()
        val latestFace = AtomicReference<Face?>(null)
        // Frame details needed when a result comes back, keyed by MediaPipe timestamp (ms).
        val inFlight = java.util.concurrent.ConcurrentHashMap<Long, InFlight>()

        fun onHands(result: HandLandmarkerResult) {
            val ms = result.timestampMs()
            val nowUs = AppClock.nowUs()
            val pending = synchronized(tracker) { tracker.complete(ms) } ?: return
            val frame = inFlight.remove(ms) ?: return
            inFlight.keys.removeAll { it < ms }
            val hands = result.landmarks().indices.mapNotNull { i ->
                val category = result.handedness().getOrNull(i)?.firstOrNull()
                val points = result.landmarks()[i].map { it.toLandmark() }
                if (points.size != Hand.LANDMARK_COUNT) return@mapNotNull null
                Hand(HandSide.fromMediaPipe(category?.categoryName()), category?.score() ?: 0f, points)
            }
            trySend(
                PerceptionOutput(
                    landmarks = LandmarkFrame(
                        timestampUs = pending.captureTimeUs,
                        sourceId = frame.sourceId,
                        timestampQuality = frame.quality,
                        imageWidth = frame.image.width,
                        imageHeight = frame.image.height,
                        hands = hands,
                        face = latestFace.get(),
                    ),
                    image = frame.image,
                    mirrored = frame.mirrored,
                    processingUs = nowUs - pending.submittedAtUs,
                    captureToResultUs = nowUs - pending.captureTimeUs,
                ),
            )
        }

        fun onFace(result: FaceLandmarkerResult, captureTimeUs: Long?) {
            val face = result.faceLandmarks().firstOrNull() ?: run { latestFace.set(null); return }
            latestFace.set(Face(captureTimeUs ?: result.timestampMs() * 1_000, face.map { it.toLandmark() }))
        }

        val faceCaptureTimes = java.util.concurrent.ConcurrentHashMap<Long, Long>()
        // Model loading is slow; keep it off the collector's (often main) thread.
        val (hands, delegate) = withContext(Dispatchers.Default) {
            createHands(::onHands) { close(PerceptionException("Hand Landmarker error", it)) }
        }
        val face = if (config.faceEnabled) {
            try {
                withContext(Dispatchers.Default) {
                    createFace(delegate, { r -> onFace(r, faceCaptureTimes.remove(r.timestampMs())) }) {
                        close(PerceptionException("Face Landmarker error", it))
                    }
                }
            } catch (e: Exception) {
                hands.close()
                throw e
            }
        } else {
            null
        }
        _delegate.value = delegate

        val worker = launch(Dispatchers.Default) {
            try {
                frames.collect { frame ->
                    val ms = synchronized(tracker) { tracker.admit(frame.captureTimeUs, AppClock.nowUs()) }
                        ?: return@collect
                    val upright = uprightBitmap(frame.bitmap, frame.rotationDegrees)
                    inFlight[ms] = InFlight(frame.sourceId, frame.timestampQuality, upright, frame.mirrored)
                    val image = BitmapImageBuilder(upright).build()
                    hands.detectAsync(image, ms)
                    if (face != null) {
                        faceCaptureTimes[ms] = frame.captureTimeUs
                        faceCaptureTimes.keys.removeAll { it < ms - 1_000 }
                        face.detectAsync(image, ms)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                close(e)
            } finally {
                // Closed here, on the thread that calls detectAsync, so close never races a detect call.
                hands.close()
                face?.close()
                _delegate.value = null
            }
        }

        awaitClose { worker.cancel() }
    }.buffer(Channel.CONFLATED)

    private class InFlight(
        val sourceId: String,
        val quality: TimestampQuality,
        val image: Bitmap,
        val mirrored: Boolean,
    )

    private fun createHands(
        onResult: (HandLandmarkerResult) -> Unit,
        onError: (RuntimeException) -> Unit,
    ): Pair<HandLandmarker, ComputeDelegate> = withFallback { delegate ->
        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions(config.handModelAsset, delegate))
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(config.numHands)
            .setMinHandDetectionConfidence(config.minHandDetectionConfidence)
            .setMinHandPresenceConfidence(config.minHandPresenceConfidence)
            .setMinTrackingConfidence(config.minTrackingConfidence)
            .setResultListener { result, _ -> onResult(result) }
            .setErrorListener { onError(it) }
            .build()
        HandLandmarker.createFromOptions(appContext, options)
    }

    private fun createFace(
        delegate: ComputeDelegate,
        onResult: (FaceLandmarkerResult) -> Unit,
        onError: (RuntimeException) -> Unit,
    ): FaceLandmarker {
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOptions(config.faceModelAsset, delegate))
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(1)
            .setResultListener { result, _ -> onResult(result) }
            .setErrorListener { onError(it) }
            .build()
        return try {
            FaceLandmarker.createFromOptions(appContext, options)
        } catch (e: Exception) {
            throw PerceptionException("Could not load ${config.faceModelAsset}", e)
        }
    }

    private fun <T> withFallback(create: (ComputeDelegate) -> T): Pair<T, ComputeDelegate> {
        checkAsset(config.handModelAsset)
        if (config.faceEnabled) checkAsset(config.faceModelAsset)
        if (config.preferGpu) {
            try {
                return create(ComputeDelegate.GPU) to ComputeDelegate.GPU
            } catch (e: Exception) {
                // GPU delegate unsupported on this phone/driver: fall back to CPU (M1 §3.3).
            }
        }
        return try {
            create(ComputeDelegate.CPU) to ComputeDelegate.CPU
        } catch (e: Exception) {
            throw PerceptionException("Could not load ${config.handModelAsset}", e)
        }
    }

    private fun checkAsset(name: String) {
        val present = try {
            appContext.assets.open(name).close()
            true
        } catch (e: java.io.IOException) {
            false
        }
        if (!present) throw PerceptionException("Model file $name is missing from app assets (see EDL-006)")
    }

    private fun baseOptions(asset: String, delegate: ComputeDelegate): BaseOptions =
        BaseOptions.builder()
            .setModelAssetPath(asset)
            .setDelegate(if (delegate == ComputeDelegate.GPU) Delegate.GPU else Delegate.CPU)
            .build()

    private fun NormalizedLandmark.toLandmark() = Landmark(x(), y(), z())
}

class PerceptionException(message: String, cause: Throwable? = null) : Exception(message, cause)
