# Task L1 — Turn recognised signs into sentences

**Status:** Approved 2026-12-11, including the P1 scope line (§2) and the confirm policy as proposed (§4.5). Open: §7 Q3, Q4
**Milestone:** Pilot 1 (`docs/pilot/P1-pilot-definition.md`), builds on M1 §3.5 (gesture engine) and §3.6 (language layer)
**Depends on:** M1 §3.5 (done: `GestureRecognizer`, `RecognitionStream`, `ConfidencePolicy`), M1 §3.6 (TTS, not started), the pilot vocabulary (`docs/pilot/vocabulary.md`, to be written with the sites)
**Read first:** `AGENTS.md` (rules 6, 7, 8, 10), `docs/pilot/P1-pilot-definition.md` §3–4

---

## 1. Goal

The DHH user signs a few signs; the app says one correct sentence, or says nothing and asks again.

```
signs (glosses)        →  request type + blanks     →  sentence (en / hi / mr)  →  speech
WATER  I  WANT            REQUEST(item = water)         "I want water."
TOILET  WHERE             ASK_WHERE(place = toilet)     "Where is the toilet?"
THANK-YOU (phrase sign)   PHRASE(thank_you)             "Thank you."
```

Done means: with a test vocabulary of about 20 entries, sign sequences that match a known pattern are spoken as the right sentence in the chosen language, and every sequence that doesn't match is **not** spoken as a sentence.

## 2. Scope change to P1 (needs your approval)

P1 §3 lists "sentence-level grammar" as out of scope. This task does **not** add open grammar. It adds a **closed list of sentence patterns** written by people, for the pilot vocabulary only. If approved, P1 §3 gets one line: "Fixed sentence patterns over the pilot vocabulary (task L1)."

## 3. Out of scope

- Open-vocabulary ISL, free word order beyond what a pattern allows, sentences the pattern list doesn't contain.
- Any AI language model writing sentences (see §8 for how one could be added later).
- Facial grammar (question/negation shown with the face). The glasses can't see the wearer's face; questions come from question signs (WHAT, WHERE, WHEN…).
- Fingerspelling. Names are typed (P1 §4).
- Translation by machine. Every sentence text is written by a person (with an ISL interpreter) in each language.

## 4. Design

### 4.1 Vocabulary entries (data, not code)

Each vocabulary entry is one of:

- **PHRASE**: a sign that is a whole sentence ("Thank you", "I need help", "Please repeat"). Spoken on its own.
- **WORD**: a sign with a **role**: `item`, `place`, `person`, `number`, `time`, `question` (WHAT/WHERE/WHEN/WHO), `request` (WANT/NEED/GIVE), `negation` (NOT/DON'T), `pronoun`, `feeling`, `body_part`.

Each entry has the sign's category for confidence (`GENERAL`, `NUMBER`, `NAME`, `PRICE`, `MEDICAL`, already in `SignCategory`) and its text in en/hi/mr.

### 4.2 Sentence patterns (data, not code)

A pattern names the roles it needs and a sentence per language. Examples only; the real texts are written with the interpreter (§7 Q3):

| Pattern | Needs | English | Hindi |
|---|---|---|---|
| `REQUEST` | request + item | "I want {item}." | "मुझे {item} चाहिए।" |
| `ASK_WHERE` | question=WHERE + place | "Where is the {place}?" | "{place} कहाँ है?" |
| `NOT_UNDERSTAND` | negation + UNDERSTAND | "I don't understand." | "मुझे समझ नहीं आया।" |
| `PAIN` | PAIN + body_part | "My {body_part} hurts." | "मेरे {body_part} में दर्द है।" |

Rules:
- **Order doesn't matter** inside an utterance (ISL order often differs from English), but every sign in the utterance must be used by the pattern. **An extra or missing sign means no match.** Nothing is dropped or filled in (rule 8).
- Optional pronouns (I/ME) may be absorbed by a pattern that says so.
- Exactly one pattern must match. Zero or two or more → no sentence.
- Blank values (`{item}`) come from the vocabulary's own text for that sign in that language; numbers are copied exactly.

Vocabulary and patterns live in one machine file, `app/src/main/assets/vocabulary.json` (schema `signa.vocab/1`, validated on load like `TemplateSet`), generated from or kept beside `docs/pilot/vocabulary.md`.

### 4.3 Where an utterance starts and ends

- Signs come from `RecognitionStream` (already debounced, never a single frame).
- An utterance ends after a pause: **no new sign for 1.5 s** (configurable), or the signer taps **Done**.
- At most 6 signs per utterance; more → "Too long — please sign again".

### 4.4 Outcomes

| Situation | What the app does |
|---|---|
| One PHRASE sign | Speak it. |
| Signs match exactly one pattern, all confident | Speak the sentence (or ask to confirm, see §4.5). |
| Any sign below its confidence threshold | Nothing is spoken. "Not sure — please repeat" (rule 7, existing policy). |
| No pattern, or more than one | Nothing is spoken as a sentence. Show the signs as words ("WATER · WANT") with two choices: **Speak as words** (says "water, want" exactly) or **Pick a phrase** (phrase-tap fallback, M1 §3.8). |

### 4.5 Confirm before speaking (needs your decision)

- **Proposed:** sentences with only `GENERAL` signs are spoken straight away. Sentences with any `NUMBER`, `NAME`, `PRICE` or `MEDICAL` sign are shown to the signer first and spoken only after ✓.
- Alternative: always confirm (safest, slower conversation) or never confirm (fastest).

### 4.6 Code (Android, package `language/`)

- `SentenceBuilder` interface (swappable, rule 6): input = the utterance's `Recognition`s + the vocabulary; output = `Sentence(patternId, slots, text: Map<lang,String>, confidence, needsConfirm)` or `NoSentence(reason, glosses)`.
- `PatternSentenceBuilder`: the implementation above. Pure Kotlin, no new dependencies.
- `UtteranceCollector`: groups `RecognitionStream` output into utterances by the pause rule.
- Utterance confidence = the lowest sign confidence in it.
- Session log: new line type `utterance` (signs, pattern, sentence, spoken/confirmed/rejected). The session schema goes to `signa.session/2`; readers of `/1` files keep working.

## 5. Tests (unit)

- Pattern matches regardless of sign order.
- Extra sign → no match; missing sign → no match; two patterns match → no match.
- Low-confidence sign → nothing spoken; strict category uses 0.75.
- `NUMBER`/`MEDICAL` sentence → `needsConfirm`.
- Number values copied exactly into the sentence; en/hi/mr texts all filled.
- Pause rule splits utterances; 6-sign limit.
- Vocabulary file validation: unknown role, pattern referring to a missing sign, missing language text → load error.

## 6. Acceptance criteria

- [ ] `./gradlew build` and tests pass.
- [ ] With a ~20-entry test vocabulary on the phone: 10 scripted sequences that match a pattern are spoken correctly in English and Hindi (Marathi if TTS supports it on the phone).
- [ ] 10 scripted sequences that don't match are **never** spoken as a sentence.
- [ ] A sentence with a number or medical sign waits for ✓ (if §4.5 is approved as proposed).
- [ ] Utterances appear in the session log with the outcome.

## 7. Open questions

1. §2: approve the P1 scope line?
2. §4.5: confirm policy.
3. Who writes the Hindi and Marathi sentence texts with the interpreter? (The app must not machine-translate them.)
4. Pause length (1.5 s proposed): to be tuned with DHH users at the first site.

## 8. Later (not this task)

An AI language model could make sentences more natural for combinations no pattern covers. If added, it sits behind `SentenceBuilder`, runs on the phone (cloud optional, rule 10), may only use the recognised signs, copies numbers and names exactly, and its sentence is **always** confirmed by the signer before it is spoken. That needs its own task doc and measurements.

## 9. Progress

- 2026-12-11: core done in `language/`: `Vocabulary` (schema `signa.vocab/1`, validated on load), `SentenceBuilder` + `PatternSentenceBuilder`, `UtteranceCollector`. 13 unit tests (`SentenceBuilderTest`, `UtteranceCollectorTest`) cover §5 except the session-log line. `./gradlew build` passes.
- Not done: `utterance` line in the session log (`signa.session/2`), wiring into the screen with TTS (needs M1 §3.6), the vocabulary asset (needs the sites' list), on-phone acceptance tests (§6).
