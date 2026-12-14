package com.signa.language

import com.signa.data.JsonException
import com.signa.gesture.Recognition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SentenceBuilderTest {

    // Test vocabulary only. Real texts are written with the sites' interpreter (L1 §7 Q3).
    private val vocabJson = """
    {"schema":"signa.vocab/1","languages":["en","hi"],
     "entries":[
      {"label":"THANK-YOU","kind":"phrase","text":{"en":"Thank you.","hi":"धन्यवाद।"}},
      {"label":"HELP-ME","kind":"phrase","text":{"en":"I need help.","hi":"मुझे मदद चाहिए।"}},
      {"label":"I","kind":"word","role":"pronoun","text":{"en":"I","hi":"मैं"}},
      {"label":"WANT","kind":"word","role":"request","text":{"en":"want","hi":"चाहिए"}},
      {"label":"WHERE","kind":"word","role":"question","text":{"en":"where","hi":"कहाँ"}},
      {"label":"WATER","kind":"word","role":"item","text":{"en":"water","hi":"पानी"}},
      {"label":"BOOK","kind":"word","role":"item","text":{"en":"book","hi":"किताब"}},
      {"label":"TOILET","kind":"word","role":"place","text":{"en":"toilet","hi":"शौचालय"}},
      {"label":"FIVE","kind":"word","role":"number","category":"number","text":{"en":"5","hi":"5"}},
      {"label":"PAIN","kind":"word","role":"feeling","category":"medical","text":{"en":"pain","hi":"दर्द"}},
      {"label":"HEAD","kind":"word","role":"body_part","category":"medical","text":{"en":"head","hi":"सिर"}}
     ],
     "patterns":[
      {"id":"REQUEST","slots":[{"sign":"WANT"},{"name":"item","role":"item"}],"optional":["pronoun"],
       "text":{"en":"I want {item}.","hi":"मुझे {item} चाहिए।"}},
      {"id":"REQUEST_N","slots":[{"sign":"WANT"},{"name":"n","role":"number"},{"name":"item","role":"item"}],"optional":["pronoun"],
       "text":{"en":"I want {n} {item}.","hi":"मुझे {n} {item} चाहिए।"}},
      {"id":"ASK_WHERE","slots":[{"sign":"WHERE"},{"name":"place","role":"place"}],
       "text":{"en":"Where is the {place}?","hi":"{place} कहाँ है?"}},
      {"id":"PAIN","slots":[{"sign":"PAIN"},{"name":"part","role":"body_part"}],"optional":["pronoun"],
       "text":{"en":"My {part} hurts.","hi":"मेरे {part} में दर्द है।"}}
     ]}
    """.trimIndent()

    private val vocab = Vocabulary.fromJson(vocabJson)
    private val builder = PatternSentenceBuilder(vocab)

    /** Signs 1 s apart, confidence [conf] unless given as "LABEL:0.3". */
    private fun signs(vararg labels: String, conf: Float = 0.9f) = labels.mapIndexed { i, l ->
        val parts = l.split(":")
        Recognition(parts[0], parts.getOrNull(1)?.toFloat() ?: conf, i * 1_000_000L, i * 1_000_000L + 500_000)
    }

    private fun sentence(vararg labels: String): Sentence = builder.build(signs(*labels)) as Sentence
    private fun reason(vararg labels: String): NoSentence.Reason = (builder.build(signs(*labels)) as NoSentence).reason

    @Test
    fun patternMatchesInAnyOrder() {
        for (order in listOf(arrayOf("WATER", "I", "WANT"), arrayOf("I", "WANT", "WATER"), arrayOf("WANT", "WATER"))) {
            val s = sentence(*order)
            assertEquals("REQUEST", s.patternId)
            assertEquals("I want water.", s.text["en"])
            assertEquals("मुझे पानी चाहिए।", s.text["hi"])
            assertEquals(mapOf("item" to "WATER"), s.slots)
        }
        assertEquals("Where is the toilet?", sentence("TOILET", "WHERE").text["en"])
    }

    @Test
    fun phraseStandsAlone() {
        val s = sentence("THANK-YOU")
        assertNull(s.patternId)
        assertEquals("Thank you.", s.text["en"])
        assertFalse(s.needsConfirm)
        assertEquals(NoSentence.Reason.NO_PATTERN, reason("THANK-YOU", "WATER"))
    }

    @Test
    fun extraOrMissingSignMeansNoSentence() {
        assertEquals(NoSentence.Reason.NO_PATTERN, reason("WANT")) // missing item
        assertEquals(NoSentence.Reason.NO_PATTERN, reason("WANT", "WATER", "TOILET")) // extra place
        assertEquals(NoSentence.Reason.NO_PATTERN, reason("WATER"))
        assertEquals(NoSentence.Reason.NO_PATTERN, reason("WHERE", "I", "TOILET")) // pronoun not optional here
    }

    @Test
    fun ambiguousFitIsRefused() {
        // Two items, one item slot: either could be meant. Never pick one.
        assertEquals(NoSentence.Reason.NO_PATTERN, reason("WANT", "WATER", "BOOK"))
        // A pattern with two item slots would fit two ways.
        val two = vocabJson.replace(
            "\"patterns\":[",
            "\"patterns\":[{\"id\":\"SWAP\",\"slots\":[{\"sign\":\"WANT\"},{\"name\":\"a\",\"role\":\"item\"},{\"name\":\"b\",\"role\":\"item\"}],\"text\":{\"en\":\"{a} not {b}\",\"hi\":\"{a} {b}\"}},",
        )
        val r = PatternSentenceBuilder(Vocabulary.fromJson(two)).build(signs("WANT", "WATER", "BOOK"))
        assertEquals(NoSentence.Reason.AMBIGUOUS, (r as NoSentence).reason)
    }

    @Test
    fun twoPatternsFittingIsRefused() {
        val dup = vocabJson.replace(
            "\"patterns\":[",
            "\"patterns\":[{\"id\":\"REQUEST2\",\"slots\":[{\"sign\":\"WANT\"},{\"name\":\"item\",\"role\":\"item\"}],\"text\":{\"en\":\"Give me {item}.\",\"hi\":\"{item} दो।\"}},",
        )
        val r = PatternSentenceBuilder(Vocabulary.fromJson(dup)).build(signs("WANT", "WATER"))
        assertEquals(NoSentence.Reason.AMBIGUOUS, (r as NoSentence).reason)
    }

    @Test
    fun lowConfidenceSpeaksNothing() {
        val r = builder.build(signs("WANT", "WATER:0.4")) as NoSentence
        assertEquals(NoSentence.Reason.LOW_CONFIDENCE, r.reason)
        assertNull(r.words)
        // Strict categories need 0.75: 0.6 is enough for WANT but not for FIVE.
        assertEquals(NoSentence.Reason.LOW_CONFIDENCE, reason("WANT", "FIVE:0.6", "BOOK"))
        assertTrue(builder.build(signs("WANT", "FIVE:0.8", "BOOK")) is Sentence)
    }

    @Test
    fun numbersAndMedicalNeedConfirmAndAreCopiedExactly() {
        val s = sentence("WANT", "FIVE", "BOOK")
        assertEquals("I want 5 book.", s.text["en"]) // no pluralising or rewording: rule 8
        assertTrue(s.needsConfirm)
        assertTrue(sentence("PAIN", "HEAD").needsConfirm)
        assertFalse(sentence("WANT", "WATER").needsConfirm)
    }

    @Test
    fun confidenceIsTheLowestSign() {
        val s = builder.build(signs("WANT:0.95", "WATER:0.6")) as Sentence
        assertEquals(0.6f, s.confidence, 1e-6f)
    }

    @Test
    fun unknownSignTooLongAndEmpty() {
        assertEquals(NoSentence.Reason.UNKNOWN_SIGN, reason("WANT", "PIZZA"))
        assertEquals(NoSentence.Reason.EMPTY, reason())
        val r = builder.build(signs("I", "I", "I", "I", "I", "I", "WANT", "WATER")) as NoSentence
        assertEquals(NoSentence.Reason.TOO_LONG, r.reason)
    }

    @Test
    fun wordsFallbackKeepsSignOrder() {
        val r = builder.build(signs("WATER", "TOILET")) as NoSentence
        assertEquals("water, toilet", r.words!!["en"])
        assertEquals("पानी, शौचालय", r.words!!["hi"])
    }

    @Test
    fun badVocabularyFailsAtLoad() {
        fun bad(from: String, to: String) =
            assertThrows(JsonException::class.java) { Vocabulary.fromJson(vocabJson.replace(from, to)) }
        bad("\"role\":\"item\",\"text\":{\"en\":\"water\"", "\"role\":\"drink\",\"text\":{\"en\":\"water\"") // unknown role
        bad("{\"sign\":\"WHERE\"}", "{\"sign\":\"WHEN\"}") // pattern uses a missing sign
        bad("\"hi\":\"किताब\"", "\"xx\":\"किताब\"") // missing language text
        bad("Where is the {place}?", "Where is the {thing}?") // placeholder without a slot
        bad("\"label\":\"BOOK\"", "\"label\":\"WATER\"") // duplicate sign
        bad("{\"sign\":\"WHERE\"}", "{\"sign\":\"THANK-YOU\"}") // a phrase used as a word
        bad("signa.vocab/1", "signa.vocab/9")
    }
}

class UtteranceCollectorTest {

    private fun r(label: String, startMs: Long, endMs: Long) = Recognition(label, 0.9f, startMs * 1000, endMs * 1000)

    @Test
    fun pauseSplitsUtterances() {
        val c = UtteranceCollector(pauseUs = 1_500_000)
        assertNull(c.add(r("WANT", 0, 500)))
        assertNull(c.add(r("WATER", 1_000, 1_500))) // 0.5 s gap: same utterance
        val first = c.add(r("WHERE", 3_000, 3_500)) // 1.5 s gap: new utterance
        assertEquals(listOf("WANT", "WATER"), first!!.map { it.label })
        assertEquals(listOf("WHERE"), c.pending.map { it.label })
    }

    @Test
    fun timeAndDoneFinish() {
        val c = UtteranceCollector(pauseUs = 1_500_000)
        c.add(r("WANT", 0, 500))
        assertNull(c.onTime(1_999_000))
        assertEquals(listOf("WANT"), c.onTime(2_000_000)!!.map { it.label })
        assertNull(c.onTime(5_000_000))
        c.add(r("WATER", 6_000, 6_500))
        assertEquals(listOf("WATER"), c.done()!!.map { it.label })
        assertNull(c.done())
    }
}
