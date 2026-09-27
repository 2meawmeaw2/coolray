"""Character/word error rate of each candidate on Casablanca's Algerian test set: many speakers,
human transcripts, Algerian TV series. A check that a model hears Algerians in general, not just
the owner, and not command-shaped speech (the car takes and bench.py measure that).

    .venv/Scripts/python.exe -X utf8 bakeoff/casablanca_eval.py [--models omni,omni2,xlsr-dz] [--limit 400]

Data: models/casablanca/Algeria/test-*.parquet (UBC-NLP/Casablanca, CC BY-NC-ND 4.0: testing
only, never training). Both sides are folded like the parser folds (nlu.normalize), so hamza
and ta marbuta spellings don't count as errors. The same clips go to every model.
Also counts the clips that parse to a car command: none of this is said to a car, so that is
how often a model (or hotword boosting) invents commands out of ordinary talk.
Writes bakeoff/out/casablanca[-TAG].md and .csv.
"""
import argparse
import csv
import random
import subprocess
import sys
import time
from pathlib import Path

import jiwer
import numpy as np
import pyarrow.parquet as pq
import imageio_ffmpeg

BAKEOFF = Path(__file__).resolve().parent
sys.path.insert(0, str(BAKEOFF))
sys.path.insert(0, str(BAKEOFF.parent / "nlu"))
from nlu import normalize, parse  # noqa: E402
from transcribe import MODELS, OUT, SR, make  # noqa: E402


def decode_wav(data: bytes) -> np.ndarray:
    cmd = [imageio_ffmpeg.get_ffmpeg_exe(), "-nostdin", "-v", "error", "-i", "pipe:0",
           "-ac", "1", "-ar", str(SR), "-f", "f32le", "-"]
    return np.frombuffer(subprocess.run(cmd, input=data, capture_output=True, check=True).stdout, np.float32).copy()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--models", default="omni,omni2,xlsr-dz")
    ap.add_argument("--limit", type=int, default=400, help="clips, drawn at random with a fixed seed; 0 = all 843")
    ap.add_argument("--tag", default="", help="suffix for the output files")
    a = ap.parse_args()

    rows = []
    for f in sorted((MODELS / "casablanca" / "Algeria").glob("test-*.parquet")):
        rows += pq.read_table(f, columns=["audio", "seg_id", "transcription", "duration"]).to_pylist()
    rows = [r for r in rows if 0.5 <= r["duration"] <= 30 and normalize(r["transcription"])]
    if a.limit:
        rows = random.Random(0).sample(rows, min(a.limit, len(rows)))
    audio = [decode_wav(r["audio"]["bytes"]) for r in rows]
    refs = [normalize(r["transcription"]) for r in rows]
    total = sum(len(x) for x in audio) / SR
    print(f"{len(rows)} clips, {total / 60:.1f} min of audio")

    OUT.mkdir(parents=True, exist_ok=True)
    table = ["| model | CER | WER | clips parsed to a command | laptop time / audio time |", "|---|---|---|---|---|"]
    out_rows = []
    for key in a.models.split(","):
        asr = make(key)
        t0 = time.perf_counter()
        hyps = []
        for i, x in enumerate(audio):
            hyps.append(normalize(asr(x)))
            if i % 50 == 49:
                print(f"  {key}: {i + 1}/{len(audio)}", flush=True)
        rtf = (time.perf_counter() - t0) / total
        # an empty hypothesis is legal for jiwer only as a string with content
        h = [x or "∅" for x in hyps]
        cer, wer = jiwer.cer(refs, h), jiwer.wer(refs, h)
        fired = sum(any(c.intent for c in parse(x, "ar-DZ")) for x in hyps)
        table.append(f"| {key} | {cer:.1%} | {wer:.1%} | {fired}/{len(hyps)} | {rtf:.2f} |")
        print(table[-1], flush=True)
        out_rows += [{"seg_id": r["seg_id"], "model": key, "ref": ref, "hyp": hyp} for r, ref, hyp in zip(rows, refs, hyps)]
        del asr

    name = "casablanca" + (f"-{a.tag}" if a.tag else "")
    (OUT / f"{name}.md").write_text(f"{len(rows)} clips, {total / 60:.1f} min\n\n" + "\n".join(table) + "\n", encoding="utf-8")
    with open(OUT / f"{name}.csv", "w", newline="", encoding="utf-8-sig") as fh:
        w = csv.DictWriter(fh, fieldnames=list(out_rows[0]))
        w.writeheader()
        w.writerows(out_rows)
    print("\n".join(table))


if __name__ == "__main__":
    main()
