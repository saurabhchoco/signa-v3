package com.signa.data

/**
 * Minimal JSON for SIGNĀ's own files (session logs, sign templates). Values are plain Kotlin:
 * `Map<String, Any?>` (insertion order kept), `List<Any?>`, `String`, `Number`, `Boolean`, `null`.
 *
 * Written in-house instead of adding a library: Android's org.json does not run in JVM unit tests,
 * and these files only need the basics. Parsing returns numbers as [Double] (or [Long] when the
 * text has no fraction or exponent).
 */
object Json {

    fun write(value: Any?): String = StringBuilder().also { write(value, it) }.toString()

    fun write(value: Any?, out: StringBuilder) {
        when (value) {
            null -> out.append("null")
            is String -> writeString(value, out)
            is Boolean -> out.append(value)
            // Shortest text that reads back as the same value (Float.toString), not the widened Double.
            is Float -> {
                require(value.isFinite()) { "JSON has no NaN or infinity" }
                if (value == Math.rint(value.toDouble()).toFloat() && kotlin.math.abs(value) < 1e7f) out.append(value.toLong()) else out.append(value)
            }
            is Double -> writeNumber(value, out)
            is Number -> out.append(value.toLong())
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    writeString(k.toString(), out)
                    out.append(':')
                    write(v, out)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                var first = true
                for (v in value) {
                    if (!first) out.append(',')
                    first = false
                    write(v, out)
                }
                out.append(']')
            }
            is FloatArray -> write(value.asList(), out)
            else -> throw IllegalArgumentException("can't write ${value.javaClass.simpleName} as JSON")
        }
    }

    private fun writeNumber(d: Double, out: StringBuilder) {
        require(d.isFinite()) { "JSON has no NaN or infinity" }
        if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) out.append(d.toLong()) else out.append(d)
    }

    private fun writeString(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c < ' ') out.append("\\u%04x".format(c.code)) else out.append(c)
            }
        }
        out.append('"')
    }

    /** Parses one JSON value. Throws [JsonException] on malformed input or trailing text. */
    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value()
        p.skipWs()
        if (p.i != text.length) throw JsonException("unexpected text at ${p.i}")
        return v
    }

    private class Parser(val s: String) {
        var i = 0

        fun skipWs() {
            while (i < s.length && s[i] in " \t\r\n") i++
        }

        fun value(): Any? {
            skipWs()
            if (i >= s.length) throw JsonException("unexpected end")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else throw JsonException("unexpected '$c' at $i")
            }
        }

        private fun literal(word: String, v: Any?): Any? {
            if (!s.startsWith(word, i)) throw JsonException("bad literal at $i")
            i += word.length
            return v
        }

        private fun obj(): Map<String, Any?> {
            i++
            val m = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') { i++; return m }
            while (true) {
                skipWs()
                if (peek() != '"') throw JsonException("expected key at $i")
                val k = str()
                skipWs()
                expect(':')
                m[k] = value()
                skipWs()
                when (peek()) {
                    ',' -> i++
                    '}' -> { i++; return m }
                    else -> throw JsonException("expected , or } at $i")
                }
            }
        }

        private fun arr(): List<Any?> {
            i++
            val l = ArrayList<Any?>()
            skipWs()
            if (peek() == ']') { i++; return l }
            while (true) {
                l += value()
                skipWs()
                when (peek()) {
                    ',' -> i++
                    ']' -> { i++; return l }
                    else -> throw JsonException("expected , or ] at $i")
                }
            }
        }

        private fun str(): String {
            expect('"')
            val b = StringBuilder()
            while (true) {
                if (i >= s.length) throw JsonException("unterminated string")
                val c = s[i++]
                when {
                    c == '"' -> return b.toString()
                    c == '\\' -> {
                        if (i >= s.length) throw JsonException("unterminated escape")
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> b.append(e)
                            'n' -> b.append('\n')
                            'r' -> b.append('\r')
                            't' -> b.append('\t')
                            'b' -> b.append('\b')
                            'f' -> b.append('\u000C')
                            'u' -> {
                                if (i + 4 > s.length) throw JsonException("bad \\u escape")
                                b.append(s.substring(i, i + 4).toIntOrNull(16)?.toChar() ?: throw JsonException("bad \\u escape"))
                                i += 4
                            }
                            else -> throw JsonException("bad escape \\$e")
                        }
                    }
                    c < ' ' -> throw JsonException("control character in string")
                    else -> b.append(c)
                }
            }
        }

        private fun num(): Number {
            val start = i
            if (peek() == '-') i++
            while (i < s.length && s[i] in "0123456789.eE+-") i++
            val t = s.substring(start, i)
            val isInt = t.none { it == '.' || it == 'e' || it == 'E' }
            return (if (isInt) t.toLongOrNull() else t.toDoubleOrNull()) ?: throw JsonException("bad number '$t'")
        }

        private fun peek(): Char = if (i < s.length) s[i] else '\u0000'

        private fun expect(c: Char) {
            if (peek() != c) throw JsonException("expected '$c' at $i")
            i++
        }
    }
}

class JsonException(message: String) : Exception(message)

// Small typed readers for parsed JSON; throw JsonException with the key name when the shape is wrong.
fun Map<String, Any?>.str(key: String): String = this[key] as? String ?: throw JsonException("'$key' must be a string")
fun Map<String, Any?>.strOrNull(key: String): String? = this[key] as? String
fun Map<String, Any?>.num(key: String): Number = this[key] as? Number ?: throw JsonException("'$key' must be a number")
fun Map<String, Any?>.list(key: String): List<Any?> = this[key] as? List<Any?> ?: throw JsonException("'$key' must be a list")
@Suppress("UNCHECKED_CAST")
fun Map<String, Any?>.obj(key: String): Map<String, Any?> = this[key] as? Map<String, Any?> ?: throw JsonException("'$key' must be an object")
