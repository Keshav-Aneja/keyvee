# Keyvee — Piano Coach detection core

Pure-Kotlin/JVM implementation of the guided note-detection pipeline described in
[NOTE_DETECTION_PLAN.md](NOTE_DETECTION_PLAN.md). The core has no Android dependencies;
Android capture will be a thin adapter around `DetectorEngine`.

## Modules

- `detector-core` — DSP, onset detection, inharmonic harmonic assignment, guided
  verification, streaming state machine, lab-log event types.
- `detector-cli` — WAV replay, synthetic corpus generation, evaluation reports,
  parameter sweeps and benchmarks.

## Build and test

```powershell
.\gradlew.bat test
```

The project requires JDK 21. `JAVA_HOME` must point at a JDK; Gradle can also find
`java` on `PATH`.

## Quick start

```powershell
# Generate a deterministic synthetic corpus with a manifest
.\gradlew.bat :detector-cli:run --args="synth --out build/synth"

# Evaluate the detector on it
.\gradlew.bat :detector-cli:run --args="eval --manifest build/synth/manifest.json --out reports/baseline.md"

# Inspect one clip
.\gradlew.bat :detector-cli:run --args="analyze --wav build/synth/audio/note_060_mf_clean.wav --expected 60"
```

Generated corpora and reports are intentionally gitignored.

## Baseline (synthetic corpus)

`synth` produces 239 clips / 278 steps: chromatic C3-C6 at p/mf/f, clean and
low-noise, plus scale, repeated-note (300/600/1000 ms), octave, fifth, third,
wrong-note, silence and noise cases. On that corpus the current defaults give:

| Metric | Result |
|---|---:|
| First-try correct, positive attempts | 273 / 273 (100%) |
| False advances (wrong note or silence) | 0 / 5 |
| Wrong-note attribution | 3 / 3 WRONG decisions named correctly |
| Octave errors | 0 / 276 accepted notes |
| Latency p50 / p95 | 41.3 / 62.7 ms |

Synthetic signals are deliberately clean, so these numbers validate the pipeline
and decision gates, not real-room accuracy.

## Real-audio tests

### Single notes

Four real Salamander Grand Piano samples (C3, C4, C5, C6, hosted by Tone.js;
Salamander Grand Piano by Alexander Holm, CC-BY 3.0) through the same CLI.
Each file had 300 ms of digital silence prepended, matching the plan's
recording protocol.

| Real sample | Expected | Result | Detected | Latency |
|---:|---:|---|---:|---:|
| C3 | 48 | CORRECT | 48 | 64 ms |
| C4 | 60 | CORRECT | 60 | 64 ms |
| C5 | 72 | CORRECT | 72 | 64 ms |
| C6 | 84 | CORRECT | 84 | 64 ms |

Each produced exactly one event (no held-note retriggers). Running C4 with
`--expected 61` produced one WRONG event naming MIDI 60, as intended.

### Real scale recordings

Two C-major scale recordings from Wikimedia Commons (both CC BY-SA 3.0, by
Mikemoral): [`Major_scale-C.ogg`](https://commons.wikimedia.org/wiki/File:Major_scale-C.ogg)
(8.2 s) and [`C_major.ogg`](https://commons.wikimedia.org/wiki/File:C_major.ogg)
(10.1 s). Both play C4 up to C5 and back, 15 notes. After 300 ms of silence was
prepended and the note boundaries were labelled from an independent spectral
track, each scored **15/15** first-try correct, **0** false advances, **0**
octave errors, p50/p95 latency **96.0 / 117.3 ms**.

### 15 s song excerpt

I rendered the public-domain *Ode to Joy* melody (15 s, 30 notes) from real
Salamander piano samples using four variants:

| Variant | First-try correct |
|---|---:|
| Legato (120 ms overlap) | 30 / 30 |
| Staccato | 30 / 30 |
| Legato + room noise | 30 / 30 |
| Sustain pedal (all tails ring) | 26 / 30 |
| **Overall** | **116 / 120 (96.7%)** |

Across the song corpus: **0 false advances**, **0 octave errors**, p50/p95
latency **74.7 / 85.3 ms**. The four remaining misses are all in the
sustained-pedal variant.

### What the real audio changed

- Unison beating on a sustained note produced small onset-flux peaks. Defaults
  now use `onsetDelta = 0.5` and `onsetMinRmsRiseDb = 1.0`, so a new event also
  needs a genuine RMS rise. A synthetic beating regression test covers this.
- An octave-down candidate can explain almost all peak energy; coverage is now
  part of the rank (`rankCoverageWeight = 6.0`), not only a gate.
- For overwhelming expected-note evidence (`coverage >= 0.9`, `explained >= 0.9`,
  `score >= T_NOTE + 6 dB`), a near-tie no longer turns a correct note into NONE.
  A conflicting W1/W2 pair also accepts a strongly supported CORRECT window.
- The noise floor is initialized once from the first genuinely quiet reference
  and frozen; updating it from decaying notes was hiding the next note's partials.

These audio files are generated/downloaded under `build/real`, which is
gitignored. They are a stress-test corpus, not a substitute for the D6
real-piano corpus. The reusable prep tools are
[inspect_audio.py](tools/inspect_audio.py),
[make_monophonic_manifest.py](tools/make_monophonic_manifest.py), and
[render_song_corpus.py](tools/render_song_corpus.py).

### Real-audio summary

| Corpus | Steps | First-try correct | False advances | Octave errors | p95 latency |
|---|---:|---:|---:|---:|---:|
| Real single notes C3–C6 | 4 | 4 / 4 | 0 | 0 | 64 ms |
| Real scale, 8.2 s | 15 | 15 / 15 | 0 | 0 | 117.3 ms |
| Real scale, 10.1 s | 15 | 15 / 15 | 0 | 0 | 117.3 ms |
| 15 s song excerpt (4 variants) | 120 | 116 / 120 (96.7%) | 0 | 0 | 85.3 ms |

I also inspected real human performances of full piano pieces (for example the
Bach/Beethoven Minuet in G and a hymn arrangement on Commons). They contain
melody plus accompaniment, so they are polyphonic and outside this v1 detector's
contract. They were not used for accuracy metrics; they belong in the D6/D7
polyphonic or melody-extraction workstream.

## Status against the plan

Implemented: D0 project skeleton, D1 FFT/spectrum, D2 onset detector, D3
harmonic model/assignment/verifier, D4 streaming engine and state machine, and
D5 CLI/evaluation harness.

Not yet implemented: the full real-piano corpus recording/tuning programme (D6),
hardening items such as MPM cross-check and attack-weighted windows (D7),
calibration profiles and the Android `AudioRecord` adapter (D8).

Known hard case: a new attack over a loudly sustained previous note (pedal held)
can still mask or disturb onset detection. The RMS-rise gate removes the
held-note beating seen in the four real samples, but sustained-pedal overlaps
belong in the real corpus before those thresholds are considered final.

## Pipeline

```
capture -> gain/DC block -> ring buffer
                              |-> onset detector (1024/512) -> schedule analysis
                              |-> note window (2048 or 4096) + pre-onset reference
                                    -> difference spectrum -> peaks
                                    -> 25-candidate inharmonic assignment
                                    -> guided verifier -> DetectionEvent
```

Decisions are `CORRECT`, `WRONG`, or `NONE`. Near-ties default to `NONE`. The
only exception is overwhelming expected-note evidence: `coverage >= 0.9`,
`explained >= 0.9`, and `score >= T_NOTE + 6 dB`. That guard cannot be satisfied
by an octave or shared-harmonic candidate, so the chart still does not advance
on a genuinely ambiguous attack. See the plan for the full rationale and tuning
procedure.
