# P1 — Pilot definition: NGOs and schools, controlled test users

**Status:** Draft (needs owner approval; numbers marked *proposed* are starting points, not measurements)
**Owner:** project lead
**Read first:** `AGENTS.md`, `docs/tasks/M1-android-phone-camera.md`

---

## 1. Goal

Run SIGNĀ with Deaf and hard-of-hearing (DHH) people in a small number of NGOs and schools, with
controlled test users, and learn whether two-way conversation works well enough to keep building
the product. The pilot measures; it does not claim.

After the pilot the hardware is made smaller to fit real glasses. The app and firmware built for the
pilot should carry over to that hardware unchanged (the app treats the glasses as one optional
camera; AGENTS.md rule 3).

## 2. Who and where

| | Pilot 1 |
|---|---|
| Sites | *proposed* 1–2 NGOs, then 1 school |
| Test users | DHH ISL signers chosen with each site; hearing partners (staff, teachers) |
| Adults / minors | NGOs: adults first. Schools: minors, **only** with guardian consent and school approval (§7) |
| Supervision | Every session run by a trained team member; an ISL interpreter present for sessions with new users |
| Session length | *proposed* 15–30 min, scripted conversations first, then free conversation |

## 3. What the pilot app does

**In scope**
- Hearing → DHH: speech → captions on the phone screen (English, Hindi, Marathi where the phone
  supports them).
- DHH → hearing: recognition of a **fixed pilot vocabulary** (§4) → text → speech.
- "Not sure — please repeat" whenever recognition is not confident (rule 7). It never speaks a guess.
- Fallback for the DHH user at all times: tap a phrase from the vocabulary, or type.
- Phone camera as the default camera. Glasses camera optional, if the hardware gates in §6 are met.
- Landmark logging with confirm/correct labels, for improving recognition (no video by default).

**Out of scope for pilot 1**
- Open-vocabulary ISL or open sentence grammar. (In scope: fixed sentence patterns over the pilot
  vocabulary, task L1, approved 2026-12-11.)
- Glasses display (OLED HUD).
- Wristband (only if M3 is done and adds measured accuracy).
- Cloud processing. Everything runs on the phone.

## 4. Vocabulary

Chosen **with** each site's DHH users and an ISL interpreter, not by the engineering team alone.

- *proposed* 30–60 signs/phrases: greetings, yes/no, numbers 0–10, help, repeat, thank you, plus
  site words (school: class, teacher, toilet, water, home, understand / don't understand; NGO:
  name, address, appointment, form, wait…).
- Each entry records: gloss, English/Hindi/Marathi text, one- or two-handed, static or moving,
  any regional variants seen at the site.
- Numbers and names need a higher confidence threshold (rule 7); names are finger-spelled or typed.

The list lives in `docs/pilot/vocabulary.md` (to be written with the sites).

## 5. Success measures

All measured on the pilot phone model, recorded with that model name. Targets are *proposed*.

| Measure | How | Target (proposed) |
|---|---|---|
| Sign accuracy, **unseen signers** | Held-out signers not in training data, scripted session | ≥ 85% of accepted signs correct |
| Wrong-and-spoken rate | Accepted (spoken) signs that were wrong | ≤ 3% |
| "Not sure" rate | Attempts that ended in "please repeat" | ≤ 25% |
| Sign → spoken latency | End of sign to start of speech | ≤ 1.5 s median |
| Caption latency | End of speech to caption shown | ≤ 2 s median |
| Perception rate | Debug panel fps during session | ≥ 15 fps |
| Session stability | Sessions with no crash or restart | ≥ 95% |
| User rating | DHH user and partner, simple scale, with interpreter | recorded, no target yet |

## 6. Readiness gates (all must pass before the first site visit)

**Recognition**
- [ ] Trained/evaluated on data from ≥ *proposed* 10 signers, with ≥ 3 held out for testing.
- [ ] Meets §5 accuracy and wrong-and-spoken targets on held-out signers in the lab.

**App**
- [ ] Runs on the pilot phone model, offline, for a full session without network.
- [ ] Consent screen and per-session consent record (§7).
- [ ] Phrase-tap and typing fallback work.
- [ ] Session export works; no raw video stored unless consent says so.

**Glasses (only if used in the pilot)**
- [ ] Battery wired correctly and runtime measured (currently: both batteries have reversed polarity).
- [ ] Reconnect after power loss measured and under *proposed* 10 s (currently: up to ~1.5 min seen).
- [ ] 30-minute session without manual help (currently: one stall per ~30 min, auto-recovered).
- [ ] Temperature on the head measured and acceptable (board reached 66.7 °C while streaming, bare board).

## 7. Consent, safety and data

- Follows AGENTS.md §7: landmarks and IMU by default, no raw video without explicit recorded consent.
- **Minors:** guardian consent + school approval before any session or data. Child assent in ISL.
- Consent covers: taking part, logging landmarks, (optional) video, (optional) use of data for
  training, how long data is kept, how to withdraw.
- Data stays on the pilot phones and the team's storage; no upload without opt-in.
- An ethics/consent review appropriate to the partner organisations before the first site visit.
- **Gap:** AGENTS.md refers to a data policy in `docs/spec.md`, which does not exist yet. It must
  be written before any session with minors.

## 8. Phases

1. **Build** (now): M1 steps 3.4 normalization, 3.7 logging, 3.5 template recognizer (baseline and
   test harness), then 3.6 language and 3.8 UI with phrase-tap fallback.
2. **Data**: vocabulary agreed with sites; collect landmark data from DHH signers with consent.
3. **Model**: first learned recognizer chosen from measured data (open decision, AGENTS.md §10),
   evaluated on held-out signers.
4. **Lab pilot**: team + a few DHH users, full sessions, gates in §6.
5. **Site pilot**: NGO(s), then school.
6. **After the pilot**: smaller glasses hardware (EP2+), same app and protocol.

## 9. Open decisions

- Pilot phone model (fixes the performance numbers).
- Sites, dates, number of users.
- Vocabulary (with sites).
- Whether glasses are used in pilot 1 or phone-only.
- Who reviews consent/ethics.
- Accuracy targets in §5 (confirm or change).
