"""Render the Liszt Consolation No. 3 opening with real piano samples.

Uses the public-domain Mutopia MIDI (Consolation No. 3 in D-flat major,
S. 172) and writes a 15 s opening excerpt plus polyphonic and melody-only
manifests for the CLI evaluator.
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

import numpy as np
import soundfile as sf

sys.path.insert(0, str(Path(__file__).parent))
import render_fur_elise as fe  # noqa: E402


MIDI_URL = (
    "https://www.mutopiaproject.org/ftp/LisztF/S.172/"
    "liszt-consolation-no3/liszt-consolation-no3.mid"
)
MIDI_PATH = Path("build/real/liszt_consolation/liszt_consolation_no3.mid")
OUT_DIR = Path("build/real/liszt_consolation")
WINDOW_START = 0.0
WINDOW_SECONDS = 15.0
CLIP_ID = "liszt_consolation_no3_opening_15s"
AUDIO_NAME = "liszt_consolation_no3_opening_15s.wav"


def write_manifest(path: Path, groups: list[fe.Group], melody_only: bool) -> None:
    manifest = {
        "version": 1,
        "clips": [
            {
                "id": CLIP_ID if not melody_only else f"{CLIP_ID}_melody",
                "path": AUDIO_NAME,
                "condition": "clean",
                "dynamic": "mf",
                "kind": "liszt_consolation",
                "steps": [
                    fe.manifest_step(group, WINDOW_START, melody_only)
                    for group in groups
                ],
            }
        ],
    }
    path.write_text(json.dumps(manifest, indent=2) + "\n")


def main() -> None:
    fe.ensure_download(MIDI_URL, MIDI_PATH)
    notes = fe.read_notes(MIDI_PATH)
    selected = fe.notes_in_window(notes, WINDOW_START, WINDOW_START + WINDOW_SECONDS)
    if not selected:
        raise SystemExit("no notes in Liszt Consolation window")
    groups = fe.group_notes(selected)

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    sample_cache: dict[int, tuple[np.ndarray, int]] = {}
    pitch_cache: dict[tuple[int, int], np.ndarray] = {}
    audio, peak = fe.render(
        selected,
        WINDOW_START,
        WINDOW_SECONDS,
        fe.Path("build/real/salamander_samples"),
        sample_cache,
        pitch_cache,
    )
    sf.write(OUT_DIR / AUDIO_NAME, audio, fe.OUTPUT_RATE, subtype="PCM_16")

    write_manifest(OUT_DIR / "polyphonic_manifest.json", groups, melody_only=False)
    write_manifest(OUT_DIR / "melody_manifest.json", groups, melody_only=True)

    sizes: dict[int, int] = {}
    for group in groups:
        sizes[len(group.notes)] = sizes.get(len(group.notes), 0) + 1
    print(
        f"{CLIP_ID}: audio={audio.size / fe.OUTPUT_RATE:.3f}s "
        f"steps={len(groups)} notes={len(selected)} peak={peak:.3f}"
    )
    print(f"  chord sizes: {sizes}")
    print(f"  wrote {OUT_DIR / 'polyphonic_manifest.json'}")
    print(f"  wrote {OUT_DIR / 'melody_manifest.json'}")

    (OUT_DIR / "README.md").write_text(
        "# Liszt Consolation No. 3 corpus\n\n"
        "- Music: Franz Liszt, Consolation No. 3 in D-flat major, S. 172 "
        "(public domain).\n"
        "- MIDI: Mutopia Project, liszt-consolation-no3.mid "
        "(https://www.mutopiaproject.org/ftp/LisztF/S.172/liszt-consolation-no3/).\n"
        "- Piano samples: Salamander Grand Piano by Alexander Holm, CC-BY 3.0.\n"
        f"- Excerpt: first note through {WINDOW_SECONDS:.0f} s, 48 kHz mono PCM16, "
        f"{fe.PAD_SECONDS * 1000:.0f} ms leading silence.\n\n"
        "The polyphonic manifest labels every note in each 40 ms onset group; the "
        "melody manifest labels only the highest note against the same full mix. "
        "The melody chart is a stress test, not a monophonic acceptance gate.\n",
        encoding="utf-8",
    )


if __name__ == "__main__":
    main()
