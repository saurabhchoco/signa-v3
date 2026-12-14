package com.signa.language

import com.signa.gesture.ConfidencePolicy
import com.signa.gesture.Decision
import com.signa.gesture.Recognition
import com.signa.gesture.SignCategory

/** What an utterance (a few signs in a row) turned into (task L1 §4.4). */
sealed interface SentenceResult {
    /** The signs in the order they were made. */
    val signs: List<Recognition>
}

/**
 * A sentence to speak. [text] has every vocabulary language. [needsConfirm]: show it to the signer and
 * speak only after ✓ (L1 §4.5: any number, name, price or medical sign).
 *
 * @property patternId the matched pattern, or null when the utterance was a single phrase sign.
 * @property slots slot name → sign label used to fill it.
 * @property confidence the lowest sign confidence in the utterance.
 */
data class Sentence(
    override val signs: List<Recognition>,
    val patternId: String?,
    val slots: Map<String, String>,
    val text: Map<String, String>,
    val confidence: Float,
    val needsConfirm: Boolean,
) : SentenceResult

/**
 * No sentence: nothing is spoken as a sentence (rules 7 and 8). [words] is each sign's own text joined
 * with ", " per language, for "Speak as words"; null when a sign is unknown or not confident.
 */
data class NoSentence(
    override val signs: List<Recognition>,
    val reason: Reason,
    val words: Map<String, String>?,
) : SentenceResult {
    enum class Reason {
        /** Nothing signed. */
        EMPTY,

        /** A sign below its confidence threshold: ask to repeat. */
        LOW_CONFIDENCE,

        /** A sign the vocabulary doesn't have. */
        UNKNOWN_SIGN,

        /** More signs than an utterance may have. */
        TOO_LONG,

        /** No pattern uses exactly these signs. */
        NO_PATTERN,

        /** More than one pattern, or one pattern in more than one way, fits: we won't pick. */
        AMBIGUOUS,
    }
}

/** Turns one utterance into a sentence or a refusal. Swappable (AGENTS.md rule 6, L1 §4.6). */
interface SentenceBuilder {
    val id: String

    fun build(signs: List<Recognition>): SentenceResult
}

/**
 * Fixed sentence patterns written by people (L1 §4.2). Sign order doesn't matter, every sign must be
 * used, nothing is dropped or added (rule 8), and exactly one way of matching must exist.
 */
class PatternSentenceBuilder(
    private val vocabulary: Vocabulary,
    private val policy: ConfidencePolicy = ConfidencePolicy(),
    private val maxSigns: Int = 6,
) : SentenceBuilder {
    override val id = "patterns/1"

    override fun build(signs: List<Recognition>): SentenceResult {
        if (signs.isEmpty()) return NoSentence(signs, NoSentence.Reason.EMPTY, null)
        val entries = signs.map { vocabulary.entry(it.label) ?: return NoSentence(signs, NoSentence.Reason.UNKNOWN_SIGN, null) }
        for ((r, e) in signs.zip(entries)) {
            if (policy.decide(r, e.category) == Decision.REPEAT) return NoSentence(signs, NoSentence.Reason.LOW_CONFIDENCE, null)
        }
        val words = vocabulary.languages.associateWith { lang -> entries.joinToString(", ") { it.text.getValue(lang) } }
        if (signs.size > maxSigns) return NoSentence(signs, NoSentence.Reason.TOO_LONG, words)

        val confidence = signs.minOf { it.confidence }
        val needsConfirm = entries.any { it.category != SignCategory.GENERAL }

        if (entries.size == 1 && entries[0].kind == EntryKind.PHRASE) {
            return Sentence(signs, null, emptyMap(), entries[0].text, confidence, needsConfirm)
        }
        // Phrases stand alone; mixed with other signs they make no sentence.
        if (entries.any { it.kind == EntryKind.PHRASE }) return NoSentence(signs, NoSentence.Reason.NO_PATTERN, words)

        val fits = vocabulary.patterns.flatMap { p -> assignments(p, entries).map { p to it } }
        return when (fits.size) {
            0 -> NoSentence(signs, NoSentence.Reason.NO_PATTERN, words)
            1 -> {
                val (pattern, slotSigns) = fits[0]
                val text = pattern.text.mapValues { (lang, t) ->
                    slotSigns.entries.fold(t) { acc, (name, e) -> acc.replace("{$name}", e.text.getValue(lang)) }
                }
                Sentence(signs, pattern.id, slotSigns.mapValues { it.value.label }, text, confidence, needsConfirm)
            }
            else -> NoSentence(signs, NoSentence.Reason.AMBIGUOUS, words)
        }
    }

    /**
     * Every distinct sentence-changing way the utterance fills [p]: named slot → sign. Each sign fills
     * exactly one slot, except signs with an optional role, which may fill none. Utterances are at most
     * [maxSigns] long, so trying all assignments is cheap. Assignments that differ only in unnamed
     * slots give the same sentence and count once.
     */
    private fun assignments(p: SentencePattern, entries: List<VocabEntry>): Set<Map<String, VocabEntry>> {
        val out = HashSet<Map<String, VocabEntry>>()
        val used = BooleanArray(entries.size)
        val chosen = arrayOfNulls<VocabEntry>(p.slots.size)

        fun fits(slot: PatternSlot, e: VocabEntry) =
            if (slot.sign != null) e.label == slot.sign else e.kind == EntryKind.WORD && e.role == slot.role

        fun fill(s: Int) {
            if (s == p.slots.size) {
                if (entries.indices.all { used[it] || entries[it].role in p.optional }) {
                    out += p.slots.indices.mapNotNull { i -> p.slots[i].name?.let { it to chosen[i]!! } }.toMap()
                }
                return
            }
            for (i in entries.indices) {
                if (!used[i] && fits(p.slots[s], entries[i])) {
                    used[i] = true
                    chosen[s] = entries[i]
                    fill(s + 1)
                    used[i] = false
                }
            }
        }
        fill(0)
        return out
    }
}
