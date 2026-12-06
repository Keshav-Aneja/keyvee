# Keyvee — Piano Coach v1

Pure-Kotlin/JVM implementation of the guided note-detection pipeline described in
[NOTE_DETECTION_PLAN.md](NOTE_DETECTION_PLAN.md), extended for monophonic and
polyphonic expected note sets as described in
[POLYPHONIC_PLAN.md](POLYPHONIC_PLAN.md). The core has no Android dependencies;
the Android app connects it through a thin `AudioRecord` capture adapter and
practice/lab coordinators.

The full engineering record of fixes, refinements and workarounds is in
[IMPROVEMENTS.md](IMPROVEMENTS.md).
The current status against the original [DESIGN.md](DESIGN.md) is tracked in
[PROGRESS.md](PROGRESS.md).
The M0/M1/M2 implementation prompt and subagent briefs are in
[IMPLEMENTATION_PROMPT.md](IMPLEMENTATION_PROMPT.md).
The M1-remainder/M3/M4 implementation prompt is in
[IMPLEMENTATION_PROMPT_M1_M3_M4.md](IMPLEMENTATION_PROMPT_M1_M3_M4.md).
The full monophonic + polyphonic v1 and release-packaging prompt is in
[IMPLEMENTATION_PROMPT_V1_COMPLETE.md](IMPLEMENTATION_PROMPT_V1_COMPLETE.md).

## Modules

- `detector-core` — DSP, onset detection, inharmonic harmonic assignment, guided
  verification, streaming state machine, lab-log event types.
- `detector-cli` — WAV replay, synthetic corpus generation, evaluation reports,
  parameter sweeps and benchmarks.
- `chart-core` — SMF format 0/1 parser, tempo map, track metadata/selection,
  monophonic top-note extraction and multi-track polyphonic chord extraction.
- `practice-core` — wait-mode practice state machine, mono/chord accuracy,
  chord-tone recall, missing/extra note feedback and pause/restart/skip/completion
  transitions.
- `app` — Compose Android app: SAF import, track picker/preview, Room library,
  real settings, persisted practice sessions, `AudioRecord` capture, detector
  integration, lifecycle/route error handling, and lab monitoring/calibration/
  labels/WAV clips/ZIP export. Import supports Melody (monophonic) and Full piano
  (polyphonic, one or more tracks). Debug builds retain fake-input controls.

## Build and test

```powershell
.\gradlew.bat test
```

The project requires JDK 21. `JAVA_HOME` must point at a JDK; Gradle can also find
`java` on `PATH`. The full suite is 304 tests (66 detector-core, 18 detector-cli,
40 chart-core, 25 practice-core, 155 app), all passing on 2026-12-06.
Android app builds require Android SDK Platform 36, Build-Tools 36.x and
Platform-Tools; on this machine `local.properties` points at the installed SDK.

The final non-incremental gate used:

```powershell
$env:JAVA_HOME='C:\Users\asus\AppData\Local\keyvee-tools\jdk-21.0.13.1+2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest `
  :chart-core:test :practice-core:test `
  :detector-core:test :detector-cli:test --rerun-tasks --console=plain `
  '-Pksp.incremental=false' '-Pkotlin.incremental=false'
```

`:app:lintDebug` also reports **No issues found**.

## Android app status

M1 remainder, M3, M4 and the full mono/poly v1 product path are implemented and
pass the automated suite:

- settings UI for input gain, fall speed, note labels, `T_NOTE` and lab access;
- saved settings applied to current/future practice timing and labels, plus
  detector gain/threshold;
- monophonic import keeps the existing highest-note chart behavior; polyphonic
  import defaults to all playable non-percussion tracks, groups onsets within
  10 ms, favors lowest+highest+strongest tones when capping a chord, and previews
  step/note/chord counts;
- one bar per expected chord tone in the falling lane, full-set keyboard
  highlighting, `C4 + E4 + G4` status, missing/extra wrong hints and completion
  chord-tone recall;
- one persisted practice-session row per completed run, including `toneCorrect`
  and `toneTotal`; the Room v1→v2 migration is tested;
- `AudioRecord` PCM16 capture with 48/44.1 kHz and UNPROCESSED/MIC fallback;
- process-wide one-stream ownership shared by practice and lab;
- lifecycle stop/resume, permission/read/route error UI and retry;
- lab live monitor, guided sequences, labels, optional 1.5 s clips, calibration,
  ZIP export/share and scoped clear-data; logs carry expected/detected/missing/
  extra sets and chord size, with mono and chord guided tests;
- tablet/phone landscape layouts and 2x-font-scale Compose tests;
- release-only developer gate: Lab is hidden until seven taps (or long-press)
  on Settings → About; debug fake-input controls are excluded from release.

The APK has only `RECORD_AUDIO` plus the generated dynamic-receiver permission;
it has no `INTERNET` permission. No device or emulator was attached in this
environment, so real microphone accuracy, route changes, Android share-sheet
behavior, end-to-end latency, frame rate, memory and battery have **not** been
manually validated.

## v1 release artifact

| Item | Value |
|---|---|
| APK | `dist/Keyvee-1.0.0.apk` |
| Size | 8,497,800 bytes (8.1 MiB) |
| SHA-256 | `79C303A86CA57B5340BCD307FC8CE5C1AC7A7689E05EEA9CA85EA4BE98CAED93` |
| Package / version | `com.keyvee.pianocoach` / 1.0.0 (code 1) |
| SDK | min 26, target/compile 36 |
| Release build | `debuggable: false` |
| Signature | APK Signature Scheme v2 valid; RSA-2048, `CN=Keyvee, OU=Personal, O=Keyvee, C=IN` |
| Permissions | `RECORD_AUDIO`; generated `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` |

Verification commands:

```powershell
$sdk="$env:LOCALAPPDATA\Android\Sdk"
& "$sdk\build-tools\36.0.0\apksigner.bat" verify --verbose --print-certs `
  dist/Keyvee-1.0.0.apk
& "$sdk\build-tools\36.0.0\zipalign.exe" -c -v 4 dist/Keyvee-1.0.0.apk
& "$sdk\cmdline-tools\latest\bin\apkanalyzer.bat" manifest permissions `
  dist/Keyvee-1.0.0.apk
& "$sdk\cmdline-tools\latest\bin\apkanalyzer.bat" apk summary `
  dist/Keyvee-1.0.0.apk
Get-FileHash -Algorithm SHA256 dist/Keyvee-1.0.0.apk
```

`apksigner` reports the APK verifies with a v2 signature. The release keystore
is outside the repository at `%USERPROFILE%\.keyvee\keyvee-release.jks`, and
`keystore.properties` plus `dist/` are gitignored.

Install was attempted with no ADB device attached:

```text
adb devices -> List of devices attached
```

The target tablet therefore still needs the manual acceptance checklist in
`DESIGN.md` §15.3 and the checklist in `PROGRESS.md`.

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
| C4 | 60 | CORRECT | 60 | 43 ms |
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
| Sustain pedal (all tails ring) | 30 / 30 |
| **Overall** | **120 / 120 (100%)** |

Across the song corpus: **0 false advances**, **0 octave errors**, p50/p95
latency **74.7 / 85.3 ms**.

### What the real audio changed

- Unison beating on a sustained note produced small onset-flux peaks. Defaults
  now use `onsetDelta = 0.7` and `onsetMinRmsRiseDb = 0.8`, so a new event also
  needs a genuine RMS rise. A synthetic beating regression test covers this.
  The 0.7 flux floor was selected from the Pathétique opening sweep; it removed
  one spurious onset that stole the analysis window and left every existing
  corpus unchanged.
- An octave-down candidate can explain almost all peak energy; coverage is now
  part of the rank (`rankCoverageWeight = 6.0`), not only a gate.
- For overwhelming expected-note evidence (`coverage >= 0.9`, `explained >= 0.05`,
  `score >= T_NOTE + 6 dB`), a near-tie no longer turns a correct note into NONE.
  The 0.90 coverage guard still rejects octave-down answers (C4 on C3 audio:
  coverage ~0.74, explained ~0.28). Octave-related accompaniment requires a
  stricter 0.50 explained share. A conflicting W1/W2 pair also accepts a
  strongly supported CORRECT window.
- High single-note steps score lower accompaniment probes (19-36 semitones
  below), so a melody note over a bass is not rejected merely because the bass
  ranks first.
- The note window now starts at the detected attack (`windowLookbackMs = 0`).
  The old 10 ms lookback dragged the previous arpeggio note into the difference
  window on Moonlight (78.3% -> 91.3%).
- The adaptive onset baseline is no longer cleared after every decision; that
  cleared history made the engine miss onsets a fresh detector sees.
- Polyphonic tone presence is register- and octave-aware: 0.60 coverage for
  non-high tones, 0.50 for high tones (MIDI >= 72), 0.85 full-series coverage for
  a one-octave relationship, and 0.80 first-three-partial coverage for two or
  more octaves above an expected lower tone. This accepts real high melody tones
  over bass while rejecting C4-on-C3 and partial-triad aliases. The monophonic
  prior stays at 0.90/0.05.
- A conservative soft fallback handles masked single-note attacks that never
  produce a normal onset. It checks a sliding post-onset window against the
  immediately preceding reference, requires strong coverage/explained evidence
  (0.80/0.40) in two consecutive checks, and can only accept. It recovered the
  Pathétique inner voices, both Moonlight misses, both Ode to Joy misses and the
  two Für Elise soft attacks without adding false advances.
- The noise floor is initialized once from the first genuinely quiet reference
  for both frame sizes and frozen; updating it from decaying notes was hiding
  the next note's partials.
- Cooldowns are measured from the attack, not the decision; the old decision-time
  cooldown blocked fast notes because analysis latency pushed it past the next onset.
- Low notes below C4 and polyphonic chords below C4 use the 4096 window; partial chords use a 150 ms
  cooldown so a missing chord tone does not block the following notes.

These audio files are generated/downloaded under `build/real`, which is
gitignored. They are a stress-test corpus, not a substitute for the D6
real-piano corpus. The reusable prep tools are
[inspect_audio.py](tools/inspect_audio.py),
[make_monophonic_manifest.py](tools/make_monophonic_manifest.py),
[render_song_corpus.py](tools/render_song_corpus.py), and the piano workbench
renderers [render_fur_elise.py](tools/render_fur_elise.py),
[render_moonlight.py](tools/render_moonlight.py),
[render_chopin_nocturne.py](tools/render_chopin_nocturne.py), and
[render_pathetique.py](tools/render_pathetique.py), and
[render_liszt_consolation.py](tools/render_liszt_consolation.py).

### Real-audio summary

| Corpus | Steps | First-try correct | False advances | Octave errors | p95 latency |
|---|---:|---:|---:|---:|---:|
| Real single notes C3–C6 | 4 | 4 / 4 | 0 | 0 | 64 ms |
| Real scale, 8.2 s | 15 | 15 / 15 | 0 | 0 | 117.3 ms |
| Real scale, 10.1 s | 15 | 15 / 15 | 0 | 0 | 117.3 ms |
| 15 s song excerpt (4 variants) | 120 | 120 / 120 (100%) | 0 | 0 | 85.3 ms |
| Für Elise opening, polyphonic | 72 | 71 / 72 (98.6%) | 0 | 0 | 149.3 ms |
| Moonlight opening, polyphonic | 46 | 46 / 46 (100%) | 0 | 0 | 149.3 ms |
| Pathétique Adagio cantabile opening, polyphonic | 37 | 36 / 37 (97.3%) | 0 | 0 | 149.3 ms |
| Liszt Consolation No. 3 opening, polyphonic | 46 | 46 / 46 (100%) | 0 | 0 | 149.3 ms |
| Chopin Nocturne opening, polyphonic | 34 | 34 / 34 (100%) | 0 | 0 | 149.3 ms |

## Polyphonic mode

Each chart step can carry an expected note set. A set of size one is exactly the
monophonic path; larger sets are chords or two-hand voicings. The clip manifest
uses `expectedMidis` / `labelMidis` lists alongside the scalar compatibility
fields:

```json
{
  "expectedMidi": 60,
  "labelMidi": 60,
  "expectedMidis": [60, 64, 67],
  "labelMidis": [60, 64, 67],
  "onsetMs": 300.0
}
```

- Candidate scoring is the union of `expected ± candidateRadius` over every
  expected note, deduplicated.
- Notes below C4 use the 4096-sample window; higher monophonic notes keep 2048.
- The poly verifier requires every expected tone to pass harmonic-SNR, coverage,
  and a chord-aware explained gate. A high-coverage upper tone can still be
  present when a bass owns most of the energy; coverage is the alias guard.
- High single-note steps also score lower accompaniment probes, so melody-over-
  bass cases can see the bass without widening the +/-12 attribution set.
- Passing extras are reported but do not reject a complete chord; missing tones
  produce WRONG with `missingMidis`.
- Partial chords use a 150 ms cooldown; a wholly wrong chord/note keeps 800 ms.
  A fully verified CORRECT window is trusted in a W1/W2 conflict for chords.
- Reports include per-step expected/detected/missing/extra sets, chord-tone
  recall, and a chord-size breakdown.

### Polyphonic results

| Corpus | Steps | First-try correct | Tone recall | False advances | Octave errors | p95 latency |
|---|---:|---:|---:|---:|---:|---:|
| Synthetic chords (triads, fifths, octaves) | 15 | 15 / 15 (100%) | 43 / 43 (100%) | 0 | 0 | 126.7 ms |
| Für Elise opening, melody-only chart | 72 | 71 / 72 (98.6%) | 71 / 72 | 0 | 0 | 149.3 ms |
| Für Elise opening, polyphonic chart | 72 | 71 / 72 (98.6%) | 80 / 81 (98.8%) | 0 | 0 | 149.3 ms |
| Moonlight opening, polyphonic chart | 46 | 46 / 46 (100%) | 58 / 58 (100%) | 0 | 0 | 149.3 ms |
| Moonlight opening, highest-note stress chart | 46 | 39 / 46 (84.8%) | 39 / 46 | 0 | 0 | 149.3 ms |
| Pathétique Adagio cantabile opening, polyphonic | 37 | 36 / 37 (97.3%) | 58 / 61 (95.1%) | 0 | 0 | 149.3 ms |
| Pathétique Adagio cantabile, highest-note stress | 37 | 24 / 37 (64.9%) | 24 / 37 | 0 | 1 | 149.3 ms |
| Liszt Consolation No. 3 opening, polyphonic | 46 | 46 / 46 (100%) | 48 / 48 (100%) | 0 | 0 | 149.3 ms |
| Liszt Consolation No. 3, highest-note stress | 46 | 45 / 46 (97.8%) | 45 / 46 | 0 | 0 | 149.3 ms |
| Chopin Nocturne Op. 9 No. 2 opening, polyphonic | 34 | 34 / 34 (100%) | 84 / 84 (100%) | 0 | 0 | 149.3 ms |
| Chopin Nocturne highest-note stress chart | 34 | 22 / 34 (64.7%) | 22 / 34 | 0 | 0 | 84.8 ms |
| Für Elise 55–70 s, dense stress | 80 | 41 / 80 (51.2%) | 66 / 116 (56.9%) | 0 | 1 | 149.3 ms |

The Für Elise audio is a 15 s excerpt rendered from the public-domain WoO 59 MIDI
(Wikimedia Commons) using real Salamander piano samples. The opening contains 72
steps, including 9 two-note groups; the polyphonic chart scores 98.6%. A real
public-domain *Für Elise* recording is downloaded under `build/real/fur_elise`,
but human-performance alignment/labelling is D6 work.

The Moonlight excerpt is the first 15 s of the public-domain Mutopia MIDI for
Piano Sonata No. 14, Op. 27 No. 2, I. Adagio sostenuto, rendered from the same
real samples. It has 46 steps: 40 single arpeggio notes and 6 three-note groups,
with a 333 ms minimum gap (inside the note-rate budget). The polyphonic chart
scores **46/46 (100%)**, tone recall **58/58 (100%)**, zero false advances and
zero octave errors. A real CC BY-SA 4.0 performance is downloaded under
`build/real/moonlight` for future alignment; the current metrics use the exactly
labelled MIDI render. The highest-note chart (84.8%) is only a stress
diagnostic: the opening is an arpeggiated texture, not a monophonic melody.

The Pathétique excerpt is the first 15 s of the public-domain Mutopia MIDI for
Piano Sonata No. 8, Op. 13, II. Adagio cantabile, rendered from the same real
samples. It has 37 steps and 61 notes: 23 single notes, 4 dyads and 10 triads,
with a 417 ms minimum gap. The polyphonic chart scores **36/37 (97.3%)**,
Wilson 95% CI **86.2%–99.5%**, tone recall **58/61 (95.1%)**, zero false
advances and zero octave errors. The soft fallback recovered the three masked
inner-voice attacks; one chord attack remains because its expected tones have
high coverage but almost no explained energy. The highest-note chart is a
stress diagnostic only (64.9%, one octave error).

The Liszt Consolation No. 3 excerpt is the first 15 s of the public-domain
Mutopia MIDI for Consolation No. 3 in D-flat major, S. 172, rendered from the
same real samples. It has 46 steps and 48 notes: 44 single notes and 2 dyads,
with a 167 ms minimum gap (inside the note-rate budget). The polyphonic chart
scores **46/46 (100%)**, tone recall **48/48 (100%)**, zero false advances and
zero octave errors. The highest-note stress chart scores 45/46 (97.8%); its one
miss is a high F5 over the sustained accompaniment, not a false advance.

Across the four Beethoven charts (Für Elise, Moonlight, Ode to Joy and
Pathétique), the pooled first-try result is **273/275 (99.3%)**, Wilson 95% CI
**97.4%–99.8%**.

The Chopin Nocturne Op. 9 No. 2 opening is the chord-heavy stress case: 34
steps, 84 notes, 32 multi-note groups, including six four-note chords, rendered
from the public-domain Mutopia MIDI and Salamander samples. It scores
**34/34 (100%)** first-try with **84/84 (100%)** chord-tone recall, zero false
advances, zero octave errors, p95 149.3 ms. The final fix was not a blanket
threshold drop: high melody tones use a 0.50 coverage floor, non-high tones use
0.60, one-octave aliases need 0.85 full-series coverage, and two-plus-octave
aliases need 0.80 first-three-partial coverage. The real C6-over-C3 tone has only
0.523 full-series coverage but 1.0 early coverage (0.087 explained). A real CC
BY-SA 4.0 performance is downloaded under `build/real/chopin_nocturne` for future
alignment.

The 55–70 s window is a deliberately dense stress test: 30 of 80 groups are
under 150 ms apart and 13 are under 100 ms (minimum 44 ms), faster than the
detector's 80 ms refractory / 150 ms correct-cooldown design. It is reported for
visibility and is not an acceptance gate. The opening excerpt (minimum group gap
~156 ms) is the meaningful in-scope polyphonic result.

The remaining opening-chart miss is 1/72: one weak B4 over a previous chord.
The B4-over-E2/E3 dyads are accepted using coverage
(~0.92 when present vs ~0.23 for a bass-only harmonic alias). The chart still
never advances on a false note in these corpora.

## Status against the plan

Implemented: D0 project skeleton, D1 FFT/spectrum, D2 onset detector, D3
harmonic model/assignment/verifier, D4 streaming engine and state machine, D5
CLI/evaluation harness, and the guided polyphonic extension (expected sets,
chord verifier, chord corpus, Für Elise stress corpus).

Not yet implemented/validated: the full real-piano corpus recording/tuning
programme (D6), hardening items such as MPM cross-check and attack-weighted
windows (D7), and hardware validation of the already-implemented Android
`AudioRecord` adapter and calibration workflow (D8).

Known hard cases: dense/fast polyphonic passages beyond the 80/150 ms note-rate
budget (the 55–70 s window is 51.2%, not 95%), one weak B4 over a previous
chord in Für Elise, and one Pathétique chord whose expected tones have high
coverage but almost no explained energy. Masked inner-voice attacks are now
handled by the soft fallback. The opening 15 s charts are at or above 95%,
including Moonlight at 46/46 and Chopin at 34/34. These are still guided,
sample-rendered MIDI corpora; the thresholds belong in the D6/D7 real-room
corpus before they are considered final.

## Pipeline

```
capture -> gain/DC block -> ring buffer
                              |-> onset detector (1024/512) -> schedule analysis
                              |-> note window (2048 or 4096) + pre-onset reference
                                    -> difference spectrum -> peaks
                                    -> inharmonic assignment over the candidate
                                       union for every expected note
                                    -> monophonic or chord verifier -> DetectionEvent
```

Decisions are `CORRECT`, `WRONG`, or `NONE`. For a single expected note,
near-ties default to `NONE`; the only exception is overwhelming expected-note
evidence: `coverage >= 0.9`, `explained >= 0.05`, and `score >= T_NOTE + 6 dB`
(octave-related accompaniment requires the stricter 0.50 explained share). For a
chord, every expected tone must pass its own gates or the high-coverage presence
prior; the event reports missing and extra tones. The chart still does not
advance on a genuinely ambiguous attack. See the plan for the full rationale and
tuning procedure.
