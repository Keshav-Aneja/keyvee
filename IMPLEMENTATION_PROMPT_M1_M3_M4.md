# Implementation Prompt — M1 Remainder, M3 Audio, M4 Lab

> For the complete monophonic + polyphonic v1 implementation, M5 polish and
> signed release APK, use
> [IMPLEMENTATION_PROMPT_V1_COMPLETE.md](IMPLEMENTATION_PROMPT_V1_COMPLETE.md).
> This file remains as the narrower M1/M3/M4 plan.

## How to use this prompt

Paste this document into a coding-agent thread rooted at `E:\keyvee`.

Assume M0, M1a, M2a and M2b are complete. The current Android app builds and its
tests pass. The remaining work is:

1. finish/verify the **M1 remainder** (settings UI, session persistence, applying
   saved settings);
2. implement **M3** (`AudioRecord` + `DetectorEngine` integration);
3. implement **M4** (lab mode, calibration, labels, audio clips, ZIP export).

The main agent owns M1 remainder and shared contracts. M3/M4 subagents start only
after the shared audio/lab contracts compile.

If a subagent is unavailable, execute the workstreams sequentially in the order
listed in §6.

---

## 1. Current repository state

Verified on 2026-12-06:

- Android SDK is installed at `C:\Users\asus\AppData\Local\Android\Sdk`;
  `local.properties` points to it.
- `:app:assembleDebug` succeeds.
- All current tests pass:
  - 168 total across detector-core, detector-cli, chart-core, practice-core and
    app unit tests.
- Modules:
  - `:detector-core` — validated detector core.
  - `:detector-cli` — JVM evaluation/workbench.
  - `:chart-core` — SMF parser, track selector, melody extractor, `Chart`.
  - `:practice-core` — wait-mode practice engine.
  - `:app` — Compose app, Room/DataStore/import/library/practice UI.
- M1 remainder is mostly present:
  - SAF `OpenDocument`, track picker, preview, Room songs/sessions, DataStore
    settings, library list/open/delete, practice screen and fake-input loop.
  - **Gaps:** `SettingsScreen` is still a placeholder; saved settings are not
    fully applied; practice completion does not yet persist a session row.
- M3/M4 are not implemented:
  - no `AudioRecord`, no detector-to-practice wiring;
  - `LabScreen` is a placeholder;
  - no audio clips, labels, calibration or ZIP export.

Current detector evidence must not regress:

| Corpus | First-try |
|---|---:|
| Synthetic monophonic | 273/273 (100%) |
| Synthetic chords | 15/15 (100%) |
| Real C-major scales | 15/15 each |
| Ode to Joy | 120/120 (100%) |
| Für Elise opening | 71/72 (98.6%) |
| Moonlight opening | 46/46 (100%) |
| Chopin Nocturne opening | 34/34 (100%) |
| Pathétique opening | 36/37 (97.3%) |
| Liszt Consolation No. 3 opening | 46/46 (100%) |

Zero false advances on the current corpora. Do not tune `DetectorConfig` in this
phase.

---

## 2. Non-negotiables

- **Do not modify detector behavior.** No threshold, onset, verifier, rank or
  soft-fallback changes in `detector-core`.
- **No `INTERNET` permission.**
- **No app-generated audio during practice.** Playback would contaminate the
  microphone.
- **Use one `AudioRecord` stream at a time.** Lab mode must not open a second
  capture while practice capture is running.
- **No cloud, upload, accounts or ML.**
- **No Hilt.** Use the existing manual `AppContainer`.
- **Subagents do not commit or push.** Leave changes for the main agent.
- **Disjoint write sets only.** Never let two agents edit the same file.
- **No M5 release polish.** No signing, Play Store setup, localization or full
  accessibility pass in this phase.
- **If a real device/emulator is unavailable, still complete unit tests and
  report the missing device validation explicitly.**

### Polyphonic scope

- **Detector-level polyphony is already supported.** `DetectorEngine`,
  `DetectionEvent`, `PracticeEngine` and `ChartNote.expectedMidis` can carry
  expected note sets.
- **Product-level polyphony is not part of M1–M4.** The current import path uses
  `MonophonicMelodyExtractor` and keeps only the highest note per onset. The
  falling lane uses `currentNote.midi` for the active bar; only the keyboard
  highlights the full `expectedMidis` set.
- M3 must not assume a single expected note: map `expectedMidis` sets through
  the detector session.
- M4 must log expected/detected sets and preserve extra/missing information.
- Do not add chord chart extraction, multi-bar chord UI, chord hints or chord
  grading in this phase unless the user explicitly expands the scope.

---

## 3. Source-of-truth links

Read these first:

| File | Why |
|---|---|
| [DESIGN.md](DESIGN.md) | §9 audio/detection, §11 data, §12 lab mode, §15 testing, §16 performance, §18 M3/M4. |
| [PROGRESS.md](PROGRESS.md) | Current status snapshot; M1 remainder/M3/M4 gaps. |
| [IMPLEMENTATION_PROMPT.md](IMPLEMENTATION_PROMPT.md) | Previous M0/M1/M2 prompt and contracts. |
| [README.md](README.md) | Build commands, modules, current detector results. |
| [IMPROVEMENTS.md](IMPROVEMENTS.md) | Detector tuning/fixes; do not undo. |
| [NOTE_DETECTION_PLAN.md](NOTE_DETECTION_PLAN.md) | Detection design and latency/accuracy rationale. |
| [POLYPHONIC_PLAN.md](POLYPHONIC_PLAN.md) | Guided polyphonic behavior and expected sets. |
| [app/build.gradle.kts](app/build.gradle.kts) | Android dependencies, Room/KSP, Compose, tests. |
| [app/src/main/AndroidManifest.xml](app/src/main/AndroidManifest.xml) | `RECORD_AUDIO`, no `INTERNET`; FileProvider will be added. |
| [app/src/main/java/com/keyvee/pianocoach/di/AppContainer.kt](app/src/main/java/com/keyvee/pianocoach/di/AppContainer.kt) | Manual DI; main agent wires audio/lab. |
| [app/src/main/java/com/keyvee/pianocoach/data/AppDataLayer.kt](app/src/main/java/com/keyvee/pianocoach/data/AppDataLayer.kt) | Room, DataStore, repositories. |
| [app/src/main/java/com/keyvee/pianocoach/data/SettingsRepository.kt](app/src/main/java/com/keyvee/pianocoach/data/SettingsRepository.kt) | Input gain, fall speed, labels, T_NOTE, lab flag. |
| [app/src/main/java/com/keyvee/pianocoach/data/SongRepository.kt](app/src/main/java/com/keyvee/pianocoach/data/SongRepository.kt) | Songs and sessions. |
| [app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeViewModel.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeViewModel.kt) | Fake-input practice loop; M3 wiring target. |
| [app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeScreen.kt) | Practice UI, feedback, lifecycle target. |
| [app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeDemo.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeDemo.kt) | Demo engine/chart used before real audio. |
| [app/src/main/java/com/keyvee/pianocoach/ui/permission/MicrophonePermissionGate.kt](app/src/main/java/com/keyvee/pianocoach/ui/permission/MicrophonePermissionGate.kt) | Existing `RECORD_AUDIO` flow. |
| [app/src/main/java/com/keyvee/pianocoach/ui/settings/SettingsScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/settings/SettingsScreen.kt) | Placeholder to replace in M1 remainder. |
| [app/src/main/java/com/keyvee/pianocoach/ui/lab/LabScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/lab/LabScreen.kt) | Placeholder to replace in M4. |
| [app/src/main/java/com/keyvee/pianocoach/ui/navigation/AppNavHost.kt](app/src/main/java/com/keyvee/pianocoach/ui/navigation/AppNavHost.kt) | Practice/lab/settings routes. |
| [detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorEngine.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorEngine.kt) | Streaming API; M3 must not edit it. |
| [detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectionEvent.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectionEvent.kt) | Event/features schema for M3/M4. |
| [detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorConfig.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorConfig.kt) | Sample rate, input gain, T_NOTE, windows. |
| [detector-cli/src/main/kotlin/com/keyvee/cli/Replay.kt](detector-cli/src/main/kotlin/com/keyvee/cli/Replay.kt) | Reference block/timestamp convention. |
| [practice-core/src/main/kotlin/com/keyvee/practice/PracticeContracts.kt](practice-core/src/main/kotlin/com/keyvee/practice/PracticeContracts.kt) | `PracticeEngine`, `DetectionInput`, `NoteDecision`. |

Paths under `app/src/main/java/com/keyvee/pianocoach/audio/` and
`app/src/main/java/com/keyvee/pianocoach/lab/` do not exist yet; create them.

---

## 4. Phase 0 — Main agent: finish M1 remainder

Do this yourself before spawning M3/M4 subagents.

### 4.1 Verify the current baseline

```powershell
$env:JAVA_HOME='C:\Users\asus\AppData\Local\keyvee-tools\jdk-21.0.13.1+2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"

.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest `
  :chart-core:test :practice-core:test `
  :detector-core:test :detector-cli:test --console=plain
```

Do not start M3/M4 if this does not pass.

### 4.2 Complete the Settings screen

Replace the placeholder
`app/src/main/java/com/keyvee/pianocoach/ui/settings/SettingsScreen.kt` with a
real settings UI backed by `SettingsRepository`:

- Input gain slider (1.0–4.0).
- Fall speed (e.g. 300–800 ms).
- Show note names toggle.
- Note threshold `T_NOTE` slider (e.g. 8–20 dB).
- Lab mode toggle.
- About/version text and “no INTERNET” note.

Use `collectAsStateWithLifecycle` for the settings flow and write changes through
`SettingsRepository` view-model/repository APIs. Do not block on a new DI
framework; use `LocalAppContainer`.

### 4.3 Apply saved settings

- `fallSpeedMs` → `PracticeConfig(fallDurationMs = ...)` when creating
  `WaitModePracticeEngine`.
- `showNoteNames` → hide/show note-name labels on the keyboard and falling lane.
- `inputGain` → `DetectorConfig.inputGain` in M3.
- `noteThresholdDb` → `DetectorConfig.noteThresholdDb` in M3/M4.
- `labModeEnabled` → show the Lab route when debugging **or** when the setting
  is enabled; keep it hidden otherwise.

### 4.4 Persist practice sessions

On practice completion, insert one `PracticeSessionEntity`:

- `songId`
- `startedAt`
- `completedAt`
- `totalNotes`
- `firstTryCorrect`
- `wrongAttempts`

Do not insert a duplicate row when recomposition or configuration change occurs.
Use a stable session UUID and `SongRepository.saveSession/updateSession`.

### 4.5 Audit M1 remainder

Verify these still work after the settings/session changes:

- import a real MIDI;
- track picker/default selection;
- preview: note count, range, first 8 note names, estimated length;
- save and reopen;
- library list/open/delete;
- malformed MIDI messages;
- no `INTERNET` permission.

### 4.6 Freeze shared M3/M4 contracts

Create these before spawning subagents.

In `app/src/main/java/com/keyvee/pianocoach/audio/`:

```kotlin
package com.keyvee.pianocoach.audio

data class AudioBlock(
    val samples: FloatArray,
    val tNanos: Long,
    val sampleRate: Int
)

data class AudioFormatInfo(
    val sampleRate: Int,
    val channels: Int,
    val encodingBits: Int,
    val sourceName: String
)

interface AudioCapture {
    val format: AudioFormatInfo
    fun start()
    fun stop()
    fun close()
    fun setOnBlock(listener: (AudioBlock) -> Unit)
    fun setOnError(listener: (AudioCaptureError) -> Unit)
}

sealed interface AudioCaptureError {
    data class PermissionDenied(val message: String) : AudioCaptureError
    data class InitializationFailed(val message: String) : AudioCaptureError
    data class ReadFailed(val message: String) : AudioCaptureError
    data class RouteChanged(val message: String) : AudioCaptureError
}

interface AudioCaptureFactory {
    fun create(sampleRatePreference: List<Int> = listOf(48_000, 44_100)): AudioCapture
}

interface DetectorSession {
    val sampleRate: Int
    fun setExpected(midis: List<Int>)
    fun setArmed(armed: Boolean)
    fun process(block: AudioBlock): List<com.keyvee.detector.engine.DetectionEvent>
    fun reset()
}
```

In `app/src/main/java/com/keyvee/pianocoach/lab/`:

```kotlin
package com.keyvee.pianocoach.lab

import kotlinx.serialization.Serializable

@Serializable
enum class LabLabel {
    CORRECT,
    FALSE_POSITIVE,
    FALSE_NEGATIVE,
    WRONG_NOTE,
    UNSURE
}

@Serializable
data class LabEventRecord(
    val tMs: Long,
    val expectedMidis: List<Int>,
    val detectedMidis: List<Int>,
    val decision: String,
    val expectedScoreDb: Double,
    val bestScoreDb: Double,
    val onset: Boolean,
    val latencyMs: Double,
    val label: LabLabel? = null
)

@Serializable
data class LabLog(
    val version: Int = 1,
    val sessionId: String,
    val createdAt: String,
    val device: LabDeviceInfo,
    val settings: LabSettingsSnapshot,
    val events: List<LabEventRecord>,
    val audio: List<String>
)

@Serializable
data class LabDeviceInfo(
    val model: String,
    val android: String,
    val sampleRate: Int,
    val frameSize: Int,
    val hopSize: Int,
    val audioSource: String
)

@Serializable
data class LabSettingsSnapshot(
    val inputGain: Float,
    val noteThresholdDb: Float,
    val candidateRadius: Int
)

interface LabRecorder {
    fun start(sessionId: String)
    fun onBlock(block: com.keyvee.pianocoach.audio.AudioBlock)
    fun onDetection(event: com.keyvee.detector.engine.DetectionEvent)
    fun labelLast(label: LabLabel)
    fun setAudioRecordingEnabled(enabled: Boolean)
    fun stop(): LabLog
}

interface LabExporter {
    fun export(log: LabLog, audioFiles: List<java.io.File>): java.io.File
    fun clear()
}
```

Create these core files:

- `app/src/main/java/com/keyvee/pianocoach/audio/AudioContracts.kt`
- `app/src/main/java/com/keyvee/pianocoach/lab/LabContracts.kt`

Do not implement the platform `AudioRecord` or ZIP writer in Phase 0; only freeze
the contracts and make them compile.

### 4.7 Verify M1 remainder and contracts

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --console=plain
.\gradlew.bat :chart-core:test :practice-core:test `
  :detector-core:test :detector-cli:test --console=plain
```

Do not spawn M3/M4 subagents until this passes.

---

## 5. Shared file ownership

Main agent owns:

- `app/build.gradle.kts`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/res/xml/file_paths.xml` (M4)
- `app/src/main/java/com/keyvee/pianocoach/di/AppContainer.kt`
- `app/src/main/java/com/keyvee/pianocoach/ui/navigation/AppNavHost.kt`,
  `Routes.kt`
- `app/src/main/java/com/keyvee/pianocoach/ui/settings/SettingsScreen.kt`
- `app/src/main/java/com/keyvee/pianocoach/audio/AudioContracts.kt`
- `app/src/main/java/com/keyvee/pianocoach/lab/LabContracts.kt`
- shared settings/session wiring across the app

Subagents may read these but must not edit them. They must request shared-file
changes through the main agent.

---

## 6. Parallel workstreams

| Workstream | Start | Depends on | Owner | Write scope | Done gate |
|---|---|---|---|---|---|
| **M3-A — Audio capture + detector session** | contracts compile | Phase 0 | Subagent A | `app/src/main/java/com/keyvee/pianocoach/audio/**` except `AudioContracts.kt` | Fakeable capture, PCM16 conversion, 48/44.1k fallback, `DetectorSession`, unit tests. |
| **M3-B — Practice audio integration** | M3-A contract available | Phase 0, M3-A interface | Subagent B | `ui/practice/**`, `audio/PracticeAudioCoordinator.kt` | Real detection drives `PracticeEngine`; lifecycle/route/pause handling; fake-capture tests. |
| **M4-C — Lab recorder/log/exporter** | contracts compile | Phase 0 | Subagent C | `app/src/main/java/com/keyvee/pianocoach/lab/**` except `LabContracts.kt`; `app/src/test/.../lab/**` | ZIP with `session.json` + WAV clips; FileProvider/share; clear data; tests. |
| **M4-D — Lab UI + calibration** | contracts + M4-C API available | Phase 0, M3-A, M4-C | Subagent D | `ui/lab/**`, `lab/LabViewModel.kt` | Live monitor, guided tests, labels, calibration, export/clear UI. |

Recommended:

- Start **M3-A and M4-C in parallel** immediately after Phase 0.
- Start **M3-B** as soon as the `DetectorSession`/`AudioCapture` contracts are
  stable; use a fake capture until M3-A lands.
- Start **M4-D** with fake audio/lab objects as soon as the lab contracts are
  stable; integrate after M3-A/M4-C.
- Main agent does M1 remainder and all shared wiring.

If only two subagents are available: **M3-A + M4-C**, then **M3-B + M4-D**.

---

## 7. Subagent briefs

### Agent A — M3-A: AudioRecord + DetectorSession

**Mission:** Implement the Android PCM capture layer and the detector adapter.

Read:

- [DESIGN.md](DESIGN.md) §9.1–9.7, §16.
- `app/src/main/java/com/keyvee/pianocoach/audio/AudioContracts.kt` (Phase 0).
- [DetectorEngine.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorEngine.kt).
- [DetectorConfig.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorConfig.kt).
- [Replay.kt](detector-cli/src/main/kotlin/com/keyvee/cli/Replay.kt) for block/timestamp conventions.

Implement:

- `AudioRecordFactory`/`AudioRecordCapture` using `AudioRecord`.
- Prefer `MediaRecorder.AudioSource.UNPROCESSED`, fall back to `MIC`.
- Prefer 48 kHz, fall back to 44.1 kHz; query actual sample rate.
- Mono PCM16, buffer ≥ 2× `getMinBufferSize`, 512-sample blocks.
- Dedicated capture thread; no coroutine scheduling for the read loop.
- Convert PCM16 to float in `[-1, 1]`; timestamps from a monotonic clock.
- Start/stop/close idempotence; permission/initialization/read errors mapped to
  `AudioCaptureError`.
- Audio route change detection (`AudioManager`/`AudioDeviceCallback`): stop with
  `RouteChanged`; do not silently keep reading a dead route.
- `DetectorSession` wrapping `DetectorEngine` with the actual sample rate,
  `setExpected`, `setArmed`, `process`, `reset`.
- `DetectorConfig` copy for input gain and `noteThresholdDb` from settings,
  passed by the app integration; do not mutate detector defaults.

Tests:

- PCM16 conversion.
- Sample-rate/source fallback selection with injected capabilities.
- Block size/timestamp propagation using a fake source.
- DetectorSession maps `DetectionEvent.decision`/detected sets correctly.
- Start/stop/close idempotence.

Do not:

- Change `detector-core`.
- Wire the UI or edit practice files.
- Open two `AudioRecord` streams.

Done when:

```powershell
.\gradlew.bat :app:testDebugUnitTest --console=plain
```

passes and a short manual capture check reports input levels on the target
device/emulator.

---

### Agent B — M3-B: Practice audio integration

**Mission:** Drive the real `PracticeEngine` from the detector while keeping the
fake-input debug path.

Read:

- [PracticeViewModel.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeViewModel.kt).
- [PracticeScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeScreen.kt).
- [PracticeContracts.kt](practice-core/src/main/kotlin/com/keyvee/practice/PracticeContracts.kt).
- `app/src/main/java/com/keyvee/pianocoach/audio/AudioContracts.kt` (Phase 0).
- [MicrophonePermissionGate.kt](app/src/main/java/com/keyvee/pianocoach/ui/permission/MicrophonePermissionGate.kt).

Implement:

- `PracticeAudioCoordinator`:
  - observe `PracticeEngine.state.expectedMidis`;
  - call `DetectorSession.setExpected` when the expected set changes;
  - arm only while phase is `LISTENING`/`WRONG`;
  - ignore detector events while `FALLING`/`PAUSED`/`COMPLETE`;
  - map `DetectionEvent` to `DetectionInput`/`NoteDecision` and call
    `PracticeEngine.onDetection`;
  - guard stale events after step changes and avoid duplicate correct advances.
- `PracticeViewModel`:
  - accept `AudioCaptureFactory`, `DetectorSession`/factory, and settings;
  - start capture on `onStart`/resume, stop on pause/background/cleared;
  - apply `inputGain`/`noteThresholdDb` to `DetectorConfig`;
  - apply `fallSpeedMs` to `PracticeConfig`;
  - keep fake `onCorrect/onWrong/onNone` buttons in debug only.
- `PracticeScreen` lifecycle:
  - start/stop capture with `LifecycleEventObserver`/`repeatOnLifecycle`;
  - stop on pause/background; re-arm on resume;
  - handle permission denial and audio initialization errors with UI state;
  - show route-change message; do not crash.
- Do not play any audio.

Tests:

- Coordinator with fake `AudioCapture`/`DetectorSession`: correct, wrong, none,
  stale event, step change, pause/resume.
- `PracticeViewModel` with fake audio: correct/wrong/none mapping, input gain
  config, pause/stop.
- Existing fake-input UI tests stay green.

Do not:

- Edit detector code or shared contracts.
- Edit AppContainer/AppNavHost; expose factories for main wiring.
- Open a second capture stream.

Done when:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --console=plain
```

passes and manual real-device checks show:

- expected note advances;
- wrong/silent input does not advance;
- repeated notes work;
- pause/background stops capture;
- resume re-arms;
- no crash on route change.

---

### Agent C — M4-C: Lab recorder, log and exporter

**Mission:** Implement the M4 data/export layer independent of the UI.

Read:

- [DESIGN.md](DESIGN.md) §12 (lab screen, log schema, export), §11.3 (files,
  FileProvider), §11.4 (privacy).
- `app/src/main/java/com/keyvee/pianocoach/lab/LabContracts.kt` (Phase 0).
- [AppDataLayer.kt](app/src/main/java/com/keyvee/pianocoach/data/AppDataLayer.kt).
- [SettingsRepository.kt](app/src/main/java/com/keyvee/pianocoach/data/SettingsRepository.kt).

Implement:

- `LabRecorder`:
  - rolling audio ring for 1.5 s pre/post event clips;
  - optional recording toggle; practice normally records nothing;
  - event records with expected/detected sets, decision, scores, onset, latency;
  - labels from `LabLabel`;
  - WAV writer (48 kHz/actual rate, mono PCM16, correct RIFF header).
- `LabExporter`:
  - ZIP containing `session.json` and `audio/0001.wav`, `audio/0002.wav`, …;
  - `FileProvider` URI + `ACTION_SEND` share intent;
  - clear lab data deletes session/cache files.
- `LabLog` JSON serialization using `kotlinx.serialization`.
- Device info from `Build.MODEL`, `Build.VERSION.RELEASE`, actual capture rate,
  engine frame/hop, source name.

Tests:

- WAV header/data round-trip.
- ZIP contains expected entries and valid JSON.
- Recorder captures a label and event set.
- Clear deletes exported/session files.
- No audio uploaded; no network calls.

Do not:

- Edit `AndroidManifest.xml` or `app/build.gradle.kts`; request FileProvider
  additions from the main agent.
- Edit practice UI or `LabScreen`.

Done when:

```powershell
.\gradlew.bat :app:testDebugUnitTest --console=plain
```

passes and a generated ZIP opens with the expected `session.json` and WAVs.

---

### Agent D — M4-D: Lab UI, guided tests, calibration

**Mission:** Replace the Lab placeholder with the real debug/lab workflow.

Read:

- [DESIGN.md](DESIGN.md) §12.3–12.5.
- [LabScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/lab/LabScreen.kt).
- `app/src/main/java/com/keyvee/pianocoach/lab/LabContracts.kt` (Phase 0).
- `app/src/main/java/com/keyvee/pianocoach/audio/AudioContracts.kt` (Phase 0).
- [SettingsRepository.kt](app/src/main/java/com/keyvee/pianocoach/data/SettingsRepository.kt).

Implement:

- `LabViewModel` and `LabScreen`:
  - live monitor: input level, noise floor, expected/best candidate, scores,
    onset indicator, last 20 analyses;
  - guided sequences: C-major, chromatic, black keys, repeated notes, octave
    pairs, first 20 notes of a selected song;
  - manual labels: correct, false_positive, false_negative, wrong_note, unsure;
  - record-audio toggle;
  - calibration: 2 s silence noise measurement, C4/E4/G4/C5 checks, suggested
    `T_NOTE`, save override to DataStore;
  - export ZIP button; clear lab data button;
  - clear “Lab / Test — not part of normal practice” labeling.
- Use the same `PracticeEngine`/detector path for guided tests; do not create a
  separate detector.
- Use `NoiseFloorTracker`/FFT for the 2 s silence measurement, not a random RMS
  approximation; report dBFS and suggested threshold.
- UI state must survive configuration changes; do not start/stop audio from
  composition side effects alone.

Tests:

- LabViewModel with fakes: label flow, calibration result, export/clear events.
- Compose UI tests for monitor/labels/export button states.
- Manual device check: guided test, label, clip, export, share, clear.

Do not:

- Edit shared contracts, AppContainer, navigation, practice files or Gradle.
- Add a second audio stream.
- Upload anything.

Done when:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --console=plain
```

passes and AC-7 is manually verified on the target device.

---

## 8. Main-agent integration

1. Review subagent diffs; reject changes outside their scopes.
2. Wire `AppContainer`:
   - `AudioCaptureFactory`
   - `DetectorSessionFactory`/`DetectorConfig` settings
   - `LabRecorder`/`LabExporter`
3. Add FileProvider to `AndroidManifest.xml`:

```xml
<provider
    android:name="androidx.core.content.FileProvider"
    android:authorities="${applicationId}.fileprovider"
    android:exported="false"
    android:grantUriPermissions="true">
    <meta-data
        android:name="android.support.FILE_PROVIDER_PATHS"
        android:resource="@xml/file_paths" />
</provider>
```

4. Add `app/src/main/res/xml/file_paths.xml` with cache paths for lab/exports.
5. Wire navigation:
   - practice route passes audio/lab factories;
   - lab route is debug-enabled or `labModeEnabled`.
6. Run:

```powershell
$env:JAVA_HOME='C:\Users\asus\AppData\Local\keyvee-tools\jdk-21.0.13.1+2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"

.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --console=plain
.\gradlew.bat :chart-core:test :practice-core:test `
  :detector-core:test :detector-cli:test --console=plain
```

7. If a device/emulator is available, run the manual M3/M4 checklist.
8. Update `PROGRESS.md` / `README.md` only after the integrated build passes.

---

## 9. Manual device checklist

### M3

- Place the tablet 30–60 cm from the piano, mic unobstructed.
- Grant microphone permission on first practice.
- Play the expected note; chart advances.
- Play a wrong note within ±12 semitones; chart does not advance.
- Play nothing; chart does not advance.
- Play the same note twice; two attacks are needed.
- Press pause/background; capture stops; resume re-arms.
- Change audio route (headset/USB) if available; no crash; capture recovers.
- Measure p95 attack-to-decision ≤150 ms on the target tablet.

### M4

- Open Lab; live monitor shows input/noise/score/onset.
- Run C-major, chromatic, black-key, repeated-note and octave tests.
- Label correct/false-positive/false-negative/wrong-note/unsure.
- Toggle audio recording; verify a 1.5 s clip around an event.
- Calibrate 2 s silence; save a `T_NOTE` override.
- Export ZIP; confirm `session.json` + audio entries.
- Share via the Android share sheet; clear lab data.
- Confirm no `INTERNET` permission and no upload path.

---

## 10. Definition of done

- Settings screen is real, persists and applies fall speed, note labels, input
  gain, `T_NOTE` and lab access.
- Practice completion writes one session row per completed run.
- M3 real audio path works on a device: correct advances; wrong/silent do not;
  repeats, pause/resume, route changes and permission denial are handled.
- M4 lab mode works: live monitor, guided tests, labels, clips, calibration,
  ZIP export/share and clear data.
- No detector regression: all existing tests pass.
- No `INTERNET` permission; no app-generated audio; no cloud/ML.
- Manual device/emulator evidence or an explicit “not available” report.

---

## 11. Final report format

Report:

1. Files added/changed by module.
2. Exact build/test commands and results.
3. Device/emulator model and manual checks performed.
4. M3 latency measurement.
5. M4 ZIP/export evidence and labels.
6. Any deviations from `DESIGN.md`.
7. Remaining risks/gaps (M5, real-room corpus, release polish).
8. Next milestone recommendation.
