package com.signa.camera

import android.graphics.BitmapFactory
import com.signa.device.GlassesServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull

/**
 * Frames from the glasses camera, received by [GlassesServer] (protocol v1).
 *
 * Capture times are the glasses' own, mapped to the app timeline by time sync ([TimestampQuality.DEVICE_SYNCED]).
 * Frames that arrive before the first sync are dropped by the server, never stamped with arrival time.
 *
 * @param rotationDegrees how the board is mounted (0/90/180/270); not fixed until the frame design is (EP1).
 */
class GlassesCameraSource(
    private val server: GlassesServer,
    private val rotationDegrees: Int = 0,
) : CameraSource {

    override val sourceId = "glasses_cam"

    override fun frames(): Flow<CameraFrame> {
        var firstIndex = -1L
        return server.frames
            .conflate() // latest frame wins: decode only the newest
            .mapNotNull { f ->
                val bitmap = BitmapFactory.decodeByteArray(f.jpeg, 0, f.jpeg.size) ?: return@mapNotNull null
                if (firstIndex < 0) firstIndex = f.index
                CameraFrame(
                    sourceId = sourceId,
                    seq = f.index - firstIndex,
                    captureTimeUs = f.captureTimeUs,
                    timestampQuality = TimestampQuality.DEVICE_SYNCED,
                    bitmap = bitmap,
                    rotationDegrees = rotationDegrees,
                    mirrored = false, // looks out from the wearer, like a back camera
                )
            }
            .flowOn(Dispatchers.Default)
    }
}
