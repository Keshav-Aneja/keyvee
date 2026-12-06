# Implementation Prompt — M0 Prerequisites + Parallel M1/M2

> This prompt covers the initial M0/M1/M2 vertical slice. For the complete
> monophonic + polyphonic v1, M5 polish and signed release APK, use
> [IMPLEMENTATION_PROMPT_V1_COMPLETE.md](IMPLEMENTATION_PROMPT_V1_COMPLETE.md).

## How to use this prompt

Paste this entire document into a coding-agent thread rooted at
`E:\keyvee`. The **main agent** owns the M0 Android skeleton, build setup and
shared contracts. Spawn M1a/M2a after the contracts and pure-Kotlin tests pass;
spawn M2b/M1b only after the Android app builds.

If the harness does not support parallel subagents, execute the workstreams
sequentially in the order listed in §6.

If the Android SDK is unavailable, use the **no-SDK fallback** in §4.0:
complete the pure-Kotlin modules and M1a/M2a first, then resume the Android app
path after the SDK is installed.

The goal is **not** M3 audio capture yet. The goal is a working Android vertical
slice:

```text
MIDI file -> parsed chart -> practice screen (fake input) -> library/reopen
```

Audio capture and real detection come later.

---

## 1. Mission and non-negotiables

### Mission

Implement:

1. **M0** — Android app skeleton, Compose/navigation/theme, mic-permission
   scaffold, manual DI, shared contracts, and a runnable debug app.
2. **M1a** — pure-Kotlin SMF parser, tempo map, track metadata, melody
   extraction, `Chart` generation, unit tests.
3. **M2a** — pure-Kotlin wait-mode practice engine and accuracy tracking.
4. **M2b** — Compose practice screen with a hardcoded/fake chart and fake
   detector input; no audio.
5. **M1b** — SAF import, track picker, preview, Room persistence, DataStore
   settings, library list/open/delete.

### Non-negotiables

- **Do not modify detector behavior.** `detector-core` is validated at 84 tests
  and the current in-scope corpora are at/above 95%. Do not change thresholds,
  onset logic, harmonic scoring or verifier policy in this phase.
- **Do not discard the existing uncommitted detector/polyphonic work.** Preserve
  it; create a checkpoint only if the user authorizes a commit.
- **No `INTERNET` permission.** The Android manifest must declare only
  `RECORD_AUDIO` in this phase.
- **No Hilt.** Use the manual `AppContainer` from the design.
- **No ML, no network, no cloud.**
- **No M3 audio capture, no M4 lab ZIP export, no release signing.**
- **Subagents do not commit or push.** They leave changes for the main agent to
  review and integrate.
- **Disjoint write sets only.** Two agents must never edit the same file.
- **If the Android SDK is missing, do not stop all work.** Continue with the
  pure-Kotlin `:chart-core` and `:practice-core` prerequisites and the M1a/M2a
  subagents. Defer `:app`, M2b and M1b until the SDK is installed. Never
  fabricate a successful Android build.

---

## 2. Current repository state

As of 2026-12-06:

- **84 tests pass** (66 core + 18 CLI).
- The detector core is implemented and validated:
  - deterministic DSP, onset detection, harmonic assignment, monophonic and
    guided polyphonic verification;
  - in-scope sample-rendered opening charts meet the 95% target;
  - zero false advances on the current corpora;
  - soft fallback handles masked single-note attacks.
- There is **no Android app module**, no Compose UI, no MIDI parser, no
  `AudioRecord`, no Room/DataStore, no library/import UI and no lab export.
- The only Gradle modules are `:detector-core` and `:detector-cli`.
- Polyphonic expected sets exist in the detector and are useful context, but
  **polyphonic UI/product scope is not part of this phase**. Keep the chart
  model capable of expected sets, but the M1 melody extractor must produce the
  DESIGN v1 monophonic chart: one note per onset cluster, highest note wins.

Current detection evidence (do not regress these):

| Corpus | First-try |
|---|---:|
| Synthetic monophonic | 273/273 (100%) |
| Synthetic chords | 15/15 (100%) |
| Real C-major scales | 15/15 each |
| Ode to Joy | 120/120 (100%) |
| Für Elise opening, polyphonic | 71/72 (98.6%) |
| Moonlight opening, polyphonic | 46/46 (100%) |
| Chopin Nocturne opening, polyphonic | 34/34 (100%) |
| Pathétique Adagio cantabile, polyphonic | 36/37 (97.3%) |
| Liszt Consolation No. 3 opening, polyphonic | 46/46 (100%) |

---

## 3. Source-of-truth links

Read these before changing anything:

| File | Why |
|---|---|
| [DESIGN.md](DESIGN.md) | Product contract, FR/NFR/AC, architecture, UI, MIDI schema, persistence, lab mode, tech stack, M0–M5 build plan. |
| [PROGRESS.md](PROGRESS.md) | Current status against the design. Treat this as the implementation status snapshot. |
| [NOTE_DETECTION_PLAN.md](NOTE_DETECTION_PLAN.md) | Detection algorithm design and acceptance rationale. |
| [POLYPHONIC_PLAN.md](POLYPHONIC_PLAN.md) | Guided polyphonic extension and detector behavior. |
| [IMPROVEMENTS.md](IMPROVEMENTS.md) | Detailed fixes, tuning, workarounds and known limitations. |
| [README.md](README.md) | Build commands, current results, module description. |
| [settings.gradle.kts](settings.gradle.kts) | Existing module list. |
| [build.gradle.kts](build.gradle.kts) | Root plugin/version setup. |
| [gradle/libs.versions.toml](gradle/libs.versions.toml) | Existing Kotlin/JUnit/serialization versions. |
| [detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorEngine.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorEngine.kt) | Streaming detector API; future M3 adapter only. |
| [detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectionEvent.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectionEvent.kt) | `Decision`, `NoteScore`, `DetectionEvent`. |
| [detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorConfig.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorConfig.kt) | Detector configuration; do not tune here. |
| [detector-cli/src/main/kotlin/com/keyvee/cli/Replay.kt](detector-cli/src/main/kotlin/com/keyvee/cli/Replay.kt) | Existing block-driven replay pattern; useful for the future AudioRecord adapter. |
| [detector-cli/src/main/kotlin/com/keyvee/cli/Manifest.kt](detector-cli/src/main/kotlin/com/keyvee/cli/Manifest.kt) | Existing chart-step / expected-set schema. |
| [detector-cli/src/main/kotlin/com/keyvee/cli/Evaluation.kt](detector-cli/src/main/kotlin/com/keyvee/cli/Evaluation.kt) | Existing metrics; useful for later lab/report work. |
| [reports/pathetique_poly.md](reports/pathetique_poly.md) | Latest Pathétique result. |
| [reports/chopin_poly.md](reports/chopin_poly.md) | Latest Chopin result. |
| [reports/liszt_consolation_poly.md](reports/liszt_consolation_poly.md) | Latest Liszt result. |
| [tools/render_fur_elise.py](tools/render_fur_elise.py) | Existing MIDI/sample corpus pipeline; reference, not app code. |

---

## 4. Phase 0 — Main agent: M0 prerequisites (do this yourself)

Do **not** delegate Phase 0. Spawn M1a/M2a after the shared contracts and
pure-Kotlin tests pass. Spawn M2b/M1b only after `:app:assembleDebug` succeeds.

### 0.0 Check Android SDK and choose a path

Check:

```powershell
"ANDROID_HOME=$env:ANDROID_HOME"
"ANDROID_SDK_ROOT=$env:ANDROID_SDK_ROOT"
Test-Path local.properties
Get-Command adb,sdkmanager,avdmanager,emulator -ErrorAction SilentlyContinue
```

Also check the usual install locations:

- `%LOCALAPPDATA%\Android\Sdk`
- `C:\Android\Sdk`
- any path in `local.properties` (`sdk.dir=...`)

**Current workspace status (2026-12-06):** the SDK is already installed at
`C:\Users\asus\AppData\Local\Android\Sdk`, `local.properties` points to it, and
Platform 36 / Build-Tools 36.0.0 / Platform-Tools 37.0.3 / command-line tools are
installed. If those paths exist, skip installation. An emulator/system image is
not installed.

**If the SDK is available:** use the full M0 path in §0.2–§0.5.

**If the SDK is missing:** do not stop the whole project. Use this fallback:

1. Do §0.1.
2. Add only `:chart-core` and `:practice-core` to `settings.gradle.kts`.
3. Do §0.3 (shared contracts).
4. Run the pure-Kotlin tests in §0.5.
5. Spawn **M1a and M2a** immediately; they do not need Android.
6. Leave `:app`, M0 UI, M2b and M1b for after SDK installation.
7. Report the missing SDK plus the install commands in §11.

This is the intended no-SDK path. It is not a dead-end or a lock.

### 0.1 Preserve the current work

- Confirm the existing detector/polyphonic changes are present.
- Do not revert or rewrite `detector-core`, `detector-cli`, `tools/` or docs.
- If the user has authorized a commit, create a checkpoint commit. Otherwise
  leave the changes untouched and report them.

### 0.2 Add modules

**SDK available:** update `settings.gradle.kts` to include all three:

```kotlin
include(":detector-core")
include(":detector-cli")
include(":chart-core")
include(":practice-core")
include(":app")
```

**SDK missing:** include only the two pure-Kotlin modules and leave `:app` out
for now. Including an Android module without an SDK can fail configuration for
every Gradle task, including the JVM tests:

```kotlin
include(":detector-core")
include(":detector-cli")
include(":chart-core")
include(":practice-core")
```

Create:

- `chart-core/` — pure Kotlin/JVM; no Android dependencies; JUnit 5.
- `practice-core/` — pure Kotlin/JVM; depends on `:chart-core`; no Android
  dependencies; JUnit 5 and `kotlinx-coroutines-test`.
- `app/` — Android application module, only on the SDK-available path.

Use package names:

- `com.keyvee.chart`
- `com.keyvee.practice`
- `com.keyvee.pianocoach`
- keep existing `com.keyvee.detector` unchanged

`app` namespace/applicationId: `com.keyvee.pianocoach`.

Android config:

- `minSdk = 26`
- `targetSdk = 36`
- `compileSdk = 36`
- Kotlin/Compose enabled
- Java/Kotlin target 17 for the Android app; keep the JVM modules on the
  existing toolchain (21)
- manual DI; no Hilt

Add stable dependencies through the existing version catalog:

- AGP compatible with the installed Gradle wrapper and `compileSdk 36`
- Kotlin Compose compiler plugin matching the existing Kotlin version
- Compose BOM, Material 3, activity-compose, lifecycle-runtime-compose,
  lifecycle-viewmodel-compose
- Navigation Compose
- Room runtime/ktx + KSP
- DataStore Preferences
- kotlinx-serialization-json
- kotlinx-coroutines-android/core
- JUnit 5 for JVM modules
- Compose UI test / AndroidX test for future instrumentation

Do not downgrade the Gradle wrapper or existing Kotlin/JUnit versions.
The current wrapper is Gradle 8.14.3; select an AGP and Compose versions that
are compatible with it and with `compileSdk 36`.

### 0.3 Freeze shared contracts

Create these in `chart-core`:

```kotlin
package com.keyvee.chart

data class ChartNote(
    val index: Int,
    val midi: Int,
    val expectedMidis: List<Int> = listOf(midi),
    val startMs: Long,
    val durationMs: Long,
    val velocity: Int
)

data class Chart(
    val version: Int = 1,
    val songId: String,
    val title: String,
    val sourceFile: String,
    val trackIndex: Int,
    val trackName: String?,
    val notes: List<ChartNote>
) {
    init {
        require(notes.isNotEmpty()) { "chart must contain at least one note" }
        require(notes.all { it.expectedMidis.isNotEmpty() }) {
            "every chart note must have at least one expected MIDI note"
        }
    }
}

data class MidiTrackInfo(
    val index: Int,
    val name: String?,
    val channels: Set<Int>,
    val noteCount: Int,
    val minMidi: Int?,
    val maxMidi: Int?,
    val averageMidi: Double?,
    val isPercussion: Boolean
)

data class MidiNote(
    val startMs: Long,
    val durationMs: Long,
    val midi: Int,
    val velocity: Int,
    val channel: Int
)

data class ParsedMidi(
    val format: Int,
    val ppq: Int,
    val tracks: List<MidiTrackInfo>,
    val notesByTrack: Map<Int, List<MidiNote>>
)

interface SmfParser {
    fun parse(bytes: ByteArray): ParsedMidi
}

interface MelodyExtractor {
    fun extract(
        parsed: ParsedMidi,
        trackIndex: Int,
        songId: String,
        title: String,
        sourceFile: String
    ): Chart
}
```

Create these in `practice-core`:

```kotlin
package com.keyvee.practice

import com.keyvee.chart.Chart
import kotlinx.coroutines.flow.StateFlow

enum class NoteDecision { CORRECT, WRONG, NONE }

data class DetectionInput(
    val expectedMidis: List<Int>,
    val detectedMidis: List<Int> = emptyList(),
    val decision: NoteDecision
)

enum class PracticePhase {
    IDLE,
    FALLING,
    LISTENING,
    WRONG,
    PAUSED,
    COMPLETE
}

data class PracticeConfig(
    val fallDurationMs: Long = 450,
    val advanceDelayMs: Long = 150
)

data class PracticeSnapshot(
    val phase: PracticePhase,
    val stepIndex: Int,
    val totalSteps: Int,
    val expectedMidis: List<Int>,
    val heardMidis: List<Int> = emptyList(),
    val firstTryCorrect: Int = 0,
    val wrongAttempts: Int = 0,
    val completed: Boolean = false
)

interface PracticeEngine {
    val state: StateFlow<PracticeSnapshot>
    fun start()
    fun onDetection(input: DetectionInput)
    fun pause()
    fun resume()
    fun restart()
    fun skip()
}
```

The app maps `com.keyvee.detector.engine.Decision` to
`NoteDecision` in the future M3 adapter. Do not make `practice-core` depend on
Android.

### 0.4 Add the Android app shell

Create a minimal but runnable app:

- `PianoCoachApp.kt`
- `MainActivity.kt`
- `di/AppContainer.kt`
- `ui/navigation/AppNavHost.kt` and `Routes.kt`
- `ui/theme/Theme.kt`
- placeholder screens:
  - `ui/library/LibraryScreen.kt`
  - `ui/importflow/ImportScreen.kt`
  - `ui/practice/PracticeScreen.kt`
  - `ui/settings/SettingsScreen.kt`
  - `ui/lab/LabScreen.kt` (debug-only placeholder)
- `ui/permission/MicrophonePermissionGate.kt`
- `AndroidManifest.xml`
- minimal `res/` strings/theme/icon resources

Manifest requirements:

- `<uses-permission android:name="android.permission.RECORD_AUDIO" />`
- **no** `INTERNET` permission
- no broad storage permissions
- single activity, Compose theme

Permission scaffold:

- Request `RECORD_AUDIO` with `ActivityResultContracts.RequestPermission`.
- Show rationale when denied.
- Do not start capture yet.

Navigation:

- Library is the start destination.
- Import, Practice, Settings and debug Lab routes exist.
- Practice route accepts a `songId` argument.
- Use placeholder screens only; M2b/M1b will replace their internals.

Freeze these composable signatures so navigation does not change during
parallel work:

```kotlin
@Composable fun LibraryScreen(
    onImport: () -> Unit,
    onOpenSong: (songId: String) -> Unit
)

@Composable fun ImportScreen(
    onImported: (songId: String) -> Unit,
    onCancel: () -> Unit
)

@Composable fun PracticeScreen(
    songId: String,
    onExit: () -> Unit
)

@Composable fun SettingsScreen(onBack: () -> Unit)
```

### 0.5 Verify and checkpoint

**SDK available — full M0 gate:**

Run:

```powershell
$env:JAVA_HOME='C:\Users\asus\AppData\Local\keyvee-tools\jdk-21.0.13.1+2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"

.\gradlew.bat :chart-core:test --console=plain
.\gradlew.bat :practice-core:test --console=plain
.\gradlew.bat :app:testDebugUnitTest --console=plain
.\gradlew.bat :app:assembleDebug --console=plain
.\gradlew.bat :detector-core:test --console=plain
.\gradlew.bat :detector-cli:test --console=plain
```

If a device/emulator is available, install the debug APK and confirm:

- app launches;
- navigation works;
- mic permission sheet appears;
- denial does not crash;
- no `INTERNET` permission is present.

**SDK missing — pure-Kotlin gate:**

Run only:

```powershell
$env:JAVA_HOME='C:\Users\asus\AppData\Local\keyvee-tools\jdk-21.0.13.1+2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"

.\gradlew.bat :chart-core:test --console=plain
.\gradlew.bat :practice-core:test --console=plain
.\gradlew.bat :detector-core:test --console=plain
.\gradlew.bat :detector-cli:test --console=plain
```

Do not run `:app` tasks in this path; they will fail for the missing SDK.

**Subagent gate:**

- Spawn **M1a and M2a** as soon as the pure-Kotlin contracts compile; they do not
  need the Android SDK.
- Spawn **M2b and M1b** only after `:app:assembleDebug` succeeds.
- Do not block the whole project on the Android SDK.

---

## 5. Shared file ownership

The main agent owns and should not delegate:

- `settings.gradle.kts`
- root `build.gradle.kts`
- `gradle/libs.versions.toml`
- `gradle.properties`
- `app/build.gradle.kts`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/com/keyvee/pianocoach/PianoCoachApp.kt`
- `app/src/main/java/com/keyvee/pianocoach/MainActivity.kt`
- `app/src/main/java/com/keyvee/pianocoach/di/AppContainer.kt`
- `app/src/main/java/com/keyvee/pianocoach/ui/navigation/`
- `app/src/main/java/com/keyvee/pianocoach/ui/theme/`
- `app/src/main/java/com/keyvee/pianocoach/ui/permission/`
- shared contracts:
  - `chart-core/src/main/kotlin/com/keyvee/chart/Chart.kt`
  - `chart-core/src/main/kotlin/com/keyvee/chart/ChartNote.kt`
  - `chart-core/src/main/kotlin/com/keyvee/chart/MidiModels.kt`
  - `practice-core/src/main/kotlin/com/keyvee/practice/PracticeContracts.kt`

Subagents may **read** these files but must not edit them. If a subagent needs a
shared contract change, it must report the request to the main agent.

---

## 6. Parallel workstreams after M0

| Workstream | Start condition | Owner | Write scope | Done gate |
|---|---|---|---|---|
| **M1a — SMF parser + melody extractor** | M0 contracts compile | Subagent A | `chart-core/src/main/kotlin/com/keyvee/chart/**` except shared contract files; `chart-core/src/test/**` | Parser and extractor tests pass; real MIDI fixture yields expected chart. |
| **M2a — PracticeEngine + accuracy** | M0 contracts compile | Subagent B | `practice-core/src/main/kotlin/com/keyvee/practice/**` except shared contract files; `practice-core/src/test/**` | Wait-mode transition tests pass; wrong input does not advance; repeated notes, pause/resume, skip/restart and completion covered. |
| **M2b — Practice UI with fake input** | `:app:assembleDebug` passes | Subagent C | `app/src/main/java/com/keyvee/pianocoach/ui/practice/**`, `app/src/main/java/com/keyvee/pianocoach/ui/components/**` | Compose practice screen works on tablet and phone with a fake chart; correct advances, wrong stays, pause/completion render. |
| **M1b — Import/library/persistence** | `:app:assembleDebug` passes + chart API available | Subagent D | `app/src/main/java/com/keyvee/pianocoach/ui/importflow/**`, `ui/library/**`, `data/**`; corresponding tests | Real MIDI imports, previews, saves, reopens and deletes; library lists songs; importer errors are friendly. |

Recommended start:

- Immediately after M0/contracts: **M1a and M2a in parallel**.
- As soon as the app builds: **M2b and M1b in parallel**, using the frozen chart
  API and a fake chart where needed.
- Agent D may code against the frozen `SmfParser`/`MelodyExtractor` interfaces
  with a stub; final integration waits for Agent A's parser.
- Main agent integrates after each pair.

If only two subagents can run at once, do **M1a + M2a**, then **M2b + M1b**.
If the Android SDK is missing, only **M1a + M2a** are runnable; M2b/M1b wait
for the SDK. This is expected, not a lock.

---

## 7. Subagent briefs

Give each subagent its own brief plus the relevant source-of-truth links. Do not
give one subagent another's write scope.

### Agent A — M1a: SMF parser + melody extractor

**Mission:** Implement the app-facing, pure-Kotlin MIDI pipeline in
`:chart-core`.

**Read:**

- [DESIGN.md](DESIGN.md) §10 (MIDI import and chart generation), §5 FR-2/3/4,
  AC-1/AC-10.
- `chart-core/src/main/kotlin/com/keyvee/chart/Chart.kt` (created by Phase 0)
- `chart-core/src/main/kotlin/com/keyvee/chart/MidiModels.kt` (created by Phase 0)
- Existing CLI manifests for schema compatibility:
  [detector-cli/src/main/kotlin/com/keyvee/cli/Manifest.kt](detector-cli/src/main/kotlin/com/keyvee/cli/Manifest.kt)

**Implement:**

- SMF format 0 and 1, PPQ timing.
- Track chunks, variable-length delta times, running status.
- Note-on (0x90), note-off (0x80), note-on velocity 0 as note-off.
- Tempo meta events (0x51), track name (0x03), time signature (0x58),
  end-of-track (0x2F).
- Safe skipping of SysEx/unknown meta events.
- Clear rejection of format 2, SMPTE timing, truncated/malformed chunks.
- Track metadata: name, channels, note count, min/max/average MIDI, percussion
  flag.
- Melody extraction:
  - group note-ons by onset with a small tolerance;
  - keep highest pitch per group;
  - drop velocity 0, duration < 40 ms, out-of-range MIDI;
  - sort by onset;
  - remove exact duplicates;
  - convert ticks to milliseconds through the tempo map.
- Use the frozen `Chart`, `ChartNote`, `MidiTrackInfo`, `MidiNote`,
  `ParsedMidi`, `SmfParser`, `MelodyExtractor` contracts. Do not rename them.

**Tests required:**

- Format 0 fixture.
- Format 1 fixture.
- Running status.
- Note-on velocity 0.
- Tempo change timeline.
- Percussion exclusion.
- Malformed/truncated file.
- Format 2 rejection.
- SMPTE rejection.
- Chord onset reduces to highest note.
- Empty track handling.
- Duplicate/zero-length filtering.
- Real fixture: first/last chart notes match the expected values.

**Do not:**

- Use `javax.sound.midi` (not available on Android).
- Depend on Android or Compose.
- Edit app UI, Gradle files, shared contracts, detector code or docs.

**Done when:**

```powershell
.\gradlew.bat :chart-core:test --console=plain
```

passes and the report lists changed files, test command/results and any parser
limitations.

---

### Agent B — M2a: PracticeEngine + accuracy tracker

**Mission:** Implement the pure-Kotlin wait-mode practice state machine in
`:practice-core`.

**Read:**

- [DESIGN.md](DESIGN.md) §7.1/7.5/7.6 (core loop, feedback, wait mode),
  §5 FR-8/10/11/12/13, AC-3/4.
- `practice-core/src/main/kotlin/com/keyvee/practice/PracticeContracts.kt` (created by Phase 0)
- `chart-core/src/main/kotlin/com/keyvee/chart/Chart.kt` (created by Phase 0)

**Implement:**

- `PracticeEngine` backed by a `MutableStateFlow<PracticeSnapshot>`.
- Start at the first chart step.
- Falling → listening transition. The UI may animate falling; the engine must
  expose the phase and expected note.
- On `CORRECT`:
  - count first-try only when no previous wrong attempt for this step;
  - advance after the configured advance delay;
  - do not advance on `NONE` or `WRONG`;
  - repeated same-note steps require a new detection event.
- On `WRONG`:
  - count a wrong attempt;
  - keep the same step;
  - expose `heardMidis` for the UI hint.
- On `NONE`:
  - stay listening; optionally support a 2 s hint flag.
- Pause/resume:
  - pause freezes progression;
  - resume re-arms listening.
- Restart resets to step 0 and counters.
- Skip advances without counting first-try correct.
- Completion after the last step; accuracy counters remain available.
- Accept `expectedMidis` sets even though M1a produces monophonic charts.
- Make time/delay injectable or use `runTest` so tests do not sleep.
- No Android, Compose or detector dependency. Map a small `NoteDecision` enum;
  the app adapter will map detector `Decision` later.

**Tests required:**

- start → listening.
- correct → next step.
- wrong → same step, wrong count.
- none → same step.
- first-try accuracy.
- repeated note requires a new event.
- pause/resume.
- restart.
- skip.
- completion.
- multi-note expected set.

**Do not:**

- Edit app UI, Gradle files, shared contracts, detector code or docs.
- Add Android dependencies.

**Done when:**

```powershell
.\gradlew.bat :practice-core:test --console=plain
```

passes and the report lists changed files and test coverage.

---

### Agent C — M2b: Practice UI with fake chart/input

**Mission:** Build the Compose practice screen and ViewModel against the frozen
`PracticeEngine` contract. Use a fake chart and fake detection buttons; no audio.

**Read:**

- [DESIGN.md](DESIGN.md) §7.2/7.3/7.4/7.5/7.6 (screens, layout, responsive,
  feedback, wait mode), FR-7/8/10/11/16/19, AC-6.
- `app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeScreen.kt` (created by Phase 0)
- `app/src/main/java/com/keyvee/pianocoach/ui/navigation/AppNavHost.kt` (created by Phase 0; read-only)
- `app/src/main/java/com/keyvee/pianocoach/di/AppContainer.kt` (created by Phase 0; read-only)
- `practice-core/src/main/kotlin/com/keyvee/practice/PracticeContracts.kt` (created by Phase 0)
- `chart-core/src/main/kotlin/com/keyvee/chart/Chart.kt` (created by Phase 0)

**Implement:**

- `PracticeViewModel` collecting `PracticeEngine.state`.
- Collect with `collectAsStateWithLifecycle` (or equivalent lifecycle-aware
  collection), not a raw infinite `collect`.
- Compose practice screen:
  - top bar with close, title, note progress, pause;
  - falling lane with active and upcoming notes;
  - piano keyboard Canvas with highlighted expected key;
  - hit line;
  - status strip with expected note name, first-try accuracy, listening state;
  - pause overlay: resume/restart/skip/settings/quit;
  - completion summary: first-try accuracy, wrong attempts, replay/exit;
  - wrong hint: “Heard D4 — expected C#4”;
  - no-detection hint after 2 s: “Play C#4”.
- Responsive layout:
  - tablet: ~4-octave keyboard window;
  - phone: ~2-octave window, compact top bar, auto-scroll to active note;
  - practice locked to landscape.
- Accessibility:
  - content descriptions for keys/note bars;
  - color plus icon/text feedback;
  - light haptic on correct.
- Fake chart:
  - hardcode 10–15 notes covering C3–C6 and a repeated note;
  - provide fake Correct/Wrong/None buttons in debug builds only.
- If Agent B's `PracticeEngine` is not ready yet, code against the interface
  with a small fake implementation; do not block on B.
- Do not implement real microphone capture, MIDI import, Room or detector wiring.

**Tests/manual checks:**

- App builds and practice screen renders on a tablet and phone emulator.
- Correct advances; wrong stays with hint; pause/resume; restart; skip;
  completion.
- No clipped controls at compact width.
- Use Compose previews or UI tests where practical.

**Do not:**

- Edit `AppNavHost`, `AppContainer`, Gradle files, shared contracts, detector
  code, library/import or docs.
- Add an `INTERNET` permission.

**Done when:**

```powershell
.\gradlew.bat :app:assembleDebug --console=plain
.\gradlew.bat :app:testDebugUnitTest --console=plain
```

passes and a manual/emulator check confirms the full fake-input loop.

---

### Agent D — M1b: Import, library, persistence

**Mission:** Implement the MIDI import flow, preview, Room persistence, DataStore
settings and song library against the frozen chart API.

**Read:**

- [DESIGN.md](DESIGN.md) §10.5/10.6 (import UX/errors), §11 (Room/DataStore/
  files/privacy), FR-1/3/5/6/14, AC-1/AC-7/AC-10.
- `chart-core/src/main/kotlin/com/keyvee/chart/Chart.kt` (created by Phase 0)
- `chart-core/src/main/kotlin/com/keyvee/chart/MidiModels.kt` (created by Phase 0)
- `app/src/main/java/com/keyvee/pianocoach/ui/library/LibraryScreen.kt` (created by Phase 0)
- `app/src/main/java/com/keyvee/pianocoach/ui/importflow/ImportScreen.kt` (created by Phase 0)
- `app/src/main/java/com/keyvee/pianocoach/di/AppContainer.kt` (created by Phase 0; read-only)

**Implement:**

- SAF `ActivityResultContracts.OpenDocument` with MIDI MIME types and `*/*`
  fallback; validate `.mid`/`.midi`.
- Copy the selected file to app-private storage.
- Parse on `Dispatchers.IO`; show progress/errors.
- Track picker with metadata and a sensible default:
  - name contains melody/lead/vocal/right hand/theme;
  - highest average pitch with >=10 notes;
  - most notes.
- Preview: count, pitch range, first 8 note names, estimated practice length.
- Save to Room:
  - `songs` and `practice_sessions` entities per DESIGN §11.1;
  - chart JSON in the song row;
  - original MIDI in `files/songs/<songId>.mid`.
- DataStore settings:
  - input gain, fall speed, show note names, note threshold, lab flag,
    last song id.
- Library: list, open, delete; empty state; import action.
- Friendly errors from DESIGN §10.6.
- Expose repository/ViewModel APIs so the main agent can wire the imported
  `Chart` into the practice route. Do not edit `AppNavHost` or `AppContainer`.
- No audio capture, no lab ZIP export.

**Tests:**

- Manifest/SAF contract or repository tests where practical.
- Room DAO tests (in-memory).
- Import preview/error mapping tests.
- Library open/delete behavior.

**Do not:**

- Edit `AppNavHost`, `AppContainer`, Gradle files, shared contracts, detector
  code, practice UI or docs.
- Add `INTERNET` or broad storage permissions.

**Done when:**

```powershell
.\gradlew.bat :app:testDebugUnitTest --console=plain
.\gradlew.bat :app:assembleDebug --console=plain
```

passes and a real MIDI file imports, previews, saves, reopens and deletes.

---

### Common subagent report format

Every subagent must return:

1. Files changed, grouped by module.
2. Tests/checks run with exact commands and results.
3. Any shared-contract change requests (do not apply them yourself).
4. Known limitations or follow-ups.
5. Confirmation that it did not edit files outside its assigned scope.

---

## 8. Main-agent integration after subagents

1. Review each subagent diff; reject changes outside its write scope.
2. Resolve contract mismatches in the shared files yourself.
3. Wire:
   - `SmfParser` + `MelodyExtractor` into the import repository;
   - `PracticeEngine` into `PracticeViewModel`;
   - imported `Chart` into the practice route;
   - placeholder screens replaced by subagent screens via navigation.
4. Run the full gate:

```powershell
$env:JAVA_HOME='C:\Users\asus\AppData\Local\keyvee-tools\jdk-21.0.13.1+2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"

.\gradlew.bat :chart-core:test --console=plain
.\gradlew.bat :practice-core:test --console=plain
.\gradlew.bat :app:testDebugUnitTest --console=plain
.\gradlew.bat :app:assembleDebug --console=plain
.\gradlew.bat :detector-core:test --console=plain
.\gradlew.bat :detector-cli:test --console=plain
```

5. If an emulator/device is available, install and manually test:
   - import a real MIDI;
   - preview track choice;
   - save and reopen;
   - practice with fake correct/wrong input;
   - tablet and phone layouts;
   - permission denial.
6. Update `PROGRESS.md` / `README.md` only after the integrated build passes.
7. Do **not** start M3 audio capture in this phase unless the user explicitly
   expands the scope.

---

## 9. Definition of done for this phase

- `:chart-core` parses format 0/1 PPQ MIDI, extracts a monophonic melody chart,
  and rejects format 2/SMPTE/malformed input with friendly errors.
- `:practice-core` implements wait mode, accuracy, pause/resume, restart, skip
  and completion with passing unit tests.
- `:app` launches, navigates, requests mic permission and shows no `INTERNET`
  permission.
- Practice screen works on tablet and phone with a fake chart and fake input.
- Import/library persists real MIDI and reopens it.
- No detector regression: 84 existing tests still pass.
- All new modules/app tests pass.
- No M3 audio capture or M4 lab ZIP export is claimed as done.
- **No-SDK fallback done:** `:chart-core` and `:practice-core` plus M1a/M2a are
  complete and tested; `:app`, M2b and M1b are explicitly deferred until the
  SDK is installed.

---

## 10. What not to do

- Do not tune the detector in this phase.
- Do not change `DetectorConfig` thresholds or `NoteVerifier` policy.
- Do not make polyphonic UI/product scope a blocker.
- Do not build M3 audio capture before M2 works with fake input.
- Do not build a second navigation graph or `AppContainer` in a subagent.
- Do not edit another subagent's files.
- Do not add network/cloud/ML dependencies.
- Do not discard the existing uncommitted work.
- Do not claim device/real-room accuracy without a device/real-room test.

---

## 11. Installing the Android SDK (if missing)

This is an environment fix, not a repository dependency. Install the SDK outside
the repo, then point Gradle at it.

1. Download the Android command-line tools from
   <https://developer.android.com/studio#command-line-tools-only>.
2. Unzip them under:

```text
%LOCALAPPDATA%\Android\Sdk\cmdline-tools\latest\
```

3. Install the required packages:

```powershell
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
& "$sdk\cmdline-tools\latest\bin\sdkmanager.bat" --sdk_root="$sdk" `
  "platform-tools" "platforms;android-36" "build-tools;36.0.0"
& "$sdk\cmdline-tools\latest\bin\sdkmanager.bat" --sdk_root="$sdk" --licenses
```

4. Either set `ANDROID_HOME`:

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
```

or create `local.properties` at the repo root:

```properties
sdk.dir=C\:\\Users\\asus\\AppData\\Local\\Android\\Sdk
```

5. Re-run:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --console=plain
```

If the SDK is installed somewhere else, use that path in `local.properties`.
Do not commit machine-specific `local.properties`.

---

## 12. Final report format

When the phase is complete, report:

1. Modules and files added/changed.
2. Build/test commands and exact results.
3. What works on emulator/device.
4. What is intentionally not done (M3/M4/M5).
5. Any deviations from `DESIGN.md`, with justification.
6. Any known risks or follow-up items.
7. The next recommended milestone (M3 AudioRecord integration).
