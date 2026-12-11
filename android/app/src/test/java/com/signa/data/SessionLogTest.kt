package com.signa.data

import com.signa.camera.TimestampQuality
import com.signa.gesture.Decision
import com.signa.perception.Face
import com.signa.perception.Hand
import com.signa.perception.HandSide
import com.signa.perception.Landmark
import com.signa.perception.LandmarkFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@Suppress("UNCHECKED_CAST")
class SessionLogTest {

    @get:Rule val tmp = TemporaryFolder()

    private val consent = Consent(landmarks = true, trainingUse = false, minor = false, guardianConsent = false, participantId = "P07")
    private fun info(c: Consent = consent, id: String = "s1") = SessionInfo(id, "0.1.0", "Pixel Test", 35, 1_000L, c)

    @Test
    fun frameLineFollowsTheM1Schema() {
        val hand = Hand(HandSide.RIGHT, 0.97f, List(21) { Landmark(0.123456789f, 0.5f, -0.01f) })
        val f = LandmarkFrame(123_456_789L, "phone_cam", TimestampQuality.DEVICE_CAPTURE, 640, 480, listOf(hand), Face(123_000_000L, listOf(Landmark(0.1f, 0.2f, 0.3f))))
        val m = Json.parse(SessionLogFormat.frame(f)) as Map<String, Any?>
        assertEquals("frame", m["type"])
        assertEquals(123_456_789L, m["t_us"])
        assertEquals("phone_cam", m["src"])
        assertEquals(640L, m["w"])
        val h = (m["hands"] as List<Map<String, Any?>>).single()
        assertEquals("Right", h["side"])
        val lm = h["lm"] as List<List<Double>>
        assertEquals(21, lm.size)
        assertEquals(0.12346, lm[0][0], 1e-9) // rounded to 5 decimals
        assertEquals(-0.01, lm[0][2], 1e-9)
        assertEquals(123_000_000L, (m["face"] as Map<String, Any?>)["t_us"])
    }

    @Test
    fun frameWithoutHandsOrFace() {
        val f = LandmarkFrame(5L, "glasses_cam", TimestampQuality.DEVICE_SYNCED, 320, 240, emptyList())
        val m = Json.parse(SessionLogFormat.frame(f)) as Map<String, Any?>
        assertEquals(emptyList<Any>(), m["hands"])
        assertNull(m["face"])
        assertEquals("DEVICE_SYNCED", m["ts_quality"])
    }

    @Test
    fun labelLineRecordsVerdict() {
        val ok = Json.parse(SessionLogFormat.label(9L, "water", 1L, 2L, Verdict(true, null))) as Map<String, Any?>
        assertEquals("correct", ok["verdict"])
        assertEquals("water", ok["actual"])
        val wrong = Json.parse(SessionLogFormat.label(9L, "water", 1L, 2L, Verdict(false, "help"))) as Map<String, Any?>
        assertEquals("wrong", wrong["verdict"])
        assertEquals("help", wrong["actual"])
    }

    @Test
    fun recorderWritesHeaderThenLines() {
        val rec = SessionRecorder.start(tmp.root, info())
        rec.frame(LandmarkFrame(5L, "phone_cam", TimestampQuality.ESTIMATED, 640, 480, emptyList()))
        rec.recognition(10L, "water", 0.8f, 1L, 5L, Decision.ACCEPT)
        rec.label(11L, "water", 1L, 5L, Verdict(true, null))
        rec.close()
        rec.frame(LandmarkFrame(6L, "phone_cam", TimestampQuality.ESTIMATED, 640, 480, emptyList())) // ignored after close
        val lines = rec.file.readLines().map { Json.parse(it) as Map<String, Any?> }
        assertEquals(listOf("session", "frame", "recognition", "label"), lines.map { it["type"] })
        val header = lines[0]
        assertEquals(SessionLogFormat.SCHEMA, header["schema"])
        val c = header["consent"] as Map<String, Any?>
        assertEquals(false, c["video"])
        assertEquals("P07", c["participant"])
        assertEquals("accept", lines[2]["decision"])
    }

    @Test
    fun noConsentNoLog() {
        assertThrows(IllegalStateException::class.java) {
            SessionRecorder.start(tmp.root, info(consent.copy(landmarks = false)))
        }
        val minorNoGuardian = consent.copy(minor = true, guardianConsent = false)
        assertFalse(minorNoGuardian.allowsLogging)
        assertThrows(IllegalStateException::class.java) { SessionRecorder.start(tmp.root, info(minorNoGuardian)) }
        assertTrue(consent.copy(minor = true, guardianConsent = true).allowsLogging)
        assertEquals(0, tmp.root.listFiles()!!.size)
    }

    @Test
    fun unsafeSessionIdRejected() {
        assertThrows(IllegalArgumentException::class.java) { SessionRecorder.start(tmp.root, info(id = "../x")) }
    }
}
