package com.signa.gesture

import com.signa.perception.Hand
import com.signa.perception.HandSide
import com.signa.perception.LandmarkFrame
import kotlin.math.atan2
import kotlin.math.sqrt

/** Small 3D vector for hand geometry. */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun div(k: Float) = Vec3(x / k, y / k, z / k)
    operator fun times(k: Float) = Vec3(x * k, y * k, z * k)
    operator fun unaryMinus() = Vec3(-x, -y, -z)
    fun length(): Float = sqrt(x * x + y * y + z * z)
    fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun distanceTo(o: Vec3): Float = (this - o).length()

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
    }
}

/**
 * One hand after normalization (M1 §3.4).
 *
 * Coordinates are in "image-height units": x and z are rescaled by the image aspect ratio so that
 * one unit is the same length on every axis (MediaPipe gives x as a fraction of width and y as a
 * fraction of height). Axes: x to the image right, y down, z away from the camera.
 *
 * @property points 21 landmarks, wrist at the origin, divided by [palmSize]. **Rotation is kept**:
 *   a hand turned 90° gives different points, because orientation is part of a sign.
 * @property palmSize mean distance from the wrist to the index, middle and pinky knuckles
 *   (landmarks 5, 9, 17), in image-height units. Useful to compare the two hands or distance to camera.
 * @property wrist wrist position in the image, image-height units. Used for where the hands are
 *   relative to each other (two-handed signs).
 * @property palmNormal unit vector out of the palm (the side the fingers bend towards), same
 *   meaning for left and right hands. [Vec3.ZERO] if the palm is edge-on and the direction is undefined.
 * @property wristAngleRad in-plane angle of the wrist → middle-knuckle direction: 0 = fingers up,
 *   positive = turned towards the image right, range (-π, π].
 */
data class NormalizedHand(
    val side: HandSide,
    val score: Float,
    val points: List<Vec3>,
    val palmSize: Float,
    val wrist: Vec3,
    val palmNormal: Vec3,
    val wristAngleRad: Float,
)

/** Both hands of one frame after normalization; either may be absent. */
data class NormalizedFrame(
    val timestampUs: Long,
    val right: NormalizedHand?,
    val left: NormalizedHand?,
)

/**
 * Translate to the wrist and scale by hand size, keeping rotation (M1 §3.4). SIGNĀ-owned feature
 * step between perception and recognizers (AGENTS.md rule 4). Pure functions, no state.
 */
object HandNormalizer {
    /** Bumped when the output changes meaning; stored with templates and logs that use it. */
    const val VERSION = 1

    private const val WRIST = 0
    private const val INDEX_MCP = 5
    private const val MIDDLE_MCP = 9
    private const val PINKY_MCP = 17

    /** Below this palm size (image-height units) the hand is treated as degenerate. */
    private const val MIN_PALM_SIZE = 1e-4f

    /** Returns null if the hand is degenerate (all knuckles on the wrist) or the image size is invalid. */
    fun normalize(hand: Hand, imageWidth: Int, imageHeight: Int): NormalizedHand? {
        if (imageWidth <= 0 || imageHeight <= 0) return null
        val aspect = imageWidth.toFloat() / imageHeight
        val p = hand.landmarks.map { Vec3(it.x * aspect, it.y, it.z * aspect) }
        val wrist = p[WRIST]
        val palmSize = (wrist.distanceTo(p[INDEX_MCP]) + wrist.distanceTo(p[MIDDLE_MCP]) + wrist.distanceTo(p[PINKY_MCP])) / 3f
        if (!(palmSize > MIN_PALM_SIZE)) return null

        // For a right hand, (index - wrist) × (pinky - wrist) points out of the palm in these axes;
        // a left hand is the mirror image, so its cross product points out of the back.
        val cross = (p[INDEX_MCP] - wrist).cross(p[PINKY_MCP] - wrist)
        val len = cross.length()
        val normal = when {
            len <= 1e-9f -> Vec3.ZERO
            hand.side == HandSide.LEFT -> -(cross / len)
            else -> cross / len
        }
        val up = p[MIDDLE_MCP] - wrist
        return NormalizedHand(
            side = hand.side,
            score = hand.score,
            points = p.map { (it - wrist) / palmSize },
            palmSize = palmSize,
            wrist = wrist,
            palmNormal = normal,
            wristAngleRad = atan2(up.x, -up.y),
        )
    }

    /**
     * Normalizes every hand in [frame] and assigns them to right/left slots. If MediaPipe gives two
     * hands the same side (it happens with crossed or overlapping hands), the higher-score one keeps
     * that side and the other takes the free slot. [HandSide.UNKNOWN] hands take a free slot.
     */
    fun normalize(frame: LandmarkFrame): NormalizedFrame {
        val hands = frame.hands.mapNotNull { normalize(it, frame.imageWidth, frame.imageHeight) }
            .sortedByDescending { it.score }
        var right: NormalizedHand? = null
        var left: NormalizedHand? = null
        val rest = mutableListOf<NormalizedHand>()
        for (h in hands) {
            when {
                h.side == HandSide.RIGHT && right == null -> right = h
                h.side == HandSide.LEFT && left == null -> left = h
                else -> rest += h
            }
        }
        for (h in rest) {
            if (right == null) right = h else if (left == null) left = h
        }
        return NormalizedFrame(frame.timestampUs, right, left)
    }
}
