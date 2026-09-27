"""Replay car takes through the car's Omnilingual pipeline (app asr/OmniEngine) on the laptop,
to tune it without the car: Silero VAD finds speech, and at each segment end the session's
speech so far is decoded whole, like the app does.

    .venv/Scripts/python.exe -X utf8 bakeoff/omni_sim.py <takes_dir> [--since 20260926-161230]
        [--variants car,fixed] [--model omni|omni2] [--csv out.csv]

Variants (pre-roll = audio kept from before the VAD said "speech", which clips the first
consonant otherwise; silence = the pause that ends a segment):
    whole   the whole take decoded at once (no VAD): what the model can do at best
    car     pre-roll 0, silence 0.6 s: OmniEngine as first shipped
    fixed   pre-roll 0.4 s, silence 0.8 s, post-roll 0.2 s
    padded  as fixed, post-roll 0.3 s, and 0.3 s of silence added on both sides (the model
            decodes a tightly cut clip worse than the same words with some silence around)
Prints each take's last decode per variant and what it parsed to.
"""
import argparse
import csv
import sys
from pathlib import Path

import numpy as np
import sherpa_onnx

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "nlu"))
from nlu import parse  # noqa: E402
from transcribe import MODELS, OMNI_DIRS, SR, load_audio  # noqa: E402

VARIANTS = {
    "car": dict(pre=0.0, silence=0.6, post=0.0, pad=0.0),
    "fixed": dict(pre=0.4, silence=0.8, post=0.2, pad=0.0),
    "padded": dict(pre=0.4, silence=0.8, post=0.3, pad=0.3),
}


def recognizer(model="omni"):
    d = MODELS / OMNI_DIRS[model]
    return sherpa_onnx.OfflineRecognizer.from_omnilingual_asr_ctc(
        model=str(d / "model.int8.onnx"), tokens=str(d / "tokens.txt"), num_threads=4)


def decode(rec, samples):
    if len(samples) < SR // 4:   # sherpa-onnx divides by zero on a near-empty clip
        return ""
    s = rec.create_stream()
    s.accept_waveform(SR, samples)
    rec.decode_stream(s)
    return s.result.text.strip()


def run_vad(rec, audio, pre, silence, post, pad):
    """The app's loop: 512-sample windows into Silero, decode from the first speech start
    (minus pre-roll) to each segment end (plus post-roll). Returns the decodes in order."""
    cfg = sherpa_onnx.VadModelConfig()
    cfg.silero_vad.model = str(MODELS / "silero_vad.onnx")
    cfg.silero_vad.threshold = 0.5
    cfg.silero_vad.min_silence_duration = silence
    cfg.silero_vad.min_speech_duration = 0.25
    cfg.silero_vad.max_speech_duration = 10
    cfg.silero_vad.window_size = 512
    cfg.sample_rate = SR
    vad = sherpa_onnx.VoiceActivityDetector(cfg, buffer_size_in_seconds=30)
    out, first = [], None

    def drain():
        nonlocal first
        while not vad.empty():
            seg = vad.front
            start, n = seg.start, len(seg.samples)   # read before pop(): pop frees the segment
            vad.pop()
            if first is None:
                first = max(0, start - int(pre * SR))
            end = min(len(audio), start + n + int(post * SR))
            z = np.zeros(int(pad * SR), np.float32)
            out.append(decode(rec, np.concatenate([z, audio[first:end], z])))

    for i in range(0, len(audio) - 511, 512):
        vad.accept_waveform(audio[i:i + 512])
        drain()
    vad.flush()
    drain()
    return out


def parsed(text, lang):
    return "; ".join(f"{c.intent} {c.entities}" for c in parse(text, lang) if c.intent) or "—"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("dir", type=Path)
    ap.add_argument("--since", default="")
    ap.add_argument("--variants", default="whole,car,fixed,padded")
    ap.add_argument("--lang", default="ar-DZ")
    ap.add_argument("--model", default="omni", choices=sorted(OMNI_DIRS))
    ap.add_argument("--csv", type=Path)
    a = ap.parse_args()

    rec = recognizer(a.model)
    rows = []
    for w in sorted(a.dir.glob("*.wav")):
        if w.stem < a.since:
            continue
        audio = load_audio(w)
        print(f"\n{w.stem}  ({len(audio) / SR:.1f} s)")
        for v in a.variants.split(","):
            texts = [decode(rec, audio)] if v == "whole" else run_vad(rec, audio, **VARIANTS[v])
            last = texts[-1] if texts else ""
            print(f"  {v:6} {last}   ->  {parsed(last, a.lang)}")
            rows.append({"file": w.name, "variant": v, "text": last, "decodes": " | ".join(texts)})
    if a.csv:
        with open(a.csv, "w", newline="", encoding="utf-8-sig") as fh:
            wr = csv.DictWriter(fh, fieldnames=list(rows[0]))
            wr.writeheader()
            wr.writerows(rows)


if __name__ == "__main__":
    main()
