# Piano Coach — v1 Design Document

**Status:** Final v1 design  
**Date:** 2026-12-04  
**Platform:** Android only (tablet-first, phone-responsive)  
**Working title:** Piano Coach  
**One-liner:** A mic-only Android app that turns a MIDI file into a falling-key practice chart and listens to you play it on a real piano.

---

## 1. Summary

Piano Coach is a personal practice companion for an acoustic piano or keyboard. The user imports a MIDI file, the app converts it into a simplified monophonic “falling keys” chart, and the user practices note by note. The app listens through the device microphone, verifies the expected note using guided pitch detection, gives immediate visual and haptic feedback, and advances only when the correct note is played.

The product is deliberately small:

- **Android only** for v1.
- **Tablet-first**, with a compact phone layout.
- **Microphone only** — no MIDI adapter, no digital input.
- **Guided detection** — the chart tells the app which note to listen for.
- **Monophonic** — one note at a time; chords are deferred.
- **Wait mode** — the song waits for the learner, rather than running at a fixed tempo.
- **Offline and personal** — no accounts, cloud, social features, or licensing store.

This document is the implementation contract for v1.

---

## 2. Problem and vision

Learning piano from videos and falling-note apps is visually intuitive, but those tools assume a digital keyboard connected by MIDI. An acoustic piano has no such output. The only practical sensor is a microphone, and open-ended polyphonic transcription from a phone mic is hard, expensive, and unreliable.

Piano Coach avoids that problem by using the song chart as prior knowledge. The app never has to answer “what is the piano playing?” It only has to answer:

> “Is the note I expect — and just asked the learner to play — sounding now?”

That constrained question is solvable on-device with a small, deterministic DSP pipeline. The result is a practice tool that can hear an acoustic piano without MIDI, without a cloud service, and without a large ML model.

The vision is not a general-purpose transcription engine. It is a patient, ears-on practice coach for one learner at one piano.

---

## 3. Goals and non-goals

### 3.1 Goals

1. Import a MIDI file and turn it into a playable, monophonic falling-key chart.
2. Show the next key clearly on a piano keyboard, with a falling-note animation.
3. Listen through the device microphone and verify the expected note in real time.
4. Give immediate, encouraging feedback and wait for the learner.
5. Work reliably on an acoustic piano in a normal quiet room.
6. Run entirely on-device, offline, with no accounts or network dependency.
7. Provide a hidden lab/test mode so the builder can validate detection with the real keyboard and export labeled feedback before release.
8. Feel good on a tablet and remain usable on a phone.

### 3.2 Non-goals for v1

- Polyphonic chord detection or chord grading.
- Rhythm/tempo grading or fixed-tempo “flow mode.”
- Sheet-music notation or music-theory curriculum.
- MIDI input, USB MIDI, or Bluetooth MIDI.
- iOS.
- Cloud sync, accounts, social features, leaderboards.
- Song licensing, a built-in commercial song library, or a store.
- Free-play transcription (“what chord am I playing?”).
- Automatic fingering, hand assignment, pedal detection, or expression grading.
- Audio playback, backing tracks, or a metronome during practice.
- Teacher/student dashboards.
- Localization beyond English in v1.

These are intentionally deferred so v1 can prove the core loop.

---

## 4. Target user and usage context

**Primary user:** the owner of the app — an adult beginner or returning learner who wants to practice real songs at an acoustic piano.

**Primary device:** a 10-inch Android tablet in landscape, resting on the piano’s music stand or a nearby stand.

**Secondary device:** an Android phone in landscape, with a compact keyboard window.

**Instrument:** acoustic upright/grand piano or a keyboard with built-in speakers. No MIDI output is available or required.

**Environment:** a quiet room. The tablet’s microphone faces the piano, roughly 30–60 cm from the keys. The app should still work in a typical living room, but quiet is better.

**Session shape:** 5–15 minutes, one song, note-by-note. The learner wants to know “which key next?” and “did I get it?” without setup friction.

**Constraint that shapes everything:** there is no ground-truth MIDI stream. The microphone is the only sensor, and the chart is the only prior knowledge.

---

## 5. Requirements

### 5.1 Functional requirements

| ID | Requirement |
|---|---|
| FR-1 | Import a MIDI file through the Android Storage Access Framework. |
| FR-2 | Parse Standard MIDI Files (SMF) format 0 and 1 with PPQ timing. Reject format 2 and SMPTE timing with a clear error. |
| FR-3 | Detect tracks, show track metadata, and let the user choose the melody track. Default to a sensible automatic choice. |
| FR-4 | Extract a monophonic melody chart from the selected track: one note per onset cluster, highest note wins. |
| FR-5 | Preview the chart (note count, range, first few notes) before saving. |
| FR-6 | Persist imported songs locally and list/open/delete them from a song library. |
| FR-7 | Render a falling-key practice screen with a piano keyboard, hit line, active note, and upcoming notes. |
| FR-8 | Operate in wait mode: the chart advances only after the expected note is detected or the user explicitly skips via the pause menu. |
| FR-9 | Capture microphone audio and run guided pitch detection for the expected note. |
| FR-10 | On correct detection, show success feedback and advance to the next note. |
| FR-11 | On wrong or absent detection, do not advance; show a gentle hint and keep listening. |
| FR-12 | Track first-try accuracy and wrong attempts; show a completion summary. |
| FR-13 | Support pause, resume, restart, and skip-note from the pause menu. |
| FR-14 | Provide settings for visual fall speed, note-name labels, input gain, and lab-mode access. |
| FR-15 | Provide a hidden lab/test mode with live input monitoring, guided test runs, manual labels, audio capture, and log export. |
| FR-16 | Adapt the practice layout to tablet and phone in landscape. |
| FR-17 | Run fully offline; do not request the `INTERNET` permission. |
| FR-18 | Handle microphone permission denial, audio initialization failure, malformed MIDI files, and app backgrounding gracefully. |
| FR-19 | Provide basic accessibility: content descriptions, color-plus-icon feedback, and haptic cues. |

### 5.2 Non-functional requirements

| ID | Requirement |
|---|---|
| NFR-1 | Detection feedback should appear within 150 ms (p95) after a note attack in normal conditions. |
| NFR-2 | Target detection accuracy: ≥95% first-try correct in a quiet room, ≥90% in a typical room, for the mid-range C3–C6. |
| NFR-3 | False-positive rate (advancing when no correct note was played) should be ≤2% in normal conditions. |
| NFR-4 | Practice UI should hold 60 fps on a mid-range 2020-or-newer Android tablet. |
| NFR-5 | Cold start under 2 seconds; typical MIDI import under 2 seconds. |
| NFR-6 | Memory footprint under 150 MB during practice. |
| NFR-7 | APK size under 20 MB; no bundled ML model in v1. |
| NFR-8 | Audio capture must stop when the app is paused or backgrounded. |
| NFR-9 | Minimum SDK 26 (Android 8.0); target/compile SDK 36. |
| NFR-10 | No audio data leaves the device unless the user explicitly exports a lab log. |
| NFR-11 | No runtime crashes on permission denial, audio route changes, or malformed input. |

### 5.3 Acceptance criteria

| ID | Criterion |
|---|---|
| AC-1 | A valid MIDI file imports successfully, produces a chart, and the first/last notes match the selected track. |
| AC-2 | Playing a 15-note C-major scale in a quiet room yields ≥95% first-try correct detection and no false advances. |
| AC-3 | Playing a wrong key within ±12 semitones does not advance the chart; the expected key remains highlighted. |
| AC-4 | A repeated note requires a new attack; both attacks are detected independently. |
| AC-5 | Feedback appears within 150 ms (p95) from attack to UI change. |
| AC-6 | The practice screen is usable on a 10-inch tablet and a 6-inch phone in landscape, with no clipped controls. |
| AC-7 | Lab mode exports a ZIP containing a labeled JSON log and audio clips, shareable through the Android share sheet. |
| AC-8 | The app has no `INTERNET` permission and works in airplane mode. |
| AC-9 | Pausing or backgrounding the app stops microphone capture; resuming re-arms detection. |
| AC-10 | Malformed or unsupported MIDI files produce a friendly, specific error and do not crash. |

---

## 6. Decision log

| ID | Decision | Choice | Rationale | Source |
|---|---|---|---|---|
| D1 | Platform | Android only for v1; iOS deferred | User confirmed Android-first only. Native Android gives the best real-time audio access with the least overhead. | User |
| D2 | Device priority | Tablet-first, phone-responsive | Practice happens on a tablet; phone must still work with a compact layout. | User |
| D3 | Input | Microphone only; no MIDI adapter | User has no MIDI adapter and needs the app to work with an acoustic piano. | User |
| D4 | Detection strategy | Guided pitch verification with a local candidate search | The MIDI chart supplies the expected note. The app searches ±12 semitones around it, not all 88 keys. This is far more reliable than open transcription. | User + Engineering |
| D5 | Polyphony | Monophonic v1 | Mic-based chord detection is the hardest problem. Proving the single-note loop first de-risks the product. | User |
| D6 | Pacing | Wait mode only | The user wants the app to ask for the next key. Wait mode absorbs latency and suits a beginner. | User |
| D7 | Song source | User-imported MIDI files | No licensing, perfect note sequence, and “learn any song with a MIDI” flexibility. | User |
| D8 | Manual feedback | Hidden lab/test mode for pre-release validation only | User clarified this is for testing the full loop with the real keyboard, not a normal “Misheard?” button. | User |
| D9 | Visual metaphor | Falling keys over a piano keyboard | User preference; familiar, legible, and directly maps to the key to press. | User |
| D10 | Scope | Personal, offline, no accounts/cloud | User confirmed v1 is a personal tool. Keeps privacy and engineering simple. | User |
| D11 | Language/UI | Kotlin + Jetpack Compose | Android-only removed the main reason for Flutter. Native audio access and a smaller stack win. | Engineering |
| D12 | Detection engine | Deterministic harmonic template + onset detection; no ML model | Guided detection does not need a model. Small APK, explainable behavior, tunable with the lab mode. | Engineering |
| D13 | Audio output | No app-generated audio during practice; visual + haptic feedback | Any playback would contaminate the microphone input. Haptics keep the audio path clean. | Engineering |
| D14 | Persistence | Room + DataStore + local JSON files | Local, structured, testable, and sufficient for a personal app. | Engineering |
| D15 | MIDI support | SMF format 0/1, PPQ timing | Covers virtually all real-world MIDI files. Format 2 and SMPTE are rare and can be rejected cleanly. | Engineering |
| D16 | Lab access | Debug build or hidden developer toggle | The test harness should not clutter the learner’s normal flow. | Engineering |

---

## 7. Product experience

### 7.1 Core loop

1. The learner opens the app and imports a MIDI file.
2. The app parses the file, picks a melody track, and shows a preview.
3. The learner saves the song and opens it.
4. The app asks for microphone permission (first time only).
5. The first note falls toward the hit line.
6. When the note reaches the line, the app starts listening for that specific pitch.
7. The learner presses the key on the real piano.
8. If the expected note is detected, the key flashes green, a light haptic fires, and the chart advances.
9. If a different note is detected, the app shows “Heard D4 — expected C#4” and keeps waiting.
10. If nothing is detected, the app waits, then shows a gentle “Play C#4” hint.
11. The loop repeats until the song is complete.
12. The completion screen shows first-try accuracy, wrong attempts, and a replay button.

### 7.2 Screens

| Screen | Purpose |
|---|---|
| Library | List imported songs; import a new MIDI; open or delete a song. |
| Import | Pick a file, parse it, choose a track, preview, and save. |
| Practice | The falling-key experience. Locked to landscape. |
| Pause overlay | Resume, restart, skip note, settings, quit. |
| Completion | Summary and replay. |
| Settings | Fall speed, note labels, input gain, lab-mode access, about. |
| Lab / Test | Live input monitor, guided test runs, manual labels, audio capture, export. Hidden from normal use. |

### 7.3 Practice screen layout

```
┌──────────────────────────────────────────────────────────────┐
│  ✕   Moonlight Sonata — melody               Note 12 / 84    │
│                                                              │
│                          ▄▄▄  upcoming                       │
│                          ███                                 │
│                          ███                                 │
│                          ███  active, falling               │
│  ────────────────────────●────────────────────────────────  │  hit line
│  ┃  ┃ ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃   │
│  ┃  ┃ ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃  ┃   │
│  C#4  ·  first-try 92%  ·  listening…                        │
└──────────────────────────────────────────────────────────────┘
```

**Elements:**

- **Top bar:** close, song title, note progress, pause.
- **Falling lane:** the active note plus the next few notes, vertically spaced. Notes align horizontally with their piano keys.
- **Hit line:** a subtle horizontal line just above the keyboard.
- **Keyboard window:** a scrollable range of keys. The expected key is highlighted. The active falling note lands on it.
- **Status strip:** expected note name, first-try accuracy, listening state.
- **Pause overlay:** resume, restart, skip note, settings, quit.

### 7.4 Responsive behavior

| Layout | Keyboard window | Behavior |
|---|---|---|
| Tablet (≥ 840 dp width) | ~4 octaves | Larger keys, larger note bars, more upcoming notes visible. |
| Phone (compact width) | ~2 octaves | Compact top bar, smaller keys and note bars; window auto-scrolls to the active note. |
| Orientation | Landscape | Practice is locked to landscape. Library/import/settings may rotate. |

A full 88-key view is deliberately not used on phones. The window keeps the active key legible; the user already said small keys are acceptable, but a focused window is even easier to read. A “full keyboard” toggle can be added later if desired.

### 7.5 Feedback rules

| Event | Visual | Haptic | Audio | Chart |
|---|---|---|---|---|
| Correct note | Key flashes green, check/ripple, note bar fades | Light tick | None | Advance after ~150 ms |
| Wrong note detected | Expected key pulses amber; “Heard D4 — expected C#4” for ~1.5 s | Double tick | None | Stay |
| No detection after 2 s | “Play C#4” hint; expected key pulses | None | None | Stay |
| Repeated same note | Re-arm indicator; no advance until a new attack | None | None | Stay |
| Song complete | Summary screen with accuracy | Success pattern | None | Complete |

**No app-generated audio during practice.** Music playback, metronome clicks, and guide tones would be picked up by the microphone and corrupt detection. Feedback is visual and haptic. If the learner wants a reference tone, they can use headphones and a future “hear note” feature; v1 stays silent.

### 7.6 Wait-mode behavior

1. The next active note starts one slot above the hit line.
2. The lane scrolls down over ~450 ms. Listening is disabled while the note is falling.
3. When the note reaches the hit line, listening is enabled.
4. On correct detection: the note fades, the chart waits ~150 ms, then the next note falls.
5. On wrong detection: the chart stays on the same note; the hint appears; listening continues.
6. On pause: capture stops; the note stays parked.
7. On resume: capture restarts, the detector re-arms, and listening resumes.
8. On the last note: the completion screen appears.

This is a note-sequence trainer, not a rhythm game. It teaches **which key** and **did I play it**, not **did I play it on time**. That is the correct v1 trade-off.

---

## 8. System architecture

### 8.1 Component diagram

```
┌─────────────────────────────────────────────────────────────┐
│                    Jetpack Compose UI                       │
│  Library · Import · Practice · Settings · Lab               │
└───────────────────────────┬─────────────────────────────────┘
                            │ StateFlow / UI events
┌───────────────────────────▼─────────────────────────────────┐
│                        ViewModels                           │
│  LibraryVM · ImportVM · PracticeVM · SettingsVM · LabVM     │
└───────────────────────────┬─────────────────────────────────┘
                            │
┌───────────────────────────▼─────────────────────────────────┐
│                    Domain / Engines                         │
│  PracticeEngine (wait-mode state machine, scoring)          │
│  ChartGenerator (MIDI → monophonic chart)                   │
└───────────────┬──────────────────────────────┬──────────────┘
                │                              │
┌───────────────▼──────────────┐  ┌────────────▼─────────────┐
│ AudioCapture (AudioRecord)   │  │ Repositories             │
│ Ring buffer → frames         │  │ Songs · Sessions · Settings│
└───────────────┬──────────────┘  └────────────┬─────────────┘
                │ PCM                           │
┌───────────────▼──────────────┐  ┌────────────▼─────────────┐
│ DSP / Detector               │  │ Room · DataStore · JSON  │
│ FFT · onset · harmonic score │  └──────────────────────────┘
└──────────────────────────────┘
```

### 8.2 Responsibilities

| Component | Responsibility |
|---|---|
| `AudioCapture` | Owns `AudioRecord`, reads PCM, converts to float frames, manages start/stop and errors. |
| `PitchDetector` | Computes FFT, noise floor, spectral flux, and harmonic scores for local candidates around the expected note. |
| `PracticeEngine` | Wait-mode state machine: active note, listening window, correct/wrong decisions, accuracy, advance/complete. |
| `ChartGenerator` | Parses MIDI, selects the melody track, extracts a monophonic note sequence, produces a chart. |
| `SongRepository` | Stores and retrieves songs and charts. |
| `SettingsRepository` | Stores visual speed, input gain, note labels, threshold overrides, lab flag. |
| `LabRecorder` | Records labeled test sessions and audio clips; exports a ZIP. |
| Compose UI | Renders state, collects user actions, animates the falling lane and keyboard. |

### 8.3 Data flow

1. The import screen receives a `content://` URI from the file picker.
2. `ChartGenerator` copies the file, parses it, extracts the selected track, and returns a `Chart`.
3. The chart is persisted with the song metadata.
4. The practice screen loads the chart and starts `PracticeEngine`.
5. `PracticeEngine` tells `AudioCapture`/`PitchDetector` the current expected MIDI note.
6. Audio frames flow from `AudioCapture` to `PitchDetector`.
7. `PitchDetector` emits `AnalysisResult(expectedScoreDb, bestMidi, bestScoreDb, onset, rmsDb)` at ~47 Hz.
8. `PracticeEngine` applies the wait-mode rules and emits `PracticeUiState`.
9. Compose renders the active note, feedback, and keyboard; animations are driven by state and frame time.
10. On completion, `SessionRepository` saves the summary.

### 8.4 Threading and lifecycle

- **UI:** main thread, Compose.
- **Audio capture:** a dedicated `Thread` reading `AudioRecord`; not a coroutine, to avoid scheduler jitter.
- **Analysis:** the same audio thread performs framing, FFT, and scoring. The workload is small and keeps latency predictable.
- **Persistence/import/export:** `Dispatchers.IO`.
- **Events:** `MutableStateFlow`/`MutableSharedFlow`; UI collects with `repeatOnLifecycle`.
- **Lifecycle:** start capture when the practice screen is resumed and permission is granted; stop on pause/background. On resume, reset the onset detector and re-arm for 150 ms.
- **No foreground service** in v1. Practice is a foreground, screen-on experience.
- **Orientation:** lock to landscape while in practice; restore on exit.

---

## 9. Audio and detection design

### 9.1 Capture parameters

| Parameter | Value | Notes |
|---|---|---|
| Audio source | `UNPROCESSED` if supported, else `MIC` | Avoid AGC/noise suppression that damages piano tone. |
| Sample rate | 48 kHz preferred, 44.1 kHz fallback | Query device support. |
| Channels | Mono | Sufficient and cheaper. |
| Encoding | PCM 16-bit | Convert to float in the app. |
| Frame size | 4096 samples (~85 ms at 48 kHz) | Good balance for mid-range harmonics; wait mode tolerates latency. |
| Hop size | 1024 samples (~21 ms) | ~47 analyses per second. |
| Window | Hann | Reduces spectral leakage. |
| Buffer | 2× `AudioRecord.getMinBufferSize` | Avoid underruns; tune on device. |
| Performance mode | `PERFORMANCE_MODE_LOW_LATENCY` (API 26+) | Best effort; not all devices honor it. |

**No audio playback during practice.** The app only records. This avoids feedback and keeps the input clean.

### 9.2 Frame processing

For each frame:

1. Convert PCM-16 to float in `[-1, 1]`.
2. Remove DC offset (subtract the frame mean).
3. Apply a Hann window.
4. Run a radix-2 FFT (4096 points).
5. Compute the magnitude spectrum.
6. Estimate the noise floor as the median magnitude of the spectrum (excluding DC and very low bins).
7. Compute spectral flux against the previous frame for onset detection.
8. Compute harmonic scores for the local candidate set.
9. Emit an `AnalysisResult`.

### 9.3 Guided local candidate scoring

Because the chart tells the app the expected note, the detector never searches all 88 keys. It evaluates a local candidate set:

```
candidates = expectedMidi - 12 .. expectedMidi + 12   // 25 notes, clamped to 21..108
```

This directly uses the insight that a wrong key is usually near the correct one. The expected note is compared against its neighbors, including the octaves.

For each candidate MIDI note `n`:

```
f0(n) = 440 * 2^((n - 69) / 12)
```

For harmonics `h = 1..H` (H = 8, or fewer near Nyquist):

```
M_h = max magnitude of the spectrum in
      [h * f0 * (1 - tol), h * f0 * (1 + tol)]

tol = max(0.015, binWidthHz / (h * f0))
```

The `max(..., binWidth)` ensures the search window is at least one FFT bin wide at low frequencies. For low notes, the higher harmonics carry the identifying information.

Weighted harmonic level:

```
H(n) = Σ w_h * M_h        with w_h = 1 / sqrt(h)
S(n) = 20 * log10( (H(n) / Σ w_h) / (noiseFloor + ε) )
```

`S(n)` is a harmonic-to-noise score in dB. It is gain-invariant because both the harmonic magnitudes and the noise floor scale with input gain.

Decision inputs:

- `bestMidi = argmax_n S(n)`
- `expectedScore = S(expectedMidi)`
- `bestScore = S(bestMidi)`
- `margin = bestScore - expectedScore`

**Correct** if:

```
onset == true
AND expectedScore >= T_NOTE
AND (bestMidi == expectedMidi OR margin <= MARGIN_DB)
```

**Wrong note** if:

```
onset == true
AND bestScore >= T_NOTE
AND bestMidi != expectedMidi
AND margin > MARGIN_DB
```

Otherwise: no detection.

Starting constants (tuned in lab mode):

| Constant | Default | Meaning |
|---|---|---|
| `T_NOTE` | 12 dB | Minimum harmonic-to-noise score to consider a note present. |
| `MARGIN_DB` | 2 dB | Tolerance for preferring the expected note over a near-tie. |
| `H` | 8 | Maximum harmonics considered. |
| `tol` | 1.5% or one bin | Harmonic search tolerance. |
| `CANDIDATE_RADIUS` | 12 semitones | Local search radius around the expected note. |

**Octave confusion:** an octave-higher note shares the expected note’s even harmonics. The `1/sqrt(h)` weighting, the fundamental/odd harmonics, and the candidate comparison all help the correct octave win. The lab mode should explicitly test octave pairs (C3 vs C4, A3 vs A4).

### 9.4 Onset detection and re-arm

Wait mode means the expected note may be played at any time. The app listens continuously while the note is parked, but it must distinguish a new attack from the previous note still ringing.

**Spectral flux:**

```
flux_t = Σ max(0, M_t(f) - M_{t-1}(f)) / (Σ M_t(f) + ε)
```

A rolling median over ~1 s provides an adaptive threshold:

```
onset = flux_t > (medianFlux * 1.8 + 0.02)
        AND rmsDb > -50 dBFS
```

A note decision is accepted only when `onset` is true (or occurred within the last ~120 ms) and the harmonic score condition holds for 2 consecutive frames. This debounces noise and pick noise.

**Re-arm after a correct note:**

- Ignore frames for 150 ms.
- Reset the flux baseline and the previous spectrum.
- Require a fresh onset before accepting the next note.

This is essential for repeated notes: holding the same key does not count as a new note; the learner must release and strike again.

### 9.5 Thresholds and calibration

- Default thresholds are starting points, not universal truths. Device microphones and pianos vary.
- The app estimates the noise floor per frame and adapts to room noise.
- Settings exposes an input gain (1×–4×) for quiet devices. Gain is applied before analysis; it does not change the relative score but improves the effective SNR.
- Lab mode provides a “Mic check” and a guided calibration run. It can persist a per-device `T_NOTE` override.
- A 2-second silence measurement at the start of lab mode records the room’s noise floor. Normal practice does not require a calibration step.

### 9.6 Latency budget

| Stage | Typical | Worst case |
|---|---|---|
| AudioRecord buffer + read | 20–40 ms | 60 ms |
| Frame accumulation | 85 ms | 85 ms |
| Hop delay | 21 ms | 21 ms |
| FFT + scoring | 2–5 ms | 10 ms |
| UI update | 16 ms | 32 ms |
| **Total** | **~120–150 ms** | **~210 ms** |

Wait mode tolerates this. If real-device testing shows unacceptable lag, reduce the frame to 2048 samples and the hop to 512 samples; the trade-off is lower frequency resolution at the low end.

### 9.7 Edge cases and failure modes

| Case | Behavior |
|---|---|
| Repeated same pitch | Re-arm; require a new onset. Holding the key does not advance. |
| Sustain pedal held | Previous notes ring. Onset detection and the 150 ms re-arm reduce false advances. UI tip suggests releasing the pedal during early practice. |
| Wrong key within ±12 semitones | Expected score is low, neighbor score is high. Show “Heard X — expected Y”; do not advance. |
| Wrong key farther away | Best candidate may be weak or outside the local set. Treat as “no detection”; show the expected note hint. |
| Octave error | Candidate comparison should prefer the correct octave; lab tests verify. |
| Ambient noise / speech | Noise floor rises; scores fall. Do not advance on noise alone. |
| Pick/mechanical noise | Broadband transient; harmonic template rejects it. |
| Low notes (below C3) | Fewer reliable harmonics and weaker fundamentals; best effort. Acceptance focuses on C3–C6. |
| High notes (above C6) | Few harmonics; still guided, but less robust. Best effort. |
| Mic muted/blocked | RMS stays low; after 10 s show a troubleshooting tip. |
| Audio route change | Stop and restart capture; show a brief “Microphone changed” message. |
| App backgrounded | Pause and stop capture; resume re-arms. |

---

## 10. MIDI import and chart generation

### 10.1 Parser scope

Implement a small, tested Standard MIDI File parser in Kotlin. No `javax.sound.midi` (not available on Android) and no heavy dependency.

Supported:

- SMF format 0 and format 1.
- PPQ (ticks per quarter note) timing.
- Track chunks (`MTrk`).
- Variable-length delta times.
- Running status.
- Note-on (0x90) and note-off (0x80); note-on with velocity 0 counts as note-off.
- Tempo meta events (0x51) to build a milliseconds timeline.
- Track name (0x03), time signature (0x58), end-of-track (0x2F).
- SysEx and unknown meta events are skipped safely.

Rejected with a clear error:

- SMF format 2.
- SMPTE time division.
- Truncated or malformed chunks.

### 10.2 Track selection

For each track, compute:

- Track index, name (if present), channel(s).
- Note count.
- Min, max, and average MIDI pitch.
- Whether it is a percussion track (channel 10 / index 9); exclude by default.

Default melody track heuristic, in order:

1. Track name contains “melody”, “lead”, “vocal”, “right hand”, or “theme”.
2. Highest average pitch among tracks with at least 10 notes.
3. Track with the most notes.

The import screen shows all non-percussion tracks with their metadata and lets the user override the choice. The preview shows the first 8 note names and the total count.

### 10.3 Melody extraction

Within the selected track:

1. Group note-on events by onset tick, with a small tolerance (1 tick or ~10 ms).
2. Keep the highest pitch in each group. This turns chords into a single melody note.
3. Drop notes with velocity 0 or duration < 40 ms.
4. Clamp to MIDI 21–108 (A0–C8); drop out-of-range notes.
5. Sort by onset.
6. Remove exact duplicates at the same onset.
7. Convert ticks to milliseconds using the tempo map, for metadata and future timing features.

The result is a `Chart` with one note per step. Simultaneous notes become the top note; the learner plays a melody, not the full arrangement.

### 10.4 Chart schema

```json
{
  "version": 1,
  "songId": "b4e2c1a0-...",
  "title": "Moonlight Sonata — melody",
  "sourceFile": "moonlight.mid",
  "trackIndex": 1,
  "trackName": "Melody",
  "createdAt": "2026-12-04T10:00:00Z",
  "notes": [
    { "i": 0, "midi": 61, "name": "C#4", "startMs": 0, "durMs": 480, "vel": 80 },
    { "i": 1, "midi": 64, "name": "E4",  "startMs": 480, "durMs": 480, "vel": 78 }
  ]
}
```

`startMs` and `durMs` are retained for display and future timing modes. Wait mode uses only the order and the note identity.

### 10.5 Import UX

1. Library → “Import MIDI.”
2. `ActivityResultContracts.OpenDocument` with MIDI MIME types and a `*/*` fallback; validate the `.mid`/`.midi` extension.
3. Copy the file into app-private storage.
4. Parse on `Dispatchers.IO`; show a progress indicator.
5. Track picker with metadata and a default selection.
6. Preview: note count, pitch range, first few notes, estimated practice length.
7. Save → library.

### 10.6 Error handling

| Error | Message |
|---|---|
| Not a MIDI file | “That file doesn’t look like a MIDI file. Choose a .mid or .midi file.” |
| Format 2 | “This MIDI uses format 2, which isn’t supported. Export it as format 0 or 1.” |
| SMPTE timing | “This MIDI uses SMPTE timing, which isn’t supported yet.” |
| No notes in track | “That track has no playable notes. Choose another track.” |
| Corrupt file | “We couldn’t read this MIDI file. It may be damaged.” |
| Too many notes | Warn but allow: “This song has 1,240 notes. Practice may be long.” |

---

## 11. Data and persistence

### 11.1 Room entities

```kotlin
@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey val id: String,
    val title: String,
    val fileName: String,
    val trackName: String?,
    val importedAt: Long,
    val noteCount: Int,
    val minMidi: Int,
    val maxMidi: Int,
    val chartJson: String
)

@Entity(tableName = "practice_sessions")
data class PracticeSessionEntity(
    @PrimaryKey val id: String,
    val songId: String,
    val startedAt: Long,
    val completedAt: Long?,
    val totalNotes: Int,
    val firstTryCorrect: Int,
    val wrongAttempts: Int
)
```

Charts are stored as JSON in the song row. A few thousand notes is well under a megabyte; this keeps the schema simple.

### 11.2 DataStore settings

- `input_gain` (Float, 1.0–4.0)
- `fall_speed_ms` (Int, default 450)
- `show_note_names` (Boolean, default true)
- `note_threshold_db` (Float, default 12.0)
- `lab_mode_enabled` (Boolean, default false)
- `last_song_id` (String?)

### 11.3 Files

- `files/songs/<songId>.mid` — original MIDI copy, kept for re-import/track changes.
- `cache/lab/<sessionId>/` — lab audio clips and logs; deletable.
- Exports are written to `cache/exports/` and shared through `FileProvider`.

### 11.4 Privacy

- The app has no `INTERNET` permission.
- Microphone audio is processed in memory and discarded during normal practice.
- Lab mode records audio only when the user explicitly enables it.
- Lab logs are stored locally and leave the device only when the user taps “Share.”
- A “Clear lab data” action deletes all lab clips and logs.

---

## 12. Lab / test mode

### 12.1 Purpose

Per the user’s clarification, manual feedback is **not** a normal in-practice “Misheard?” button. It is a pre-release validation tool: a minimal interface to test the full loop with the actual keyboard and export labeled feedback.

The lab mode exists to answer:

- Does the microphone hear this piano well enough?
- Which notes/chords/registers fail?
- Are false positives or false negatives more common?
- What threshold and gain settings work on this device?
- Is the latency acceptable?

### 12.2 Access

- Visible in debug builds.
- In release builds, hidden behind Settings → About → tap version 7 times, or a developer long-press.
- Clearly labeled “Lab / Test — not part of normal practice.”

### 12.3 Lab screen

**A. Live monitor**

- Input level (dBFS), noise floor, current best candidate, expected score, best score, onset indicator.
- A rolling log of the last 20 analyses.
- Start/stop monitoring.

**B. Guided test**

- Choose a test sequence: C-major scale, chromatic scale, black keys, repeated notes, octave pairs, or the first 20 notes of a song.
- The screen shows the expected note and waits, using the same `PracticeEngine` and detector as normal practice.
- After each judgment, show the detector’s result and allow the tester to label it:
  - `correct`
  - `false_positive` (app advanced but the note was not played correctly)
  - `false_negative` (app failed to detect a correct note)
  - `wrong_note` (app identified the wrong note)
  - `unsure`
- A “Record audio” toggle stores a short WAV clip around each event (e.g., 1.5 s).

**C. Calibration**

- “Measure noise floor” (2 s of silence).
- “Play C4 / E4 / G4 / C5” checks.
- Displays harmonic scores and suggests a `T_NOTE` value.
- Saves the override to DataStore.

**D. Export**

- Writes a ZIP:
  - `session.json` — device info, settings, expected/detected events, labels, scores, onsets, timestamps.
  - `audio/0001.wav`, `audio/0002.wav`, … — optional clips.
- Shares through `FileProvider` + `ACTION_SEND`.
- “Clear lab data” deletes the session.

### 12.4 Lab log schema

```json
{
  "version": 1,
  "sessionId": "lab-2026-12-04-001",
  "createdAt": "2026-12-04T10:30:00Z",
  "device": {
    "model": "Pixel Tablet",
    "android": "16",
    "sampleRate": 48000,
    "frameSize": 4096,
    "hopSize": 1024,
    "audioSource": "UNPROCESSED"
  },
  "settings": {
    "inputGain": 1.0,
    "noteThresholdDb": 12.0,
    "candidateRadius": 12
  },
  "events": [
    {
      "tMs": 1234,
      "expectedMidi": 61,
      "detectedMidi": 61,
      "expectedScoreDb": 18.2,
      "bestScoreDb": 18.2,
      "onset": true,
      "label": "correct"
    }
  ],
  "audio": ["audio/0001.wav"]
}
```

### 12.5 What lab mode is not

- It is not a user-facing correction feature.
- It does not train a neural model in v1.
- It does not upload anything automatically.
- It does not replace the normal practice UI; it validates the engine behind it.

---

## 13. Tech stack

### 13.1 Stack table

| Layer | Choice | Why |
|---|---|---|
| Language | Kotlin 2.x | First-class Android, coroutines, concise. |
| UI | Jetpack Compose + Material 3 | Fast custom Canvas UI for keyboard/falling notes; responsive layouts. |
| Navigation | Navigation Compose | Simple single-activity navigation. |
| State | ViewModel + `StateFlow` | Predictable unidirectional data flow. |
| Async | Kotlin Coroutines + Flow | IO, import, export, lifecycle-aware collection. |
| Audio input | Android `AudioRecord` | Low-level PCM access, low-latency mode, no extra dependency. |
| DSP | Custom Kotlin: Hann window, radix-2 FFT, median noise floor, spectral flux, harmonic scoring | Small, explainable, tunable, no ML model, no native library. |
| MIDI | Custom SMF parser (format 0/1, PPQ) | Avoids unavailable `javax.sound.midi`; full control over track selection. |
| Persistence | Room + DataStore Preferences | Structured songs/sessions; simple settings. |
| Serialization | `kotlinx.serialization` JSON | Chart and lab-log schemas. |
| File access | Storage Access Framework + `FileProvider` | No broad storage permissions; safe export. |
| DI | Manual `AppContainer` | Small app; avoids Hilt setup overhead. |
| Testing | JUnit4, Truth, MockK, Turbine, Compose UI Test | Unit, flow, and UI coverage. |
| Logging | Android `Log` / Timber (debug) | Minimal. |
| Build | Gradle Kotlin DSL + version catalog | Standard, reproducible. |
| Min SDK | 26 (Android 8.0) | Low-latency `AudioRecord` performance mode; broad device coverage. |
| Target/compile SDK | 36 | Current platform behavior. |

### 13.2 Why native Kotlin instead of Flutter?

Flutter was discussed while iOS was still in scope. With v1 now **Android-only**, the cross-platform benefit disappears. Native Kotlin:

- Avoids a platform channel for real-time microphone capture.
- Gives direct access to `AudioRecord`, audio routing, and low-latency modes.
- Keeps the APK and dependency surface smaller.
- Makes DSP profiling and lifecycle handling simpler.

If iOS is added later, the DSP/domain logic can be ported to Swift or a shared KMP module; the product decisions and chart format carry over.

### 13.3 Why no ML model?

The chart supplies the expected note. A deterministic harmonic template is enough for monophonic, guided detection. It is:

- Small (no model asset).
- Explainable (scores and thresholds visible in lab mode).
- Tunable on the actual piano.
- Fast enough for on-device real-time use.

A model can be added later for chords, open transcription, or difficult acoustic environments.

### 13.4 Permissions

| Permission | Why |
|---|---|
| `RECORD_AUDIO` | Microphone capture. Runtime permission requested at practice start. |
| `VIBRATE` (optional) | Only if custom haptic patterns are used; Compose’s default haptics do not require it. |

No `INTERNET`, no `READ_EXTERNAL_STORAGE`, no `WRITE_EXTERNAL_STORAGE`. File access uses SAF.

### 13.5 Dependencies (initial)

- `androidx.core:core-ktx`
- `androidx.lifecycle:lifecycle-runtime-ktx`, `lifecycle-viewmodel-compose`
- `androidx.activity:activity-compose`
- Compose BOM, `ui`, `ui-graphics`, `ui-tooling-preview`, `material3`
- `androidx.navigation:navigation-compose`
- `androidx.room:room-runtime`, `room-ktx`, KSP compiler
- `androidx.datastore:datastore-preferences`
- `org.jetbrains.kotlinx:kotlinx-serialization-json`
- `org.jetbrains.kotlinx:kotlinx-coroutines-android`
- Test: `junit`, `truth`, `mockk`, `turbine`, `androidx.compose.ui:ui-test-junit4`, `androidx.test.ext:junit`
- No third-party audio, FFT, or ML libraries in v1.

---

## 14. Project structure

```
app/
  src/main/java/com/pianocoach/
    PianoCoachApp.kt
    MainActivity.kt
    di/
      AppContainer.kt
    data/
      db/
        AppDatabase.kt
        SongDao.kt
        SessionDao.kt
        entities/
      midi/
        SmfParser.kt
        MidiEvent.kt
        TempoMap.kt
        MelodyExtractor.kt
      repository/
        SongRepository.kt
        SessionRepository.kt
        SettingsRepository.kt
      files/
        FileStore.kt
    domain/
      model/
        Chart.kt
        ChartNote.kt
        Song.kt
        PracticeSession.kt
      practice/
        PracticeEngine.kt
        PracticeState.kt
        AccuracyTracker.kt
    audio/
      AudioCapture.kt
      AudioFormatInfo.kt
      dsp/
        Fft.kt
        Window.kt
        NoiseFloor.kt
        OnsetDetector.kt
        HarmonicScorer.kt
      PitchDetector.kt
    lab/
      LabRecorder.kt
      LabLog.kt
      LabExporter.kt
    ui/
      navigation/
      library/
      importflow/
      practice/
      settings/
      lab/
      theme/
      components/
  src/test/java/com/pianocoach/
    midi/
    audio/
    domain/
  src/androidTest/java/com/pianocoach/
    ui/
```

Single Gradle module for v1. Clear packages, not premature multi-module complexity.

---

## 15. Testing and validation

### 15.1 Unit tests

**MIDI parser**

- Format 0 and format 1 fixtures.
- Running status.
- Note-on velocity 0 as note-off.
- Tempo changes.
- Percussion channel exclusion.
- Malformed/truncated files.
- Format 2 and SMPTE rejection.

**Melody extractor**

- Chords reduce to the top note.
- Multiple tracks select the expected melody.
- Empty track handling.
- Duplicate/zero-length note filtering.

**DSP**

- Synthetic sine/harmonic tones at the expected pitch → correct.
- Neighbor semitone → wrong candidate.
- Octave pair → correct octave wins.
- Silence → no detection.
- Noisy tone → correct above threshold.
- Two attacks of the same pitch → two onset events.
- FFT correctness against a naive DFT on a small input.

**Practice engine**

- Wait-mode transitions: falling → listening → correct → next.
- Wrong note does not advance.
- Timeout hint does not advance.
- Pause/resume re-arms.
- Completion after the last note.
- Accuracy counting.

### 15.2 Instrumented/UI tests

- Import flow with a small MIDI fixture.
- Library renders and opens a song.
- Practice screen renders keyboard, active note, and progress.
- Permission denial shows rationale and settings link.
- Pause/resume behavior.
- Completion summary.
- Lab export creates a ZIP with the expected files.

### 15.3 Manual validation protocol

Run this before calling v1 done:

1. Install the debug build on the target tablet.
2. Place the tablet on the music stand, mic facing the piano, 30–60 cm away.
3. Open Lab → Live monitor; confirm input level and noise floor.
4. Run the C-major scale test; play 15 notes; label each result.
5. Run the black-key test.
6. Run the repeated-note test (e.g., C4, C4, C4).
7. Run the octave-pair test (C3/C4, A3/A4).
8. Run a 20-note excerpt from a real song chart.
9. Repeat in a quiet room and a typical living room.
10. Export the log; review accuracy, false positives, and latency.
11. Adjust `T_NOTE`, input gain, and onset threshold; repeat.
12. Test on a phone in landscape; confirm the compact layout.

**Release gate:**

- ≥95% first-try correct on the scale in a quiet room.
- ≥90% in a typical room.
- No false advances on silence.
- Repeated notes work.
- p95 feedback latency ≤150 ms.
- No crashes on pause/background/permission denial.

---

## 16. Performance targets

| Metric | Target |
|---|---|
| Feedback latency | ≤150 ms p95 |
| UI frame rate | 60 fps |
| Cold start | <2 s |
| MIDI import (5-minute song) | <2 s |
| Memory during practice | <150 MB |
| APK size | <20 MB |
| Battery | Audio processing only while practicing; stop on pause |
| CPU | <10% of a mid-range tablet during practice |
| Audio dropouts | Zero in a 15-minute session |

Implementation rules:

- Preallocate FFT/window/spectrum buffers; no per-frame allocations.
- Keep the UI Canvas drawing cheap; do not recompose the whole screen per audio frame.
- Use `withFrameNanos`/`Animatable` for the falling lane; update state at a UI-friendly rate.
- Stop capture immediately on pause/background.

---

## 17. Risks and mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| Mic-based detection is unreliable on an acoustic piano | Core experience fails | Guided local search, monophonic scope, harmonic template, lab-mode tuning, mid-range acceptance focus. |
| Sustain pedal / ringing notes cause false advances | Wrong feedback | Onset detection, re-arm window, pedal tip, score thresholds. |
| Octave confusion | Wrong note accepted/rejected | Local candidate comparison, fundamental/odd-harmonic weighting, explicit octave tests. |
| Room noise / speech | Missed notes | Adaptive noise floor, input gain, quiet-room guidance, lab validation. |
| MIDI files are messy or multi-track | Bad charts | Track picker, melody heuristics, percussion exclusion, preview. |
| Latency feels laggy | Frustration | Low-latency AudioRecord, 4096/1024 framing, no allocations, optional 2048/512 tuning. |
| Phone layout is cramped | Poor usability | 2-octave auto-scrolling window, compact top bar, tablet-first design. |
| No MIDI ground truth for testing | Hard to validate | Lab mode with manual labels, audio clips, exportable logs. |
| Android device fragmentation | Thresholds vary | Per-device calibration, gain setting, lab tests on the target device. |
| Scope creep into chords/rhythm/iOS | v1 never ships | Strict non-goals and acceptance criteria. |
| User practices with the tablet speaker on | Mic contamination | No app audio during practice; recommend silent mode/headphones for reference tones. |

---

## 18. Build plan

Indicative milestones, not date commitments.

### M0 — Skeleton

- Compose app, theme, navigation, settings DataStore.
- Microphone permission flow.
- Empty library and practice placeholders.

**Exit:** app launches, navigates, requests permission.

### M1 — MIDI import and library

- SMF parser, track selection, melody extraction.
- Chart schema and persistence.
- Import UI and song library.

**Exit:** a real MIDI file imports, previews, saves, and reopens.

### M2 — Practice UI with simulated input

- Piano keyboard Canvas, falling lane, wait-mode state machine.
- Tap/button simulation of correct/wrong detection.
- Progress, accuracy, pause, completion.

**Exit:** the full loop works without audio; layout is usable on tablet and phone.

### M3 — Audio capture and detection

- `AudioRecord` pipeline, FFT, noise floor, onset, harmonic scoring.
- Practice engine integration.
- Input gain and threshold settings.

**Exit:** playing the expected note advances the chart; wrong/silent input does not.

### M4 — Lab mode and calibration

- Live monitor, guided tests, labels, audio clips, ZIP export.
- Noise-floor calibration and threshold override.
- Real-piano tuning sessions.

**Exit:** exported logs can be reviewed; detection meets the release gate on the target device.

### M5 — Polish and validation

- Phone layout, error handling, accessibility, performance.
- Full acceptance test pass.
- Release build with lab mode hidden.

**Exit:** all acceptance criteria pass.

---

## 19. Future roadmap

### v1.1 — Practice quality

- Better wrong-note attribution and hints.
- Loop a section; start/end markers.
- Practice history and progress trends.
- Calibration wizard in settings.
- Note-range filter (e.g., right-hand only).
- Optional reference tone with headphones.

### v2 — Chords and rhythm

- “Play this chord” drill with sustained-chord analysis.
- Block-chord support in the falling game.
- Two-hand mode.
- Fixed-tempo “flow mode” for rhythm practice.
- iOS port (Swift or shared KMP domain/DSP).

### v3 — Open musicianship

- Free-play transcription (“what chord is this?”).
- Sheet-music display.
- Teacher/student sharing.
- Curated song library or licensed content.
- Larger acoustic models for noisy rooms.

---

## 20. Assumptions and deferred items

### 20.1 Assumptions

- The target tablet has a functional built-in microphone. If not, a USB-C microphone can be added later; the audio capture layer is abstracted enough to support it.
- The piano is in a reasonably quiet room.
- The learner can place the tablet 30–60 cm from the keys.
- MIDI files are legally obtained and mostly format 0/1.
- English-only UI in v1.
- The app is sideloaded/debug-first; Play Store requirements are out of scope for v1.
- Practice is a foreground, screen-on activity; no background listening.
- Note names use sharps (C#, D#, F#, G#, A#). Key-aware enharmonic spelling is deferred.
- The lab mode is a developer/tester tool, not a learner-facing correction feature.

### 20.2 Deferred

- Chords/polyphony.
- Rhythm/tempo grading.
- iOS.
- MIDI input.
- Cloud/accounts/sync.
- Sheet music.
- Song licensing/library.
- Fingering suggestions.
- Pedal/hand detection.
- Free-play transcription.
- Localization.
- Advanced accessibility (switch access, screen-reader-first practice flow).
- Full 88-key view on phones.

### 20.3 Non-blocking defaults

These can change without affecting the architecture:

- App name and visual branding.
- Default fall speed (450 ms).
- Whether note names are shown by default (yes).
- Whether lab mode is debug-only or hidden in release.
- Exact tablet/phone breakpoints.
- Whether a “Skip note” action is in the pause menu or a long-press.

---

## Appendix A — Glossary

| Term | Meaning |
|---|---|
| **SMF** | Standard MIDI File; `.mid`/`.midi`. |
| **PPQ** | Pulses per quarter note; the timing resolution in most MIDI files. |
| **f0** | Fundamental frequency of a note. |
| **Harmonic** | Integer multiple of f0; pianos produce a series of them. |
| **Onset** | The attack/start of a note. |
| **Guided detection** | Using the expected note from the chart to constrain what the detector looks for. |
| **Wait mode** | The chart does not advance until the learner plays the expected note. |
| **First-try accuracy** | Percentage of notes resolved correctly without a prior wrong-note event. |
| **Lab mode** | Hidden test harness for validating detection with the real keyboard. |

---

## Appendix B — Example chart JSON

```json
{
  "version": 1,
  "songId": "3f2b8c1e-9a4d-4e7b-8c2a-1d5e6f7a8b9c",
  "title": "Ode to Joy — melody",
  "sourceFile": "ode_to_joy.mid",
  "trackIndex": 0,
  "trackName": "Melody",
  "createdAt": "2026-12-04T10:00:00Z",
  "notes": [
    { "i": 0, "midi": 64, "name": "E4", "startMs": 0,    "durMs": 500, "vel": 82 },
    { "i": 1, "midi": 64, "name": "E4", "startMs": 500,  "durMs": 500, "vel": 80 },
    { "i": 2, "midi": 65, "name": "F4", "startMs": 1000, "durMs": 500, "vel": 78 },
    { "i": 3, "midi": 67, "name": "G4", "startMs": 1500, "durMs": 500, "vel": 80 }
  ]
}
```

---

## Appendix C — Example lab log JSON

```json
{
  "version": 1,
  "sessionId": "lab-2026-12-04-001",
  "createdAt": "2026-12-04T10:30:00Z",
  "device": {
    "model": "Pixel Tablet",
    "android": "16",
    "sampleRate": 48000,
    "frameSize": 4096,
    "hopSize": 1024,
    "audioSource": "UNPROCESSED"
  },
  "settings": {
    "inputGain": 1.0,
    "noteThresholdDb": 12.0,
    "candidateRadius": 12
  },
  "events": [
    {
      "tMs": 1234,
      "expectedMidi": 61,
      "detectedMidi": 61,
      "expectedScoreDb": 18.2,
      "bestScoreDb": 18.2,
      "onset": true,
      "label": "correct"
    },
    {
      "tMs": 2450,
      "expectedMidi": 64,
      "detectedMidi": 67,
      "expectedScoreDb": 4.1,
      "bestScoreDb": 16.8,
      "onset": true,
      "label": "wrong_note"
    }
  ],
  "audio": ["audio/0001.wav", "audio/0002.wav"]
}
```
