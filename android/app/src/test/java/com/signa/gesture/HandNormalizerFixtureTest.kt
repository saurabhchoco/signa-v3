package com.signa.gesture

import com.signa.camera.TimestampQuality
import com.signa.data.Json
import com.signa.perception.Hand
import com.signa.perception.HandSide
import com.signa.perception.Landmark
import com.signa.perception.LandmarkFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * Cross-check between this normaliser and its Python port `ml/signa_ml/normalize.py` (task R1 §4.2).
 *
 * Both check against one shared fixture, `ml/tests/fixtures/hand_normalizer_v1.json`: input frames
 * written by `ml/tests/make_normalizer_fixture.py`, expected outputs written by THIS code. To
 * (re)write the expected outputs after an intended change (bump [HandNormalizer.VERSION] too):
 *   SIGNA_WRITE_NORMALIZER_FIXTURE=1 ./gradlew :app:testDebugUnitTest --tests '*HandNormalizerFixtureTest*'
 */
class HandNormalizerFixtureTest {

    private val fixtureFile = File("../../ml/tests/fixtures/hand_normalizer_v1.json")

    @Suppress("UNCHECKED_CAST")
    @Test
    fun matchesSharedFixture() {
        val fixture = Json.parse(fixtureFile.readText()) as Map<String, Any?>
        assertEquals(HandNormalizer.VERSION.toLong(), (fixture["normalizer_version"] as Number).toLong())
        val frames = (fixture["frames"] as List<Map<String, Any?>>)
        val outputs = frames.map { HandNormalizer.normalize(toFrame(it)) }

        if (System.getenv("SIGNA_WRITE_NORMALIZER_FIXTURE") == "1") {
            val updated = LinkedHashMap(fixture)
            updated["expected"] = outputs.map { linkedMapOf("right" to handJson(it.right), "left" to handJson(it.left)) }
            fixtureFile.writeText(Json.write(updated) + "\n")
            return
        }

        val tol = (fixture["tolerance"] as Number).toFloat()
        val expected = fixture["expected"] as? List<Map<String, Any?>>
        assertNotNull("fixture has no expected outputs; see this class's KDoc", expected)
        assertEquals(frames.size, expected!!.size)
        for ((i, out) in outputs.withIndex()) {
            val note = "frame $i (${frames[i]["note"]})"
            checkHand(note + " right", expected[i]["right"] as Map<String, Any?>?, out.right, tol)
            checkHand(note + " left", expected[i]["left"] as Map<String, Any?>?, out.left, tol)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun toFrame(f: Map<String, Any?>) = LandmarkFrame(
        timestampUs = (f["t_us"] as Number).toLong(),
        sourceId = "fixture",
        timestampQuality = TimestampQuality.DEVICE_CAPTURE,
        imageWidth = (f["w"] as Number).toInt(),
        imageHeight = (f["h"] as Number).toInt(),
        hands = (f["hands"] as List<Map<String, Any?>>).map { h ->
            Hand(
                side = HandSide.fromMediaPipe(h["side"] as String),
                score = (h["score"] as Number).toFloat(),
                landmarks = (h["lm"] as List<List<Number>>).map { Landmark(it[0].toFloat(), it[1].toFloat(), it[2].toFloat()) },
            )
        },
    )

    private fun handJson(h: NormalizedHand?): Map<String, Any?>? = h?.let {
        linkedMapOf(
            "side" to sideName(it.side),
            "score" to it.score,
            "points" to it.points.map(::vec),
            "palm_size" to it.palmSize,
            "wrist" to vec(it.wrist),
            "palm_normal" to vec(it.palmNormal),
            "wrist_angle_rad" to it.wristAngleRad,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun checkHand(what: String, want: Map<String, Any?>?, got: NormalizedHand?, tol: Float) {
        if (want == null) {
            assertNull("$what should be absent", got)
            return
        }
        assertNotNull("$what should be present", got)
        assertEquals("$what side", want["side"], sideName(got!!.side))
        assertEquals("$what palm_size", (want["palm_size"] as Number).toFloat(), got.palmSize, tol)
        assertEquals("$what wrist_angle", (want["wrist_angle_rad"] as Number).toFloat(), got.wristAngleRad, tol)
        checkVec("$what wrist", want["wrist"] as List<Number>, got.wrist, tol)
        checkVec("$what palm_normal", want["palm_normal"] as List<Number>, got.palmNormal, tol)
        val pts = want["points"] as List<List<Number>>
        for (k in 0 until 21) checkVec("$what point $k", pts[k], got.points[k], tol)
    }

    private fun checkVec(what: String, want: List<Number>, got: Vec3, tol: Float) {
        assertEquals("$what x", want[0].toFloat(), got.x, tol)
        assertEquals("$what y", want[1].toFloat(), got.y, tol)
        assertEquals("$what z", want[2].toFloat(), got.z, tol)
    }

    private fun vec(v: Vec3) = listOf(v.x, v.y, v.z)

    private fun sideName(s: HandSide) = when (s) {
        HandSide.LEFT -> "Left"
        HandSide.RIGHT -> "Right"
        HandSide.UNKNOWN -> "Unknown"
    }
}
