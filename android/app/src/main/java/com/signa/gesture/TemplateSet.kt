package com.signa.gesture

import com.signa.data.Json
import com.signa.data.JsonException
import com.signa.data.list
import com.signa.data.num
import com.signa.data.str
import com.signa.data.strOrNull
import kotlin.math.roundToLong

/** A sign the app can recognize: its name (what gets shown and spoken) and its [category]. */
data class SignInfo(val label: String, val category: SignCategory = SignCategory.GENERAL)

/**
 * The recorded signs and their samples. Immutable; editing returns a new set. Saved and shared as
 * JSON (M1 §3.5: export/import), schema `signa.templates/1`.
 */
data class TemplateSet(val signs: List<SignInfo>, val samples: List<TemplateSample>) {

    fun categoryOf(label: String): SignCategory = signs.firstOrNull { it.label == label }?.category ?: SignCategory.GENERAL

    fun sampleCount(label: String): Int = samples.count { it.label == label }

    /** Adds [newSamples] for [sign]; the sign is added if new, its category updated if it exists. */
    fun plus(sign: SignInfo, newSamples: List<TemplateSample>): TemplateSet {
        require(newSamples.all { it.label == sign.label }) { "samples must be for ${sign.label}" }
        val others = signs.filter { it.label != sign.label }
        return TemplateSet(others + sign, samples + newSamples)
    }

    fun without(label: String) = TemplateSet(signs.filter { it.label != label }, samples.filter { it.label != label })

    fun toJson(): String = Json.write(
        linkedMapOf(
            "schema" to SCHEMA,
            "normalizer" to HandNormalizer.VERSION,
            "signs" to signs.map { linkedMapOf("label" to it.label, "category" to it.category.name.lowercase()) },
            "samples" to samples.map { s ->
                linkedMapOf(
                    "label" to s.label,
                    "right" to s.shapes.right?.let(::points),
                    "left" to s.shapes.left?.let(::points),
                    "left_from_right" to s.shapes.leftFromRight?.let(::vec),
                )
            },
        ),
    )

    companion object {
        const val SCHEMA = "signa.templates/1"
        val EMPTY = TemplateSet(emptyList(), emptyList())

        /** Throws [JsonException] if [text] is not a valid template file for this app version. */
        @Suppress("UNCHECKED_CAST")
        fun fromJson(text: String): TemplateSet {
            val root = Json.parse(text) as? Map<String, Any?> ?: throw JsonException("not a template file")
            if (root.str("schema") != SCHEMA) throw JsonException("unsupported template schema ${root["schema"]}")
            if (root.num("normalizer").toInt() != HandNormalizer.VERSION) {
                throw JsonException("templates were made with normalizer v${root["normalizer"]}, this app uses v${HandNormalizer.VERSION}; record them again")
            }
            val signs = root.list("signs").map { o ->
                val m = o as? Map<String, Any?> ?: throw JsonException("bad sign entry")
                val cat = m.strOrNull("category")?.uppercase() ?: "GENERAL"
                SignInfo(m.str("label"), SignCategory.entries.firstOrNull { it.name == cat } ?: throw JsonException("unknown category $cat"))
            }
            val labels = signs.mapTo(HashSet()) { it.label }
            val samples = root.list("samples").map { o ->
                val m = o as? Map<String, Any?> ?: throw JsonException("bad sample entry")
                val label = m.str("label")
                if (label !in labels) throw JsonException("sample for unknown sign '$label'")
                TemplateSample(label, HandShapes(readPoints(m["right"]), readPoints(m["left"]), readVec(m["left_from_right"])))
            }
            return TemplateSet(signs, samples)
        }

        private fun points(p: List<Vec3>) = p.map(::vec)
        private fun vec(v: Vec3) = listOf(r(v.x), r(v.y), r(v.z))
        private fun r(f: Float) = (f * 10_000.0).roundToLong() / 10_000.0

        private fun readPoints(o: Any?): List<Vec3>? {
            if (o == null) return null
            val l = o as? List<*> ?: throw JsonException("hand must be a list")
            if (l.size != 21) throw JsonException("a hand has 21 points, got ${l.size}")
            return l.map { readVec(it) ?: throw JsonException("missing point") }
        }

        private fun readVec(o: Any?): Vec3? {
            if (o == null) return null
            val l = o as? List<*> ?: throw JsonException("point must be [x,y,z]")
            if (l.size != 3) throw JsonException("point must be [x,y,z]")
            val n = l.map { (it as? Number)?.toFloat() ?: throw JsonException("point values must be numbers") }
            if (n.any { !it.isFinite() }) throw JsonException("point values must be finite")
            return Vec3(n[0], n[1], n[2])
        }
    }
}
