package com.signa.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class JsonTest {

    @Test
    fun writesAndReadsBackNestedValues() {
        val v = linkedMapOf(
            "s" to "a \"q\" \\ \n\t é ✓",
            "i" to 42,
            "l" to 1_700_000_000_123L,
            "neg" to -3,
            "f" to 0.1f,
            "d" to 2.5,
            "b" to true,
            "n" to null,
            "arr" to listOf(1, listOf<Any>(), mapOf<String, Any>()),
        )
        val text = Json.write(v)
        @Suppress("UNCHECKED_CAST")
        val back = Json.parse(text) as Map<String, Any?>
        assertEquals("a \"q\" \\ \n\t é ✓", back["s"])
        assertEquals(42L, back["i"])
        assertEquals(1_700_000_000_123L, back["l"])
        assertEquals(-3L, back["neg"])
        assertEquals(0.1, back["f"] as Double, 1e-9)
        assertEquals(2.5, back["d"])
        assertEquals(true, back["b"])
        assertNull(back["n"])
        assertEquals(listOf(1L, emptyList<Any>(), emptyMap<String, Any>()), back["arr"])
        assertEquals(listOf("s", "i", "l", "neg", "f", "d", "b", "n", "arr"), back.keys.toList())
    }

    @Test
    fun floatsAreWrittenShort() {
        assertEquals("[0.1,2,-0.5]", Json.write(listOf(0.1f, 2f, -0.5f)))
    }

    @Test
    fun controlCharactersAreEscaped() {
        assertEquals("\"\\u0001\"", Json.write("\u0001"))
        assertEquals("\u0001", Json.parse("\"\\u0001\""))
    }

    @Test
    fun parsesWhitespaceExponentsAndEscapes() {
        assertEquals(listOf(1.5e-3, -2L, "/"), Json.parse(" [ 1.5e-3 , -2 , \"\\/\" ] "))
    }

    @Test
    fun rejectsMalformedInput() {
        listOf("", "{", "[1,]", "{\"a\" 1}", "tru", "\"abc", "1 2", "{\"a\":1,}", "nul", "-", "\"\n\"").forEach { bad ->
            assertThrows("should reject: $bad", JsonException::class.java) { Json.parse(bad) }
        }
    }

    @Test
    fun refusesNonFiniteNumbers() {
        assertThrows(IllegalArgumentException::class.java) { Json.write(Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { Json.write(Double.POSITIVE_INFINITY) }
    }
}
