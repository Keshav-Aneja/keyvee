"""Render two Für Elise excerpts from MIDI with real Salamander piano samples.

The excerpts are corpus fixtures, not human performances:

* opening: the first note-on and the following 15 seconds of note events
* poly:    note events with onsets in [55 s, 70 s) of the same MIDI file

Note-ons within 40 ms of the first onset of a group form one chord step. Both
audio clips use a 300 ms leading silence pad, 48 kHz mono, and exact labels
derived from the MIDI. The full chord chart and a melody-only chart are written
for each clip; the melody chart is a stress test over polyphonic audio, not a
monophonic acceptance gate.
"""

from __future__ import annotations

import argparse
import json
import shutil
import urllib.request
from collections import Counter, defaultdict, deque
from dataclasses import dataclass
from pathlib import Path

import mido
import numpy as np
import soundfile as sf


OUTPUT_RATE = 48_000
PAD_SECONDS = 0.3
FADE_SECONDS = 0.03
CHORD_WINDOW_SECONDS = 0.04

MIDI_URL = (
    "https://upload.wikimedia.org/wikipedia/commons/d/da/"
    "F%C3%BCr_Elise.mid"
)
SAMPLE_URL = "https://tonejs.github.io/audio/salamander/{name}.mp3"

# Salamander Grand Piano is sampled on a minor-third grid from A0 to C8.
GRID_MIDIS = tuple(range(21, 109, 3))
NOTE_NAMES = ("C", "Cs", "D", "Ds", "E", "F", "Fs", "G", "Gs", "A", "As", "B")


@dataclass
class MidiNote:
    start: float
    end: float
    midi: int
    velocity: int


@dataclass
class Group:
    notes: list[MidiNote]

    @property
    def onset(self) -> float:
        return self.notes[0].start

    @property
    def midis(self) -> list[int]:
        return sorted({note.midi for note in self.notes})


@dataclass
class ClipSpec:
    name: str
    audio_name: str
    poly_manifest: str
    melody_manifest: str
    start: float | None
    seconds: float


@dataclass
class ClipSummary:
    spec: ClipSpec
    window_start: float
    window_seconds: float
    audio_seconds: float
    groups: list[Group]
    peak_before_normalize: float


CLIPS = (
    ClipSpec(
        name="fur_elise_opening_15s",
        audio_name="fur_elise_opening_15s.wav",
        poly_manifest="polyphonic_manifest.json",
        melody_manifest="melody_manifest.json",
        start=None,
        seconds=15.0,
    ),
    ClipSpec(
        name="fur_elise_poly_15s",
        audio_name="fur_elise_poly_15s.wav",
        poly_manifest="polyphonic_manifest_poly.json",
        melody_manifest="melody_manifest_poly.json",
        start=55.0,
        seconds=15.0,
    ),
)


def note_name(midi: int) -> str:
    return f"{NOTE_NAMES[midi % 12]}{midi // 12 - 1}"


def nearest_grid_midi(midi: int) -> int:
    return min(GRID_MIDIS, key=lambda candidate: (abs(candidate - midi), candidate))


def ensure_download(url: str, path: Path) -> None:
    if path.exists() and path.stat().st_size > 0:
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    partial = path.with_name(path.name + ".part")
    request = urllib.request.Request(
        url,
        headers={"User-Agent": "keyvee-fur-elise-corpus/1.0"},
    )
    print(f"downloading {url}")
    with urllib.request.urlopen(request, timeout=120) as response, partial.open("wb") as output:
        shutil.copyfileobj(response, output)
    partial.replace(path)


def read_notes(midi_path: Path) -> list[MidiNote]:
    midi = mido.MidiFile(str(midi_path))
    pending: dict[tuple[int, int], deque[tuple[float, int]]] = defaultdict(deque)
    notes: list[MidiNote] = []
    now = 0.0
    for message in midi:
        now += message.time
        if message.type == "note_on" and message.velocity > 0:
            pending[(message.channel, message.note)].append((now, message.velocity))
        elif message.type in ("note_off", "note_on"):
            queue = pending.get((message.channel, message.note))
            if not queue:
                continue
            start, velocity = queue.popleft()
            end = now if now > start else start + 0.001
            notes.append(MidiNote(start, end, message.note, velocity))

    for (_, note), queue in pending.items():
        while queue:
            start, velocity = queue.popleft()
            notes.append(MidiNote(start, max(start + 0.001, midi.length), note, velocity))

    notes.sort(key=lambda note: (note.start, note.midi))
    return notes


def notes_in_window(notes: list[MidiNote], start: float, end: float) -> list[MidiNote]:
    return [note for note in notes if start <= note.start < end]


def group_notes(notes: list[MidiNote]) -> list[Group]:
    groups: list[list[MidiNote]] = []
    for note in sorted(notes, key=lambda item: (item.start, item.midi)):
        if not groups or note.start - groups[-1][0].start > CHORD_WINDOW_SECONDS:
            groups.append([note])
        else:
            groups[-1].append(note)
    return [Group(group) for group in groups]


def load_sample(source_midi: int, cache_dir: Path) -> tuple[np.ndarray, int]:
    path = cache_dir / f"{note_name(source_midi)}.mp3"
    ensure_download(SAMPLE_URL.format(name=note_name(source_midi)), path)
    data, sample_rate = sf.read(str(path), always_2d=True, dtype="float64")
    mono = data.mean(axis=1)
    return trim_attack(mono, sample_rate), sample_rate


def trim_attack(samples: np.ndarray, sample_rate: int) -> np.ndarray:
    peak = float(np.max(np.abs(samples))) if samples.size else 0.0
    if peak <= 0.0:
        return samples
    threshold = 0.01 * peak
    above = np.flatnonzero(np.abs(samples) > threshold)
    start = int(above[0]) if above.size else 0
    start = max(0, start - int(0.002 * sample_rate))
    return samples[start:]


def pitch_resample(
    samples: np.ndarray,
    source_rate: int,
    source_midi: int,
    target_midi: int,
) -> np.ndarray:
    ratio = 2.0 ** ((target_midi - source_midi) / 12.0)
    target_length = max(
        1,
        int(round(samples.size * OUTPUT_RATE / (source_rate * ratio))),
    )
    positions = np.linspace(0.0, samples.size - 1.0, target_length)
    return np.interp(positions, np.arange(samples.size), samples)


def fade_out(segment: np.ndarray) -> np.ndarray:
    fade_samples = min(segment.size, max(1, int(FADE_SECONDS * OUTPUT_RATE)))
    if fade_samples <= 1:
        return segment
    result = segment.copy()
    ramp = 0.5 + 0.5 * np.cos(np.linspace(0.0, np.pi, fade_samples))
    result[-fade_samples:] *= ramp
    return result


def render(
    notes: list[MidiNote],
    window_start: float,
    window_seconds: float,
    cache_dir: Path,
    sample_cache: dict[int, tuple[np.ndarray, int]],
    pitch_cache: dict[tuple[int, int], np.ndarray],
) -> tuple[np.ndarray, float]:
    pad_samples = int(round(PAD_SECONDS * OUTPUT_RATE))
    latest_end = max(
        (note.end + FADE_SECONDS - window_start for note in notes),
        default=window_seconds,
    )
    content_seconds = max(window_seconds, latest_end)
    total_samples = pad_samples + int(np.ceil(content_seconds * OUTPUT_RATE))
    output = np.zeros(total_samples, dtype=np.float64)

    for note in notes:
        source_midi = nearest_grid_midi(note.midi)
        if source_midi not in sample_cache:
            sample_cache[source_midi] = load_sample(source_midi, cache_dir)
        raw, source_rate = sample_cache[source_midi]
        pitch_key = (source_midi, note.midi)
        if pitch_key not in pitch_cache:
            pitch_cache[pitch_key] = pitch_resample(
                raw, source_rate, source_midi, note.midi
            )
        sample = pitch_cache[pitch_key]

        desired = max(
            1,
            int(round((note.end - note.start + FADE_SECONDS) * OUTPUT_RATE)),
        )
        segment = sample[: min(desired, sample.size)].copy()
        segment = fade_out(segment)
        gain = note.velocity / 127.0

        start = pad_samples + int(round((note.start - window_start) * OUTPUT_RATE))
        end = min(total_samples, start + segment.size)
        if end > start:
            output[start:end] += segment[: end - start] * gain

    peak = float(np.max(np.abs(output))) if output.size else 0.0
    if peak > 0.95:
        output *= 0.95 / peak
    return output, peak


def manifest_step(group: Group, window_start: float, melody_only: bool) -> dict:
    midis = group.midis
    selected = [midis[-1]] if melody_only else midis
    onset_ms = round(PAD_SECONDS * 1000.0 + (group.onset - window_start) * 1000.0, 3)
    return {
        "expectedMidi": selected[0],
        "labelMidi": selected[0],
        "expectedMidis": selected,
        "labelMidis": selected,
        "onsetMs": onset_ms,
    }


def write_manifest(
    path: Path,
    clip_id: str,
    audio_name: str,
    groups: list[Group],
    window_start: float,
    melody_only: bool,
) -> None:
    manifest = {
        "version": 1,
        "clips": [
            {
                "id": clip_id,
                "path": audio_name,
                "condition": "clean",
                "dynamic": "mf",
                "kind": "fur_elise",
                "steps": [
                    manifest_step(group, window_start, melody_only)
                    for group in groups
                ],
            }
        ],
    }
    path.write_text(json.dumps(manifest, indent=2) + "\n")


def print_summary(summary: ClipSummary) -> None:
    groups = summary.groups
    sizes = Counter(len(group.notes) for group in groups)
    distribution = ", ".join(
        f"{size}x{count}" for size, count in sorted(sizes.items())
    )
    note_count = sum(len(group.notes) for group in groups)
    print(
        f"{summary.spec.name}: audio={summary.audio_seconds:.3f}s "
        f"window={summary.window_seconds:.3f}s steps={len(groups)} notes={note_count}"
    )
    print(f"  chord-size distribution: {distribution}")
    print(f"  peak before normalize: {summary.peak_before_normalize:.4f}")
    print("  first five groups (onset ms, note/velocity):")
    for group in groups[:5]:
        onset_ms = PAD_SECONDS * 1000.0 + (
            group.onset - summary.window_start
        ) * 1000.0
        played = " ".join(
            f"{note.midi}/{note.velocity}" for note in group.notes
        )
        print(f"    {onset_ms:10.3f}  [{played}]")


def write_readme(path: Path, summaries: list[ClipSummary]) -> None:
    opening, poly = summaries

    def describe(summary: ClipSummary) -> str:
        sizes = Counter(len(group.notes) for group in summary.groups)
        distribution = ", ".join(
            f"{size} note(s) x {count}" for size, count in sorted(sizes.items())
        )
        notes = sum(len(group.notes) for group in summary.groups)
        return (
            f"{len(summary.groups)} steps, {notes} note events, "
            f"chord sizes {distribution}"
        )

    text = f"""# Für Elise polyphonic corpus

Generated by `tools/render_fur_elise.py`.

## Provenance

- Music: Ludwig van Beethoven, Bagatelle No. 25 in A minor, WoO 59
  ("Für Elise"), public domain. The MIDI file was downloaded from Wikimedia
  Commons:
  <https://upload.wikimedia.org/wikipedia/commons/d/da/F%C3%BCr_Elise.mid>
- Piano samples: Salamander Grand Piano by Alexander Holm, licensed CC-BY 3.0.
  Individual samples are downloaded on demand from
  <https://tonejs.github.io/audio/salamander/>.

## Clips

Both clips are 48 kHz mono PCM16 with {PAD_SECONDS * 1000:.0f} ms of leading
silence. Audio continues through each included note's note-off plus a 30 ms
cosine fade.

- `{opening.spec.audio_name}`: first note-on (MIDI time 0.000 s) through
  15.000 s of note events. {describe(opening)}
- `{poly.spec.audio_name}`: note events with onsets in MIDI time
  [55.000 s, 70.000 s). {describe(poly)}
- `fur_elise_15s.wav`: compatibility copy of the opening render.

## Manifests

The polyphonic manifests label every note in each onset group. The melody
manifests label only the highest note of each group against the same full mix.
Scalar `expectedMidi`/`labelMidi` values are the lowest note for polyphonic
steps and the melody note for melody steps; the `expectedMidis`/`labelMidis`
lists carry the full label set. `onsetMs` includes the 300 ms pad.

All steps use `condition: "clean"`, `dynamic: "mf"`, and `kind: "fur_elise"`.

- `{opening.spec.poly_manifest}` + `{opening.spec.audio_name}`
- `{opening.spec.melody_manifest}` + `{opening.spec.audio_name}`
- `{poly.spec.poly_manifest}` + `{poly.spec.audio_name}`
- `{poly.spec.melody_manifest}` + `{poly.spec.audio_name}`

The melody-only charts are monophonic-through-polyphonic-audio stress tests and
must not be presented as monophonic acceptance gates.

## Rendering

Each MIDI note uses the nearest Salamander sample from the minor-third grid
(A0, C1, Ds1, Fs1, A1, C2, ..., C8), pitch-shifted by resampling with ratio
`2 ** ((target - source) / 12)`. Notes are velocity-scaled by `velocity / 127`,
mixed with the other notes in the step, and the final mix is scaled down only
if its peak exceeds 0.95.

Reproduce with:

```powershell
python tools/render_fur_elise.py
```
"""
    path.write_text(text)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--midi", default="build/real/fur_elise/fur_elise.mid")
    parser.add_argument("--out-dir", default="build/real/fur_elise")
    parser.add_argument(
        "--cache-dir",
        default="build/real/salamander_samples",
        help="Salamander MP3 cache",
    )
    args = parser.parse_args()

    midi_path = Path(args.midi)
    ensure_download(MIDI_URL, midi_path)
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    cache_dir = Path(args.cache_dir)

    notes = read_notes(midi_path)
    if not notes:
        raise SystemExit(f"no notes found in {midi_path}")
    first_note = notes[0].start

    sample_cache: dict[int, tuple[np.ndarray, int]] = {}
    pitch_cache: dict[tuple[int, int], np.ndarray] = {}
    summaries: list[ClipSummary] = []

    for spec in CLIPS:
        window_start = first_note if spec.start is None else spec.start
        window_end = window_start + spec.seconds
        selected = notes_in_window(notes, window_start, window_end)
        if not selected:
            raise SystemExit(
                f"no notes in window {window_start:.3f}-{window_end:.3f} s"
            )
        groups = group_notes(selected)
        audio, peak = render(
            selected,
            window_start,
            spec.seconds,
            cache_dir,
            sample_cache,
            pitch_cache,
        )
        audio_path = out_dir / spec.audio_name
        sf.write(str(audio_path), audio, OUTPUT_RATE, subtype="PCM_16")

        write_manifest(
            out_dir / spec.poly_manifest,
            spec.name,
            spec.audio_name,
            groups,
            window_start,
            melody_only=False,
        )
        write_manifest(
            out_dir / spec.melody_manifest,
            spec.name,
            spec.audio_name,
            groups,
            window_start,
            melody_only=True,
        )

        summaries.append(
            ClipSummary(
                spec=spec,
                window_start=window_start,
                window_seconds=spec.seconds,
                audio_seconds=audio.size / OUTPUT_RATE,
                groups=groups,
                peak_before_normalize=peak,
            )
        )
        print_summary(summaries[-1])
        print(f"  wrote {audio_path}")
        print(f"  wrote {out_dir / spec.poly_manifest}")
        print(f"  wrote {out_dir / spec.melody_manifest}")

    opening_audio = out_dir / CLIPS[0].audio_name
    compatibility_audio = out_dir / "fur_elise_15s.wav"
    shutil.copyfile(opening_audio, compatibility_audio)
    print(f"wrote {compatibility_audio} (opening compatibility copy)")

    readme_path = out_dir / "README.md"
    write_readme(readme_path, summaries)
    print(f"wrote {readme_path}")


if __name__ == "__main__":
    main()
