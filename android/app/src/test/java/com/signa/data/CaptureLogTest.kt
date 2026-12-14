package com.signa.data

import com.signa.camera.TimestampQuality
import com.signa.perception.Hand
import com.signa.perception.HandSide
import com.signa.perception.Landmark
import com.signa.perception.LandmarkFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Session log v2 capture lines, frames consent and [JpegStore] (task D1 §4.5, §4.6).
 *
 * Also the "both sides" check (AGENTS.md §8.5): [writesSharedFixture] writes a small capture session
 * with the real writers and compares it with `ml/tests/fixtures/capture_v2/`, which the Python reader
 * test (`ml/tests/test_import_capture.py`) reads. To rewrite the fixture after an intended change:
 *   SIGNA_WRITE_CAPTURE_FIXTURE=1 ./gradlew :app:testDebugUnitTest --tests '*CaptureLogTest*'
 */
class CaptureLogTest {
    @get:Rule val tmp = TemporaryFolder()

    private val adult = Consent(landmarks = true, trainingUse = true, minor = false, guardianConsent = false, participantId = "lead", frames = true)

    @Test
    fun framesConsentRules() {
        assertTrue(adult.allowsFrames)
        assertFalse(adult.copy(frames = false).allowsFrames)
        assertFalse(adult.copy(landmarks = false).allowsFrames)
        // A minor never gets raw frames under D1, even with guardian consent.
        assertFalse(adult.copy(minor = true, guardianConsent = true).allowsFrames)
        assertTrue(adult.copy(minor = true, guardianConsent = true).allowsLogging)
    }

    @Test(expected = IllegalStateException::class)
    fun jpegStoreRefusesWithoutFramesConsent() {
        JpegStore.create(tmp.root, adult.copy(frames = false))
    }

    @Test
    fun sessionLineRecordsFramesConsentAndDetails() {
        val info = info().copy(consent = adult.copy(frames = false))
        @Suppress("UNCHECKED_CAST")
        val line = Json.parse(SessionLogFormat.session(info)) as Map<String, Any?>
        assertEquals("signa.session/2", line["schema"])
        assertEquals(false, (line["consent"] as Map<*, *>)["video"])
        assertEquals("right", (line["details"] as Map<*, *>)["camera_side"])
    }

    @Test
    fun jpegStoreOffsetsMatchBytes() {
        val store = JpegStore.create(tmp.root, adult)
        val a = byteArrayOf(1, 2, 3)
        val b = byteArrayOf(4, 5, 6, 7, 8)
        assertEquals(0L, store.append(a))
        assertEquals(3L, store.append(b))
        store.close()
        assertEquals(-1L, store.append(a))
        assertArrayEquals(a + b, File(tmp.root, JpegStore.FILE_NAME).readBytes())
        assertEquals(2L, store.frames)
        assertEquals(8L, store.totalBytes)
    }

    @Test
    fun writesSharedFixture() {
        val fixture = File("../../ml/tests/fixtures/capture_v2")
        val dir = if (System.getenv("SIGNA_WRITE_CAPTURE_FIXTURE") == "1") {
            fixture.deleteRecursively()
            fixture
        } else {
            tmp.newFolder("capture_v2")
        }
        writeSession(dir)
        if (dir == fixture) return
        for (name in listOf("session.jsonl", JpegStore.FILE_NAME)) {
            assertArrayEquals("$name differs from the shared fixture; see this class's KDoc", File(fixture, name).readBytes(), File(dir, name).readBytes())
        }
    }

    private fun info() = SessionInfo(
        sessionId = "20261214-120000", appVersion = "test", deviceModel = "test", androidVersion = 35, startedUs = 1_000_000,
        consent = adult, details = linkedMapOf("signer" to "lead", "camera_side" to "right", "resolution" to "VGA"),
    )

    /** A tiny capture session: 2 prompts, 10 frames with fake JPEGs, one kept clip, one missed, one redo mark. */
    private fun writeSession(dir: File) {
        val rec = SessionRecorder.start(dir, info(), fileName = "session.jsonl")
        val jpegs = JpegStore.create(dir, adult)
        rec.prompt(1_000_000, 1, "water", 1, 1)
        for (i in 0 until 10) {
            val t = 4_000_000L + i * 80_000
            // Fake JPEGs: SOI marker, frame number, EOI marker. Real ones come from the glasses.
            val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), i.toByte(), 0xFF.toByte(), 0xD9.toByte())
            rec.jpeg(t, i.toLong(), "glasses_cam", jpegs.append(bytes), bytes.size)
            val hands = if (i in 3..7) listOf(Hand(HandSide.RIGHT, 0.9f, List(21) { k -> Landmark(0.5f + k * 0.01f, 0.5f, -0.01f * k) })) else emptyList()
            rec.frame(LandmarkFrame(t, "glasses_cam", TimestampQuality.DEVICE_SYNCED, 640, 480, hands))
        }
        rec.clip(5_200_000, 1, "water", 4_240_000 - 300_000, 4_560_000 + 200_000, "kept")
        rec.prompt(5_300_000, 2, "toilet", 1, 1)
        rec.clip(14_300_000, 2, "toilet", 0, 0, "missed")
        rec.mark(14_400_000, 1, "redo")
        rec.prompt(14_500_000, 3, "water", 1, 1)
        rec.end(15_000_000, prompts = 3, clipsKept = 1, jpegFrames = jpegs.frames, jpegBytes = jpegs.totalBytes)
        jpegs.close()
        rec.close()
    }
}
