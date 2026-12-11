package com.signa.gesture

import com.signa.camera.TimestampQuality
import com.signa.data.JsonException
import com.signa.perception.Hand
import com.signa.perception.HandSide
import com.signa.perception.Landmark
import com.signa.perception.LandmarkFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplateRecognizerTest {

    private val open = HandNormalizerTest.rightPalmFacingCamera()
    private val fist = fist(open)

    private fun frame(t: Long, vararg hands: Hand) = LandmarkFrame(t, "test", TimestampQuality.DEVICE_CAPTURE, 100, 100, hands.toList())
    private fun frames(n: Int, start: Long = 0L, vararg hands: Hand) = List(n) { frame(start + it * 66_000L, *hands) }

    private fun set(): TemplateSet = TemplateSet.EMPTY
        .plus(SignInfo("hello"), TemplateCapture.samples("hello", frames(10, 0L, open)))
        .plus(SignInfo("stop"), TemplateCapture.samples("stop", frames(10, 0L, fist)))

    private fun recognizer(rule: WindowRule = WindowRule.Majority(0.6f, 6)) = TemplateRecognizer(set().samples, TemplateConfig(rule = rule))

    @Test
    fun recognizesEachSignWithHighConfidence() {
        val r = recognizer().recognize(frames(10, 0L, open))!!
        assertEquals("hello", r.label)
        assertTrue("confidence ${r.confidence}", r.confidence > 0.9f)
        assertEquals("stop", recognizer().recognize(frames(10, 0L, fist))!!.label)
    }

    @Test
    fun movedAndResizedHandStillMatches() {
        val smallLeftOfFrame = open.copy(landmarks = open.landmarks.map { Landmark(0.2f + (it.x - 0.5f) * 0.6f, 0.3f + (it.y - 0.5f) * 0.6f, it.z) })
        assertEquals("hello", recognizer().recognize(frames(10, 0L, smallLeftOfFrame))!!.label)
    }

    @Test
    fun oneMatchingFrameAmongNoHandsDoesNotTrigger() {
        val window = frames(9, 0L) + frame(9 * 66_000L, open)
        assertNull(recognizer().recognize(window))
    }

    @Test
    fun noTemplatesOrNoFrames() {
        assertNull(TemplateRecognizer(emptyList()).recognize(frames(10, 0L, open)))
        assertNull(recognizer().recognize(emptyList()))
    }

    @Test
    fun farShapeMatchesNothing() {
        val r = TemplateRecognizer(set().samples, TemplateConfig(maxDistance = 0.05f))
        val half = blend(open, fist, 0.5f)
        assertNull(r.match(0, HandShapes.of(HandNormalizer.normalize(frame(0, half)))).label)
    }

    @Test
    fun ambiguousShapeHasLowConfidence() {
        val half = blend(open, fist, 0.5f)
        val m = recognizer().match(0, HandShapes.of(HandNormalizer.normalize(frame(0, half))))
        assertTrue("confidence ${m.confidence}", m.confidence < 0.3f)
    }

    @Test
    fun oneHandNeverMatchesATwoHandSign() {
        val leftOpen = open.copy(side = HandSide.LEFT, landmarks = open.landmarks.map { Landmark(1f - it.x, it.y, it.z) })
        val twoHanded = TemplateSet.EMPTY.plus(SignInfo("both"), TemplateCapture.samples("both", frames(10, 0L, open, leftOpen)))
        val r = TemplateRecognizer(twoHanded.samples)
        assertNull(r.recognize(frames(10, 0L, open)))
        assertEquals("both", r.recognize(frames(10, 0L, open, leftOpen))!!.label)
    }

    @Test
    fun twoHandPlacementCounts() {
        val leftOpen = open.copy(side = HandSide.LEFT, landmarks = open.landmarks.map { Landmark(1f - it.x, it.y, it.z) })
        val leftOpenLower = leftOpen.copy(landmarks = leftOpen.landmarks.map { Landmark(it.x, it.y + 0.3f, it.z) })
        val r = TemplateRecognizer(TemplateCapture.samples("level", frames(5, 0L, open, leftOpen)))
        val same = r.distance(HandShapes.of(HandNormalizer.normalize(frame(0, open, leftOpen))), HandShapes.of(HandNormalizer.normalize(frame(0, open, leftOpen))))
        val moved = r.distance(HandShapes.of(HandNormalizer.normalize(frame(0, open, leftOpen))), HandShapes.of(HandNormalizer.normalize(frame(0, open, leftOpenLower))))
        assertEquals(0f, same, 1e-6f)
        assertTrue("moved $moved", moved > 0.2f)
    }

    @Test
    fun captureThinsLongRecordings() {
        assertEquals(20, TemplateCapture.samples("x", frames(100, 0L, open)).size)
        assertEquals(3, TemplateCapture.samples("x", frames(3, 0L, open) + frames(4, 0L)).size)
        assertThrows(IllegalArgumentException::class.java) { TemplateCapture.samples(" ", frames(3, 0L, open)) }
    }

    @Test
    fun templateSetJsonRoundTrip() {
        val s = set().plus(SignInfo("five", SignCategory.NUMBER), TemplateCapture.samples("five", frames(2, 0L, open)))
        val back = TemplateSet.fromJson(s.toJson())
        assertEquals(s.signs, back.signs)
        assertEquals(s.samples.size, back.samples.size)
        assertEquals(SignCategory.NUMBER, back.categoryOf("five"))
        // Same recognitions from the reloaded set (points are rounded to 4 decimals).
        assertEquals("stop", TemplateRecognizer(back.samples).recognize(frames(10, 0L, fist))!!.label)
    }

    @Test
    fun templateSetRejectsBadFiles() {
        val good = set().toJson()
        listOf(
            "[]",
            good.replace(TemplateSet.SCHEMA, "signa.templates/9"),
            good.replace("\"normalizer\":${HandNormalizer.VERSION}", "\"normalizer\":99"),
            good.replace("\"category\":\"general\"", "\"category\":\"bogus\""),
            good.replaceFirst("\"label\":\"hello\"", "\"label\":\"nope\""),
        ).forEach { bad ->
            assertThrows(JsonException::class.java) { TemplateSet.fromJson(bad) }
        }
    }

    @Test
    fun editingTheSet() {
        val s = set()
        assertEquals(10, s.sampleCount("hello"))
        val w = s.without("hello")
        assertEquals(listOf("stop"), w.signs.map { it.label })
        assertEquals(0, w.sampleCount("hello"))
        val again = s.plus(SignInfo("hello", SignCategory.NAME), TemplateCapture.samples("hello", frames(2, 0L, open)))
        assertEquals(12, again.sampleCount("hello"))
        assertEquals(SignCategory.NAME, again.categoryOf("hello"))
        assertEquals(2, again.signs.size)
    }

    @Test
    fun confidencePolicyIsStricterForRiskySigns() {
        val p = ConfidencePolicy(general = 0.5f, strict = 0.75f)
        val r = Recognition("x", 0.6f, 0, 1)
        assertEquals(Decision.ACCEPT, p.decide(r, SignCategory.GENERAL))
        assertEquals(Decision.REPEAT, p.decide(r, SignCategory.NUMBER))
        assertEquals(Decision.REPEAT, p.decide(r.copy(confidence = 0.4f), SignCategory.GENERAL))
        assertEquals(Decision.ACCEPT, p.decide(r.copy(confidence = 0.8f), SignCategory.MEDICAL))
        assertThrows(IllegalArgumentException::class.java) { ConfidencePolicy(general = 0.8f, strict = 0.5f) }
    }

    @Test
    fun streamReportsAHeldSignOnce() {
        val s = RecognitionStream(recognizer(WindowRule.Consecutive(4)), windowUs = 1_000_000, repeatGapUs = 1_500_000)
        val results = frames(60, 0L, open).mapNotNull { s.onFrame(it) } // ~4 s held
        assertEquals(1, results.size)
        assertEquals("hello", results.single().label)
    }

    @Test
    fun streamReportsTheSignAgainAfterAPause() {
        val s = RecognitionStream(recognizer(WindowRule.Consecutive(4)), windowUs = 1_000_000, repeatGapUs = 1_000_000)
        val first = frames(8, 0L, open)
        val pause = frames(30, 8 * 66_000L) // ~2 s, no hands
        val second = frames(8, 38 * 66_000L, open)
        val results = (first + pause + second).mapNotNull { s.onFrame(it) }
        assertEquals(listOf("hello", "hello"), results.map { it.label })
    }

    @Test
    fun streamReportsADifferentSignStraightAway() {
        val s = RecognitionStream(recognizer(WindowRule.Consecutive(4)))
        val results = (frames(8, 0L, open) + frames(8, 8 * 66_000L, fist)).mapNotNull { s.onFrame(it) }
        assertEquals(listOf("hello", "stop"), results.map { it.label })
    }

    @Test
    fun streamIgnoresOutOfOrderFrames() {
        val s = RecognitionStream(recognizer(WindowRule.Consecutive(2)))
        assertNull(s.onFrame(frame(100, open)))
        assertNull(s.onFrame(frame(50, open)))
        assertNotNull(s.onFrame(frame(200, open)))
    }

    companion object {
        /** The same hand with each finger's 3 outer joints pulled back to its knuckle: a rough fist. */
        fun fist(open: Hand): Hand {
            val lm = open.landmarks.toMutableList()
            for (mcp in listOf(5, 9, 13, 17)) {
                val k = lm[mcp]
                for (j in 1..3) lm[mcp + j] = Landmark(k.x + 0.005f * j, k.y + 0.02f * j, k.z)
            }
            return open.copy(landmarks = lm)
        }

        fun blend(a: Hand, b: Hand, t: Float) = a.copy(
            landmarks = a.landmarks.zip(b.landmarks) { p, q -> Landmark(p.x + (q.x - p.x) * t, p.y + (q.y - p.y) * t, p.z + (q.z - p.z) * t) },
        )
    }
}
