# Detection Accuracy Improvements

**Fixes, refinements, guards and workarounds — 2026-12-06**

This document records the engineering work that took the detector from the
initial D0–D5 monophonic implementation to the current monophonic + polyphonic
pipeline. It is deliberately explicit about workarounds and trade-offs; some of
these are chart-prior assumptions rather than solved DSP problems.

**Baseline commit:** `a9642bd` — monophonic core and JVM workbench.  
**Current state:** polyphonic/accuracy refinements are uncommitted on top of that
commit.  
**Tests:** 84 total, 0 failures (66 core, 18 CLI).

---

## 1. Final results

| Corpus | Steps | First-try correct | Tone recall | False advances | Octave errors | p95 latency |
|---|---:|---:|---:|---:|---:|---:|
| Synthetic monophonic | 278 | 273/273 (100%) | 273/273 | 0/5 | 0 | 84.0 ms |
| Synthetic chords | 15 | 15/15 (100%) | 43/43 (100%) | 0 | 0 | 126.7 ms |
| Real single notes C3–C6 | 4 | 4/4 | — | 0 | 0 | 64–128 ms |
| Real scale recording, 8.2 s | 15 | 15/15 (100%) | 15/15 | 0 | 0 | 117.3 ms |
| Real scale recording, 10.1 s | 15 | 15/15 (100%) | 15/15 | 0 | 0 | 117.3 ms |
| Ode to Joy, 15 s | 120 | 120/120 (100%) | 120/120 | 0 | 0 | 85.3 ms |
| Für Elise opening, melody-only | 72 | 71/72 (98.6%) | 71/72 | 0 | 0 | 149.3 ms |
| Für Elise opening, polyphonic | 72 | 71/72 (98.6%) | 80/81 (98.8%) | 0 | 0 | 149.3 ms |
| Moonlight opening, polyphonic | 46 | 46/46 (100%) | 58/58 (100%) | 0 | 0 | 149.3 ms |
| Moonlight highest-note stress | 46 | 39/46 (84.8%) | 39/46 | 0 | 0 | 149.3 ms |
| Pathétique Adagio cantabile opening, polyphonic | 37 | 36/37 (97.3%) | 58/61 (95.1%) | 0 | 0 | 149.3 ms |
| Pathétique Adagio cantabile highest-note stress | 37 | 24/37 (64.9%) | 24/37 | 0 | 1 | 149.3 ms |
| Liszt Consolation No. 3 opening, polyphonic | 46 | 46/46 (100%) | 48/48 (100%) | 0 | 0 | 149.3 ms |
| Liszt Consolation No. 3 highest-note stress | 46 | 45/46 (97.8%) | 45/46 | 0 | 0 | 149.3 ms |
| Chopin Nocturne Op. 9 No. 2 opening, polyphonic | 34 | 34/34 (100%) | 84/84 (100%) | 0 | 0 | 149.3 ms |
| Chopin Nocturne highest-note stress | 34 | 22/34 (64.7%) | 22/34 | 0 | 0 | 84.8 ms |
| Für Elise 55–70 s dense stress | 80 | 41/80 (51.2%) | 66/116 (56.9%) | 0 | 1 | 149.3 ms |

The 95% target is met on every in-scope opening chart, with no false advances
or octave errors in the final runs. Pathétique reaches **97.3%** (36/37, Wilson
95% CI 86.2%–99.5%); its only remaining miss is one chord whose explained
energy is dominated by other peaks. Für Elise has one remaining weak-B4 miss.
The dense 55–70 s window is **not** solved; it is outside the current note-rate
budget.

---

## 2. What existed before the accuracy work

- Pure-Kotlin/JVM D0–D5 implementation: FFT/spectrum, onset detector, inharmonic
  harmonic assignment, guided verifier, streaming engine, CLI/eval/sweep/bench.
- One expected MIDI note per step; no chord sets.
- Synthetic monophonic corpus at 100%, real single notes, two real scale
  recordings, and the Ode to Joy sample-rendered melody.
- 46 tests at the monophonic checkpoint.
- Commit `a9642bd` captures that state.

The later work added real excerpts, polyphonic expected sets, and the guards
needed to survive actual piano material rather than clean synthetic tones.

---

## 3. Onset detection

| Change | Type | Why / evidence |
|---|---|---|
| `onsetDelta` 0.02 → **0.5** | Fix / tuning | Real held notes produce unison-beating flux ~0.03–0.24. Soft attacks remain ~4–6, so 0.5 removed held-note retriggers without losing soft notes. |
| `onsetDelta` 0.5 → **0.7** | Refinement | The Pathétique opening sweep showed 0.7 suppressed a spurious onset that stole the analysis window and recovered one step (32/37 → 33/37). Für Elise, Moonlight, Chopin, Ode, synthetic, chords and scale corpora were unchanged. |
| Added `onsetMinRmsRiseDb` = **0.8** | Guard | A spectral fluctuation alone is not enough; a new attack must raise frame RMS. Suppressed sustained-note beats that the flux floor alone could not. |
| Stopped clearing the onset baseline on every accepted onset | Fix | Clearing the median/peak history made the next frame look like a peak and re-triggered sustained notes. The adaptive baseline now survives an onset. |
| Kept the adaptive onset baseline across **decisions** | Fix | Moonlight exposed this: a fresh detector saw the 1.63 s arpeggio onset, but the engine had cleared its history. Removing the reset improved Moonlight from 91.3% to 93.5%. |
| Cooldown measured from the **attack**, not the decision | Fix | Decision-time cooldown added analysis latency and blocked the next note in fast passages. Für Elise melody went from 61.1% to 80.6% after this change. |
| `cooldownPartialChordMs` = **150 ms** (not 200) | Refinement | After a partially detected chord, a 200 ms cooldown blocked the next arpeggio note. 150 ms matches the correct-note cooldown and recovered Moonlight/Für Elise steps. |
| `windowLookbackMs` 10 → **0** | Refinement / workaround | Starting 10 ms before the detected onset dragged the previous arpeggio note into the difference window. Aligning at the detected attack raised Moonlight polyphonic from 78.3% to 91.3%; Für Elise and synthetic were unchanged. |
| Rejected: 256/384 hop, lower global delta, lowering RMS gate below 0.8 | Rejected experiment | Reduced overall accuracy by creating spurious onsets and cooldowns. The 512 hop / 1024 frame remains the best operating point for now. |

No onset-rate change was made for the dense 55–70 s window. It has 30/80 groups
under 150 ms and 13 under 100 ms (minimum 44 ms), which cannot work with the
current 80 ms refractory / 150 ms cooldown. A dedicated fast mode is future work.

---

## 4. Reference spectrum and noise floor

| Change | Type | Why / evidence |
|---|---|---|
| Initialize the noise tracker once from the first **quiet** reference, then freeze it | Fix | Updating from later “quiet” references still captured decaying-note partials. That raised the per-bin floor and hid the next note's harmonics. |
| Do not initialize from a loud reference | Fix | A late onset estimate can make the “pre-onset” window contain the attack. That poisoned the floor for the rest of the clip. |
| Use the reference window for the difference spectrum `D = max(0, P − P_ref)` | Original design, validated | Essential for pedal/ringing overlap; kept. |
| Reference gap remains 25 ms | Tuning | A `referenceGapMs` sweep found 10 ms better on some Moonlight windows, but 25 ms was more stable across Für Elise and dense chords. Kept global default. |

---

## 5. Harmonic scoring and ranking

| Change | Type | Why / evidence |
|---|---|---|
| Coverage added to the rank: `rankCoverageWeight = 6.0` | Refinement | Explained energy alone favors an octave-down candidate (it explains almost all peaks). Coverage separates the true note with its odd low harmonics. |
| Strong expected-evidence near-tie prior | Guard / workaround | At first `coverage ≥ 0.9`, `explained ≥ 0.9`; real attacks had explained 0.5–0.8. Lowered to `explained ≥ 0.5`, then finally `≥ 0.05` because coverage is the alias guard. |
| Octave-related accompaniment guard | Guard | A real A4 over A2 has explained ~0.53; C4-on-C3 is ~0.28. Octave-related bass now requires `explained ≥ 0.50`, while non-octave accompaniment uses the lower floor. |
| Added lower accompaniment probes (19–36 semitones below) for high single-note steps | Workaround | The ±12 candidate set cannot see the bass that proves the upper melody is present. Probes let the verifier see it without widening the ±12 wrong-note attribution set. |
| Wrong-note naming restricted to ±12 | Guard | Probes must not become wrong-note attributions outside the product's ±12 promise. |
| Added register/octave-aware polyphonic tone presence | Fix / guard | Blanket 0.50 coverage recovered Chopin high melody tones but falsely accepted a partial C-major triad (C+E only) and C4-on-C3; blanket 0.85 lost real high tones. Final fallback: non-high tones 0.60; high tones (≥C5 / MIDI 72) 0.50; a tone exactly one octave above an expected lower tone needs 0.85 full coverage; two or more octaves above needs `earlyCoverage ≥ 0.80` (first three partials). Measured bass-only aliases: one-octave coverage 0.739, two-octave early coverage 0.747, three-octave 0.438; real tones 1.0. A partial C-major triad's G4 is ~0.553, below the 0.60 floor. |
| Added early-harmonic coverage to scores | Measurement / guard | Full-series coverage is too pessimistic for a real high melody tone over a loud bass (Chopin C6 over C3: coverage 0.523, explained 0.087, but early coverage 1.0). Scoring the first three partials separates a real upper tone from an octave-related bass alias without lowering every other gate. |
| Added a soft fallback for masked single-note attacks | Fix | Pathétique/Für Elise/Moonlight/Ode misses were onset misses, not evidence misses. A sliding post-onset window compared with the immediately preceding reference, two consecutive checks at 0.80 coverage / 0.40 explained / strong SNR, and no WRONG attribution recovered all but one weak-B4 miss. |
| Chord-aware explained threshold: `max(0.15, explainedMin / expectedCount)` | Refinement | A chord splits peak energy across its tones. This lets complete triads pass while keeping a floor for noise. |
| Kept `harmonics = 8` | Rejected experiment | Sweeps to 10–16 harmonics made the real-song corpus worse (more attack/noise energy entered explained-energy scoring). |
| Kept inharmonic partial model `f_h = h f0 sqrt(1 + B h²)` and stretch-aware tolerance | Original design, validated | Real piano samples and missing-fundamental tests confirm it. |
| Did not adopt a global 200 Hz high-pass | Rejected experiment | It fixed a few notes but removed left-hand notes and changed the melody chart; no net accuracy gain. |

---

## 6. Windowing and register handling

| Change | Type | Why / evidence |
|---|---|---|
| 4096 window for **all** notes below C4 (`lowNoteBoundaryMidi` 48 → 60) | Refinement / trade-off | C3–B3 single notes in a polyphonic mix were lost with 2048. Low boundary 60 raised Für Elise polyphonic 86.1% → 90.3%. Trade-off: C3 latency rises to ~128 ms; still under 150 ms. |
| 4096 window for polyphonic chords whose lowest note is below C4 | Refinement | Initial synthetic chords were 60% because C3/D/F/E/A triads used 2048 and lost low tones. The 4096 window fixed every failing triad; synthetic chords reached 100%. |
| Frame size is selected from the **lowest expected note** | Refinement | A chord must resolve its bass; the highest note must not choose the frame. |
| Candidate set is the union of ±12 windows around every expected note | Polyphonic extension | Scores every chart tone independently and supports wrong-note attribution within range. |

---

## 7. Verification and state machine

| Change | Type | Why / evidence |
|---|---|---|
| Added expected-note **sets** to the engine and manifest | Polyphonic extension | Size 1 is exactly the old monophonic path; larger sets are chords/two-hand voicings. |
| Poly decision policy: CORRECT if every expected tone passes; WRONG with missing/extra otherwise | Polyphonic extension | Events now expose `missingMidis` and `extraMidis` for hints and lab logs. |
| Extra passing notes do not reject a complete chord | Refinement / workaround | Real chords produce harmonic aliases and extra resonance. Reporting them is useful; treating them as failure was too brittle. |
| W1/W2 conflict: trust a fully verified polyphonic CORRECT window | Fix | A chord window that passes every gate should not be discarded because the other window is transiently wrong or ambiguous. |
| W1 NONE + clean W2 accepted | Fix | NONE is not a contradictory claim. |
| Strong-evidence conflict path for monophonic near-ties | Guard | Only overwhelming expected evidence may override a close competing rank. |
| Partial chord cooldown 150 ms, classified with lenient basic gates | UX/state fix | A missing chord tone is a hint, not an 800 ms lockout. After the octave guard landed, a ringing B2 at Moonlight ~4.45 s passed the basic gates (coverage 0.586, explained 0.230) but failed the one-octave alias guard, so it disappeared from `detectedMidis` and incorrectly triggered the 800 ms whole-chord cooldown. The engine now classifies a partial chord when any expected score passes basic harmonic-SNR/coverage/chord-explained gates, even if verification rejected it. This restored Moonlight from 42/46 to 44/46. |
| Soft fallback for masked single-note attacks | Fix | The onset path can miss a real inner voice over sustained bass/melody. The engine periodically scores a sliding window against the immediately preceding reference while the step is active; two consecutive strong checks (`coverage >= 0.80`, `explained >= 0.40`, `SNR >= T_NOTE + 6 dB`) accept the expected note. The path emits only CORRECT/NONE, supersedes an in-flight onset analysis, and is disabled after the step is accepted. |

The monophonic decision path is preserved for expected-set size 1, including
the strong-evidence and accompaniment priors. Polyphonic size >1 uses the chord
policy.

### Final polyphonic presence policy

The fallback prior only applies when the note has strong harmonic SNR
(`>= T_NOTE + 6 dB`) and real explained energy (`>= 0.02`). Coverage then
depends on register and octave relationship to the expected set:

| Case | Requirement | Measured evidence |
|---|---|---|
| Non-high tone, not octave-related | `coverage >= 0.60` | Partial C-major triad G4 alias ~0.553; real A3 over F#2 ~0.885 |
| High tone (MIDI >= 72), not octave-related | `coverage >= 0.50` | Chopin high melody tones 0.523-0.739; all accepted |
| Exactly one octave above an expected lower tone | `coverage >= 0.85` | Bass-only alias ~0.739; played octave pair 1.0 |
| Two or more octaves above an expected lower tone | `coverage >= 0.50` and first-three-partial `earlyCoverage >= 0.80` | Two-octave alias early ~0.747; three-octave ~0.438; real tones 1.0; Chopin C6-over-C3 early 1.0 |

The octave guard deliberately runs before the normal gates. That is what rejects
C4-on-C3 even though its explained share (0.289) would otherwise pass the
two-note chord floor (0.275). The cost is that cooldown classification has to use
the more lenient basic gates described in section 7.

---

## 8. CLI, metrics and workbench

| Change | Type | Why / evidence |
|---|---|---|
| `ManifestStep.expectedMidis` / `labelMidis` | Polyphonic extension | Chord charts; scalar fields remain for compatibility. |
| Replay uses `setExpected(expectedNotes())` | Polyphonic extension | Same streaming engine for monophonic and polyphonic charts. |
| Set-aware evaluation, missing/extra sets, chord-tone recall, chord-size breakdown | Measurement | All-or-nothing first-try alone hides which chord tone failed. |
| First-try denominator changed to positive attempts | Metric fix | Wrong-note and silence/noise steps are false-advance tests, not positive attempts. |
| Latency measured from the annotated onset | Metric fix | The old metric used the detector's estimated onset, understating user-visible latency. |
| `analyze --expected 60,64,67` | Workbench | Chord inspection from the CLI. |
| Config sweep covers all new fields | Workbench | Every guard/refinement is tunable and testable. |
| WAV write quantization fixed to 32768 scale/cap | Bug fix | Writing with 32767 while reading with 32768 produced a round-trip bias. |
| Synthetic chord corpus (`chords`) | Corpus | Triads, fifths, octaves, multiple registers/dynamics; end-to-end gate. |

---

## 9. Real-audio and corpus work

| Asset | Role |
|---|---|
| Salamander C3/C4/C5/C6 single notes | Real piano timbre, single-note acceptance. |
| Wikimedia Commons C-major scales (2 recordings) | Real audio sequences; 15/15 each. |
| Ode to Joy, 15 s | Public-domain melody rendered from real samples; four articulation/pedal/noise variants. |
| Für Elise, 15 s opening + dense 55–70 s window | Polyphonic stress; public-domain WoO 59 MIDI + real samples. |
| Moonlight Sonata, 15 s opening | Polyphonic arpeggio/chord stress; public-domain Mutopia MIDI + real samples. |
| Chopin Nocturne Op. 9 No. 2, 15 s opening | Chord-heavy stress: 34 steps, 84 notes, 32 multi-note groups, six four-note chords. |
| Pathétique Sonata Op. 13, II. Adagio cantabile, 15 s opening | Slower chordal/melodic stress: 37 steps, 61 notes, 10 triads, 4 dyads; public-domain Mutopia MIDI + real samples. |
| Liszt Consolation No. 3, S. 172, 15 s opening | Arpeggiated romantic texture: 46 steps, 48 notes, 44 single notes, 2 dyads; public-domain Mutopia MIDI + real samples. |
| Real public-domain/CC Für Elise, Moonlight and Chopin recordings | Downloaded under `build/real`, not used for metrics yet; alignment/labelling is D6 work. |

Tools:

- `tools/inspect_audio.py` — segment/spectral/f0 inspection.
- `tools/inspect_window.py` — difference-spectrum peak dump.
- `tools/make_monophonic_manifest.py` — pad and label a real excerpt.
- `tools/render_song_corpus.py` — Ode to Joy variants.
- `tools/render_fur_elise.py` — Für Elise opening/dense corpus.
- `tools/render_moonlight.py` — Moonlight opening corpus.
- `tools/render_chopin_nocturne.py` — Chopin Nocturne opening corpus.
- `tools/render_pathetique.py` — Pathétique Adagio cantabile opening corpus.
- `tools/render_liszt_consolation.py` — Liszt Consolation No. 3 opening corpus.

All downloaded/generated audio is under `build/real` and gitignored.

---

## 10. Accuracy progression

| Milestone | Result |
|---|---|
| Für Elise initial opening, polyphonic | 36/72 (50.0%) |
| After cooldown-from-attack | 51/72 (70.8%) |
| After 4096 chord window + partial cooldown + poly W1/W2 trust | 62/72 (86.1%) |
| After coverage priors/accompaniment probes | 69/72 (95.8%) |
| Moonlight initial opening, polyphonic | 36/46 (78.3%) |
| After `windowLookbackMs = 0` | 42/46 (91.3%) |
| After keeping the onset baseline across decisions | 43/46 (93.5%) |
| After separate poly tone presence prior | 44/46 (95.7%) |
| Chopin opening, polyphonic, global 0.85 presence prior | 25/34 (73.5%), 74/84 tone recall, 2 octave errors |
| Blanket 0.50 coverage experiment | 33/34 (97.1%), but falsely accepted a partial C-major triad and C4-on-C3, so not shipped |
| Final register/octave guard + early-harmonic coverage + partial-evidence cooldown | **34/34 (100%), 84/84 tone recall, 0 false advances, 0 octave errors**; Für Elise/Moonlight/Ode/synthetic/scale results unchanged |
| Pathétique opening, polyphonic; initial `onsetDelta = 0.5` | 32/37 (86.5%), 54/61 tone recall, 0 false advances, 0 octave errors |
| After `onsetDelta = 0.7` | 33/37 (89.2%), 55/61 tone recall, 0 false advances, 0 octave errors; all other corpora unchanged |
| After soft fallback for masked single-note attacks | Pathétique 36/37 (97.3%), Für Elise 71/72 (98.6%), Moonlight 46/46 (100%), Ode 120/120 (100%); Chopin/synthetic/scales unchanged; 0 false advances everywhere |
| Liszt Consolation No. 3 opening, polyphonic | 46/46 (100%), 48/48 tone recall, 0 false advances, 0 octave errors; 45/46 highest-note stress |
| Ode to Joy before/after real-audio tuning | 116/120 (96.7%) → 118/120 (98.3%) |
| Synthetic chord corpus before/after 4096 low-chord window | 9/15 (60%) → 15/15 (100%) |

---

## 11. Bugs found by tests and real audio

| Bug | Fix |
|---|---|
| Fourier spectrum extra brace / `Double.MIN_NORMAL` compile errors | Corrected DSP source; compiles/tests. |
| Test asserted 50 cents = 50/1200 semitone | Corrected to 50/100. |
| Abrupt synthetic sine cutoff created a false onset | Test signal got a 20 ms release ramp; detector unchanged. |
| Onset retrigger on a sustained/beating note | Baseline is no longer cleared on onset; RMS-rise + flux floor guards. |
| Noise tracker poisoned by a ringing reference | Initialize once from quiet reference; freeze. |
| W1/W2 strict agreement discarded valid notes/chords | NONE + clean W2 accepted; poly CORRECT window trusted. |
| WAV quantization asymmetry | Symmetric 16-bit scaling. |
| Eval first-try denominator included negatives | Positive attempts denominator. |
| Low/mid chords lost at 2048 | 4096 chord window below C4. |
| Moonlight arpeggio miss due to 10 ms lookback | Lookback 0. |
| Engine missed onset after clearing baseline | Baseline retained across decisions. |
| Soft upper chord tone (Moonlight A3) rejected at coverage 0.885 | Separate poly tone presence prior with alias tests; later generalized to register/octave-aware coverage. |
| Blanket 0.50 poly coverage accepted a partial C major triad and C4-on-C3 | Replaced with 0.60 non-high, 0.50 high, 0.85 one-octave, and 0.80 early-coverage two-plus-octave guards. |
| Octave guard made a ringing B2 invisible to cooldown classification | Partial-chord cooldown now uses lenient basic gates on expected scores, not only `detectedMidis`. |
| Pathétique/Für Elise/Moonlight/Ode inner-voice attacks over sustained notes produced no onset | Added the soft fallback: sliding difference window, two consecutive strong checks, CORRECT/NONE only. Pathétique 33→36, Für Elise 69→71, Moonlight 44→46, Ode 118→120; no false advances. |
| Pathétique chord at 1.97 s had high coverage but explained ~0.003 | Expected tones are present, but other difference-spectrum peaks dominate the explained share. No safe global exception was adopted; it remains a known miss rather than a false advance. |

---

## 12. Workarounds and trade-offs (read this)

1. **The high-accuracy corpora are mostly sample-rendered MIDI**, not recordings
   through the target tablet mic in a real room. The real scale recordings are
   downloaded Commons audio; the Für Elise/Moonlight/Pathétique/Ode to Joy tests
   use Salamander samples played from MIDI. Real-room accuracy is still unknown.
2. **The coverage priors are chart-prior workarounds.** They rely on the chart
   telling us the expected set. They are guarded by alias tests (E2-only B4,
   C4-on-C3, two-octave bass), but they are not general polyphonic transcription.
3. **Melody-only charts over polyphonic audio are stress tests**, not monophonic
   acceptance gates. The Moonlight/Pathétique “highest note” charts are not real
   melodies; Pathétique melody stress is only 64.9%.
4. **4096 windows below C4 cost latency.** C3 single-note latency is ~128 ms;
   opening charts sit at p95 145–149 ms, close to the 150 ms budget.
5. **Dense/fast passages are not solved.** The 55–70 s Für Elise window is 51.2%
   because 44–100 ms note gaps are outside the 80 ms refractory / 150 ms
   cooldown architecture. Reaching 95% there needs a fast mode or source
   separation/ML; it was not smuggled into the headline number.
6. **The Chopin opening is solved on this corpus, not in general.** Chopin Op. 9
   No. 2 opening now reaches 34/34 (100%) all-or-nothing and 84/84 (100%) tone
   recall with zero false advances/octave errors. The fix is register/octave
   aware: 0.60 coverage for non-high tones, 0.50 for high tones, 0.85 full-series
   coverage for a one-octave relationship, and 0.80 first-three-partial coverage
   for two-plus-octave relationships. This is still a guided chart prior, not
   open polyphonic transcription. Do not replace it with a blanket threshold.
7. **Masked inner voices are now handled by the soft fallback, with limits.**
   Pathétique reaches 36/37 (97.3%, Wilson 95% CI 86.2%–99.5%), Für Elise 71/72,
   Moonlight 46/46, Ode 120/120 and Liszt Consolation No. 3 46/46. The remaining Pathétique miss is a chord whose
   expected tones have high coverage but only ~0.003 explained share because
   other difference-spectrum peaks dominate; the remaining Für Elise miss is a
   weak B4 over a previous chord. The soft path is intentionally single-note
   only: a sliding difference window cancels sustained chord tones, so a future
   polyphonic soft path needs an absolute-spectrum presence check.
8. **Human-performance alignment is D6.** Real Für Elise/Moonlight/Chopin recordings are
   downloaded but not used for metrics; the exact labels come from MIDI renders.
9. **No Android/on-device validation.** CPU/memory/route/latency on the target
   tablet is still unmeasured.
10. **No ML/source separation.** The v1 constraint remains deterministic DSP; the
   next accuracy jump for dense polyphony likely requires a model or separation.

---

## 13. Reproduce

```powershell
.\gradlew.bat test

.\gradlew.bat :detector-cli:run --args="synth --out build/synth"
.\gradlew.bat :detector-cli:run --args="eval --manifest build/synth/manifest.json --out reports/baseline.md"
.\gradlew.bat :detector-cli:run --args="synth --out build/synth_chords --cases chords"
.\gradlew.bat :detector-cli:run --args="eval --manifest build/synth_chords/manifest.json --out reports/chords.md"

python tools/render_fur_elise.py
.\gradlew.bat :detector-cli:run --args="eval --manifest build/real/fur_elise/polyphonic_manifest.json --out reports/fur_elise_poly.md"

python tools/render_moonlight.py
.\gradlew.bat :detector-cli:run --args="eval --manifest build/real/moonlight/polyphonic_manifest.json --out reports/moonlight_poly.md"

python tools/render_chopin_nocturne.py
.\gradlew.bat :detector-cli:run --args="eval --manifest build/real/chopin_nocturne/polyphonic_manifest.json --out reports/chopin_poly.md"

python tools/render_pathetique.py
.\gradlew.bat :detector-cli:run --args="eval --manifest build/real/pathetique/polyphonic_manifest.json --out reports/pathetique_poly.md"

python tools/render_liszt_consolation.py
.\gradlew.bat :detector-cli:run --args="eval --manifest build/real/liszt_consolation/polyphonic_manifest.json --out reports/liszt_consolation_poly.md"
```

**Key reports:** `reports/baseline.md`, `reports/chords.md`,
`reports/commons_scale.md`, `reports/song_eval.md`,
`reports/fur_elise_melody.md`, `reports/fur_elise_poly.md`,
`reports/moonlight_poly.md`, `reports/moonlight_melody.md`,
`reports/chopin_poly.md`, `reports/chopin_melody.md`,
`reports/pathetique_poly.md`, `reports/pathetique_melody.md`,
`reports/liszt_consolation_poly.md`, `reports/liszt_consolation_melody.md`.

---

## 14. Key files

- [DetectorConfig.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorConfig.kt)
- [OnsetDetector.kt](detector-core/src/main/kotlin/com/keyvee/detector/onset/OnsetDetector.kt)
- [CandidateScorer.kt](detector-core/src/main/kotlin/com/keyvee/detector/note/CandidateScorer.kt)
- [HarmonicAssignment.kt](detector-core/src/main/kotlin/com/keyvee/detector/note/HarmonicAssignment.kt)
- [NoteVerifier.kt](detector-core/src/main/kotlin/com/keyvee/detector/note/NoteVerifier.kt)
- [DetectorEngine.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorEngine.kt)
- [DetectionEvent.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectionEvent.kt)
- [Evaluation.kt](detector-cli/src/main/kotlin/com/keyvee/cli/Evaluation.kt)
- [SyntheticCorpus.kt](detector-cli/src/main/kotlin/com/keyvee/cli/SyntheticCorpus.kt)
- [render_fur_elise.py](tools/render_fur_elise.py)
- [render_moonlight.py](tools/render_moonlight.py)
- [render_chopin_nocturne.py](tools/render_chopin_nocturne.py)
- [render_pathetique.py](tools/render_pathetique.py)
- [render_liszt_consolation.py](tools/render_liszt_consolation.py)
- [POLYPHONIC_PLAN.md](POLYPHONIC_PLAN.md)
- [README.md](README.md)
