"""Render a 15 s monophonic public-domain song with real piano samples.

The result is not a human performance, but every note is a real Salamander Grand
Piano recording (CC-BY 3.0) and the labels/timings are exact. This complements
the synthetic corpus and the real single-note/scale recordings.
"""

from __future__ import annotations

import argparse
import json
import urllib.request
from pathlib import Path

import numpy as np
import soundfile as sf


SAMPLE_URL = "https://tonejs.github.io/audio/salamander/{name}.mp3"
SAMPLE_NAMES = {60: "C4", 63: "Ds4", 66: "Fs4", 69: "A4"}
OUTPUT_RATE = 48_000
TEMPO_BPM = 128.0
BEAT_SECONDS = 60.0 / TEMPO_BPM
PAD_SECONDS = 0.3

# Ode to Joy, C major (public-domain melody). Values are (MIDI, beats).
MELODY = [
    (64, 1), (64, 1), (65, 1), (67, 1),
    (67, 1), (65, 1), (64, 1), (62, 1),
    (60, 1), (60, 1), (62, 1), (64, 1),
    (64, 1.5), (62, 0.5), (62, 2),
    (64, 1), (64, 1), (65, 1), (67, 1),
    (67, 1), (65, 1), (64, 1), (62, 1),
    (60, 1), (60, 1), (62, 1), (64, 1),
    (62, 1.5), (60, 0.5), (60, 2),
]


def nearest_sample(midi: int) -> tuple[int, str]:
    source = min(SAMPLE_NAMES, key=lambda candidate: abs(candidate - midi))
    return source, SAMPLE_NAMES[source]


def load_sample(name: str, cache: Path) -> tuple[np.ndarray, int]:
    cache.mkdir(parents=True, exist_ok=True)
    path = cache / f"{name}.mp3"
    if not path.exists():
        urllib.request.urlretrieve(SAMPLE_URL.format(name=name), path)
    data, sample_rate = sf.read(path, always_2d=True)
    return data.mean(axis=1).astype(np.float64), sample_rate


def resample(samples: np.ndarray, source_rate: int, target_rate: int) -> np.ndarray:
    if source_rate == target_rate:
        return samples
    target_length = max(1, int(round(samples.size * target_rate / source_rate)))
    source_positions = np.linspace(0, samples.size - 1, target_length)
    return np.interp(source_positions, np.arange(samples.size), samples)


def trim_attack(samples: np.ndarray, sample_rate: int) -> np.ndarray:
    peak = float(np.max(np.abs(samples))) if samples.size else 0.0
    if peak <= 0:
        return samples
    threshold = 0.01 * peak
    start = int(np.flatnonzero(np.abs(samples) > threshold)[0]) if np.any(np.abs(samples) > threshold) else 0
    start = max(0, start - int(0.002 * sample_rate))
    return samples[start:]


def fit_sample(sample: np.ndarray, source_midi: int, target_midi: int) -> np.ndarray:
    ratio = 2.0 ** ((target_midi - source_midi) / 12.0)
    target_length = max(1, int(round(sample.size / ratio)))
    return np.interp(
        np.linspace(0, sample.size - 1, target_length),
        np.arange(sample.size),
        sample,
    )


def fade_out(segment: np.ndarray, sample_rate: int, fade_ms: float = 30.0) -> np.ndarray:
    fade_samples = min(segment.size, max(1, int(fade_ms * sample_rate / 1000.0)))
    result = segment.copy()
    ramp = 0.5 + 0.5 * np.cos(np.linspace(0.0, np.pi, fade_samples))
    result[-fade_samples:] *= ramp
    return result


def render(variant: str, samples: dict[int, np.ndarray], clip_seconds: float) -> tuple[np.ndarray, list[dict]]:
    pad_samples = int(round(PAD_SECONDS * OUTPUT_RATE))
    total_samples = int(round((PAD_SECONDS + clip_seconds) * OUTPUT_RATE))
    output = np.zeros(total_samples, dtype=np.float64)

    notes: list[tuple[float, float, int]] = []
    beat_cursor = 0.0
    for midi, beats in MELODY:
        onset = beat_cursor * BEAT_SECONDS
        duration = beats * BEAT_SECONDS
        if onset < clip_seconds:
            notes.append((onset, duration, midi))
        beat_cursor += beats

    for index, (onset, duration, midi) in enumerate(notes):
        source_midi, _ = nearest_sample(midi)
        sample = fit_sample(samples[source_midi], source_midi, midi)
        if variant == "staccato":
            ring = min(duration - 0.03, 0.26)
        elif variant == "pedal":
            ring = clip_seconds - onset
        else:
            ring = duration + 0.12
        ring = max(0.08, min(ring, sample.size / OUTPUT_RATE))
        length = max(1, int(round(ring * OUTPUT_RATE)))
        segment = sample[:length]
        if variant != "pedal" and length < sample.size:
            segment = fade_out(segment, OUTPUT_RATE)
        velocity = 0.55 + 0.05 * ((index % 3) - 1)
        start = pad_samples + int(round(onset * OUTPUT_RATE))
        end = min(total_samples, start + segment.size)
        output[start:end] += segment[: end - start] * velocity

    if variant == "noisy":
        random = np.random.default_rng(12345)
        noise = random.normal(0.0, 0.0025, size=output.size)
        output += noise

    peak = float(np.max(np.abs(output)))
    if peak > 0.95:
        output *= 0.95 / peak

    steps = [
        {
            "expectedMidi": midi,
            "labelMidi": midi,
            "onsetMs": round(PAD_SECONDS * 1000.0 + onset * 1000.0, 3),
        }
        for onset, _, midi in notes
    ]
    return output, steps


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out-dir", default="build/real/song")
    parser.add_argument("--cache-dir", default="build/real/salamander_samples")
    parser.add_argument("--seconds", type=float, default=15.0)
    args = parser.parse_args()

    cache = Path(args.cache_dir)
    samples = {}
    for midi, name in SAMPLE_NAMES.items():
        raw, rate = load_sample(name, cache)
        raw = trim_attack(raw, rate)
        raw = resample(raw, rate, OUTPUT_RATE)
        samples[midi] = raw

    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    clips = []
    for variant in ("legato", "staccato", "pedal", "noisy"):
        audio, steps = render(variant, samples, args.seconds)
        clip_id = f"ode_joy_{variant}"
        wav_name = f"{clip_id}.wav"
        sf.write(out_dir / wav_name, audio, OUTPUT_RATE, subtype="PCM_16")
        clips.append(
            {
                "id": clip_id,
                "path": wav_name,
                "condition": "noisy" if variant == "noisy" else "clean",
                "dynamic": "mf",
                "kind": "song",
                "steps": steps,
            }
        )
        print(f"{clip_id}: {audio.size / OUTPUT_RATE:.2f}s {len(steps)} notes")

    manifest = {"version": 1, "clips": clips}
    manifest_path = out_dir / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2))
    print(f"wrote {manifest_path}")


if __name__ == "__main__":
    main()
