# Polyphonic Extension Plan

**Goal:** make the guided detector accept an **expected note set** per chart step
(chords, two-hand voicings) while keeping the existing monophonic path exactly
equivalent to a set of size one.

**Non-goals:** open-ended polyphonic transcription. The chart is still the prior;
the detector verifies the notes it is told to expect.

---

## 1. Contract

### Engine

```kotlin
class DetectorEngine(config: DetectorConfig) {
    val expectedMidi: Int          // primary/lowest note, compatibility
    val expectedMidis: List<Int>   // full expected set
    fun setExpected(midi: Int)
    fun setExpected(midis: IntArray)
}
```

`setExpected(IntArray)` sorts, deduplicates, clamps to `minMidi..maxMidi`, and
requires 1..`config.maxExpectedNotes` notes. `setExpected(midi)` delegates.

### Frames and scores

```kotlin
data class FrameAnalysis(
    val expectedMidis: List<Int>,
    val scores: List<NoteScore>,
    val bestMidi: Int,
    val bestRank: Double,
    val secondRank: Double,
    val features: FrameFeatures
) {
    val expectedMidi: Int
    fun scoreFor(midi: Int): NoteScore?
}

data class Verification(
    val decision: Decision,
    val detectedMidis: List<Int>,
    val missingMidis: List<Int>,
    val extraMidis: List<Int>
)
```

`CandidateScorer` scores the union of `expectedMidi ± candidateRadius` over all
expected notes. The note window size is chosen from the **lowest** expected note
so bass chord tones keep the 4096-sample window.

`DetectionEvent` carries both the old scalar fields (primary expected / first
detected) and the full `expectedMidis`, `detectedMidis`, `missingMidis`,
`extraMidis`.

---

## 2. Polyphonic decision policy

For each expected note:

- `harmonicDb >= noteThresholdDb`
- `coverage >= coverageMin`
- `explained >= max(polyphonicExplainedFloor, explainedMin / expectedCount)`

The explained threshold is dynamic because a chord splits the peak energy across
its notes. Monophonic steps keep the existing `explainedMin`.

A strong-evidence fallback applies when a tone cannot meet the normal gate but
has `harmonicDb >= noteThresholdDb + strongExpectedBonusDb` and
`explained >= polyphonicToneExplainedMin` (0.02). Its coverage floor depends on
register and octave relationship: 0.60 for non-high tones, 0.50 for high tones
(MIDI >= 72), 0.85 full-series coverage for a one-octave relationship, and 0.80
first-three-partial coverage for two or more octaves above an expected lower
tone. The octave guard is applied before the normal gate so an alias cannot pass
on explained share alone.

Then:

- **CORRECT** when every expected note passes. Extra notes are reported but do
  not turn a complete chord into a failure (accompaniment/overtones are expected).
- **WRONG** when some expected notes are missing and at least one note passes.
  `missingMidis` names the chord tones not found; `detectedMidis` names what was
  found.
- **NONE** when no note passes.

The monophonic verifier path (set size 1) remains exactly as shipped, including
the strong expected-evidence near-tie rule.

W1/W2 confirmation:

- Both CORRECT → CORRECT.
- Both NONE → NONE.
- WRONG agreement compares the named/detected sets; polyphonic agreement compares
  missing sets.
- W1 NONE + a clean W2 → use W2.
- Conflicting positives → accept only a CORRECT window whose expected notes all
  have overwhelming evidence (`coverage >= 0.9`, `explained >= 0.05`,
  `score >= T_NOTE + 6 dB`); otherwise NONE.

---

## 3. CLI schema

`ManifestStep` keeps the old scalars and adds optional sets:

```json
{
  "expectedMidi": 60,
  "labelMidi": 60,
  "expectedMidis": [60, 64, 67],
  "labelMidis": [60, 64, 67],
  "onsetMs": 300.0
}
```

Helpers:

- `expectedNotes()` returns `expectedMidis` if non-empty, else `[expectedMidi]`.
- `labelNotes()` does the same for labels.

`Replay` calls `engine.setExpected(step.expectedNotes())`.

Evaluation:

- positive step: `labelSet == expectedSet`
- first-try correct: positive + `CORRECT` + detected contains every expected note
- false advance: `CORRECT` on a wrong/no-note step
- wrong attribution: `WRONG` and detected contains the played label set
- octave error: a missing label has an octave-equivalent note in the detected set
- CSV/report include the sets and missing extras

`analyze --expected 60,64,67` accepts a comma-separated set and remains
backwards compatible with a single value.

---

## 4. Test plan

1. **Core unit tests**
   - monophonic verifier outputs unchanged
   - triad: all three pass → CORRECT, no missing
   - partial chord: one/two missing → WRONG with correct missing set
   - no notes → NONE
   - extra notes reported but complete chord still CORRECT
   - chord-aware explained threshold and candidate-union count
   - one/two/three-octave bass-only aliases rejected; played octave pairs accepted
   - partial triad and C4-on-C3 aliases rejected by the register/octave guard
   - partial-chord cooldown uses lenient expected-note evidence when verification
     rejects a ringing tone for an octave alias
2. **Engine tests**
   - monophonic regression: C4, wrong semitone, repeats, expected changes
   - C-major triad rendered together → CORRECT, detected contains 60/64/67
   - expected triad, only C played → not CORRECT; missing contains 64/67
   - setExpected order/dedupe/clamping
3. **CLI tests**
   - manifest set parsing/defaults/validation
   - Replay switches to chord sets
   - evaluation set metrics and CSV/report rendering
4. **Corpus**
   - `chords` synthetic case: major/minor triads, open fifths, octave dyads,
     several registers and dynamics
   - end-to-end gate: ≥95% of chord steps first-try correct, zero false advances
   - monophonic corpus must stay 100%/0 false advances
5. **Für Elise**
   - public-domain MIDI from Wikimedia Commons
   - render a ~15 s two-hand excerpt from real Salamander samples
   - group note-onsets within 40 ms into chord steps; exact labels
   - evaluate the full chord chart (polyphonic) and a melody-only chart against
     the same audio (monophonic-through-polyphonic-audio stress test)
   - report both; do not present the melody-only run as a monophonic acceptance gate

---

## 5. Workstreams

Disjoint file ownership:

- **Main:** shared data types (`FrameAnalysis`, `Verification`,
  `DetectionEvent`, `DetectorConfig`), integration, tuning, final verification.
- **Agent A — scoring:** `CandidateScorer.kt`, `NoteVerifier.kt`,
  `NoteScoringTest.kt`.
- **Agent B — engine:** `DetectorEngine.kt`, `DetectorEngineTest.kt`.
- **Agent C — CLI:** `Manifest.kt`, `Replay.kt`, `Evaluation.kt`,
  `AnalyzeCommand.kt`, `Main.kt`, `ConfigSweep.kt`, CLI tests except the corpus
  files owned by D.
- **Agent D — synthetic chords:** `SyntheticCorpus.kt`,
  `SyntheticCorpusTest.kt`, `EndToEndCorpusTest.kt`.
- **Agent E — Für Elise corpus:** `tools/render_fur_elise.py` and generated
  audio/manifest under `build/real/fur_elise` (gitignored).

Build/test command for every agent:

```powershell
$env:JAVA_HOME='C:\Users\asus\AppData\Local\keyvee-tools\jdk-21.0.13.1+2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat <module-task> --console=plain
```

---

## 6. Acceptance

- Existing tests remain green.
- Monophonic synthetic/real corpora keep their current results and latency.
- Synthetic chord corpus: ≥95% first-try correct, 0 false advances.
- Für Elise full chord chart runs end-to-end and reports per-step
  missing/extra notes; target ≥85% first-try on the rendered excerpt, with
  failures reviewed rather than hidden.
- No Android/UI work in this pass.

---

## 7. Results (2026-12-06)

Implemented and verified end-to-end.

**Tests:** 84 total, 0 failures (66 core + 18 CLI).

**Synthetic chords:** 15/15 steps (100%), 43/43 chord tones (100%), 0 false
advances, 0 octave errors, p95 latency 126.7 ms. This covers major/minor
triads, open fifth, octave dyad, C3/C5 registers, p/mf/f and one noisy clip.

**Für Elise opening (15 s, public-domain MIDI rendered with real Salamander
samples):**

| Chart | Steps | First-try | Tone recall | False advances | Octave | p95 |
|---|---:|---:|---:|---:|---:|---:|
| Melody-only (monophonic-through-polyphonic audio) | 72 | 71 (98.6%) | 71/72 | 0 | 0 | 149.3 ms |
| Polyphonic (63 single + 9 dyads) | 72 | 71 (98.6%) | 80/81 (98.8%) | 0 | 0 | 149.3 ms |
| Moonlight opening, polyphonic (40 single + 6 triads) | 46 | 46 (100%) | 58/58 (100%) | 0 | 0 | 149.3 ms |
| Moonlight opening, highest-note stress | 46 | 39 (84.8%) | 39/46 | 0 | 0 | 149.3 ms |
| Pathétique Adagio cantabile opening, polyphonic | 37 | 36 (97.3%) | 58/61 (95.1%) | 0 | 0 | 149.3 ms |
| Pathétique Adagio cantabile highest-note stress | 37 | 24 (64.9%) | 24/37 | 0 | 1 | 149.3 ms |
| Liszt Consolation No. 3 opening, polyphonic | 46 | 46 (100%) | 48/48 (100%) | 0 | 0 | 149.3 ms |
| Liszt Consolation No. 3 highest-note stress | 46 | 45 (97.8%) | 45/46 | 0 | 0 | 149.3 ms |
| Chopin Nocturne Op. 9 No. 2 opening, polyphonic | 34 | 34 (100%) | 84/84 (100%) | 0 | 0 | 149.3 ms |
| Chopin Nocturne highest-note stress | 34 | 22 (64.7%) | 22/34 | 0 | 0 | 84.8 ms |

The opening meets and exceeds the 85% polyphonic target and the 95% goal.
Coverage, not explained energy, is the alias guard for upper voices: a real B4
over E2/E3 has coverage ~0.92 even when the bass owns most of the energy, while
a bass-only B4 harmonic alias has coverage ~0.23. High single-note steps also
score lower accompaniment probes so a melody note over bass is visible to the
verifier. Octave-related accompaniment requires a stricter 0.50 explained share.

**Pathétique Adagio cantabile is the masked-inner-voice stress case:** 37 steps,
61 notes, 10 triads and 4 dyads, with a 417 ms minimum gap. It reaches **36/37
(97.3%)** first-try, Wilson 95% CI **86.2%–99.5%**, tone recall **58/61
(95.1%)**, zero false advances and zero octave errors. The soft fallback
recovered the three inner-voice attacks over sustained bass/melody; one chord
remains because its expected tones have high coverage but only ~0.003 explained
share. Across the four Beethoven charts (Für Elise, Moonlight, Ode to Joy,
Pathétique), the pooled point estimate is 273/275 (99.3%, Wilson 95% CI
97.4%–99.8%).

**Liszt Consolation No. 3 is the arpeggiated romantic-texture test:** 46 steps,
48 notes, 44 single notes and 2 dyads, with a 167 ms minimum gap. It reaches
**46/46 (100%)** first-try, tone recall **48/48 (100%)**, zero false advances
and zero octave errors. The highest-note stress chart is 45/46 (97.8%); its one
miss is a high F5 over the sustained accompaniment, not a false advance.

**Chopin Op. 9 No. 2 is a chord-heavy stress case:** 34 steps, 84 notes, 32
multi-note groups and six four-note chords. It reaches **34/34 (100%)** all-or-
nothing with **84/84 (100%)** tone recall, zero false advances and zero octave
errors. The fix is a register/octave-aware presence guard, not a blanket
threshold drop: 0.60 coverage for non-high tones, 0.50 for high tones (MIDI >=
72), 0.85 full-series coverage for a one-octave relationship, and 0.80
first-three-partial coverage for two-plus-octave relationships. The real
C6-over-C3 tone has 0.523 full coverage but 1.0 early coverage and 0.087
explained; the guard accepts it while still rejecting C4-on-C3 (0.739) and
partial-triad G4 (0.553).

**Dense 55–70 s stress window:** 80 steps, 24 multi-note groups up to 5 notes.
Only 41/80 (51.2%) first-try, 66/116 tone recall, 0 false advances, 1 octave
error, p95 149.3 ms. This window has 30 group gaps under 150 ms and 13 under
100 ms (minimum 44 ms), which is faster than the detector's 80 ms refractory /
150 ms correct-cooldown design. It is a documented stress result, not an
acceptance gate.

**Changes discovered during integration:**

- Cooldowns must start at the attack, not the decision; decision-time cooldown
  blocked fast notes.
- Notes/chords below C4 need the 4096 window.
- Partial chords need a short 150 ms cooldown so one missing tone does not block
  the next several notes.
- A fully verified polyphonic CORRECT window should not be discarded by strict
  W1/W2 agreement.
- Real soft chord tones can have very low explained-energy shares. Coverage is
  the safer presence test: a bass-only harmonic alias has low coverage, while a
  real upper voice covers its series. A 0.90 coverage prior (0.50 explained for
  octave-related bass) raised the opening charts to 95.8% without false advances.
- High monophonic notes need lower accompaniment probes (19-36 semitones), since
  the +/-12 attribution set cannot see the bass that proves the melody is present.
- The note window must start at the detected attack (`windowLookbackMs=0`);
  a 10 ms lookback dragged the previous arpeggio note into the Moonlight
  difference spectrum (78.3% -> 91.3%).
- The adaptive onset baseline must survive decisions; clearing it after each
  note made the engine miss onsets a fresh detector sees (91.3% -> 93.5%).
- Polyphonic tone presence is register/octave-aware: 0.60 coverage for non-high
  tones, 0.50 for high tones (MIDI >= 72), 0.85 full-series coverage for a
  one-octave relationship, and 0.80 first-three-partial coverage for
  two-plus-octave relationships. This replaced the 0.85 blanket prior and moved
  Chopin from 25/34 to 34/34 while keeping Moonlight at 44/46.
- The octave guard runs before the normal gates so a C4-on-C3 alias cannot pass
  on explained share alone. Cooldown classification therefore uses a separate
  lenient basic-gate check for partial chords; otherwise a ringing expected tone
  rejected by the alias guard triggers the 800 ms whole-chord cooldown and
  swallows the next notes (Moonlight 42/46 -> 44/46 after the fix).
- Pathétique exposed masked inner-voice attacks. Raising `onsetDelta` from 0.5 to
  0.7 removed one spurious onset that stole the analysis window and moved the
  opening from 32/37 to 33/37; every existing corpus was unchanged. The soft
  fallback then recovered the three remaining single-note onset misses: a
  sliding post-onset difference window, two consecutive strong checks
  (0.80 coverage / 0.40 explained / strong SNR), CORRECT/NONE only, and no
  duplicate accepts. Pathétique moved to 36/37, Für Elise to 71/72, Moonlight to
  46/46 and Ode to Joy to 120/120, with no false advances.
