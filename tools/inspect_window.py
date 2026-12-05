"""Dump the difference-spectrum peaks around one annotated note onset."""

from __future__ import annotations

import sys

import numpy as np
import soundfile as sf


def main() -> None:
    path = sys.argv[1]
    onset_seconds = float(sys.argv[2])
    frame = int(sys.argv[3]) if len(sys.argv) > 3 else 2048
    note_offset_ms = -10.0
    reference_end_offset_ms = -25.0
    if "--note-offset-ms" in sys.argv:
        note_offset_ms = float(sys.argv[sys.argv.index("--note-offset-ms") + 1])
    if "--ref-end-offset-ms" in sys.argv:
        reference_end_offset_ms = float(sys.argv[sys.argv.index("--ref-end-offset-ms") + 1])

    audio, sample_rate = sf.read(path, always_2d=True)
    mono = audio.mean(axis=1)
    start = int(round((onset_seconds + note_offset_ms / 1000.0) * sample_rate))
    reference_end = int(round((onset_seconds + reference_end_offset_ms / 1000.0) * sample_rate))
    reference_start = reference_end - frame
    if start < 0 or reference_start < 0 or start + frame > mono.size:
        raise SystemExit("window outside audio")

    window = np.hanning(frame)
    note = mono[start : start + frame] * window
    reference = mono[reference_start : reference_end] * window
    note_power = np.abs(np.fft.rfft(note)) ** 2
    reference_power = np.abs(np.fft.rfft(reference)) ** 2
    difference = np.maximum(0.0, note_power - reference_power)
    frequencies = np.fft.rfftfreq(frame, 1.0 / sample_rate)

    print(
        f"onset={onset_seconds:.3f}s frame={frame} "
        f"note_rms={20*np.log10(np.sqrt(np.mean(mono[start:start+frame]**2))+1e-12):.2f}dB "
        f"ref_rms={20*np.log10(np.sqrt(np.mean(mono[reference_start:reference_end]**2))+1e-12):.2f}dB"
    )
    indexes = np.flatnonzero(
        (difference[1:-1] > difference[:-2])
        & (difference[1:-1] >= difference[2:])
        & (frequencies[1:-1] >= 50.0)
        & (frequencies[1:-1] <= 8000.0)
    ) + 1
    strongest = indexes[np.argsort(difference[indexes])[-20:]][::-1]
    total = float(difference[indexes].sum())
    print(f"peaks={len(indexes)} total_peak_power={total:.3e}")
    for index in strongest:
        print(
            f"  f={frequencies[index]:8.1f}Hz power={difference[index]:.3e} "
            f"share={difference[index]/total*100:5.1f}%"
        )

    for midi in (50, 60, 62, 63, 64, 65, 67):
        f0 = 440.0 * 2.0 ** ((midi - 69) / 12.0)
        explained = 0.0
        assigned = 0
        for harmonic in range(1, 9):
            frequency = harmonic * f0 * np.sqrt(1.0 + 5e-4 * harmonic * harmonic)
            bin_index = int(round(frequency * frame / sample_rate))
            lo = max(1, bin_index - 3)
            hi = min(difference.size - 2, bin_index + 3)
            local = difference[lo : hi + 1]
            if local.size and local.max() > 0:
                explained += float(local.max())
                assigned += 1
        print(
            f"midi={midi} f0={f0:7.1f} assigned={assigned} "
            f"explained={explained/total*100 if total>0 else 0:5.1f}%"
        )


if __name__ == "__main__":
    main()
