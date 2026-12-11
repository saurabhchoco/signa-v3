package com.signa.gesture

import com.signa.camera.TimestampQuality
import com.signa.perception.Hand
import com.signa.perception.HandSide
import com.signa.perception.Landmark
import com.signa.perception.LandmarkFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class HandNormalizerTest {

    @Test
    fun wristIsOriginAndPalmSizeIsOne() {
        val n = HandNormalizer.normalize(rightPalmFacingCamera(), 100, 100)!!
        assertVec(Vec3.ZERO, n.points[0])
        val meanKnuckle = (n.points[5].length() + n.points[9].length() + n.points[17].length()) / 3f
        assertEquals(1f, meanKnuckle, 1e-5f)
    }

    @Test
    fun sameShapeMovedOrResizedGivesSamePoints() {
        val base = HandNormalizer.normalize(rightPalmFacingCamera(), 100, 100)!!
        val moved = HandNormalizer.normalize(rightPalmFacingCamera().transform { x, y -> (x - 0.2f) to (y + 0.1f) }, 100, 100)!!
        val bigger = HandNormalizer.normalize(rightPalmFacingCamera().transform { x, y -> (0.5f + (x - 0.5f) * 1.7f) to (0.5f + (y - 0.5f) * 1.7f) }, 100, 100)!!
        for (i in 0 until 21) {
            assertVec(base.points[i], moved.points[i])
            assertVec(base.points[i], bigger.points[i])
        }
        assertEquals(base.palmSize * 1.7f, bigger.palmSize, 1e-4f)
    }

    @Test
    fun rotationIsKept() {
        val up = HandNormalizer.normalize(rightPalmFacingCamera(), 100, 100)!!
        val turned = HandNormalizer.normalize(rightPalmFacingCamera().rotate(PI / 2), 100, 100)!!
        assertNotEquals(up.points[12].x, turned.points[12].x, 0.1f)
        assertEquals(0f, up.wristAngleRad, 1e-4f)
        // Rotating the image +90° (x right, y down) turns "fingers up" into "fingers pointing right".
        assertEquals((PI / 2).toFloat(), turned.wristAngleRad, 1e-4f)
    }

    @Test
    fun aspectRatioIsUndoneSoUnitsAreEqualOnBothAxes() {
        // 320×240 image. Index knuckle 48 px right of the wrist, middle knuckle 48 px above it:
        // as fractions that's 0.15 of width and 0.2 of height, but the same real distance.
        val lm = MutableList(21) { Landmark(0.5f, 0.5f, 0f) }
        lm[0] = Landmark(0.5f, 0.8f, 0f)
        lm[5] = Landmark(0.65f, 0.8f, 0f)
        lm[9] = Landmark(0.5f, 0.6f, 0f)
        lm[17] = Landmark(0.35f, 0.8f, 0f)
        val n = HandNormalizer.normalize(Hand(HandSide.RIGHT, 1f, lm), 320, 240)!!
        assertEquals(n.points[5].length(), n.points[9].length(), 1e-5f)
        assertEquals(0.2f, n.palmSize, 1e-5f) // 48 px / 240 px
    }

    @Test
    fun palmNormalPointsOutOfThePalmForBothHands() {
        // Palm facing the camera: the palm side faces the camera, i.e. towards -z.
        val right = HandNormalizer.normalize(rightPalmFacingCamera(), 100, 100)!!
        assertTrue("right normal z=${right.palmNormal.z}", right.palmNormal.z < -0.9f)
        // A left hand palm facing the camera is the mirror image (x flipped) of the right one.
        val leftHand = rightPalmFacingCamera().transform { x, y -> (1f - x) to y }.copy(side = HandSide.LEFT)
        val left = HandNormalizer.normalize(leftHand, 100, 100)!!
        assertTrue("left normal z=${left.palmNormal.z}", left.palmNormal.z < -0.9f)
        assertEquals(1f, left.palmNormal.length(), 1e-5f)
    }

    @Test
    fun degenerateHandOrImageGivesNull() {
        val flat = Hand(HandSide.RIGHT, 1f, List(21) { Landmark(0.5f, 0.5f, 0f) })
        assertNull(HandNormalizer.normalize(flat, 100, 100))
        assertNull(HandNormalizer.normalize(rightPalmFacingCamera(), 0, 100))
    }

    @Test
    fun edgeOnPalmHasZeroNormal() {
        val lm = MutableList(21) { Landmark(0.5f, 0.5f, 0f) }
        lm[0] = Landmark(0.5f, 0.8f, 0f)
        lm[5] = Landmark(0.5f, 0.6f, 0f)
        lm[9] = Landmark(0.5f, 0.55f, 0f)
        lm[17] = Landmark(0.5f, 0.62f, 0f) // all knuckles in one line with the wrist
        val n = HandNormalizer.normalize(Hand(HandSide.RIGHT, 1f, lm), 100, 100)
        assertNotNull(n)
        assertVec(Vec3.ZERO, n!!.palmNormal)
    }

    @Test
    fun frameSlotsBySideThenScore() {
        val a = rightPalmFacingCamera().copy(score = 0.9f)
        val b = rightPalmFacingCamera().transform { x, y -> (x - 0.3f) to y }.copy(score = 0.6f)
        val f = HandNormalizer.normalize(frame(listOf(b, a)))
        assertEquals(0.9f, f.right!!.score)
        assertEquals(0.6f, f.left!!.score) // second "right" hand takes the free slot

        val u = rightPalmFacingCamera().copy(side = HandSide.UNKNOWN)
        val g = HandNormalizer.normalize(frame(listOf(u)))
        assertNotNull(g.right)
        assertNull(g.left)

        assertNull(HandNormalizer.normalize(frame(emptyList())).right)
    }

    // ---- helpers ----

    private fun frame(hands: List<Hand>) =
        LandmarkFrame(1_000L, "test", TimestampQuality.DEVICE_CAPTURE, 100, 100, hands)

    private fun assertVec(e: Vec3, a: Vec3, tol: Float = 1e-4f) {
        assertEquals("x", e.x, a.x, tol)
        assertEquals("y", e.y, a.y, tol)
        assertEquals("z", e.z, a.z, tol)
    }

    private fun Hand.transform(f: (Float, Float) -> Pair<Float, Float>) =
        copy(landmarks = landmarks.map { val (x, y) = f(it.x, it.y); Landmark(x, y, it.z) })

    private fun Hand.rotate(rad: Double): Hand {
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val w = landmarks[0]
        // Image axes (x right, y down): positive angle turns "up" (0,-1) towards "right" (1,0).
        return transform { x, y ->
            val dx = x - w.x
            val dy = y - w.y
            (w.x + dx * c - dy * s) to (w.y + dx * s + dy * c)
        }
    }

    companion object {
        /**
         * A right hand, palm facing the camera, fingers up, in a square image. The camera sees the
         * thumb and index on the image right, the pinky on the left.
         */
        fun rightPalmFacingCamera(): Hand {
            val xs = floatArrayOf(
                0.50f, 0.58f, 0.63f, 0.66f, 0.68f, // wrist, thumb 1-4
                0.55f, 0.56f, 0.565f, 0.57f, // index 5-8
                0.50f, 0.50f, 0.50f, 0.50f, // middle 9-12
                0.46f, 0.455f, 0.45f, 0.445f, // ring 13-16
                0.43f, 0.42f, 0.41f, 0.40f, // pinky 17-20
            )
            val ys = floatArrayOf(
                0.80f, 0.75f, 0.70f, 0.66f, 0.62f,
                0.60f, 0.52f, 0.47f, 0.43f,
                0.58f, 0.49f, 0.43f, 0.38f,
                0.60f, 0.52f, 0.47f, 0.43f,
                0.63f, 0.57f, 0.53f, 0.50f,
            )
            return Hand(HandSide.RIGHT, 0.95f, List(21) { Landmark(xs[it], ys[it], 0f) })
        }
    }
}
