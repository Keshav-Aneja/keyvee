# Implementation Prompt — Full Monophonic + Polyphonic v1 + M5 Release

## How to use this prompt

Paste this document into a coding-agent thread rooted at `E:\keyvee`.

This is the final v1 implementation prompt. It assumes:

- M0, M1a, M2a and M2b are complete and committed at `35b17f2`;
- `:app:assembleDebug` succeeds;
- all currently existing tests pass (168 total);
- the Android SDK is installed and `local.properties` points to it.

The main agent owns M1 remainder, shared contracts, integration and release
packaging. Parallel subagents own disjoint implementation slices. Do not start
real audio or release packaging until the app base is green.

Goal:

```text
monophonic + polyphonic MIDI import
  -> mono/chord practice UI
  -> real AudioRecord detector integration
  -> lab/calibration/export
  -> M5 polish
  -> signed release APK installable on the target tablet
```

---

## 1. Current state

Verified baseline:

- Modules: `:detector-core`, `:detector-cli`, `:chart-core`, `:practice-core`,
  `:app`.
- `:app:assembleDebug` succeeds.
- 168 tests pass:
  - 66 detector-core
  - 18 detector-cli
  - 29 chart-core
  - 13 practice-core
  - 42 app
- Detector supports monophonic + guided polyphonic expected sets.
- Current corpora:
  - synthetic monophonic 273/273
  - synthetic chords 15/15
  - real scales 15/15 each
  - Ode to Joy 120/120
  - Für Elise 71/72
  - Moonlight 46/46
  - Chopin 34/34
  - Pathétique 36/37
  - Liszt Consolation No. 3 46/46
- Current gaps:
  - M1 settings UI is a placeholder; practice session persistence is not wired.
  - No `AudioRecord`; practice uses fake correct/wrong input.
  - No real polyphonic MIDI import mode; `MonophonicMelodyExtractor` keeps only
    the highest note per onset.
  - Practice falling lane is single-bar; keyboard highlights expected sets.
  - No chord-specific accuracy/session metrics.
  - Lab screen is a placeholder; no recorder, clips or ZIP export.
  - No release signing/packaging; debug APK only.

---

## 2. Scope and non-negotiables

### In scope

- Finish M1 remainder: settings UI, apply settings, persist sessions.
- Full monophonic **and** polyphonic chart import and practice.
- M3 real audio capture and detector integration for both modes.
- M4 lab mode, calibration, labels, clips, ZIP export/share.
- M5 responsive/polish/accessibility/error handling/performance.
- Release signing, release build, APK artifact and tablet install evidence.

### Out of scope

- Open-ended transcription (“what is the piano playing?”).
- Rhythm/tempo grading, flow mode or metronome.
- MIDI input, cloud, accounts, social, iOS.
- Song licensing/store.
- ML/source separation.
- Play Store listing/policy work; v1 is a personal sideloaded APK.

### Non-negotiables

- Do not change detector thresholds/verifier behavior unless a failing test
  proves a required adapter bug; detector is validated.
- Preserve monophonic behavior exactly for single-note chart steps.
- No `INTERNET` permission.
- No app-generated audio during practice.
- One `AudioRecord` stream at a time.
- No Hilt; use `AppContainer`.
- Subagents do not commit or push; main agent integrates.
- Disjoint write sets only.
- No fake “success” without a real APK and real-device evidence.

---

## 3. Source-of-truth links

Existing files:

| File | Why |
|---|---|
| [DESIGN.md](DESIGN.md) | Product contract, FR/NFR/AC, audio, data, lab, M3–M5. |
| [PROGRESS.md](PROGRESS.md) | Current status; update after integration/release. |
| [IMPLEMENTATION_PROMPT.md](IMPLEMENTATION_PROMPT.md) | M0/M1/M2 contracts and briefs. |
| [IMPLEMENTATION_PROMPT_M1_M3_M4.md](IMPLEMENTATION_PROMPT_M1_M3_M4.md) | Earlier M1/M3/M4 plan; this prompt supersedes it for full v1. |
| [README.md](README.md) | Build commands/results. |
| [IMPROVEMENTS.md](IMPROVEMENTS.md) | Detector history/trade-offs. |
| [app/build.gradle.kts](app/build.gradle.kts) | Android config, dependencies, release build. |
| [gradle/libs.versions.toml](gradle/libs.versions.toml) | Version catalog. |
| [app/src/main/AndroidManifest.xml](app/src/main/AndroidManifest.xml) | Permissions/FileProvider/lab gating. |
| [app/src/main/java/com/keyvee/pianocoach/di/AppContainer.kt](app/src/main/java/com/keyvee/pianocoach/di/AppContainer.kt) | Manual DI. |
| [app/src/main/java/com/keyvee/pianocoach/data/AppDataLayer.kt](app/src/main/java/com/keyvee/pianocoach/data/AppDataLayer.kt) | Room/DataStore/repositories. |
| [app/src/main/java/com/keyvee/pianocoach/data/SettingsRepository.kt](app/src/main/java/com/keyvee/pianocoach/data/SettingsRepository.kt) | Settings. |
| [app/src/main/java/com/keyvee/pianocoach/data/SongRepository.kt](app/src/main/java/com/keyvee/pianocoach/data/SongRepository.kt) | Songs/sessions. |
| [app/src/main/java/com/keyvee/pianocoach/data/PracticeSessionEntity.kt](app/src/main/java/com/keyvee/pianocoach/data/PracticeSessionEntity.kt) | Session schema. |
| [app/src/main/java/com/keyvee/pianocoach/ui/importflow/ImportScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/importflow/ImportScreen.kt) | Import UI/track picker/preview. |
| [app/src/main/java/com/keyvee/pianocoach/ui/importflow/ImportViewModel.kt](app/src/main/java/com/keyvee/pianocoach/ui/importflow/ImportViewModel.kt) | Import state. |
| [app/src/main/java/com/keyvee/pianocoach/ui/library/LibraryScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/library/LibraryScreen.kt) | Library. |
| [app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeViewModel.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeViewModel.kt) | Practice state/fake input. |
| [app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeScreen.kt) | Practice UI. |
| [app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeFallingLane.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeFallingLane.kt) | Falling lane; currently single-bar. |
| [app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeDemo.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeDemo.kt) | Demo fake engine. |
| [app/src/main/java/com/keyvee/pianocoach/ui/settings/SettingsScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/settings/SettingsScreen.kt) | Placeholder settings. |
| [app/src/main/java/com/keyvee/pianocoach/ui/lab/LabScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/lab/LabScreen.kt) | Placeholder lab. |
| [app/src/main/java/com/keyvee/pianocoach/ui/navigation/AppNavHost.kt](app/src/main/java/com/keyvee/pianocoach/ui/navigation/AppNavHost.kt) | Navigation. |
| [chart-core/src/main/kotlin/com/keyvee/chart/Chart.kt](chart-core/src/main/kotlin/com/keyvee/chart/Chart.kt) | Chart model. |
| [chart-core/src/main/kotlin/com/keyvee/chart/ChartNote.kt](chart-core/src/main/kotlin/com/keyvee/chart/ChartNote.kt) | Expected sets. |
| [chart-core/src/main/kotlin/com/keyvee/chart/MonophonicMelodyExtractor.kt](chart-core/src/main/kotlin/com/keyvee/chart/MonophonicMelodyExtractor.kt) | Mono extractor. |
| [chart-core/src/main/kotlin/com/keyvee/chart/MidiTrackSelector.kt](chart-core/src/main/kotlin/com/keyvee/chart/MidiTrackSelector.kt) | Track metadata/defaults. |
| [practice-core/src/main/kotlin/com/keyvee/practice/PracticeContracts.kt](practice-core/src/main/kotlin/com/keyvee/practice/PracticeContracts.kt) | Practice API. |
| [practice-core/src/main/kotlin/com/keyvee/practice/WaitModePracticeEngine.kt](practice-core/src/main/kotlin/com/keyvee/practice/WaitModePracticeEngine.kt) | Wait-mode engine. |
| [detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorEngine.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorEngine.kt) | Audio/detection core. |
| [detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectionEvent.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectionEvent.kt) | Decision/sets/scores. |
| [detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorConfig.kt](detector-core/src/main/kotlin/com/keyvee/detector/engine/DetectorConfig.kt) | Sample rate/gain/T_NOTE/windows. |
| [detector-cli/src/main/kotlin/com/keyvee/cli/Replay.kt](detector-cli/src/main/kotlin/com/keyvee/cli/Replay.kt) | Block/timestamp reference. |

Future paths are written as inline code below; create them in the phase that
owns them.

---

## 4. Polyphonic design contract

The detector already supports expected note sets. The product layer must catch
up.

### 4.1 Chart model

Extend `:chart-core` without breaking existing mono charts:

```kotlin
enum class ChartMode { MONOPHONIC, POLYPHONIC }

data class Chart(
    val version: Int = 2,
    val songId: String,
    val title: String,
    val sourceFile: String,
    val trackIndex: Int,
    val trackIndices: List<Int> = listOf(trackIndex),
    val trackName: String?,
    val mode: ChartMode = ChartMode.MONOPHONIC,
    val notes: List<ChartNote>
)
```

Keep `ChartNote` compatible:

```kotlin
data class ChartNote(
    val index: Int,
    val midi: Int,                 // highest/primary note for compatibility
    val expectedMidis: List<Int> = listOf(midi), // every expected chord tone
    val startMs: Long,
    val durationMs: Long,
    val velocity: Int
)
```

For a polyphonic step:

- `expectedMidis` is sorted, distinct and limited to
  `DetectorConfig.maxExpectedNotes` (12).
- `midi` is the highest expected note (melody/legacy display).
- `velocity` is the maximum velocity in the cluster.
- `durationMs` is the maximum duration in the cluster.

### 4.2 Extractors

- `MonophonicMelodyExtractor` remains exactly as-is.
- Add `PolyphonicMelodyExtractor`:
  - accepts one or more selected track indices;
  - groups note-ons whose start times are within 10 ms;
  - keeps all playable notes in the cluster;
  - drops velocity 0, duration <40 ms and out-of-range MIDI;
  - deduplicates pitch;
  - caps at 12 notes, keeping the strongest/lowest? Define and test:
    prefer lowest + highest + highest velocities; never silently produce an
    invalid chart.
  - converts ticks/ms through the existing parser data.
- Import UI mode:
  - **Melody (monophonic)** — one track, highest note per onset, current behavior.
  - **Full piano (polyphonic)** — one or more non-percussion tracks; default all
    non-percussion tracks for two-hand MIDI; show selected track count.
  - Preview shows step count, note count, max chord size, range, first 8 steps.
- If the selected track set has no playable notes, show the DESIGN error.

### 4.3 Practice domain

Extend `:practice-core`:

- `PracticeSnapshot` adds:
  - `missingMidis: List<Int>`
  - `extraMidis: List<Int>`
  - `toneCorrect: Int`
  - `toneTotal: Int`
- For each step:
  - `toneTotal += expectedMidis.size` when the step is first evaluated;
  - on CORRECT, `toneCorrect += expectedMidis.size`;
  - on WRONG, `toneCorrect += detectedMidis ∩ expectedMidis`;
  - do not double-count a solved step.
- First-try step accuracy remains step-level; chord tone recall is separate.
- `NONE` does not advance and does not count a tone.
- Extras are reported but do not reject a correct chord (detector policy).
- Chord steps with one expected note behave exactly like mono steps.

### 4.4 Practice UI

- `PracticeFallingLane` renders one bar per `expectedMidis` for each active and
  upcoming step, aligned to the piano keys.
- Keyboard highlights every expected MIDI note.
- Status strip shows `C4 + E4 + G4` (or a compact chord label) and note count.
- Wrong hint shows heard notes and missing/extra sets:
  `Heard D4 — expected C4, E4, G4`.
- Pause/completion remains unchanged.
- Completion summary shows:
  - first-try step accuracy,
  - chord-tone recall,
  - wrong attempts.
- Monophonic chart UI must look and behave exactly like the current screen.

### 4.5 Persistence and sessions

- `SongEntity` stores chart mode (or infer from `Chart.mode`).
- `PracticeSessionEntity` adds `toneCorrect` and `toneTotal`:
  - bump Room version 1 → 2 with an auto-migration or explicit migration;
  - test the migration;
  - export the updated schema.
- One session row per completed run; no duplicates on recomposition/rotation.

### 4.6 Lab mode

- Lab event records include expected/detected/missing/extra sets.
- Guided tests include mono notes and chords:
  - C major, G major, A minor triads;
  - C3/E3/G3/C4 etc.;
  - first 20 steps of a mono chart and a poly chart.
- Labels work for chord false-positive/false-negative.
- Log shows note count and chord size.

---

## 5. Release and M5 requirements

### 5.1 M5 polish

- Tablet and phone landscape layouts; no clipped controls.
- Practice locks landscape; library/import/settings may rotate.
- Accessibility:
  - content descriptions for keys, bars and feedback;
  - color plus icon/text;
  - haptics do not require `VIBRATE` unless custom patterns;
  - readable at larger font scales.
- Error handling:
  - permission denial;
  - audio initialization failure;
  - audio route change;
  - app background/pause;
  - malformed MIDI;
  - storage/database failure;
  - no crashes.
- Performance:
  - 60 fps UI;
  - cold start <2 s;
  - MIDI import <2 s;
  - memory <150 MB during practice;
  - APK <20 MB;
  - no audio dropouts in 15 minutes;
  - CPU/battery measured on the target tablet.
- No `INTERNET` permission; airplane-mode check.
- Debug correct/wrong controls only in debug.
- Lab mode hidden in release behind Settings → About tap 7 times or a
  developer long-press.

### 5.2 Release signing/packaging

- Bump `versionCode` to 1 and `versionName` to `1.0.0` (or a documented value).
- Create a release signing config:
  - use an existing user keystore if present;
  - otherwise generate a local keystore outside the repo, e.g.
    `%USERPROFILE%\.keyvee\keyvee-release.jks`;
  - store `keystore.properties` at the repo root and gitignore it;
  - never commit the keystore or passwords.
  - Example generation:

```powershell
$keystore = "$env:USERPROFILE\.keyvee\keyvee-release.jks"
New-Item -ItemType Directory -Force (Split-Path $keystore) | Out-Null
keytool -genkeypair -v -keystore $keystore -alias keyvee `
  -keyalg RSA -keysize 2048 -validity 10000 `
  -storepass "<STORE_PASS>" -keypass "<STORE_PASS>" `
  -dname "CN=Keyvee, OU=Personal, O=Keyvee, C=IN"
```

  `keystore.properties`:

```properties
storeFile=C\:\\Users\\asus\\.keyvee\\keyvee-release.jks
storePassword=<STORE_PASS>
keyAlias=keyvee
keyPassword=<STORE_PASS>
```
- Enable R8/resource shrinking if needed to meet the size target; add keep rules
  for Room/kotlinx.serialization/Compose as required and test the release build.
- Build:

```powershell
.\gradlew.bat :app:assembleRelease --console=plain
```

- Copy the signed APK to `dist/Keyvee-1.0.0.apk` (dist gitignored).
- Verify:
  - `apksigner verify --verbose dist/Keyvee-1.0.0.apk`
  - `apkanalyzer manifest permissions dist/Keyvee-1.0.0.apk` → no INTERNET
  - `apkanalyzer apk summary dist/Keyvee-1.0.0.apk` → minSdk 26, target 36
  - `Get-FileHash -Algorithm SHA256 dist/Keyvee-1.0.0.apk`
  - If these are not on `PATH`, use
    `$env:ANDROID_HOME\build-tools\36.0.0\apksigner.bat` and
    `$env:ANDROID_HOME\cmdline-tools\latest\bin\apkanalyzer.bat`.
- Install on the target tablet:

```powershell
& "$env:ANDROID_HOME\platform-tools\adb.exe" devices
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r dist/Keyvee-1.0.0.apk
```

- Launch and run the real-device acceptance checklist.
- Report the APK path, SHA-256, version, device model, install result and test
  results.

---

## 6. Phase 0 — Main agent

Do **not** delegate this phase.

### 6.1 Baseline

```powershell
$env:JAVA_HOME='C:\Users\asus\AppData\Local\keyvee-tools\jdk-21.0.13.1+2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"

.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest `
  :chart-core:test :practice-core:test `
  :detector-core:test :detector-cli:test --console=plain
```

### 6.2 M1 remainder

- Real `SettingsScreen`: input gain, fall speed, note names, `T_NOTE`, lab mode.
- Apply settings to `PracticeConfig`, labels and detector config.
- Persist one `PracticeSessionEntity` per completion; add chord tone fields.
- Fix any library/import/preview gaps.

### 6.3 Shared contracts

Create:

- `app/src/main/java/com/keyvee/pianocoach/audio/AudioContracts.kt`
- `app/src/main/java/com/keyvee/pianocoach/lab/LabContracts.kt`
- `app/src/main/java/com/keyvee/pianocoach/audio/DetectorSession.kt`

Reuse the `AudioCapture`/`DetectorSession` contracts from
`IMPLEMENTATION_PROMPT_M1_M3_M4.md`, but ensure they carry `expectedMidis` sets.

### 6.4 Release scaffolding

- Add release signing config and `keystore.properties` loading.
- Add `dist/` and secrets to `.gitignore`.
- Prepare `AndroidManifest.xml` FileProvider entry and `res/xml/file_paths.xml`.
- Set versionCode/versionName.

### 6.5 Verify

Do not spawn subagents until debug build, unit tests and contract compilation
pass.

---

## 7. Parallel workstreams

| Workstream | Start | Depends | Owner | Write scope | Done gate |
|---|---|---|---|---|---|
| **P1 — Poly chart/import** | Phase 0 | Chart contract | Subagent P1 | `chart-core/**`, import UI/VM for mode/track selection | Mono + poly import tests; chord preview; existing mono charts unchanged. |
| **P2 — Poly practice domain** | Phase 0 | Practice contract | Subagent P2 | `practice-core/**`, practice ViewModel state/metrics | Chord snapshot, tone recall, missing/extra tests; mono behavior unchanged. |
| **P3 — Poly practice UI** | P1/P2 contracts | Chart + practice sets | Subagent P3 | `ui/practice/PracticeFallingLane.kt`, `PracticeScreen.kt`, components | Multi-bar chords, chord hints, completion tone recall; mono UI unchanged. |
| **M3-A — Audio capture** | Phase 0 | Audio contracts | Subagent M3A | `audio/**` except contracts | `AudioRecord`, fallback, PCM16, detector session, tests. |
| **M3-B — Practice audio** | M3-A interface + P2 contract | Phase 0 | Subagent M3B | `audio/PracticeAudioCoordinator.kt`, practice lifecycle wiring | Real events advance mono/poly practice; pause/route/permission tests. |
| **M4-C — Lab data/export** | Phase 0 | Lab contracts | Subagent M4C | `lab/**` except contracts, FileProvider integration request | ZIP + WAV + JSON; labels; tests. |
| **M4-D — Lab UI/calibration** | M3-A + M4-C contract | Phase 0 | Subagent M4D | `ui/lab/**`, `lab/LabViewModel.kt` | Live monitor, mono/chord tests, labels, calibration, export/share. |
| **M5-A — Polish** | M3/M4 interfaces | Phase 0 | Subagent M5A | responsive layouts, accessibility, error states, performance fixes | Tablet/phone, accessibility, error tests, 60 fps/latency evidence. |

Main agent owns release signing/packaging, AndroidManifest, AppContainer,
navigation, shared contracts and final integration.

Recommended order:

1. P1 + P2 + M3-A + M4-C in parallel after Phase 0.
2. P3 + M3-B + M4-D in parallel once their contracts/interfaces exist.
3. M5-A after P3/M3-B/M4-D stabilize.
4. Main release packaging and real-device acceptance last.

If fewer agents are available: P1 → P2 → P3 → M3-A → M3-B → M4-C → M4-D →
M5-A.

---

## 8. Subagent briefs

### P1 — Polyphonic chart + import

**Read:** [DESIGN.md](DESIGN.md) §10, [Chart.kt](chart-core/src/main/kotlin/com/keyvee/chart/Chart.kt),
[MonophonicMelodyExtractor.kt](chart-core/src/main/kotlin/com/keyvee/chart/MonophonicMelodyExtractor.kt),
[ImportScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/importflow/ImportScreen.kt),
[ImportViewModel.kt](app/src/main/java/com/keyvee/pianocoach/ui/importflow/ImportViewModel.kt).

**Implement:**

- `ChartMode`, `trackIndices`, `mode` with backward-compatible defaults.
- `PolyphonicMelodyExtractor` and tests.
- Import mode selector (Melody / Full piano).
- Poly track selection (one or more non-percussion tracks; default all).
- Preview: steps, notes, max chord size, range, first 8 steps.
- Mono path unchanged; explicit regression tests.

**Done:** `:chart-core:test :app:testDebugUnitTest` pass; a real multi-track MIDI
imports as a poly chart; mono import still matches the old chart.

---

### P2 — Polyphonic practice domain

**Read:** [PracticeContracts.kt](practice-core/src/main/kotlin/com/keyvee/practice/PracticeContracts.kt),
[WaitModePracticeEngine.kt](practice-core/src/main/kotlin/com/keyvee/practice/WaitModePracticeEngine.kt),
[PracticeSessionEntity.kt](app/src/main/java/com/keyvee/pianocoach/data/PracticeSessionEntity.kt).

**Implement:**

- `missingMidis`, `extraMidis`, `toneCorrect`, `toneTotal` in snapshots.
- Chord-aware accuracy/recall accounting.
- Room session fields + migration.
- Tests for mono/chord, partial chord, extras, repeated notes.

**Done:** mono tests unchanged; chord metrics correct; Room migration test passes.

---

### P3 — Polyphonic practice UI

**Read:** [PracticeScreen.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeScreen.kt),
[PracticeFallingLane.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeFallingLane.kt),
[PracticeViewModel.kt](app/src/main/java/com/keyvee/pianocoach/ui/practice/PracticeViewModel.kt).

**Implement:**

- Multi-bar falling lane per expected set.
- Keyboard highlight all expected notes.
- Chord status/hint labels and missing/extra hints.
- Completion chord-tone recall.
- Tablet/phone layout for multiple bars.
- Compose tests/previews.

**Done:** a poly chart with triads renders/advances correctly; mono screen
regression tests pass.

---

### M3-A — Audio capture + detector session

Use the detailed brief in
[IMPLEMENTATION_PROMPT_M1_M3_M4.md](IMPLEMENTATION_PROMPT_M1_M3_M4.md), with one
addition: `DetectorSession.setExpected` must pass full expected sets, not just a
single MIDI note.

**Done:** `AudioRecord` capture, 48/44.1k fallback, PCM16/block/timestamps,
detector session tests, real-device input-level check.

---

### M3-B — Practice audio integration

Use the detailed brief in
[IMPLEMENTATION_PROMPT_M1_M3_M4.md](IMPLEMENTATION_PROMPT_M1_M3_M4.md), with
polyphonic support:

- expected sets from `PracticeSnapshot.expectedMidis`;
- map `DetectionEvent.detectedMidis/missingMidis/extraMidis` into `DetectionInput`;
- no single-note assumptions;
- gate events by phase and step generation.

**Done:** real mono and chord detection drive practice; pause/route/permission
handling; fake-input debug path remains.

---

### M4-C — Lab data/export

Use the detailed brief in
[IMPLEMENTATION_PROMPT_M1_M3_M4.md](IMPLEMENTATION_PROMPT_M1_M3_M4.md), with:

- expected/detected/missing/extra sets in each log event;
- chord-size/note-count fields;
- WAV clips and ZIP export;
- FileProvider request to main agent;
- no audio upload.

**Done:** ZIP contains `session.json` + WAVs; labels/events correct; clear works.

---

### M4-D — Lab UI/calibration

Use the detailed brief in
[IMPLEMENTATION_PROMPT_M1_M3_M4.md](IMPLEMENTATION_PROMPT_M1_M3_M4.md), with:

- mono and chord guided sequences;
- chord labels;
- live monitor showing expected/detected sets;
- calibration on single notes;
- export/share/clear UI.

**Done:** AC-7 manually verified; lab hidden in release.

---

### M5-A — Polish

**Read:** [DESIGN.md](DESIGN.md) §7, §15, §16, §17, [PROGRESS.md](PROGRESS.md).

**Implement/fix:**

- Tablet/phone layouts, font scale, landscape behavior.
- Content descriptions, color-plus-icon, haptics.
- Permission/audio/MIDI/storage error states.
- Background/pause stop capture; resume re-arm.
- 60 fps, cold start/import timing, memory, APK size.
- Debug controls hidden in release; lab hidden behind developer gesture.
- Accessibility/performance test evidence.

**Done:** M5 checklist passes; release build remains stable.

---

## 9. Main integration and release

1. Review subagent diffs and integrate in order: P1 → P2 → P3 → M3A → M3B →
   M4C → M4D → M5A.
2. Wire `AppContainer`, navigation, settings, session save, audio factory,
   detector config, lab recorder/exporter.
3. Add FileProvider and `file_paths.xml`.
4. Run the full gate:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest `
  :chart-core:test :practice-core:test `
  :detector-core:test :detector-cli:test --console=plain
```

5. Run the real-device checklist for mono and poly.
6. Build/sign release:

```powershell
.\gradlew.bat :app:assembleRelease --console=plain
```

7. Copy and verify APK:

```powershell
New-Item -ItemType Directory -Force dist | Out-Null
Copy-Item app/build/outputs/apk/release/app-release.apk dist/Keyvee-1.0.0.apk -Force
Get-FileHash -Algorithm SHA256 dist/Keyvee-1.0.0.apk
```

8. Install on tablet:

```powershell
& "$env:ANDROID_HOME\platform-tools\adb.exe" devices
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r dist/Keyvee-1.0.0.apk
```

9. Update `PROGRESS.md`/`README.md` with final release evidence.

---

## 10. Acceptance checklist

### Polyphonic product

- [ ] Mono import still produces the same top-note chart.
- [ ] Poly import produces chord steps with sorted `expectedMidis`.
- [ ] Poly preview shows note/chord counts.
- [ ] Falling lane shows multiple bars for chord steps.
- [ ] Keyboard highlights every expected note.
- [ ] Correct chord advances; partial chord does not.
- [ ] Extras are reported but a complete chord still advances.
- [ ] Completion shows first-try step accuracy and chord-tone recall.
- [ ] Session row persists both metrics.

### Mono product

- [ ] Existing mono import/practice UI behavior unchanged.
- [ ] Existing detector corpora unchanged.
- [ ] Real single-note detection works on device.

### M3

- [ ] `AudioRecord` starts/stops correctly.
- [ ] 48/44.1k fallback.
- [ ] UNPROCESSED/MIC fallback.
- [ ] Input gain/T_NOTE settings applied.
- [ ] Pause/background stops capture.
- [ ] Resume re-arms.
- [ ] Route change recovers.
- [ ] p95 ≤150 ms.

### M4

- [ ] Live monitor.
- [ ] Mono/chord guided tests.
- [ ] Labels.
- [ ] 1.5 s audio clips.
- [ ] Calibration/`T_NOTE`.
- [ ] ZIP export/share.
- [ ] Clear data.

### M5/release

- [ ] Tablet and phone layouts.
- [ ] Accessibility.
- [ ] Error handling.
- [ ] Performance targets.
- [ ] No `INTERNET`.
- [ ] Release signed and verified.
- [ ] Release APK installed on target tablet.
- [ ] Lab hidden in release.
- [ ] Debug fake controls absent in release.

---

## 11. Final report format

Report:

1. Modules/files added/changed.
2. Exact build/test commands/results.
3. Mono and poly chart fixtures tested.
4. Real-device model and M3/M4 results.
5. Release APK path, SHA-256, version, size.
6. `apkanalyzer` permission/minSdk/target output.
7. Tablet install result and acceptance checklist.
8. Known limitations/remaining risks.
9. Confirmation that no detector regression, no INTERNET, no audio upload.
