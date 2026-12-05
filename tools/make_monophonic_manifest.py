"""Pad a short recording and build a one-clip eval manifest for the CLI.

Onsets are given in seconds relative to the original file. The script adds the
leading-silence pad and an optional annotation offset (for example -0.04 s when
onsets were read from an 80 ms analysis window).
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np
import soundfile as sf


def parse_csv(text: str) -> list[float]:
    return [float(part.strip()) for part in text.split(",") if part.strip()]


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--audio", required=True)
    parser.add_argument("--out-dir", required=True)
    parser.add_argument("--id", required=True)
    parser.add_argument("--pad-ms", type=float, default=300.0)
    parser.add_argument("--onset-offset-ms", type=float, default=0.0)
    parser.add_argument("--onsets", required=True, help="comma-separated seconds")
    parser.add_argument("--midis", required=True, help="comma-separated MIDI numbers")
    parser.add_argument("--condition", default="clean")
    parser.add_argument("--dynamic", default="mf")
    parser.add_argument("--kind", default="scale")
    args = parser.parse_args()

    onsets = parse_csv(args.onsets)
    midis = [int(round(float(part))) for part in parse_csv(args.midis)]
    if len(onsets) != len(midis):
        raise SystemExit(f"onsets={len(onsets)} midis={len(midis)}; counts must match")
    if any(b <= a for a, b in zip(onsets, onsets[1:])):
        raise SystemExit("onsets must be strictly increasing")

    data, sample_rate = sf.read(args.audio, always_2d=True)
    mono = data.mean(axis=1)
    pad_samples = max(0, int(round(args.pad_ms * sample_rate / 1000.0)))
    output = np.concatenate([np.zeros(pad_samples, dtype=np.float32), mono.astype(np.float32)])
    peak = float(np.max(np.abs(output))) if output.size else 0.0
    if peak > 0.95:
        output *= 0.95 / peak

    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    wav_name = f"{args.id}.wav"
    sf.write(out_dir / wav_name, output, sample_rate, subtype="PCM_16")

    steps = []
    for onset_seconds, midi in zip(onsets, midis):
        onset_ms = (
            args.pad_ms
            + onset_seconds * 1000.0
            + args.onset_offset_ms
        )
        steps.append(
            {
                "expectedMidi": midi,
                "labelMidi": midi,
                "onsetMs": round(max(0.0, onset_ms), 3),
            }
        )

    manifest = {
        "version": 1,
        "clips": [
            {
                "id": args.id,
                "path": wav_name,
                "condition": args.condition,
                "dynamic": args.dynamic,
                "kind": args.kind,
                "steps": steps,
            }
        ],
    }
    manifest_path = out_dir / f"{args.id}.manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2))
    print(f"wrote {out_dir / wav_name}")
    print(f"wrote {manifest_path}")
    print(f"duration={(output.size / sample_rate):.3f}s steps={len(steps)}")


if __name__ == "__main__":
    main()
