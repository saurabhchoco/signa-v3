package com.signa.data

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Append-only file of raw JPEG frames, exactly as the glasses sent them (task D1 §4.5): no
 * re-encoding, one frame after another. The byte range of each frame goes into the session log as a
 * `jpeg` line ([SessionRecorder.jpeg]), so tools can find a frame by its capture time.
 *
 * Only created when the session's consent allows frames ([Consent.allowsFrames]). Thread-safe.
 */
class JpegStore private constructor(val file: File, private val out: BufferedOutputStream) {
    private var bytes = 0L
    private var count = 0L
    private var closed = false

    /** Total bytes written so far (= the offset the next frame will get). */
    val totalBytes: Long @Synchronized get() = bytes

    /** Frames written so far. */
    val frames: Long @Synchronized get() = count

    /** Appends [jpeg] and returns its byte offset in the file, or -1 if the store is closed. */
    @Synchronized
    fun append(jpeg: ByteArray): Long {
        if (closed) return -1
        val offset = bytes
        out.write(jpeg)
        bytes += jpeg.size
        count++
        return offset
    }

    @Synchronized
    fun flush() {
        if (!closed) out.flush()
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        out.close()
    }

    companion object {
        const val FILE_NAME = "glasses.jpgs"

        /** Throws [IllegalStateException] without frames consent or if the file already exists. */
        fun create(dir: File, consent: Consent): JpegStore {
            check(consent.allowsFrames) { "no consent for saving raw frames" }
            dir.mkdirs()
            val file = File(dir, FILE_NAME)
            check(!file.exists()) { "frame file already exists" }
            return JpegStore(file, BufferedOutputStream(FileOutputStream(file), 1 shl 16))
        }
    }
}
