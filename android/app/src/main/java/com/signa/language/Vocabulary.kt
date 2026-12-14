package com.signa.language

import com.signa.data.Json
import com.signa.data.JsonException
import com.signa.data.list
import com.signa.data.obj
import com.signa.data.str
import com.signa.data.strOrNull
import com.signa.gesture.SignCategory

/** What part a WORD sign can play in a sentence pattern (task L1 §4.1). */
enum class Role { ITEM, PLACE, PERSON, NUMBER, TIME, QUESTION, REQUEST, NEGATION, PRONOUN, FEELING, BODY_PART }

/** PHRASE: a whole sentence on its own. WORD: one part of a sentence, with a [Role]. */
enum class EntryKind { PHRASE, WORD }

/**
 * One sign of the pilot vocabulary. [label] is the recogniser's label (the gloss, e.g. "WATER");
 * [text] is what it says in each language, written by people, never machine-translated (L1 §3).
 */
data class VocabEntry(
    val label: String,
    val kind: EntryKind,
    val role: Role?,
    val category: SignCategory,
    val text: Map<String, String>,
)

/**
 * A pattern slot is filled either by one specific sign ([sign]) or by any WORD sign with [role].
 * [name] is the placeholder used in the sentence text, e.g. `{item}`; slots that only need to be
 * present (like the sign WANT) don't need a name.
 */
data class PatternSlot(val name: String?, val sign: String?, val role: Role?) {
    init {
        require((sign == null) != (role == null)) { "a slot has either a sign or a role" }
    }
}

/**
 * A sentence pattern (L1 §4.2): which signs it needs, in any order, and the sentence per language.
 * [optional] roles (e.g. PRONOUN for "I/ME") may appear in the utterance without a slot.
 */
data class SentencePattern(
    val id: String,
    val slots: List<PatternSlot>,
    val optional: Set<Role>,
    val text: Map<String, String>,
)

/**
 * The pilot vocabulary and its sentence patterns, schema `signa.vocab/1`. Loading checks that every
 * reference resolves and every text exists in every language, so a broken file fails at load time,
 * not in front of a user.
 */
data class Vocabulary(
    val languages: List<String>,
    val entries: List<VocabEntry>,
    val patterns: List<SentencePattern>,
) {
    private val byLabel = entries.associateBy { it.label }

    fun entry(label: String): VocabEntry? = byLabel[label]

    companion object {
        const val SCHEMA = "signa.vocab/1"
        private val PLACEHOLDER = Regex("\\{([a-z_]+)\\}")

        /** Throws [JsonException] if [json] is not a valid vocabulary file. */
        @Suppress("UNCHECKED_CAST")
        fun fromJson(json: String): Vocabulary {
            val root = Json.parse(json) as? Map<String, Any?> ?: throw JsonException("not a vocabulary file")
            if (root.str("schema") != SCHEMA) throw JsonException("unsupported vocabulary schema ${root["schema"]}")
            val languages = root.list("languages").map { it as? String ?: throw JsonException("language must be a string") }
            if (languages.isEmpty()) throw JsonException("no languages")

            fun texts(m: Map<String, Any?>, what: String): Map<String, String> {
                val t = m.obj("text")
                return languages.associateWith { lang ->
                    (t[lang] as? String)?.takeIf { it.isNotBlank() } ?: throw JsonException("$what has no '$lang' text")
                }
            }

            fun role(s: String?, what: String): Role? = s?.let { r ->
                Role.entries.firstOrNull { it.name == r.uppercase() } ?: throw JsonException("$what: unknown role '$r'")
            }

            val entries = root.list("entries").map { o ->
                val m = o as? Map<String, Any?> ?: throw JsonException("bad entry")
                val label = m.str("label")
                val kind = when (m.str("kind")) {
                    "phrase" -> EntryKind.PHRASE
                    "word" -> EntryKind.WORD
                    else -> throw JsonException("$label: kind must be 'phrase' or 'word'")
                }
                val role = role(m.strOrNull("role"), label)
                if (kind == EntryKind.WORD && role == null) throw JsonException("$label: a word needs a role")
                if (kind == EntryKind.PHRASE && role != null) throw JsonException("$label: a phrase has no role")
                val cat = m.strOrNull("category")?.uppercase() ?: "GENERAL"
                val category = SignCategory.entries.firstOrNull { it.name == cat } ?: throw JsonException("$label: unknown category $cat")
                VocabEntry(label, kind, role, category, texts(m, label))
            }
            val labels = HashSet<String>()
            for (e in entries) if (!labels.add(e.label)) throw JsonException("sign '${e.label}' listed twice")

            val ids = HashSet<String>()
            val patterns = root.list("patterns").map { o ->
                val m = o as? Map<String, Any?> ?: throw JsonException("bad pattern")
                val id = m.str("id")
                if (!ids.add(id)) throw JsonException("pattern '$id' listed twice")
                val slots = m.list("slots").map { s ->
                    val sm = s as? Map<String, Any?> ?: throw JsonException("$id: bad slot")
                    val sign = sm.strOrNull("sign")
                    val role = role(sm.strOrNull("role"), id)
                    if ((sign == null) == (role == null)) throw JsonException("$id: a slot has either 'sign' or 'role'")
                    if (sign != null) {
                        val e = entries.firstOrNull { it.label == sign } ?: throw JsonException("$id: unknown sign '$sign'")
                        if (e.kind != EntryKind.WORD) throw JsonException("$id: '$sign' is a phrase, not a word")
                    }
                    PatternSlot(sm.strOrNull("name"), sign, role)
                }
                if (slots.isEmpty()) throw JsonException("$id: no slots")
                val names = slots.mapNotNull { it.name }
                if (names.size != names.toSet().size) throw JsonException("$id: slot names must be unique")
                val optional = (m["optional"] as? List<*> ?: emptyList<Any?>()).map {
                    role(it as? String ?: throw JsonException("$id: optional must list roles"), id)!!
                }.toSet()
                val text = texts(m, id)
                for ((lang, t) in text) {
                    for (ph in PLACEHOLDER.findAll(t)) {
                        if (ph.groupValues[1] !in names) throw JsonException("$id ($lang): '{${ph.groupValues[1]}}' is not a slot name")
                    }
                }
                SentencePattern(id, slots, optional, text)
            }
            return Vocabulary(languages, entries, patterns)
        }
    }
}
