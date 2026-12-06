# Piano Coach — Progress Against `DESIGN.md`

**Snapshot date:** 2026-12-06  
**Design source:** `DESIGN.md` (final v1 design, 2026-12-04)  
**Repository state:** commit `35b17f2` (M0–M2 vertical slice) plus uncommitted prompt/docs  
**Test suite:** 168 tests, 0 failures (66 detector-core + 18 detector-cli + 29 chart-core + 13 practice-core + 42 app)  
**Modules present:** `:detector-core`, `:detector-cli`, `:chart-core`, `:practice-core`, `:app`  
**Android app module:** present; debug build succeeds  
**Android SDK:** installed at `C:\Users\asus\AppData\Local\Android\Sdk` (Platform 36, Build-Tools 36.0.0, Platform-Tools 37.0.3); `local.properties` set

This document is an honest status map from the v1 product design to the code that
exists today. The short version: the guided detector is validated, and the
Android app now has MIDI import, Room/DataStore persistence, the library, and the
practice UI with simulated input. The remaining product work is applying saved
settings/session persistence, real `AudioRecord` capture, and lab mode/export.

---

## 1. Executive status

| Area | Status | Summary |
|---|---|---|
| Guided note detection | **Implemented and validated** | Pure Kotlin/JVM DSP, onset detection, harmonic assignment, monophonic verifier, streaming engine, W1/W2 confirmation. |
| Polyphonic guided verification | **Implemented beyond v1** | Expected note sets, chord-tone gates, missing/extra notes, register/octave guards. This is an intentional scope extension requested after v1 began. |
| JVM workbench and metrics | **Implemented** | WAV replay, synthetic corpus generation, evaluation, CSV/Markdown reports, parameter sweeps, benchmarks, JSON analysis logs. |
| MIDI import and chart generation | **Implemented** | Kotlin `SmfParser`, track selector and monophonic melody extractor in `:chart-core`; SAF import and preview in `:app`. |
| Audio capture | **Not started** | The engine consumes float blocks, but there is no Android `AudioRecord`, permission flow, route handling or lifecycle integration. |
| Practice UI / wait mode / feedback | **Implemented with simulated input** | Compose practice screen, falling lane, keyboard, wait-mode engine, pause/completion and debug correct/wrong controls exist. Real audio is wired in M3. |
| Persistence / library / settings | **Partial** | Room songs/sessions, DataStore settings, import/library and song open/delete exist. Settings UI and session persistence wiring remain. |
| Lab mode | **Partial, CLI-only** | `analyze`, `eval`, `sweep`, `bench`, `synth` and `summary` cover part of the validation workflow; the Android Lab screen is still a placeholder. |
| Device / release validation | **Partial** | Debug APK builds; no real `AudioRecord`, microphone/room validation or release build yet. |

The build plan in `DESIGN.md` is therefore not a linear “M0 done, M1 done” story.
The project front-loaded the detection core and JVM workbench, then built M0,
M1 and M2 with simulated input. The remaining product path is M1 settings/session
polish, M3 audio capture, M4 lab/export and M5 device validation.

### DESIGN section map

| `DESIGN.md` section | Current status |
|---|---|
| §5 Requirements (FR/NFR/AC) | Matrix below; detection and simulated-input product requirements largely met, real-audio/lab requirements not. |
| §7 Product experience / core loop | **Partial**; screens and simulated-input practice loop exist; microphone capture and real feedback remain. |
| §8 System architecture | **Partial**; detector core and app/data layers exist; `AudioRecord` and lab recorder do not. |
| §9 Audio and detection design | **Implemented with deviations**; event-driven windows, difference spectrum, assignment/verification. |
| §10 MIDI import and chart generation | **Implemented**; SMF parser, track selector, melody extractor, SAF import and preview. |
| §11 Data and persistence | **Implemented** for songs/sessions/settings; FileProvider/ZIP export remains for M4. |
| §12 Lab / test mode | **Partial, CLI-only**; Android Lab screen is a placeholder. |
| §13 Tech stack | **Implemented** for Kotlin/Compose/Room/DataStore/JUnit; audio/lab stack remains. |
| §14 Project structure | **Multi-module by design**; `:app`, `:chart-core`, `:practice-core`, `:detector-core`, `:detector-cli`. |
| §15 Testing and validation | **Partial**; 168 JVM/Android unit tests and corpus evaluation; no instrumented/UI/manual device tests. |
| §16 Performance targets | **Detection latency only**; no UI/device/APK/memory/battery measurements. |
| §17 Risks and mitigations | **Partially exercised**; alias/onset/noise risks covered by tests, real-room/device risks remain. |
| §18 Build plan M0–M5 | **M0/M1a/M2 complete; M1 remainder partial; M3/M4/M5 pending.** |
| §19 Future roadmap | **Not started**; guided polyphony is an early step beyond the original v1 scope. |
| §20 Assumptions and deferred items | Most assumptions still apply; polyphony was pulled forward as a deliberate exception. |

---

## 2. What exists in the repository

### 2.1 Implemented

- `detector-core`
  - DC blocker, Hann window, radix-2 FFT, power spectrum, ring buffer.
  - Log-band spectral-flux onset detector with adaptive median, RMS-rise guard
    and refractory.
  - Noise-floor tracking, peak extraction, inharmonic harmonic model.
  - Harmonic assignment with harmonic SNR, coverage, explained energy and
    early-harmonic coverage.
  - Candidate scorer, monophonic verifier, polyphonic expected-set verifier.
  - Streaming `DetectorEngine` with W1/W2 analysis, expected-note changes,
    cooldowns, arm/reset lifecycle, quiet lead-in tracker priming and the
    single-note soft fallback for masked attacks.
- `detector-cli`
  - `synth`: synthetic monophonic and chord corpora.
  - `analyze`: WAV replay with score/event JSON output.
  - `eval`: manifest evaluation with first-try accuracy, tone recall, false
    advances, octave errors, latency, chord-size breakdown and CSV/Markdown.
  - `sweep`: parameter sweeps over every numeric `DetectorConfig` field.
  - `bench` and `summary`.
  - WAV I/O and manifest parsing.
- `chart-core`
  - SMF format 0/1 PPQ parser, tempo map, running status, track metadata.
  - Monophonic melody extractor (highest note per onset cluster).
- `practice-core`
  - Wait-mode practice engine, accuracy counters, pause/resume/restart/skip.
- `app`
  - Compose library/import/practice/settings placeholders and practice UI.
  - Room songs/sessions, DataStore settings, SAF import, preview, song open/delete.
  - Microphone permission gate and debug-only fake correct/wrong input.
- `tools/`
  - Offline corpus preparation and sample rendering:
    `render_fur_elise.py`, `render_moonlight.py`,
    `render_chopin_nocturne.py`, `render_pathetique.py`,
    `render_liszt_consolation.py`,
    `render_song_corpus.py`, `make_monophonic_manifest.py`,
    `inspect_audio.py`, `inspect_window.py`.

### 2.2 Not present

- No `AudioRecord` capture or audio-route handling. The mic permission gate
  exists, but it does not start capture yet.
- No detector-to-practice audio coordinator.
- No real settings UI (placeholder only).
- No practice-session persistence wiring.
- No FileProvider, lab recorder, audio clips, ZIP export or calibration UI.
- No on-device instrumented tests; Compose UI tests run through Robolectric on
  the JVM.

Gradle modules:

```text
:detector-core
:detector-cli
:chart-core
:practice-core
:app
```

---

## 3. Requirements status

Status legend:

- **DONE** — implemented and verified in the current repository.
- **PARTIAL** — core exists, but the app-facing or end-to-end requirement is not met.
- **NOT STARTED** — no implementation.
- **N/A** — cannot be evaluated without the Android app.

### 3.1 Functional requirements

| ID | Requirement | Status | Evidence / gap |
|---|---|---|---|
| FR-1 | Import MIDI through Android SAF | **DONE** | `ActivityResultContracts.OpenDocument` + `ImportRepository`; tests. |
| FR-2 | Parse SMF format 0/1, PPQ; reject format 2/SMPTE | **DONE** | `SmfMidiParser`; format 2/SMPTE/malformed tests. |
| FR-3 | Track metadata and user track selection | **DONE** | `MidiTrackSelector`, track picker and default heuristic. |
| FR-4 | Extract monophonic melody chart | **DONE** | `MonophonicMelodyExtractor` with highest-note-per-onset behavior. |
| FR-5 | Preview chart before saving | **DONE** | Import preview with count/range/notes; tests. |
| FR-6 | Persist/list/open/delete songs | **DONE** | Room `songs`/`sessions`, `SongRepository`, library UI. |
| FR-7 | Falling-key practice screen | **DONE** | Compose keyboard, falling lane, hit line, progress and completion. |
| FR-8 | Wait mode advances only on detected note | **PARTIAL** | `WaitModePracticeEngine` + UI exist; real detection wiring is M3. |
| FR-9 | Capture mic and run guided detection | **PARTIAL** | Guided detection is implemented; capture is WAV replay only, not `AudioRecord`. |
| FR-10 | Correct detection → success feedback + advance | **PARTIAL** | UI feedback/advance works with simulated input; M3 supplies real events. |
| FR-11 | Wrong/absent → no advance + hint | **PARTIAL** | Wrong/none UI and wait mode work with simulated input; M3 supplies real events. |
| FR-12 | Track first-try accuracy and show summary | **PARTIAL** | In-app accuracy/completion UI exists; session persistence/History remains. |
| FR-13 | Pause/resume/restart/skip | **DONE** | Wait-mode engine and pause overlay actions. |
| FR-14 | Settings for speed/labels/gain/lab | **PARTIAL** | DataStore repository exists; settings UI is still a placeholder. |
| FR-15 | Hidden lab/test mode with live monitor, tests, labels, audio, export | **PARTIAL** | CLI workbench covers analysis/evaluation/sweeps; no Android lab, mic clips, manual labels or ZIP. |
| FR-16 | Tablet/phone responsive landscape layout | **PARTIAL** | Compose responsive layout exists; manual tablet/phone verification pending. |
| FR-17 | Fully offline, no `INTERNET` permission | **DONE** | Manifest has no `INTERNET`; all processing is local. |
| FR-18 | Handle permission/audio/MIDI/background failures | **PARTIAL** | Permission gate and MIDI errors exist; audio-route/background capture is M3. |
| FR-19 | Accessibility: descriptions, color+icon, haptics | **PARTIAL** | Practice UI has content descriptions/haptics; full accessibility pass is M5. |

### 3.2 Non-functional requirements

| ID | Target | Status | Evidence / gap |
|---|---|---|---|
| NFR-1 | p95 feedback ≤150 ms after attack | **PARTIAL** | Detector core p95 is 149.3 ms on the 15 s opening charts and 84 ms on synthetic monophonic; this excludes `AudioRecord`, scheduling and UI. |
| NFR-2 | ≥95% first-try quiet room, ≥90% typical, C3–C6 | **PARTIAL** | ≥95% on every in-scope sample-rendered corpus: Für Elise 98.6%, Moonlight 100%, Chopin 100%, Ode 100%, Pathétique 97.3%; no real quiet-room/mic validation. |
| NFR-3 | False-positive rate ≤2% | **PARTIAL** | 0 false advances on every current positive/negative corpus; not validated on a real room/mic. |
| NFR-4 | 60 fps practice UI | **PARTIAL** | Compose UI exists; frame rate not measured on device. |
| NFR-5 | Cold start <2 s; MIDI import <2 s | **PARTIAL** | App builds; timings not measured. |
| NFR-6 | <150 MB during practice | **N/A** | Not measured on device. |
| NFR-7 | APK <20 MB, no ML model | **DONE** | Debug APK is 12.2 MB (12,177,225 bytes); no model asset. |
| NFR-8 | Stop capture on pause/background | **NOT STARTED** | No capture lifecycle. |
| NFR-9 | minSdk 26, target/compile 36 | **DONE** | `app/build.gradle.kts`: minSdk 26, target/compile 36. |
| NFR-10 | No audio leaves device unless exported | **PARTIAL** | Core/CLI process local files only; no Android lab/export path to verify. |
| NFR-11 | No crashes on denial/route change/malformed input | **PARTIAL** | Permission denial and malformed MIDI handled; route/audio capture is M3. |

### 3.3 Acceptance criteria

| ID | Criterion | Status | Evidence / gap |
|---|---|---|---|
| AC-1 | Valid MIDI imports, chart first/last notes match | **PARTIAL** | Import test passes; manual real-device check pending. |
| AC-2 | 15-note C-major scale ≥95%, no false advances | **PARTIAL** | Real scale recordings: 15/15, 0 false advances in both recordings. Not through the Android UI/mic. |
| AC-3 | Wrong key within ±12 does not advance | **PARTIAL** | Engine tests: wrong semitone never CORRECT; synthetic corpus 0 false advances. Real-audio UI wiring is M3. |
| AC-4 | Repeated note requires a new attack | **PARTIAL** | `DetectorEngineTest` repeated-note test passes; no UI. |
| AC-5 | Feedback ≤150 ms p95 | **PARTIAL** | Core p95 149.3 ms; UI/audio path absent. |
| AC-6 | Usable on 10-inch tablet and 6-inch phone | **PARTIAL** | Responsive Compose layout exists; device manual check pending. |
| AC-7 | Lab ZIP with labeled JSON + audio, shareable | **NOT STARTED** | CLI has JSON/CSV/Markdown, but no ZIP, audio clips or Android share sheet. |
| AC-8 | No `INTERNET` permission; works in airplane mode | **DONE** | Manifest has no `INTERNET`; app is local-only. |
| AC-9 | Pause/background stops microphone; resume re-arms | **NOT STARTED** | No microphone capture. |
| AC-10 | Malformed/unsupported MIDI gives friendly error | **DONE** | Parser/import error mapping and tests. |

---

## 4. Architecture progress

### 4.1 Component map

| DESIGN component | Current state |
|---|---|
| Jetpack Compose UI | **Implemented** for library/import/practice/settings/lab placeholder |
| ViewModels / StateFlow | **Implemented** in practice/import/library |
| `PracticeEngine` (wait mode, scoring) | **Implemented** in `:practice-core`; real audio input is M3 |
| `ChartGenerator` (MIDI → chart) | **Implemented** in `:chart-core` |
| `AudioCapture` (`AudioRecord`) | **Not started** |
| `PitchDetector` / DSP | **Implemented** in `detector-core` |
| `SongRepository` / `SessionRepository` | **Implemented** in Room-backed `:app` data layer |
| `SettingsRepository` | **Implemented** with DataStore; settings UI is a placeholder |
| `LabRecorder` / export | **Partial CLI**: analyze/eval/sweep/bench; no recorder/ZIP |
| Room / DataStore / JSON files | **Implemented** for songs/sessions/settings |
| Compose keyboard/falling lane | **Implemented** |

### 4.2 Data flow actually implemented

```text
WAV file
  -> WavIo (48 kHz mono)
  -> Replay (512-sample blocks)
  -> DetectorEngine
       -> onset detector
       -> post-onset note window + pre-onset reference
       -> difference spectrum / peaks
       -> harmonic assignment over expected-note candidates
       -> monophonic or polyphonic verifier
       -> DetectionEvent
  -> CLI JSON / evaluation report / CSV
```

The app-side flow (SAF import → `chart-core` → Room → practice UI → simulated
correct/wrong input → UI feedback) is implemented. The remaining path is
`AudioRecord` → `DetectorEngine` → practice UI → session summary; that is M3.

### 4.3 Threading and lifecycle

- The detector engine is synchronous and caller-driven. `Replay` feeds blocks on
  one thread.
- The app uses coroutines/`StateFlow`, Compose lifecycle collection and ViewModels.
- There is no `AudioRecord` thread, real-time capture lifecycle, foreground-state
  handling or audio-route callback yet; that is M3.
- `setArmed`, `reset`, `setExpected` and cooldown state provide some of the
  primitives that a future practice lifecycle will use.

### 4.4 Project structure

The DESIGN's single-module structure became a multi-module workbench structure:

```text
detector-core/
  dsp/
  engine/
  note/
  onset/
  util/
detector-cli/
  AnalyzeCommand, BenchCommand, ConfigSweep, Evaluation,
  Main, Manifest, Replay, SummaryCommand, SweepCommand,
  SyntheticCorpus, WavIo
chart-core/
  Chart, ChartNote, MidiModels, SmfMidiParser,
  MidiTrackSelector, MonophonicMelodyExtractor
practice-core/
  PracticeContracts, WaitModePracticeEngine
app/
  data/ (Room, DataStore, import, library)
  ui/ (library, importflow, practice, settings, lab, navigation)
  di/ (manual AppContainer)
tools/
  corpus/render/inspection scripts
```

This keeps the detector/chart/practice domain testable on the JVM while the
Android app remains a thin capture/UI layer.

---

## 5. Detection design progress (`DESIGN.md` §9)

### 5.1 Implemented

| Design area | Implementation |
|---|---|
| Sample rate / channels | 48 kHz mono WAV replay; Android 44.1/48 kHz fallback not implemented. |
| Framing / window | Hann window; note FFT 2048 or 4096 samples; onset frame 1024 / hop 512. |
| DC / FFT / spectrum | `DcBlocker`, radix-2 `Fft`, `Spectrum.power`. |
| Noise floor | `NoiseFloorTracker` with per-bin floor and quiet-reference initialization. |
| Onset | `LogBandFlux` + adaptive median + `onsetDelta` + RMS-rise guard + refractory. |
| Pre-onset reference | Difference spectrum `max(0, P_now - P_before)`. |
| Candidate search | Expected MIDI ±12, clamped to 21–108; union for polyphonic sets; extra low probes for high monophonic notes over bass. |
| Harmonic model | Inharmonic partials `h*f0*sqrt(1+B*h^2)`, stretch-aware tolerance, 8/10 harmonics by register. |
| Assignment | Greedy peak assignment; harmonic SNR, coverage, explained energy, early-harmonic coverage. |
| Monophonic decision | Strong expected-evidence near-tie prior; octave-related accompaniment prior; wrong-note margin; ambiguity → `NONE`. |
| Polyphonic decision | Every expected tone must pass; `missingMidis` / `extraMidis`; chord-aware explained floor; register/octave guards. |
| W1/W2 confirmation | Delayed second window; NONE + clean W2 accepted; polyphonic CORRECT window trusted; monophonic strong-evidence conflict rule. |
| Cooldowns | Correct 150 ms, wrong 800 ms, partial chord 150 ms; measured from attack. |
| Configuration | `DetectorConfig` plus complete numeric `ConfigSweep`. |

### 5.2 Deliberate deviations from the original design

1. **Event-driven analysis instead of continuous 47 Hz analysis.** The engine
   runs a cheap onset detector continuously and analyzes a post-onset window
   once. This reduces CPU and preserves latency.
2. **Adaptive note window.** 2048 samples for C4 and above; 4096 for below C4
   and for polyphonic chords whose lowest note is below C4. The design's fixed
   4096/1024 frame was too slow/costly for the practice loop.
3. **Difference spectrum.** `D = max(0, P_now - P_pre)` cancels ringing and room
   hum; this is central to the current results.
4. **Peak assignment instead of pure harmonic summation.** Coverage, explained
   energy and early coverage are the alias guards.
5. **Ambiguity means `NONE`, not “close enough.”** The original margin rule could
   advance on a wrong note. The implementation requires expected evidence and
   only allows documented strong-evidence exceptions.
6. **Baseline retention.** The onset baseline is not cleared on every decision;
   clearing it made the engine miss attacks a fresh detector sees.
7. **Attack-referenced cooldowns.** Measuring from decision time blocked fast
   notes.
8. **Window lookback 0.** Starting 10 ms before the onset dragged the previous
   arpeggio note into the difference window.
9. **Polyphonic expected sets.** This is beyond the original v1 non-goal; it is
   guided chord verification, not open transcription or rhythm grading.

### 5.3 Current default tuning highlights

- `noteThresholdDb = 12 dB`
- `coverageMin = 0.50`
- `explainedMin = 0.55`
- `strongExpectedCoverageMin = 0.90`
- `strongExpectedExplainedMin = 0.05`
- `strongExpectedBonusDb = 6 dB`
- `onsetDelta = 0.7`
- `onsetMinRmsRiseDb = 0.8`
- `cooldownCorrectMs = 150`
- `cooldownWrongMs = 800`
- `cooldownPartialChordMs = 150`
- `windowLookbackMs = 0`
- `lowNoteBoundaryMidi = 60`
- `polyphonicExplainedFloor = 0.15`
- `polyphonicToneCoverageMin = 0.60`
- `polyphonicHighRegisterMidi = 72`
- `polyphonicHighToneCoverageMin = 0.50`
- `polyphonicOctaveToneCoverageMin = 0.85`
- `polyphonicOctaveEarlyCoverageMin = 0.80`
- `softCheckEnabled = true`
- `softCheckStartDelayMs = 40`
- `softCheckPeriodMs = 50`
- `softCheckConfirmations = 2`
- `softCheckCoverageMin = 0.80`
- `softCheckExplainedMin = 0.40`

The final polyphonic presence policy is:

| Case | Coverage requirement |
|---|---|
| Non-high, not octave-related | 0.60 |
| High (MIDI >= 72), not octave-related | 0.50 |
| Exactly one octave above an expected lower tone | 0.85 full-series coverage |
| Two or more octaves above an expected lower tone | 0.50 full coverage + 0.80 first-three-partial coverage |

The fallback also requires strong harmonic SNR (`T_NOTE + 6 dB`) and at least
0.02 explained energy. The octave guard runs before the normal gate so a
C4-on-C3 alias cannot pass on explained share alone.

A separate **soft fallback** handles masked single-note attacks that never
produce a normal onset. It analyzes a sliding post-onset window against the
immediately preceding reference, requires two consecutive checks with coverage
>= 0.80, explained >= 0.40 and SNR >= `T_NOTE + 6 dB`, emits only CORRECT/NONE,
and is disabled after the step is accepted. It cannot produce WRONG attribution
and is intentionally single-note only, because the difference spectrum cancels
sustained chord tones.

---

## 6. Polyphonic extension (beyond DESIGN v1)

`DESIGN.md` explicitly deferred chords. The current repository nevertheless
supports **guided polyphonic expected sets**, because the product direction
expanded after the monophonic core landed.

Implemented:

- `expectedMidis` / `labelMidis` in manifests and chart steps.
- `DetectorEngine.setExpected(IntArray)`, sorted/deduplicated/clamped.
- Candidate union over every expected note.
- `NoteVerifier.verify(IntArray, ...)` with `detectedMidis`, `missingMidis`,
  `extraMidis`.
- Chord-aware explained threshold:
  `max(0.15, explainedMin / expectedCount)`.
- Extra passing notes reported but not fatal for a complete chord.
- Polyphonic W1/W2 confirmation.
- Partial-chord cooldown using lenient expected-note evidence, so a ringing tone
  rejected by an alias guard does not trigger the 800 ms whole-chord cooldown.
- Register/octave-aware presence guards and early-harmonic coverage.
- Synthetic chord corpus and real polyphonic corpora for Für Elise, Moonlight,
  Chopin and Pathétique.

Important boundaries:

- This is **not** open polyphonic transcription.
- It does **not** grade rhythm, tempo, voicing or expression.
- It still depends on the chart telling the detector which notes to expect.
- The `DESIGN.md` v1 monophonic path is preserved for expected-set size 1.

---

## 7. Validation and accuracy evidence

### 7.1 Test suite

**168 tests, 0 failures** (66 detector-core, 18 detector-cli, 29 chart-core,
13 practice-core, 42 app), run with:

```powershell
$env:JAVA_HOME='C:\Users\asus\AppData\Local\keyvee-tools\jdk-21.0.13.1+2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat :detector-core:test :detector-cli:test :chart-core:test `
  :practice-core:test :app:testDebugUnitTest --rerun-tasks --console=plain
```

Core tests cover:

- FFT/spectrum/window/ring-buffer behavior.
- Onset detection and refractory.
- Harmonic scoring, octave/fifth/semitone alternatives, missing fundamental.
- Monophonic verifier priors and wrong-note margin.
- Polyphonic complete/partial chords, extras, octave aliases, early coverage.
- Streaming engine: clean note, wrong semitone, repeated notes, expected changes,
  disarmed behavior, chords, low-chord frame, partial-evidence cooldown.

CLI tests cover:

- Manifest read/write and validation.
- WAV I/O round-trip.
- Synthetic corpus generation.
- Replay step switching.
- Evaluation metrics and CSV/Markdown output.
- End-to-end synthetic corpus gate.

### 7.2 Accuracy results

All corpora below are either synthetic or sample-rendered MIDI with exact labels,
except the downloaded real scale recordings. They are not real-room microphone
recordings.

| Corpus | Steps | First-try correct | Tone recall | False advances | Octave errors | p95 |
|---|---:|---:|---:|---:|---:|---:|
| Synthetic monophonic | 278 (273 positive) | 273/273 (100%) | 273/273 | 0/5 | 0 | 84.0 ms |
| Synthetic chords | 15 | 15/15 (100%) | 43/43 (100%) | 0 | 0 | 126.7 ms |
| Real single notes C3–C6 | 4 | 4/4 | — | 0 | 0 | 64–128 ms |
| Real C-major scale 1 | 15 | 15/15 (100%) | 15/15 | 0 | 0 | 117.3 ms |
| Real C-major scale 2 | 15 | 15/15 (100%) | 15/15 | 0 | 0 | 117.3 ms |
| Ode to Joy, 15 s | 120 | 120/120 (100%) | 120/120 | 0 | 0 | 85.3 ms |
| Für Elise opening, melody-only | 72 | 71/72 (98.6%) | 71/72 | 0 | 0 | 149.3 ms |
| Für Elise opening, polyphonic | 72 | 71/72 (98.6%) | 80/81 (98.8%) | 0 | 0 | 149.3 ms |
| Moonlight opening, polyphonic | 46 | 46/46 (100%) | 58/58 (100%) | 0 | 0 | 149.3 ms |
| Moonlight highest-note stress | 46 | 39/46 (84.8%) | 39/46 | 0 | 0 | 149.3 ms |
| Chopin Nocturne Op. 9 No. 2 opening, polyphonic | 34 | 34/34 (100%) | 84/84 (100%) | 0 | 0 | 149.3 ms |
| Pathétique Adagio cantabile opening, polyphonic | 37 | 36/37 (97.3%) | 58/61 (95.1%) | 0 | 0 | 149.3 ms |
| Pathétique highest-note stress | 37 | 24/37 (64.9%) | 24/37 | 0 | 1 | 149.3 ms |
| Liszt Consolation No. 3 opening, polyphonic | 46 | 46/46 (100%) | 48/48 (100%) | 0 | 0 | 149.3 ms |
| Liszt Consolation No. 3 highest-note stress | 46 | 45/46 (97.8%) | 45/46 | 0 | 0 | 149.3 ms |
| Für Elise 55–70 s dense stress | 80 | 41/80 (51.2%) | 66/116 (56.9%) | 0 | 1 | 149.3 ms |

The dense Für Elise row is the earlier stress measurement for that window; it
was not re-run after the final Pathétique/onset tuning. It is shown for scope,
not as a current acceptance result.

Wilson 95% confidence intervals for the headline results:

| Corpus | Estimate | Wilson 95% CI |
|---|---:|---:|
| Chopin opening, polyphonic | 100.0% (34/34) | 89.8%–100.0% |
| Für Elise opening, polyphonic | 98.6% (71/72) | 92.5%–99.8% |
| Moonlight opening, polyphonic | 100.0% (46/46) | 92.3%–100.0% |
| Ode to Joy | 100.0% (120/120) | 96.9%–100.0% |
| Pathétique opening, polyphonic | 97.3% (36/37) | 86.2%–99.5% |
| Liszt Consolation No. 3 opening, polyphonic | 100.0% (46/46) | 92.3%–100.0% |
| Beethoven pooled (Für Elise + Moonlight + Ode + Pathétique) | 99.3% (273/275) | 97.4%–99.8% |

Interpretation:

- Every in-scope **sample-rendered** chart now meets the 95% point estimate:
  Für Elise 98.6%, Moonlight 100%, Chopin 100%, Ode 100%, Pathétique 97.3%,
  Liszt Consolation No. 3 100%.
- The Pathétique interval is still wide because the excerpt has only 37 steps.
- The pooled Beethoven point estimate is 99.3%, with a 95% lower bound of 97.4%.
- The dense 55–70 s Für Elise window is a documented stress result, not an
  acceptance gate; its note gaps are below the current refractory/cooldown
  budget.

### 7.3 What the failures are

- **False advances:** none in the current corpora. This is the strongest result
  for NFR-3/AC-3, though still not real-room proof.
- **Pathétique:** only one miss remains — a chord whose expected tones have high
  coverage but only ~0.003 explained share because other difference-spectrum
  peaks dominate. The soft fallback recovered the three masked inner voices.
- **Für Elise:** only the weak B4 over a previous chord remains; the soft path
  recovered the two masked single-note attacks.
- **Liszt Consolation No. 3:** polyphonic chart is clean; the highest-note
  stress chart misses one high F5 over the sustained accompaniment.
- **Dense Für Elise:** fast note groups below the 80 ms refractory / 150 ms
  correct-cooldown budget.
- **Highest-note stress charts:** not real melodies; they are diagnostics for
  melody-over-accompaniment behavior.

---

## 8. Build plan progress (`DESIGN.md` §18)

| Milestone | Status | Notes |
|---|---|---|
| **M0 — Skeleton** | **DONE** | Android app module, Compose theme/navigation, permission scaffold and shared contracts build successfully. |
| **M1 — MIDI import and library** | **PARTIAL** | SMF parser, track selection, melody extraction, import UI, library and Room/DataStore are implemented. Settings UI and practice-session persistence wiring remain. |
| **M2 — Practice UI with simulated input** | **DONE with simulated input** | Keyboard Canvas, falling lane, wait-mode engine, progress, pause/completion and debug correct/wrong controls exist. Real audio is M3. |
| **M3 — Audio capture and detection** | **PARTIAL — core complete** | Detector core, W1/W2, soft fallback, tracker priming, config and CLI replay are done. `AudioRecord`, permission flow, Android integration and practice-engine wiring are not. |
| **M4 — Lab mode and calibration** | **PARTIAL — CLI only** | `analyze`/`eval`/`sweep`/`bench`/`synth`/`summary` exist. No Android live monitor, guided test UI, manual labels, audio clips, ZIP export or device calibration. |
| **M5 — Polish and validation** | **NOT STARTED** | No phone layout, error handling, accessibility, performance validation, release build or acceptance run. |

The project is therefore best described as:

> **M0/M1a/M2 are implemented; M1 remainder is settings/session polish; M3's
> detector core exists but the Android `AudioRecord` integration is next; M4
> and M5 remain.**

---

## 9. Tech stack and structure status

| DESIGN choice | Current state |
|---|---|
| Kotlin 2.x | **Used**; JVM toolchain 21 |
| Jetpack Compose + Material 3 | **Used** for library/import/practice/settings/lab screens |
| Navigation Compose | **Used**; single-activity `AppNavHost` |
| ViewModel + StateFlow | **Used** in practice/import/library ViewModels |
| Kotlin Coroutines + Flow | **Used** in app/data/practice; detector core remains synchronous |
| Android `AudioRecord` | **Not started**; M3 |
| Custom Kotlin DSP | **Implemented** |
| Custom SMF parser | **Implemented** in `:chart-core` |
| Room + DataStore | **Implemented** for songs/sessions/settings |
| `kotlinx.serialization` JSON | **Used** by CLI manifests/analysis logs |
| SAF + `FileProvider` | **SAF import implemented**; FileProvider/ZIP export is M4 |
| Manual `AppContainer` | **Implemented** |
| JUnit4/Truth/MockK/Turbine/Compose UI Test | JUnit 5 + kotlin.test for JVM modules; JUnit4/Robolectric/Compose UI tests for app |
| Gradle Kotlin DSL + version catalog | **Used** (`libs.versions.toml` via root convention) |
| minSdk 26 / target 36 | **Configured** in `:app` |

The detector core has no Android dependencies, which keeps it portable and
testable. The CLI uses `kotlinx.serialization` and JUnit 5.

---

## 10. Known gaps and risks

### 10.1 Product gaps

1. **No MIDI import or chart generation.** The app cannot yet turn a MIDI file
   into a practice chart.
2. **No microphone capture.** Detection is validated on WAV files, not
   `AudioRecord` on the target tablet.
3. **No practice UI or wait-mode product loop.** The detector emits decisions;
   the falling-key experience does not exist.
4. **No persistence, library, settings or lab export.**
5. **No Android permissions, lifecycle, audio-route or background handling.**
6. **No accessibility or responsive layout.**

### 10.2 Detection gaps

1. **Masked inner voices are handled for single notes.** The soft fallback
   recovers masked single-note attacks (Pathétique, Für Elise, Moonlight, Ode).
   It is intentionally disabled for polyphonic expected sets because the
   difference spectrum cancels sustained chord tones. A future polyphonic soft
   path would need an absolute-spectrum presence check.
2. **Dense/fast passages.** The note-rate budget (80 ms refractory / 150 ms
   cooldown) cannot handle the 55–70 s Für Elise stress window.
3. **Real-room validation.** The current results are sample-rendered MIDI plus
   two downloaded real scale recordings, not quiet-room/typical-room mic tests.
4. **Human-performance alignment.** Real Für Elise/Moonlight/Chopin recordings
   are downloaded but not aligned/labelled for metrics.
5. **Threshold overfitting risk.** The polyphonic/onset thresholds were tuned on
   a small set of corpus excerpts. The 95% result is not yet a real-world
   guarantee.
6. **Polyphonic scope.** Guided chord verification exists, but it is not open
   transcription; the original DESIGN v1 deferred chords.

### 10.3 Engineering gaps

1. Debug APK builds; no release build, APK size, memory, cold-start or CPU measurements.
2. No on-device instrumented tests; app unit/Compose tests run on the JVM.
3. No CI configuration for Android/device tests (the JVM suite runs locally).
4. M0/M1/M2 code is committed (`35b17f2`); M1 remainder and M3/M4 are not
   implemented yet. The prompt/docs are uncommitted on top of it.

---

## 11. Recommended next steps

1. **Keep the M0/M1/M2 checkpoint green** (`1f0ed8e`) while finishing the next
   phase.
2. **Finish M1 remainder**: real settings UI, apply fall speed/note labels, and
   persist one practice-session row per completed run.
3. **Implement M3**: `AudioRecord`, input gain/T_NOTE from settings, detector
   session, practice coordinator, lifecycle/route handling and permission-denial
   behavior.
4. **Implement M4**: lab live monitor, guided tests, labels, audio clips,
   calibration and ZIP export/share.
5. **Run real-device validation** for correct/wrong/silent/repeated notes,
   pause/background, route changes and p95 latency.
6. **Run D6 real-room corpus validation** on the target tablet.
7. **M5 polish**: phone layout, accessibility, performance, release build,
   acceptance criteria.

---

## 12. Reproduce the current evidence

### 12.1 Tests

```powershell
$env:JAVA_HOME='C:\Users\asus\AppData\Local\keyvee-tools\jdk-21.0.13.1+2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat :detector-core:test :detector-cli:test :chart-core:test `
  :practice-core:test :app:testDebugUnitTest --rerun-tasks --console=plain
```

### 12.2 Synthetic and real corpora

```powershell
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

### 12.3 Key reports

- `reports/baseline.md`
- `reports/chords.md`
- `reports/commons_scale.md`
- `reports/commons_scale_10s.md`
- `reports/song_eval.md`
- `reports/fur_elise_poly.md`
- `reports/moonlight_poly.md`
- `reports/chopin_poly.md`
- `reports/pathetique_poly.md`
- `reports/pathetique_melody.md`
- `reports/liszt_consolation_poly.md`
- `reports/liszt_consolation_melody.md`

### 12.4 Related documents

- `DESIGN.md` — original v1 contract.
- `NOTE_DETECTION_PLAN.md` — detection implementation plan.
- `POLYPHONIC_PLAN.md` — guided polyphonic extension plan/results.
- `IMPROVEMENTS.md` — detailed fix/tuning/workaround log.
- `README.md` — user-facing build and results summary.
- `IMPLEMENTATION_PROMPT.md` — M0 prerequisites plus parallel M1/M2 subagent briefs.
- `IMPLEMENTATION_PROMPT_M1_M3_M4.md` — M1 remainder, M3 audio capture and M4 lab/export briefs.

---

## 13. Bottom line

The project has a deterministic, offline guided detector that meets the 95%
target on every in-scope sample-rendered piano excerpt, plus an Android app with
MIDI import, chart generation, Room/DataStore persistence, library, and a
practice UI running on simulated input.

The remaining product path is M1 settings/session polish, M3 `AudioRecord` and
detector integration, M4 lab/calibration/export, and M5 real-device validation.
