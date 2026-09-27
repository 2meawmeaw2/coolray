"""Wake word "Geely": how often each keyword spotter wakes when it is said, and when it is not.

    .venv/Scripts/python.exe -X utf8 bakeoff/wake.py [--pos DIR ...] [--thresholds 0.15,0.25,0.35]
        [--models zh-en,wenet,giga] [--casablanca 400]

Negatives, with no "Geely" in them: the owner's training takes (train/data), the car takes
(recordings/car-*), and Casablanca's Algerian TV clips. Reported as false wakes per hour of
talk: in the car the spotter hears everything said while driving.
Positives: folders of takes that say it (--pos; live.py --wake keeps each wake-up); a take
counts if it wakes at least once.
Models: sherpa-onnx streaming keyword spotters (models/sherpa-onnx-kws-*), open vocabulary: the
keyword is written as the model's sounds, so "Geely" needs no training. 2026-09-27: zh-en chosen
(the English-only gigaspeech one crashed on these clips, Mandarin-only wenet missed every English
and French voice); --car scores the car's own keyword file (app/kws-keywords.txt).
"""
import argparse
import random
import sys
from pathlib import Path

import numpy as np
import pyarrow.parquet as pq
import sherpa_onnx

BAKEOFF = Path(__file__).resolve().parent
VOICE = BAKEOFF.parent
sys.path.insert(0, str(BAKEOFF))
from transcribe import MODELS, SR, load_audio  # noqa: E402

# the ways "Geely" is said, in each model's sounds; all of them wake it
KWS = {
    # English ARPAbet + Mandarin pinyin: "jee-lee", French-j "zhee-lee" (جيلي), "jilly", 吉利
    "zh-en": ("sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20", "epoch-13-avg-2-chunk-16-left-64",
              ["JH IY1 L IY0 @GEELY", "ZH IY1 L IY0 @GEELY", "JH IH1 L IY0 @GEELY", "j í l ì @GEELY"]),
    "wenet": ("sherpa-onnx-kws-zipformer-wenetspeech-3.3M-2024-01-01-mobile", "epoch-12-avg-2-chunk-16-left-64",
              ["j í l ì @GEELY"]),
    "giga": ("sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01-mobile", "epoch-12-avg-2-chunk-16-left-64",
             ["▁G E E LY @GEELY", "▁JE E LY @GEELY"]),
}


# what the car runs: every way of saying it, each line with its boost (:) and threshold (#),
# chosen 2026-09-27 on synthetic voices (1 false wake per hour of TV talk); tune on the owner's
# own "Geely" takes (live.py keeps them in recordings/live-<date>/wake-*.wav)
CAR_KEYWORDS = VOICE / "app" / "kws-keywords.txt"


def spotter(name, threshold=0.25, score=1.0, keywords=None, keywords_file=None):
    d, epoch, words = KWS[name]
    d = MODELS / d
    kw = keywords_file or d / "geely-keywords.txt"
    if not keywords_file:
        kw.write_text("\n".join(keywords or words) + "\n", encoding="utf-8")
    joiner = d / f"joiner-{epoch}.int8.onnx"
    return sherpa_onnx.KeywordSpotter(
        tokens=str(d / "tokens.txt"), encoder=str(d / f"encoder-{epoch}.int8.onnx"),
        decoder=str(d / f"decoder-{epoch}.onnx"), joiner=str(joiner), num_threads=2,
        keywords_file=str(kw), keywords_score=score, keywords_threshold=threshold, max_active_paths=4)


def wakes(kws, audio):
    """Times (s) the keyword was spotted in a whole clip, streamed like a live mic."""
    s = kws.create_stream()
    hits, pos, step = [], 0, SR // 10
    tail = np.zeros(SR // 2, np.float32)
    for x in (audio, tail):
        for i in range(0, len(x), step):
            s.accept_waveform(SR, x[i:i + step])
            pos += len(x[i:i + step])
            while kws.is_ready(s):
                kws.decode_stream(s)
                if kws.get_result(s):
                    hits.append(pos / SR)
                    kws.reset_stream(s)
    return hits


def negatives(n_casablanca):
    sets = {"owner (train/data)": [load_audio(p) for p in sorted((VOICE / "train" / "data").rglob("*.wav"))],
            "car takes": [load_audio(p) for p in sorted((BAKEOFF / "recordings").glob("car-*/*.wav"))]}
    if n_casablanca:
        from casablanca_eval import decode_wav
        rows = []
        for f in sorted((MODELS / "casablanca" / "Algeria").glob("test-*.parquet")):
            rows += pq.read_table(f, columns=["audio", "duration"]).to_pylist()
        rows = random.Random(0).sample([r for r in rows if r["duration"] <= 30], n_casablanca)
        sets["Casablanca TV"] = [decode_wav(r["audio"]["bytes"]) for r in rows]
    return sets


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pos", type=Path, nargs="*", default=[])
    ap.add_argument("--models", default="zh-en,wenet")
    ap.add_argument("--thresholds", default="0.15,0.25,0.35")
    ap.add_argument("--casablanca", type=int, default=400)
    ap.add_argument("--car", action="store_true", help="only the car's setting (app/kws-keywords.txt)")
    a = ap.parse_args()

    neg = negatives(a.casablanca)
    for k, v in neg.items():
        print(f"negatives: {k}: {len(v)} clips, {sum(map(len, v)) / SR / 60:.1f} min")
    pos = {p.name: [load_audio(w) for w in sorted(p.rglob("*.wav"))] for p in a.pos}
    for k, v in pos.items():
        print(f"positives: {k}: {len(v)} clips")
    print()
    head = ["model", "threshold"] + [f"wakes: {k}" for k in pos] + [f"false/h: {k}" for k in neg]
    print("| " + " | ".join(head) + " |")
    print("|" + "---|" * len(head))
    runs = [("zh-en", "car", lambda: spotter("zh-en", keywords_file=CAR_KEYWORDS))] if a.car else \
        [(m, f"{t:.2f}", lambda m=m, t=t: spotter(m, t)) for m in a.models.split(",") for t in map(float, a.thresholds.split(","))]
    for m, t, make in runs:
        kws = make()
        row = [m, t]
        for clips in pos.values():
            row.append(f"{sum(bool(wakes(kws, x)) for x in clips)}/{len(clips)}")
        for clips in neg.values():
            n = sum(len(wakes(kws, x)) for x in clips)
            hours = sum(map(len, clips)) / SR / 3600
            row.append(f"{n / hours:.1f} ({n})")
        print("| " + " | ".join(row) + " |", flush=True)


if __name__ == "__main__":
    main()
