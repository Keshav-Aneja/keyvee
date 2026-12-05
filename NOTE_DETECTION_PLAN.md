# Note Detection Pipeline — Final Plan

**Status:** Proposed final plan for the v1 detection core  
**Date:** 2026-12-04  
**Scope:** microphone-to-decision note detection only. No practice UI, falling-key visualization, song library, MIDI importer, or app shell.  
**Source:** `DESIGN.md` (v1 design, 2026-12-04)

---

## 0. Decision summary

Build a **standalone, pure-Kotlin detection core** and a **JVM workbench/CLI** first. The app and visualization come later and consume the core through a small interface.

The detector keeps the design's central insight — the chart tells us which note to expect, so this is a **guided verification** problem, not open transcription — but hardens the parts of the design that are likely to fail on a real piano:

1. **Event-driven analysis.** Run a cheap onset detector continuously. On each onset, analyze a clean **post-onset window** once. This is lower latency and much cheaper than running a full 4096-point FFT + 25-candidate score at 47 Hz.
2. **Adaptive window size.** 2048 samples (42.7 ms) at 48 kHz for C3 and above; 4096 samples (85.3 ms) below C3. This preserves low-note accuracy without paying 85 ms of latency on most notes.
3. **Onset-referenced difference spectrum.** Score `D(f) = max(0, P_now(f) − P_before_onset(f))` instead of the absolute spectrum. A ringing previous note, sustain pedal, or steady room hum cancels out; the new attack remains.
4. **Harmonic assignment, not just harmonic summation.** Assign strong spectral peaks to a candidate note's harmonic series, then score:
   - harmonic SNR (`S`),
   - harmonic coverage,
   - **explained energy** (fraction of observed peak energy the candidate explains).
   Explained energy is what fixes the octave ambiguity that a simple "sum of magnitudes at harmonics" score cannot fix.
5. **Inharmonicity-aware frequencies and tolerances.** Piano partials follow `f_h = h·f0·sqrt(1 + B·h²)`. A fixed ±1.5 % window is too narrow at high partials (a 10th partial can be ~80 cents sharp at `B = 0.001`). Use a stretch-aware tolerance.
6. **Ambiguity means "no detection", not "correct".** The design's near-tie rule can advance the chart on a wrong note. Require strong evidence for the expected note; otherwise keep listening. This protects the ≤2 % false-advance target.
7. **No ML in v1.** The guided monophonic problem does not need it, and the design's APK/size/explainability constraints argue against it. Keep a `PitchEstimator` seam for a future model.
8. **Build the test corpus and metrics harness before Android.** A detector without a labeled corpus is untunable. The JVM workbench is the fastest place to iterate, and it uses the exact same streaming engine as Android.

**Recommended primary algorithm:** guided harmonic assignment on the onset-referenced difference spectrum.  
**Contingency:** add McLeod Pitch Method (MPM) or YIN as a second opinion only if the corpus shows octave or pitch-identity failures that assignment scoring cannot fix.

---

## 1. Scope and success criteria

### 1.1 In scope

- Audio front-end: capture abstraction, framing, DC blocking, gain, Hann window, FFT, power spectrum, noise floor.
- Onset detection: log-band spectral flux, adaptive threshold, refractory, re-arm.
- Guided note scoring: local candidate set, inharmonicity-aware harmonic model, peak extraction, harmonic assignment, coverage/explained-energy scores.
- Decision state machine: correct / wrong / no detection, cooldowns, repeated notes, arm/disarm.
- Calibration: noise floor, tuning offset, input level, note threshold.
- JVM CLI/workbench: WAV replay, synthetic signal generation, corpus evaluation, threshold sweeps, benchmarks.
- Test corpus and metrics.
- Android audio-capture contract (implementation later, when app work starts).
- Lab-log fields needed to tune the detector.

### 1.2 Out of scope for this plan

- Compose UI, falling-key lane, keyboard rendering, practice screen.
- MIDI import/chart generation (separate workstream).
- Practice engine, scoring, persistence, library, navigation.
- Lab UI. The CLI is the lab for now.
- Playback, metronome, reference tones.
- Chords, rhythm grading, polyphonic transcription.
- iOS and cloud.

### 1.3 Acceptance gates

These mirror `DESIGN.md` NFR-1..NFR-3 and AC-2..AC-5.

| Gate | Target | How measured |
|---|---|---|
| First-try correct, quiet room | ≥ 95 % for C3–C6 | Labeled corpus, one note per clip |
| First-try correct, typical room | ≥ 90 % | Labeled corpus with room noise |
| False advance (advance when wrong/silent) | ≤ 2 % | Labeled corpus + silence/noise clips |
| Wrong-note attribution, ±12 semitones | ≥ 90 % of wrong attempts named correctly | Confusion matrix |
| Repeated same note | 100 % require a new attack | Repeated-note sequence tests |
| Feedback latency | p95 ≤ 150 ms from attack to decision | Timestamped replay + device log |
| Octave errors | ≤ 1 % of accepted notes | Octave-pair tests |
| CPU | < 10 % of a mid-range tablet | On-device profile, detector only |
| Memory | < 5 MB detector; app total < 150 MB | Allocation/benchmark |
| APK/model size | No model asset; < 20 MB total | Build output |

If a gate is missed after corpus tuning, the plan defines the escalation path in §12 rather than silently relaxing the target.

---

## 2. Design review: what to keep, what to harden

`DESIGN.md` is a strong product design. The detection section is directionally right, but several details need to change before implementation. This table is the bridge between the design and this plan.

| Design choice | Risk | Plan |
|---|---|---|
| Fixed 4096-sample frame, 1024 hop, continuous analysis at ~47 Hz | 85 ms window smears the attack; full candidate scoring at 47 Hz is unnecessary CPU; at C3 the FFT bin (11.7 Hz) is wider than a semitone (7.8 Hz) | Event-driven: 1024/512 onset detector; analyze 2048 (C3+) or 4096 (< C3) only on onset |
| Harmonic score `S(n)` = weighted max magnitudes / median noise | The `max` in a wide window picks up leakage from neighboring semitones; global median noise is fragile with colored noise | Parabolic peak interpolation; local noise floor; harmonic **assignment** + explained energy |
| `tol = max(1.5 %, binWidth/(h·f0))` | At low `h` the window becomes ±1.5 semitones; at high `h` it is too narrow for inharmonicity | Base tolerance 2 %, plus stretch term `0.75·B·h²`; skip partials near Nyquist |
| 25-candidate comparison, best score wins | Octave-up is structurally favored when a lower note is played: the upper note's whole series is a subset of the lower note's series | Explained-energy term fixes octave-up; coverage fixes octave-down; candidate ranking uses both |
| Near-tie goes to expected note | Can advance on a wrong note that scores within `MARGIN_DB` of the expected | Ambiguous result = **no detection**; require strong expected evidence |
| Spectral flux on linear magnitudes, global median | Less robust to colored noise and level changes; no log-frequency weighting | SuperFlux-lite: log-band energies, max filter across ±1 band, diff over ~2 frames, adaptive median |
| Score absolute spectrum | Sustain pedal / ringing previous note can dominate | Score the **difference** from a pre-onset reference window |
| 2 consecutive frames | Adds latency; a single frame after onset is often enough if evidence is strong | Adaptive confirmation: decide on W1 when margin is strong; otherwise analyze W2 |
| Global `T_NOTE` | Device mics, pianos, and rooms vary | Per-device profile: noise floor, tuning offset, level, threshold |
| No ML | Correct for v1 | Keep; add MPM/YIN only as an optional cross-check, not a model |

### 2.1 Why not just use YIN/MPM as the primary?

YIN/MPM are good monophonic f0 estimators and solve the low-note frequency-resolution problem elegantly. They are a valid alternative, but for **this** product they add complexity without a clear win:

- The expected note is known. A guided harmonic matcher is a matched filter for the hypothesis "the expected note is sounding"; it does not need a general f0 tracker.
- Piano partials are inharmonic. Autocorrelation-based methods assume periodicity; strong inharmonicity broadens the autocorrelation peak and lowers clarity, especially in the treble.
- Wait mode often leaves the previous note ringing. A single-f0 tracker can latch onto the wrong note; the difference spectrum + assignment handles the old note directly.
- Wrong-note naming within ±12 semitones is a 25-way classification. Harmonic assignment scores all 25 candidates cheaply and explainably.
- CPU is lower: only the onset detector runs continuously; assignment runs a few times per second.

MPM remains valuable as a **diagnostic and fallback**. If corpus results show octave or pitch-identity failures, add it behind a config flag and A/B it. See §11, D7.

---

## 3. Recommended architecture

### 3.1 Pipeline

```
Android AudioRecord  or  WAV file (CLI)
        │
        ▼
  BlockSource (512 samples)
        │
        ▼
  RingBuffer (2 s, float mono)
        │
        ├──────────────────────────────┐
        ▼                              ▼
  OnsetDetector                  WindowExtractor
  (1024 FFT / 512 hop,           (on onset: start = t_on − 10 ms,
   log-band flux)                 length = 2048 or 4096)
        │                              │
        │ onset event                  ▼
        │                        Hann + FFT → power spectrum
        │                              │
        │                        ReferenceSpectrum
        │                        (window ending 20–30 ms before onset)
        │                              │
        │                              ▼
        │                        D(f) = max(0, P(f) − P_ref(f))
        │                              │
        │                              ▼
        │                        PeakExtractor
        │                              │
        │                              ▼
        │                        HarmonicAssignment
        │                        (expected ±12 semitones)
        │                              │
        │                              ▼
        └──────────────────────► GuidedVerifier
                                 (scores, gates, state machine)
                                       │
                                       ▼
                                 DetectionEvent
```

### 3.2 Module layout

The detector must compile and run on the JVM with **no Android imports**, so it can be developed and tested on a laptop. Android is only an audio-source adapter later.

```
keyvee/
  settings.gradle.kts
  detector-core/                 # pure Kotlin/JVM; no Android, no java.awt
    src/main/kotlin/com/keyvee/detector/
      dsp/
        Fft.kt                   # radix-2 complex FFT, precomputed twiddles
        Window.kt                # Hann, rectangular, attack-weighted (optional)
        Spectrum.kt              # power/magnitude, band mapping
        DcBlocker.kt
        Db.kt                    # dB helpers, cents
      onset/
        LogBandFlux.kt
        OnsetDetector.kt
      note/
        HarmonicModel.kt         # f0, inharmonic partials, tolerances
        PeakExtractor.kt
        HarmonicAssignment.kt
        CandidateScorer.kt
        NoteVerifier.kt
      engine/
        DetectorConfig.kt
        DetectorState.kt
        DetectorEngine.kt        # streaming API, state machine
        DetectionEvent.kt
      calib/
        Calibration.kt
      util/
        RingBuffer.kt
    src/test/kotlin/...          # unit + synthetic tests
  detector-cli/                  # JVM application; WAV I/O, synth, eval
    src/main/kotlin/com/keyvee/cli/
      Main.kt
      WavIo.kt
      Synth.kt
      Replay.kt
      Eval.kt
      Bench.kt
      Report.kt
  corpus/                        # local, gitignored
    manifest.json
    audio/*.wav
  docs/
    NOTE_DETECTION_PLAN.md       # this file
```

Later, when app work starts:

```
  android-audio/                 # AudioRecord adapter + lifecycle
  app/                           # Compose UI, practice engine, library
```

### 3.3 Public contract

Keep the core small and Android-free:

```kotlin
data class DetectorConfig(
    val sampleRate: Int = 48_000,
    val onsetFrame: Int = 1024,
    val onsetHop: Int = 512,
    val noteFrameHigh: Int = 2048,      // expected >= C3
    val noteFrameLow: Int = 4096,       // expected < C3
    val hop: Int = 512,
    val harmonics: Int = 8,
    val candidateRadius: Int = 12,
    val inharmonicityB: Double = 5e-4,
    val noteThresholdDb: Double = 12.0,
    val coverageMin: Double = 0.50,
    val explainedMin: Double = 0.55,
    val marginDb: Double = 4.0,
    val clarityMin: Double = 0.65,      // only if MPM is enabled
    val tuningCents: Double = 0.0,
    val inputGain: Double = 1.0,
    val rmsGateDb: Double = -50.0,
    val onsetRefractoryMs: Double = 80.0,
    val cooldownCorrectMs: Double = 150.0,
    val cooldownWrongMs: Double = 800.0
)

enum class Decision { CORRECT, WRONG, NONE }

data class NoteScore(
    val midi: Int,
    val harmonicDb: Double,
    val coverage: Double,
    val explained: Double,
    val rank: Double
)

data class DetectionEvent(
    val decision: Decision,
    val expectedMidi: Int,
    val detectedMidi: Int?,
    val scores: List<NoteScore>,        // all candidates, for lab logs
    val onsetTimeMs: Double,
    val decisionTimeMs: Double,
    val latencyMs: Double,
    val features: FrameFeatures
)

class DetectorEngine(private val config: DetectorConfig) {
    fun setExpected(midi: Int)
    fun setArmed(armed: Boolean)
    fun process(block: FloatArray, offset: Int, length: Int, tNanos: Long): List<DetectionEvent>
    fun reset()
}
```

`process` is called on the audio thread with blocks of 512 samples. It must not allocate in the steady path. It returns zero or more events; the app forwards them to the practice engine.

### 3.4 Threading and lifecycle

- **Audio thread:** reads `AudioRecord` into a preallocated `FloatArray`, applies input gain and DC blocking, writes to the ring buffer, and runs `DetectorEngine.process`.
- **Onset detector:** runs every 512 samples (10.7 ms). Its cost is one 1024-point FFT plus a band mapping; ~0.2–0.5 ms on a mid-range tablet.
- **Note analysis:** runs only when an onset fires, a few times per second. One 2048/4096 FFT + peak extraction + 25 candidate scores; ~1–3 ms. Start on the audio thread if the read buffer has 2× headroom; move to a single worker thread if measured jitter exceeds ~2 ms.
- **Events:** emitted through a `MutableSharedFlow` (app) or returned to the CLI. The detector core does not know about Compose.
- **Lifecycle:** `setArmed(false)` on pause/background; stop capture; on resume, reset the ring buffer and onset baseline, arm, and require a new onset after a 150 ms settle. No background listening.
- **Audio route change:** stop, reinitialize `AudioRecord`, flush, reset detector, show a brief message (app layer).

---

## 4. Audio front-end

### 4.1 Capture parameters

Keep the design's choices, with one change: capture **float PCM** where available to avoid 16-bit quantization at low levels.

| Parameter | Value | Notes |
|---|---|---|
| Source | `MediaRecorder.AudioSource.UNPROCESSED` if accepted, else `MIC` | UNPROCESSED avoids AGC/NS/EQ; API 24+, min SDK 26 |
| Sample rate | 48 kHz preferred, 44.1 kHz fallback | Query; detector uses actual rate |
| Channels | Mono | Downmix if stereo |
| Encoding | `ENCODING_PCM_FLOAT` if supported, else 16-bit | Float read API 23+ |
| Block size | 512 samples (10.7 ms @ 48k) | Matches onset hop |
| `AudioRecord` buffer | 2× `getMinBufferSize`, tuned | Avoid underruns; keep small for latency |
| Performance mode | `PERFORMANCE_MODE_LOW_LATENCY` (API 26+) | Best effort |
| Thread priority | `THREAD_PRIORITY_URGENT_AUDIO` | Dedicated read thread |
| Effects | No AGC, no noise suppressor, no echo canceller | They damage piano tone and level invariance |

Do **not** use `VOICE_RECOGNITION` or `CAMCORDER`; both apply processing. If `UNPROCESSED` fails to initialize, fall back to `MIC` and note it in the device profile.

### 4.2 Preprocessing

1. Convert PCM to float in `[-1, 1]`.
2. Apply input gain (1×–4×); clamp and count clipped samples.
3. DC blocker: one-pole high-pass around 15–20 Hz, not a per-frame mean subtraction. A per-frame mean removes real low-frequency energy from bass notes; a 15 Hz blocker removes DC/rumble while keeping A0 (27.5 Hz).
4. No denoising, no spectral subtraction, no compression. The detector's noise handling is statistical, not destructive.

### 4.3 Framing

| Stream | Frame | Hop | Window | Purpose |
|---|---|---|---|---|
| Onset | 1024 (21.3 ms) | 512 (10.7 ms) | Hann | Detect attacks |
| Note, C3+ | 2048 (42.7 ms) | 512 | Hann for spectrum; rectangular for MPM | Pitch/harmonic identity |
| Note, below C3 | 4096 (85.3 ms) | 1024 | Hann for spectrum; rectangular for MPM | Low-frequency support |

The note window is **not** a continuously updated frame. It is extracted on demand:

- `start = t_onset − 10 ms` (small lookback to include the attack)
- `length = noteFrameHigh` or `noteFrameLow`
- The engine waits until `start + length` is available in the ring buffer, then analyzes.

This gives a clean post-onset window with almost no pre-attack content, which is better for both pitch and harmonic scoring.

### 4.4 FFT

- Implement an iterative radix-2 complex FFT with precomputed twiddle factors and a bit-reversal table.
- Real input is placed in the real part, imaginary part zero. This is 2× the necessary work but simple and fast enough; optimize to a real-FFT split only if profiling demands it.
- Magnitude/power computed in place into preallocated arrays.
- No allocations per frame. All buffers are owned by the engine and reused.

Correctness tests: FFT vs naive DFT on small inputs; a bin-centered sine; an off-bin sine with parabolic interpolation; window sum/periodicity.

### 4.5 Noise floor and reference spectrum

Two different quantities are needed:

1. **Reference spectrum `P_ref`** — what was sounding just before the attack.
   - Extracted from the ring buffer: a window of the same length ending 20–30 ms before the onset.
   - Use the per-bin **minimum** over the two most recent pre-onset hops to avoid including the attack.
   - If the app just started and no reference exists, use the first 10 ms of the note window or a stored silence profile.

2. **Noise floor `Nf`** — the persistent background noise power.
   - A per-bin minimum-statistics tracker over ~2 s: fast fall, slow rise, with a bias correction. Alternatively, a per-band median from a quiet calibration frame.
   - Used as the denominator of the harmonic SNR, so a loud room lowers scores rather than creating false notes.
   - Do not use the global median of the current frame as the only noise estimate; a piano note has many peaks but also colored room noise. A local or tracked floor is more stable.
   - Freeze the tracker while a note is sounding (from onset through the decision/cooldown); update it only in silence or decay. Otherwise a long sustained note raises the floor and suppresses the next note.

Difference spectrum:

```
D[k] = max(0, P[k] − P_ref[k])
```

`D` is the new energy introduced by the attack. A ringing previous note, a steady fan, or a hum is subtracted; a fresh strike remains. This is the single most important robustness change for wait mode.

---

## 5. Onset detection

### 5.1 Detection function

Use a SuperFlux-lite detector. Piano has no vibrato, so the full SuperFlux machinery is not required, but log-frequency weighting and a maximum filter are cheap and help with beating/decay.

1. Compute the 1024-point Hann-windowed power spectrum.
2. Map bins to **12 log-spaced bands per octave from 110 Hz to 12 kHz** (~82 bands). Merge bands that map to the same FFT bin, or skip empty bands; do not double-count one bin across several bands. Starting at 110 Hz avoids over-resolving the low end with a 1024-point frame; piano attacks have plenty of mid/high energy. Band energy = sum of power in the band.
3. Compress: `L[b] = log10(1 + energy[b])`.
4. Max-filter across frequency: `Lmax[b] = max(L[b−1..b+1])`.
5. Difference against 2 frames ago (~21 ms): `diff[b] = max(0, L[b] − Lmax_prev[b])`.
6. Flux = `sum(diff[b])`.

The 2-frame difference (rather than 1) reduces the effect of slow decay and gives a cleaner attack peak, as in SuperFlux. The max filter suppresses narrow spectral fluctuations.

### 5.2 Peak picking and threshold

```
threshold = median(flux[last 1 s]) * 1.8 + 0.02
onset = flux[t] >= max(flux[t−2..t]) − ε
        AND flux[t] > threshold
        AND rmsDb[t] > RMS_GATE_DB
        AND (t − lastOnset) > ONSET_REFRACTORY
```

- Rolling median over ~94 frames (1 s at 10.7 ms hop). Sorting 94 floats per frame is cheap; or maintain a running median.
- `rmsDb = 20·log10(rms + 1e−9)`.
- Refractory 80 ms allows repeated notes at realistic speeds and prevents double triggers on one attack.
- Onset time = center of the frame where the flux peak occurred. The note window starts 10 ms before that.

### 5.3 Re-arm and cooldown

- On every accepted onset, update `lastOnset` and reset the flux median baseline.
- After a correct decision: advance expected note, ignore frames for 150 ms, reset baseline, require a fresh onset.
- After a wrong decision: keep expected note, ignore frames for 800 ms, reset baseline, require a fresh onset.
- Holding a key produces no new onset; the chart does not advance. This satisfies AC-4.
- A new strike of the same key produces a new flux peak even if the old note is still ringing; the difference spectrum handles the overlap.

### 5.4 Tuning knobs

| Knob | Default | Effect |
|---|---|---|
| `medianFactor` | 1.8 | Lower = more sensitive, more false onsets |
| `delta` | 0.02 | Absolute floor; tune to room noise |
| `rmsGateDb` | −50 | Reject silence/hiss |
| `onsetRefractoryMs` | 80 | Prevent double triggers; sets fastest repeated note |
| `diffFrames` | 2 | 1 = faster, 2 = cleaner |
| `bandsPerOctave` | 12 | 24 = finer but more CPU |

Evaluate onset detection separately: onset F1, timing error (p50/p95), false onsets on decay/noise, and missed soft attacks. Do not tune it only through end-to-end note accuracy.

---

## 6. Guided note scoring

This is the heart of the detector.

### 6.1 Candidate set

```
candidates = expectedMidi − 12 .. expectedMidi + 12
clamp to 21..108
dedupe
```

25 notes maximum. The expected note is always included. The radius matches the design's promise to name wrong notes within ±12 semitones. A note farther away is reported as "no detection" rather than guessed.

### 6.2 Harmonic frequencies and inharmonicity

For candidate MIDI note `n`:

```
f0 = 440 · 2^((n − 69)/12) · 2^(tuningCents/1200)
f_h = h · f0 · sqrt(1 + B · h²),  h = 1..H
```

- `tuningCents` is a per-device calibration offset (e.g., A4 = 442 Hz → +7.85 cents).
- `B` is the inharmonicity coefficient. Default `5e-4`. Typical piano values range from ~1e-5 to ~1e-2, higher in the bass and extreme treble. Expose it in the device profile; estimate it during calibration if possible.
- `H = 8` by default; use 10–12 for low notes if the partials are above the noise floor and below Nyquist.
- Skip `f_h > 0.45 · fs` (anti-alias/rolloff region).

**Tolerance around each partial:**

```
tol_h = max(0.02, 0.75 · B · h²)     // relative frequency tolerance
```

- Base 2 % covers tuning stretch, modest inharmonicity, and window/peak interpolation error.
- The `0.75·B·h²` term covers the physical stretch: at `B = 5e-4, h = 8`, ~2.4 %; at `B = 1e-3, h = 8`, ~4.8 %. A fixed 1.5 % window would miss the 8th partial on a stiff-string piano.
- Do **not** widen the window to half an FFT bin at low `h`. At C3 with a 2048 FFT, half a bin is ~9 %, which would swallow the neighboring semitone. Parabolic peak interpolation gives sub-bin accuracy; 2 % is enough.
- Verify the tolerance with a synthetic inharmonicity sweep (`B = 1e-4 .. 2e-3`) and with real piano recordings.

### 6.3 Strong peak extraction

Work on the difference spectrum `D`, not the absolute spectrum.

1. Find local maxima of `D` above the noise floor: `D[k] > Nf[k] · 10^(3/10)` (3 dB above noise) and `D[k] > D[k−1], D[k] > D[k+1]`.
2. Parabolic interpolation on the log-magnitude around each peak for frequency and amplitude.
3. Merge peaks closer than 0.5 bin (keep the stronger).
4. Keep the strongest ~40 peaks; this is enough for 8–10 harmonics plus room coloration and keeps the assignment cheap.
5. Record each peak's frequency, excess power, and a local noise estimate.

If the note is very short or the attack is soft, fewer peaks will survive; the RMS gate and score gates handle that.

### 6.4 Harmonic assignment

For each candidate `n`:

1. For each harmonic `h`, find the extracted peak whose frequency is closest to `f_h` and within `tol_h · f_h`.
2. If found: mark it assigned; record `D_h` (peak excess power) and `N_h` (local noise).
3. If not found: `D_h = 0`; `N_h` = local noise at `f_h`.
4. Weight each harmonic: `w_h = 1 / sqrt(h)`, with a taper near Nyquist and a small reliability factor for partials too close to the noise floor. Low harmonics carry more weight, which is appropriate for piano and makes the score robust to weak high partials.

### 6.5 Scores

**Harmonic SNR (dB):**

```
S(n) = 10 · log10( (Σ_h w_h · D_h + ε) / (Σ_h w_h · N_h + ε) )
```

This is the design's `T_NOTE` concept, but computed on the attack's excess energy with a local noise floor.

**Harmonic coverage:**

```
coverage(n) = Σ_h w_h · [peak assigned at h] / Σ_h w_h
```

Coverage catches octave-down and unrelated-note hypotheses: if the candidate is an octave below the played note, most of its low harmonics are absent.

**Explained energy:**

```
E_total      = Σ_{strong peaks p} D_p
E_explained  = Σ_{peaks assigned to any harmonic of n} D_p
explained(n) = E_explained / (E_total + ε)
```

This is the octave-up fix. If the played note is C3 and the candidate is C4, every C4 harmonic is present (they are C3's even harmonics), so coverage is high — but C4 explains only the even harmonics of C3. The odd harmonics (especially the strong low ones) are unexplained. `explained(C4)` is therefore much lower than `explained(C3)`. The same logic rejects a fifth or third that happens to share a few partials.

**Ranking:**

```
L(n)     = 10 · log10( (E_explained + ε) / (E_total − E_explained + ε) )
rank(n)  = L(n) + 0.25 · S(n)
bestMidi = argmax_n rank(n)
```

`L` is the primary discriminator; `S` breaks ties and provides the absolute "is there a note here" evidence. The 0.25 weight is a starting point; tune it on the corpus.

### 6.6 Decision rules

Let `exp = scores[expected]`, `best = scores[bestMidi]`.

```
CORRECT when:
    best.midi == expected
    AND exp.S >= T_NOTE
    AND exp.coverage >= C_MIN
    AND exp.explained >= E_MIN

WRONG when:
    best.midi != expected
    AND best.S >= T_NOTE
    AND best.coverage >= C_MIN
    AND best.explained >= E_MIN
    AND (best.rank − exp.rank) > MARGIN_DB

otherwise:
    NONE
```

Important change from the design: if `best` is a different note but the margin is small, return **NONE**, not CORRECT. The design's "prefer expected on a near-tie" rule can advance on a wrong note. The expected note is a prior, not evidence. A learner who plays the wrong note near the expected one should get a hint (or silence), not a false success. If corpus data shows this causes too many misses on correct notes, add an explicit expected-note bonus only when `exp.S` is very strong (e.g., `T_NOTE + 3 dB`) and document the trade-off.

### 6.7 Octave and shared-harmonic handling

The score combination handles the common cases:

| Played | Candidate | Coverage | Explained | Result |
|---|---|---|---|---|
| C3 | C3 | high | high | correct |
| C3 | C4 | high (all even partials present) | low (odd partials unexplained) | C3 wins |
| C4 | C3 | low (odd partials absent) | lower | C4 wins |
| C4 | G4 | low (most G4 partials absent) | low | C4 wins |
| C4 | C#4 | low at high partials | low | C4 wins |
| noise | any | low | low | no detection |

**Hard case:** a new note an octave above a still-ringing lower note. The new note's partials are a subset of the ringing note's, so the difference spectrum may be weak. Mitigations, in order:

1. Advise releasing the sustain pedal during early practice (design already does).
2. Use the 2048 window and a 10 ms lookback; the attack transient still adds broadband energy.
3. If the corpus shows failures, add an **attack-weighted window** (exponential decay, e.g., 30 ms time constant) for the template score. It emphasizes the first few milliseconds of the new attack and de-emphasizes the sustained old note. Re-test low-note accuracy because the effective window shortens.
4. As a last resort, use MPM on the time-domain window as a tie-breaker (see §11, D7).

Do not hide this limitation; measure it in the octave-pair and pedal tests.

### 6.8 Wrong-note attribution

- `bestMidi` is the named wrong note only when it passes all gates and beats the expected note by `MARGIN_DB`.
- If the played note is outside ±12, no candidate should pass; report NONE. The UI can show a generic "That wasn't the expected note" rather than a wrong name.
- Suppress repeated wrong hints for the same held note via the 800 ms cooldown and onset gate.
- Lab logs record the full score list so attribution failures can be diagnosed.

### 6.9 Adaptive confirmation

One 2048-sample window is 42.7 ms of audio; a single unlucky frame can mis-rank. Use adaptive confirmation to keep latency low without weakening the decision:

- Analyze window W1 (start = onset − 10 ms, length = 2048/4096).
- If the decision is CORRECT or WRONG with `rank(best) − rank(second) > CONFIDENT_MARGIN` (default 6 dB) and all gates pass, emit immediately.
- Otherwise, analyze W2 (start = onset + W/2, same length) and require the same decision, or use the average scores.
- If W1 and W2 disagree, emit NONE and keep listening.

This adds 21 ms (2048) or 43 ms (4096) only for ambiguous cases. It is a better trade-off than always requiring two full frames.

---

## 7. Decision state machine

```
DISARMED
   │ setArmed(true)
   ▼
ARMED_IDLE ── onset ──► ANALYZING_W1
   ▲                         │
   │                         ├─ confident ──► DECIDED
   │                         └─ ambiguous ──► ANALYZING_W2
   │                                              │
   │                                              ├─ agree ──► DECIDED
   │                                              └─ disagree ─► NONE
   │
   └──────── cooldown expired ◄── DECIDED
```

| State | Behavior |
|---|---|
| `DISARMED` | Ignore all audio; reset onset baseline when disarmed |
| `ARMED_IDLE` | Run onset detector; on onset, extract W1 |
| `ANALYZING_W1` | Score candidates; if confident, decide; else schedule W2 |
| `ANALYZING_W2` | Score second window; require agreement; else NONE |
| `DECIDED` | Emit event; start cooldown; advance expected note on CORRECT |
| `COOLDOWN` | Ignore onsets; reset baseline; then `ARMED_IDLE` |

Rules:

- `setExpected(midi)` updates the candidate set. It does not re-arm by itself; the practice engine calls `setArmed` when the note reaches the hit line.
- On `CORRECT`: advance expected note in the app; detector starts a 150 ms cooldown and resets the onset baseline. The old note may ring; the next onset must be fresh.
- On `WRONG`: keep expected; 800 ms cooldown; then re-arm. Do not re-report the same held wrong note.
- On `NONE`: no cooldown; the next onset is a new attempt. Do not re-analyze the same attack.
- On pause/background: `setArmed(false)`, stop capture, flush ring buffer. On resume: reset, arm, require a 150 ms settle.
- On expected-note change while the old note rings: the new note window is still onset-triggered; the difference spectrum cancels the old tail.

The state machine is pure Kotlin and fully unit-testable with synthetic event sequences.

---

## 8. Calibration

Calibration is per device + piano + room, stored as a small profile. It should take under a minute and be optional for normal practice (defaults are usable), but required for lab validation.

### 8.1 Procedure

1. **Silence (2 s):** measure RMS and per-band noise floor. Set `rmsGateDb` ~6 dB above the measured noise RMS; store the noise profile.
2. **Tuning (A4, sustained mf):** find the strongest peak near 440 Hz (or use MPM if enabled). Compute `tuningCents = 1200·log2(f_measured / 440)`. Store. If the piano is tuned to 442, this is ~+7.85 cents.
3. **Level (C4, E4, G4, C5 at p/mf/f):** check peak level. Adjust `inputGain` so the loudest note peaks around −12 dBFS with no clipping. Reject a profile with clipping.
4. **Threshold (same notes):** compute `S`, `coverage`, `explained` for the expected note. Set `T_NOTE = clamp(min(S) − 3 dB, 8, 16)`. If the minimum is below 8 dB, warn about mic placement/room noise.
5. **Save profile:** device model, Android version, sample rate, frame sizes, `tuningCents`, `inputGain`, `T_NOTE`, `B` (if estimated), date. Store locally (DataStore later; JSON in the CLI now).
6. **Re-run** if the piano is retuned, the room changes substantially, or the device/mic changes.

### 8.2 Optional inharmonicity estimate

For the expected note, after the initial peak assignment, fit `B` from the detected partials:

```
(f_h / (h·f0))² − 1 = B · h²
```

With peaks at `h = 2..6`, a least-squares fit gives `B`. Smooth across notes/registers and store a small table if the piano is strongly inharmonic. This is a D7 enhancement, not required for the baseline.

### 8.3 What not to calibrate

- Do not learn a full per-note pitch table in v1. A global `tuningCents` plus 2 % tolerance covers normal tuning stretch in C3–C6.
- Do not auto-adjust gain during practice. AGC would change the noise floor and make scores incomparable; use a fixed calibrated gain.
- Do not lower `T_NOTE` just to pass one difficult note; use the lab log to find the cause.

---

## 9. Test corpus and evaluation

A detector like this lives or dies on its corpus. Build the harness before tuning.

### 9.1 Synthetic tests (fast, deterministic)

Generate WAVs with an additive piano-like model:

- Partials `h = 1..20` at `f_h = h·f0·sqrt(1 + B·h²)`.
- Amplitudes `~1/h^0.8`, with random ±3 dB per partial.
- Attack 5 ms raised cosine; decay `exp(−t/τ_h)` with shorter τ for high partials.
- Optional: missing fundamental, weak odd partials, detune, inharmonicity sweep, noise, hum, clipping, reverb (simple comb/allpass), previous-note tail.
- Sequences: major scale, chromatic scale, black keys, repeated notes (300/600/1000 ms), octave pairs, fifths, major thirds, wrong notes, silence, noise-only, speech-like AM/FM.

Synthetic cases are for correctness and regression, not for final thresholds. They are too clean.

### 9.2 Real recordings (the source of truth)

Record with the **target tablet** and the **actual piano**, at 48 kHz mono (24-bit if possible; 16-bit acceptable). Store WAV; keep the corpus out of git if it contains personal audio.

**Conditions:**

| Factor | Values |
|---|---|
| Room | Quiet room; typical living room |
| Distance | 30 cm, 60 cm, 100 cm |
| Angle | 0°, ~30° off-axis |
| Dynamics | p, mf, f |
| Register | C2–C7 chromatic; focus C3–C6 |
| Articulation | Normal, staccato, repeated |
| Pedal | Dry, sustain pedal held |
| Noise | Silence, fan/HVAC, speech, phone ring, background music |

**Minimum useful corpus:** ~500–800 one-note clips plus ~50 sequences.

Suggested counts:

- 12 notes/octave × 5 octaves (C2–C7) × 3 dynamics × 2 takes = 360 clips.
- Chromatic black keys at mf: ~60 clips.
- Repeated notes (C4, C#4, A4; 3 intervals; 3 takes): ~27 clips.
- Octave/fifth/third pairs: ~60 clips.
- Pedal/sustained overlap: ~40 clips.
- Noise/speech/music negatives: ~40 clips.
- Sequences (scale, excerpt, repeated, octave): ~30 clips.

**Manifest schema:**

```json
{
  "version": 1,
  "device": { "model": "Pixel Tablet", "android": "16", "sampleRate": 48000 },
  "clips": [
    {
      "file": "audio/C4_mf_quiet_30cm_01.wav",
      "expectedMidi": 60,
      "playedMidi": 60,
      "onsetMs": 1200,
      "condition": "quiet",
      "distanceCm": 30,
      "dynamic": "mf",
      "articulation": "normal",
      "pedal": false,
      "label": "correct"
    }
  ]
}
```

For wrong-note clips, `playedMidi` differs from `expectedMidi`. For silence/noise, `playedMidi` is null. For sequences, use a separate manifest with a list of `{expectedMidi, onsetMs, playedMidi}`.

**Recording tips:**

- Use a count-in or a visible/audible cue, then annotate the onset in the manifest. For latency, the reference is the first energy rise in the recording; the CLI can compute it or you can tap it.
- If you have a digital piano, record its line-out simultaneously with the tablet mic. The line-out is a clean reference for note identity and onset; the tablet mic is the real input.
- Keep takes short (1.5–3 s) and leave 1 s of silence before each note. This makes onset detection and reference extraction easy.
- Name files deterministically; never re-use a filename for a different take.

### 9.3 Public datasets (sanity and stress, not final tuning)

- **MAESTRO v3** (~200 h, 44.1 kHz, ~3 ms audio–MIDI alignment): use monophonic excerpts to sanity-check onset/f0 and stress-test the scorer. Domain mismatch: close-miked professional grand, not a tablet mic in a living room.
- **MAPS** and **Saarland**: varied pianos/mics/rooms for robustness checks.
- Do not commit datasets. Add download links/scripts and respect licenses.

### 9.4 Metrics

Per clip:

- Decision: correct / wrong / none.
- Latency: decision time − annotated onset.
- Detected MIDI vs played MIDI.
- Error class: false advance, miss, wrong-name, octave, semitone, noise trigger.

Aggregate:

- First-try correct rate, with Wilson 95 % confidence interval.
- False-advance rate (correct when played ≠ expected or silence).
- Precision/recall/F1 for "a note was played" and for note identity.
- Wrong-note attribution accuracy and confusion matrix.
- Octave-error rate and semitone-error rate.
- Latency p50/p95/p99.
- Breakdown by register, dynamic, distance, room, articulation, pedal.
- Threshold sweep: ROC/PR curves for `T_NOTE`, `coverageMin`, `explainedMin`, `marginDb`; choose the knee, not the max on one clip.

### 9.5 JVM workbench / CLI

The CLI must use the **same streaming engine** as Android, not a separate offline implementation. This guarantees parity.

```
./gradlew :detector-cli:run --args="analyze --wav corpus/audio/C4_mf_quiet_30cm_01.wav --expected 60 --json out/C4.json"

./gradlew :detector-cli:run --args="eval --manifest corpus/manifest.json --out reports/baseline.md"

./gradlew :detector-cli:run --args="synth --out build/synth --cases scale,chromatic,repeats,octaves,wrong,silence"

./gradlew :detector-cli:run --args="sweep --manifest corpus/manifest.json --param noteThresholdDb --from 6 --to 20 --step 1 --out reports/sweep.md"

./gradlew :detector-cli:run --args="bench --wav corpus/audio/C4_mf_quiet_30cm_01.wav --repeat 200"
```

Commands:

- `analyze`: one clip, print every event and the full candidate score table.
- `eval`: whole manifest, Markdown/CSV report, failure list.
- `synth`: generate synthetic corpora.
- `sweep`: parameter sweep + ROC/PR data.
- `bench`: per-stage timing (onset, FFT, peaks, assignment, state machine), real-time factor, allocation probe.

### 9.6 Regression suite

- Keep ~20 short golden WAVs (synthetic + real) with expected decisions and latencies, checked in CI.
- Any threshold change must update the report and the golden expectations deliberately; do not silently accept a regression.
- Include a "no false advance on silence" test in CI and on device.

---

## 10. Performance and latency

### 10.1 Budget (event-driven, C3+)

| Stage | Typical | Worst case |
|---|---|---|
| Capture read block | 10.7 ms | 21 ms |
| Onset detection (frame + hop) | 10.7 ms | 21 ms |
| Post-onset window fill (2048) | 32.7 ms after onset detect | 43 ms |
| FFT + peaks + 25 candidates | 2–3 ms | 6 ms |
| Confirmation window (ambiguous only) | +21 ms | +21 ms |
| UI update (later) | 16 ms | 32 ms |
| **Total, confident path** | **~70–90 ms** | **~120 ms** |
| **Total, confirmed path** | **~95–115 ms** | **~145 ms** |

For below-C3 notes, the 4096 window adds ~43 ms; total ~115–160 ms. That is near the 150 ms p95 target; measure and, if needed, use 2048 for C2–C3 with a documented accuracy trade-off, or reduce the hop/read buffer.

### 10.2 CPU and memory

- Onset detector: one 1024-point FFT every 10.7 ms + band mapping; ~1–3 % of a mid-range tablet.
- Note analysis: a few 2048/4096 FFTs + peak extraction + 25 candidates per onset; <1 % average at normal practice rates.
- Total detector CPU target: <5 %; app total <10 %.
- Memory: ring buffer 2 s mono float ≈ 384 KB; FFT/spectrum/peak buffers <1 MB; detector <5 MB.
- No per-frame allocations. Preallocate every array; reuse. Avoid `List`/boxing in the hot path; use primitive arrays and a fixed candidate array. `process` should return a shared empty list (or write into a preallocated event buffer) on non-event blocks; allocate the full `scores` list only when an event is emitted (a few times per second).

### 10.3 Latency instrumentation

- Timestamp every block with `System.nanoTime()` at read; in Android, also use `AudioRecord.getTimestamp()` (API 24+) to correct for capture latency.
- Log: capture timestamp, block end, onset frame, note window start/end, decision time, UI event time.
- In the CLI, `latency = decisionTime − manifest.onsetMs`; report p50/p95.
- In lab mode (later), show a live latency readout and a histogram.

### 10.4 If latency is too high

In order:

1. Reduce the capture read block to 256 samples (5.3 ms) if the device is stable.
2. Reduce the onset hop to 256 samples (5.3 ms).
3. Use 2048 for all notes (accept lower low-note accuracy).
4. Only if necessary, use 1024 for C4+ with a shorter window; measure the accuracy loss.
5. Do not sacrifice the false-advance target for latency.

---

## 11. Build plan

Effort estimates assume one developer familiar with Kotlin; they exclude recording time and app work.

### D0 — Project skeleton (0.5–1 day)

- Gradle Kotlin DSL multi-module project: `detector-core`, `detector-cli`.
- Version catalog; Kotlin JVM; JUnit 5/kotlin.test.
- WAV I/O (16-bit PCM mono/stereo; resample/downmix if needed).
- Ring buffer, block source, config, event types.
- `./gradlew test` and a CLI that prints WAV duration/RMS.

**Exit:** project builds; CLI reads a WAV; tests run.

### D1 — FFT and spectrum (1–2 days)

- Radix-2 FFT with precomputed twiddles/bit reversal.
- Hann/rectangular windows; power/magnitude spectrum.
- Parabolic peak interpolation.
- Synthetic tone generator (sine, harmonic, inharmonic).
- Tests: FFT vs naive DFT; bin-centered/off-bin peak; window sums.

**Exit:** synthetic spectra match expectations; peak frequency error < 0.1 bin with interpolation.

### D2 — Onset detector (1–2 days)

- Log-band mapping, flux, max filter, adaptive median threshold, peak picking, refractory, RMS gate.
- Synthetic click/attack/decay/repeat tests.
- CLI `analyze` prints onset times and flux.

**Exit:** synthetic onsets within ±20 ms; no onsets on silence/steady decay; repeated notes at 300/600/1000 ms detected.

### D3 — Harmonic model and assignment (2–3 days)

- Candidate set; `f0`/`f_h`; tolerance; Nyquist filter.
- Difference spectrum + reference extraction.
- Strong peak extraction.
- Harmonic assignment; `S`, coverage, explained, `L`, rank.
- Tests: C3–C6 clean synthetic notes; octave pairs; fifths; semitones; inharmonicity sweep; noise-only; missing fundamental.

**Exit:** correct candidate ranks first on synthetic clean notes; octave/fifth/semitone tests pass; noise clips produce low scores.

### D4 — Streaming engine and state machine (2 days)

- `DetectorEngine` streaming API; ring buffer; onset scheduling; W1/W2; cooldowns; arm/disarm; expected changes.
- Synthetic end-to-end sequences: scale, wrong note, repeated note, silence, pause/resume.
- CLI replay + event JSON.

**Exit:** end-to-end synthetic loop works; correct advances, wrong does not, repeated notes require new attacks, silence never advances.

### D5 — Evaluation harness and metrics (1–2 days)

- Manifest parsing; per-clip and sequence replay; metrics; failure list; Markdown/CSV report.
- Threshold sweeps and ROC/PR output.
- Benchmark command.
- Golden regression tests.

**Exit:** a single command produces a full report on the synthetic corpus; CI green.

### D6 — Real corpus and baseline tuning (3–5 days, plus recording time)

- Record the corpus per §9.2.
- Run baseline; build a failure taxonomy: onset miss, octave, semitone, threshold, noise, ringing, clipping, tuning, other.
- Tune `T_NOTE`, coverage/explained, margin, onset parameters, gain, tuning offset.
- Re-run; record the report.

**Exit:** baseline metrics on ≥200 real clips; failure taxonomy; first-pass thresholds; known hard cases documented.

### D7 — Hardening (2–4 days, only what the corpus demands)

Candidate improvements, in priority order:

1. **Attack-weighted note window** for pedal/ringing overlap (test low-note impact).
2. **Inharmonicity `B` estimation** from assigned partials; per-register profile.
3. **Octave guard**: explicit odd-harmonic check for ±12 pairs with small margins.
4. **MPM/YIN cross-check** behind a flag; use f0 to propose/confirm a candidate, A/B against baseline.
5. **Continuous fallback** for missed soft onsets (low-rate monitor; only after silence or a new expected note, never for a held note).
6. **Adaptive frame size** refinements by register.

Each change must be evaluated on the full corpus and added only if it improves the target metric without regressing false advances.

**Exit:** meet or approach the acceptance gates; final config chosen by data, not by one clip.

### D8 — Freeze and handoff (1–2 days)

- Freeze `DetectorConfig` defaults; version the config/profile schema.
- Full regression report; known limitations.
- Android audio-capture contract and a thin `AudioRecordSource` example (no UI).
- Lab-log schema updates for the app team.
- Document the calibration procedure and the corpus manifest format.

**Exit:** detector ready to be consumed by the app; reproducibility documented.

**Total:** roughly 2–4 weeks of focused work, excluding app/UI and depending on corpus recording time.

---

## 12. Risks and mitigations

| Risk | Impact | Mitigation | Trigger / decision |
|---|---|---|---|
| Low-note semitone confusion (C2–C3) | Misses/wrong names | Adaptive 4096 window; high-harmonic assignment; focus C3–C6; best effort below | If C2–C3 accuracy < 85 %, document as best effort or add MPM |
| Piano inharmonicity | Missed high partials; octave/identity errors | Stretch-aware tolerance; `B` estimate; low-harmonic weighting | If high-register misses cluster, estimate `B` or widen tolerance |
| Sustain pedal / ringing previous note | False advance or wrong note | Difference spectrum; onset gate; 2048 window; pedal guidance; attack weighting | If pedal tests fail, ship with "release pedal" guidance and add attack weighting |
| Soft attacks missed by onset detector | No detection | Lower threshold; RMS gate; optional continuous fallback | If p-dynamic onset recall < 90 %, tune or add fallback |
| Speech/noise triggers | False advance | RMS gate; coverage/explained gates; expected prior; quiet-room guidance | If noise FPR > 2 %, raise gates or add a piano-ness check |
| Device mic AGC/coloration | Threshold drift | UNPROCESSED; fixed gain; per-device calibration | If device variation is large, per-device profiles |
| Latency > 150 ms | Frustration | Event-driven; 2048 window; 256/512 hop; worker thread | If p95 > 150 ms, reduce window/hop or accept low-note exception |
| CPU > 10 % | Battery/heat | Event-driven; preallocation; 1024 onset FFT; no full-frame 47 Hz loop | If > 10 %, profile and optimize FFT/peaks |
| Overfitting to one piano/room | Poor generalization | Diverse corpus; public datasets; held-out conditions | If quiet-room vs living-room gap > 10 %, expand corpus |
| Android fragmentation | Crashes/route issues | Audio-source abstraction; route-change handling; device profiles | Test target tablet + one phone |
| No ground truth | Untunable | Labeled corpus; MIDI-aligned public data; lab logs | Corpus is a D6 exit gate |
| Scope creep into UI/chords | Detector never ships | This plan's scope; separate workstreams | Reject changes outside §1 |
| Threshold tuning on small samples | False confidence | Wilson CIs; held-out clips; ROC/PR; multiple conditions | Do not ship on <100 clips |

### 12.1 Escalation if the gates are not met

1. **Quiet-room first-try < 90 % or false advance > 2 % after D6/D7:** inspect the failure taxonomy before changing algorithms. Most failures are onset misses, ringing, or threshold issues, not the scorer.
2. **Octave/pitch-identity failures dominate:** add MPM/YIN as a second opinion (D7.4). MPM is cheap when run only on onset windows.
3. **Still < 85 % in the target room:** consider a tiny TFLite model (CREPE-tiny or a small f0 CNN) as a future v2 path. This violates the v1 no-model constraint; do not do it silently. Document the size/latency trade-off and get a product decision.
4. **Never relax the false-advance target to hit an accuracy target.** A practice coach that says "correct" when the note was wrong is worse than one that says "try again".

---

## 13. Changes to `DESIGN.md`

This plan is implementation-ready, but it intentionally differs from the design in a few places. These are the deltas the app/practice work should know about.

| Design section | Current design | Plan | Why |
|---|---|---|---|
| §9.1 frame/hop | 4096 / 1024, ~47 Hz | Onset 1024/512; note 2048/512 (4096/1024 below C3) | Lower latency, cleaner post-onset window, less CPU |
| §9.2 per-frame processing | Every frame: FFT, flux, 25 candidates | Continuous onset only; note analysis on onset | Wait mode does not need 47 Hz scoring |
| §9.3 harmonic score | Weighted max magnitude / global median noise | Difference spectrum + peak assignment + coverage + explained energy | Ringing rejection, octave fix, colored-noise robustness |
| §9.3 tolerance | max(1.5 %, binWidth/(h·f0)) | max(2 %, 0.75·B·h²) | Inharmonicity; avoid swallowing neighboring semitones |
| §9.3 decision | Near-tie prefers expected | Near-tie = no detection; require strong expected | Protect ≤2 % false-advance target |
| §9.4 onset | Linear spectral flux, global median | Log-band SuperFlux-lite, adaptive median, max filter | More robust, cheap |
| §9.6 latency | 150 ms with 4096 window | Event-driven budget; 70–120 ms typical | Window fill is not additive delay in the same way; event-driven is cleaner |
| §9.5 calibration | `T_NOTE` override, gain | Tuning offset + level + noise + threshold profile | Pianos/devices vary; tuning offset matters |
| §12.4 lab log | Scores, onset, label | Add coverage, explained, best/expected ranks, f0 (if MPM), latency, config | Needed to tune and diagnose |
| §15 tests | Unit + manual protocol | Synthetic + real corpus + CLI metrics + golden regression | A detector needs a corpus, not just unit tests |
| §18 M3 | One milestone for audio + detection | D0–D8 detection-only plan | App/UI are separate; detection needs its own iteration loop |

The product behavior in the design (wait mode, guided detection, monophonic, no ML, no app audio) is unchanged.

---

## 14. Open questions

These do not block D0–D5 (synthetic + harness work), but they matter for D6 tuning:

1. **Target tablet model and Android version?** Determines mic, sample rate, latency, and whether `UNPROCESSED` is accepted.
2. **Piano make/model and last tuning?** Inharmonicity and tuning offset. Is A4 = 440, 442, or something else?
3. **Room noise sources?** Fan/HVAC/fridge/street. This sets the noise corpus and the realistic gate.
4. **Do you have a digital piano or MIDI keyboard?** A line-out reference makes the corpus much easier to label and validate.
5. **Can you record ~500–800 clips (1–2 hours of playing)?** This is the main dependency for real tuning.
6. **Is 150 ms p95 still the target, or is ~180 ms acceptable for the lowest notes?** The 4096 low-note window is the main latency cost.
7. **Do you want MPM in the baseline or only as a D7 contingency?** Recommendation: contingency; do not add complexity before the corpus says it is needed.
8. **Confirm the detector lives as a new `detector-core` Gradle module in this repo.** The plan assumes yes.

---

## Appendix A — Starting parameters

| Parameter | Default | Range | Tuned by |
|---|---|---|---|
| `sampleRate` | 48 000 | 44 100 / 48 000 | Device |
| `onsetFrame` / `onsetHop` | 1024 / 512 | 512–2048 / 256–512 | Onset F1/latency |
| `noteFrameHigh` | 2048 | 2048–4096 | Latency vs accuracy |
| `noteFrameLow` | 4096 | 4096–8192 | Low-note accuracy |
| `harmonics` | 8 | 6–12 | Register/corpus |
| `candidateRadius` | 12 | 12 | Product requirement |
| `inharmonicityB` | 5e-4 | 1e-5–2e-3 | Piano/calibration |
| `tolBase` | 0.02 | 0.015–0.03 | Corpus |
| `tolStretch` | 0.75·B·h² | — | Piano |
| `noteThresholdDb` (`T_NOTE`) | 12 | 8–18 | ROC/corpus |
| `coverageMin` | 0.50 | 0.35–0.70 | ROC/corpus |
| `explainedMin` | 0.55 | 0.40–0.75 | ROC/corpus |
| `marginDb` | 4 | 2–8 | ROC/corpus |
| `confidentMarginDb` | 6 | 4–10 | Latency/false-positive trade-off |
| `rmsGateDb` | −50 | −60..−40 | Noise calibration |
| `onsetRefractoryMs` | 80 | 50–150 | Repeated-note tests |
| `cooldownCorrectMs` | 150 | 100–250 | UX/latency |
| `cooldownWrongMs` | 800 | 500–1500 | UX/hint spam |
| `tuningCents` | 0 | −30..+30 | Calibration |
| `inputGain` | 1.0 | 1.0–4.0 | Level calibration |
| `clarityMin` (MPM only) | 0.65 | 0.5–0.8 | D7 A/B |

All thresholds are starting points. Choose them from the corpus ROC/PR curves, not from intuition, and keep the false-advance target as a hard constraint.

---

## Appendix B — Formulas

**Equal-tempered frequency:**

```
f0(n) = 440 · 2^((n − 69)/12) · 2^(tuningCents/1200)
```

**Inharmonic partials:**

```
f_h = h · f0 · sqrt(1 + B · h²)
```

**Relative tolerance:**

```
tol_h = max(tolBase, 0.75 · B · h²)
```

**Harmonic SNR:**

```
S(n) = 10 · log10( (Σ_h w_h · D_h + ε) / (Σ_h w_h · N_h + ε) )
```

**Coverage:**

```
coverage(n) = Σ_h w_h · [assigned_h] / Σ_h w_h
```

**Explained energy:**

```
E_total     = Σ_{strong peaks p} D_p
E_explained = Σ_{p assigned to n's harmonics} D_p
explained(n) = E_explained / (E_total + ε)
```

**Ranking:**

```
L(n)    = 10 · log10( (E_explained + ε) / (E_total − E_explained + ε) )
rank(n) = L(n) + 0.25 · S(n)
```

**Cents deviation:**

```
cents(f, fRef) = 1200 · log2(f / fRef)
```

**MPM (only if enabled):**

```
NSDF(τ) = 2·r(τ) / m(τ)
m(τ)    = Σ_{j=0}^{W−τ−1} (x[j]² + x[j+τ]²)
r(τ)    = autocorrelation via zero-padded FFT
```

Pick the first key maximum of NSDF above `k · max(NSDF)` (`k ≈ 0.9`), parabolic-interpolate, and use the peak height as clarity.

---

## Appendix C — Lab log additions

Extend the design's lab log event with the fields needed to tune the scorer:

```json
{
  "tMs": 1234,
  "expectedMidi": 61,
  "detectedMidi": 61,
  "decision": "correct",
  "latencyMs": 86,
  "onset": true,
  "onsetFlux": 0.23,
  "rmsDb": -22.4,
  "noiseFloorDb": -68.1,
  "expectedScoreDb": 18.2,
  "bestScoreDb": 18.4,
  "expectedCoverage": 0.78,
  "bestCoverage": 0.80,
  "expectedExplained": 0.82,
  "bestExplained": 0.84,
  "expectedRank": 17.1,
  "bestRank": 17.5,
  "frameSize": 2048,
  "inharmonicityB": 0.0005,
  "tuningCents": 0.0,
  "label": "correct"
}
```

If MPM is enabled, add `f0Hz`, `f0Cents`, `clarity`. Keep the full 25-candidate score table in the exported session JSON, not in every live log line.

---

## Appendix D — References

- `DESIGN.md` — Piano Coach v1 design, 2026-12-04 (internal).
- McLeod, P. & Wyvill, G. (2005). *A Smarter Way to Find Pitch.* ICMC.  
  https://www.semanticscholar.org/paper/A-Smarter-Way-to-Find-pitch-McLeod-Wyvill/0f2471680f959e8a27910444fdf069c8db4b9097
- de Cheveigné, A. & Kawahara, H. (2002). *YIN, a fundamental frequency estimator for speech and music.* JASA 111(4).  
  https://asa.scitation.org/doi/10.1121/1.1458024
- Mauch, M. & Dixon, S. (2014). *pYIN: A Fundamental Frequency Estimator Using Probabilistic Threshold Distributions.* ICASSP.  
  https://webspace.eecs.qmul.ac.uk/s.e.dixon/pub/2014/MauchDixon-PYIN-ICASSP2014.pdf
- Böck, S. & Widmer, G. (2013). *Maximum Filter Vibrato Suppression for Onset Detection.* DAFx.  
  https://www.dafx.de/paper-archive/2013/papers/09.dafx2013_submission_12.pdf
- Fletcher, H. (1964). *Normal Vibration Frequencies of a Stiff Piano String.* JASA 36(1).  
  https://howtotunepianos.com/wp-content/uploads/2019/07/Harvey_Fletcher_Inharmonicity_JASA_V36_N1_Jan_1964.pdf
- Wikipedia, *Piano acoustics* — inharmonicity and the Railsback curve.  
  https://en.wikipedia.org/wiki/Piano_acoustics
- Hawthorne, C. et al. (2019). *Enabling Factorized Piano Music Modeling and Generation with the MAESTRO Dataset.*  
  https://magenta.tensorflow.org/datasets/maestro
- Android `AudioRecord` reference.  
  https://developer.android.com/reference/android/media/AudioRecord
- Android CDD, unprocessed audio source.  
  https://source.android.com/docs/core/audio/terminology
