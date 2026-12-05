"""Inspect a short monophonic recording: segment energy, estimate f0, print labels.

This is corpus-preparation tooling, not part of the detector. It uses soundfile
and numpy only.
"""

from __future__ import annotations

import sys

import numpy as np
import soundfile as sf


def estimate_f0(segment: np.ndarray, sample_rate: int) -> tuple[float, float]:
    """Return (f0_hz, clarity) via normalized autocorrelation."""
    segment = segment - segment.mean()
    if segment.size < 64 or np.max(np.abs(segment)) <= 0:
        return 0.0, 0.0
    # Restrict lag search to ~55-2100 Hz.
    min_lag = max(1, int(sample_rate / 2100.0))
    max_lag = min(segment.size // 2, int(sample_rate / 55.0))
    if max_lag <= min_lag:
        return 0.0, 0.0

    fft_size = 1
    while fft_size < segment.size * 2:
        fft_size <<= 1
    spectrum = np.fft.rfft(segment, fft_size)
    power = spectrum.real**2 + spectrum.imag**2
    correlation = np.fft.irfft(power, fft_size)[: max_lag + 1]
    energy = np.sum(segment * segment)
    if energy <= 0:
        return 0.0, 0.0
    correlation = correlation / energy

    lag = min_lag + int(np.argmax(correlation[min_lag : max_lag + 1]))
    if 1 <= lag < len(correlation) - 1:
        left, center, right = correlation[lag - 1 : lag + 2]
        denominator = left - 2.0 * center + right
        if abs(denominator) > 1e-12:
            lag = lag + 0.5 * (left - right) / denominator
    if lag <= 0:
        return 0.0, 0.0
    clarity = float(np.clip(correlation[int(round(lag))], 0.0, 1.0))
    return sample_rate / lag, clarity


def midi_of(frequency: float) -> float:
    if frequency <= 0:
        return 0.0
    return 69.0 + 12.0 * np.log2(frequency / 440.0)


def main() -> None:
    path = sys.argv[1]
    data, sample_rate = sf.read(path, always_2d=True)
    mono = data.mean(axis=1)
    duration = mono.size / sample_rate
    peak = float(np.max(np.abs(mono))) if mono.size else 0.0
    print(f"file={path}")
    print(f"sample_rate={sample_rate} duration={duration:.3f}s frames={mono.size} peak={peak:.3f}")

    if "--spectrum" in sys.argv:
        window = max(64, int(0.15 * sample_rate))
        hop = max(1, int(0.25 * sample_rate))
        hann = np.hanning(window)
        print("spectral timeline (top peaks 50-4000 Hz):")
        for start in range(0, max(0, mono.size - window), hop):
            segment = mono[start : start + window] * hann
            spectrum = np.abs(np.fft.rfft(segment))
            frequencies = np.fft.rfftfreq(window, 1.0 / sample_rate)
            mask = (frequencies >= 50.0) & (frequencies <= 4000.0)
            indexes = np.flatnonzero(mask)
            if indexes.size == 0:
                continue
            local = spectrum[indexes]
            top = indexes[np.argsort(local)[-5:]][::-1]
            peaks = ", ".join(f"{frequencies[i]:.0f}" for i in top)
            print(f"  t={start / sample_rate:6.2f}s peaks={peaks}")

    if "--track" in sys.argv:
        window = max(64, int(0.080 * sample_rate))
        hop = max(1, int(0.025 * sample_rate))
        fft_size = window * 8
        hann = np.hanning(window)
        frequencies = np.fft.rfftfreq(fft_size, 1.0 / sample_rate)
        indexes = np.flatnonzero((frequencies >= 150.0) & (frequencies <= 700.0))
        last_midi: float | None = None
        print("f0 track (note changes, 150-700 Hz):")
        for start in range(0, max(0, mono.size - window), hop):
            segment = mono[start : start + window] * hann
            spectrum = np.abs(np.fft.rfft(segment, fft_size))
            index = indexes[np.argmax(spectrum[indexes])]
            frequency = frequencies[index]
            midi = 69.0 + 12.0 * np.log2(frequency / 440.0)
            if last_midi is None or abs(midi - last_midi) > 0.5:
                print(
                    f"  t={start / sample_rate:6.3f}s midi={midi:6.2f} "
                    f"f0={frequency:7.1f}Hz"
                )
                last_midi = midi

    frame = max(1, int(0.010 * sample_rate))
    frame_count = mono.size // frame
    trimmed = mono[: frame_count * frame].reshape(frame_count, frame)
    rms = np.sqrt(np.mean(trimmed * trimmed, axis=1))
    rms_db = 20.0 * np.log10(rms + 1e-9)
    threshold = max(rms_db.max() - 30.0, -60.0)
    active = rms_db > threshold

    segments: list[tuple[int, int]] = []
    start = None
    for index, is_active in enumerate(active):
        if is_active and start is None:
            start = index
        elif not is_active and start is not None:
            if index - start >= 2:
                segments.append((start, index))
            start = None
    if start is not None:
        segments.append((start, len(active)))

    # Merge gaps shorter than ~40 ms (reverb/decay dips).
    merged: list[list[int]] = []
    for begin, end in segments:
        if merged and begin - merged[-1][1] <= 4:
            merged[-1][1] = end
        else:
            merged.append([begin, end])

    print(f"segments={len(merged)} threshold_db={threshold:.1f}")
    for index, (begin, end) in enumerate(merged):
        start_sample = begin * frame
        end_sample = end * frame
        segment = mono[start_sample:end_sample]
        # Use a central portion to avoid the attack and release.
        margin = min(segment.size // 4, int(0.05 * sample_rate))
        core = segment[margin : segment.size - margin] if segment.size > 2 * margin else segment
        frequency, clarity = estimate_f0(core, sample_rate)
        midi = midi_of(frequency)
        print(
            f"  {index:02d} start={start_sample / sample_rate:.3f}s "
            f"end={end_sample / sample_rate:.3f}s "
            f"dur={(end_sample - start_sample) / sample_rate:.3f}s "
            f"f0={frequency:.1f}Hz midi={midi:.2f} clarity={clarity:.2f}"
        )


if __name__ == "__main__":
    main()
