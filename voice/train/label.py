"""Turn takes recorded in the car into training data: hear each one, fix what the model heard.

    .venv/Scripts/python.exe -X utf8 train/label.py bakeoff/recordings/car-<time> [--since 20260927-1500]

For every take (car-voice.sh record on, then pull) it plays the audio, shows what Omnilingual v2
wrote, and asks: Enter = that is exactly what I said, type the right text = correct it,
r = replay, s = skip (noise, a stray press, someone else talking), q = quit.
Kept takes are copied to train/data/car-<folder>/ with the text as <name>.txt, following the
spelling rules in prompts.py (Arabic letters, numbers as words, ال). Takes already labelled
are skipped, so it can be done in several sittings.
Label only takes that are not also in a test set: a take trained on is no test.
"""
import argparse
import shutil
import sys
from pathlib import Path

import sounddevice as sd

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "bakeoff"))
from transcribe import SR, Omni, load_audio  # noqa: E402


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("folder", type=Path)
    ap.add_argument("--since", default="", help="only takes named at or after this time")
    a = ap.parse_args()

    out = HERE / "data" / f"car-{a.folder.name.removeprefix('car-')}"
    out.mkdir(parents=True, exist_ok=True)
    takes = [w for w in sorted(a.folder.glob("*.wav")) if w.stem >= a.since and not (out / f"{w.stem}.txt").exists()]
    print(f"{len(takes)} takes to label -> {out}\nloading Omnilingual v2…")
    asr = Omni("omni2")
    kept = 0
    for w in takes:
        audio = load_audio(w)
        if len(audio) < SR // 4:
            continue
        guess = " ".join(asr(audio).split())
        print(f"\n━━ {w.name}  ({len(audio) / SR:.1f} s)\n  heard: {guess}")
        while True:
            sd.play(audio, SR)
            k = input("  Enter = right, or type what you said (r = replay, s = skip, q = quit): ").strip()
            sd.stop()
            if k.lower() == "r":
                continue
            break
        if k.lower() == "q":
            break
        if k.lower() == "s":
            continue
        text = k or guess
        if not text:
            continue
        shutil.copy(w, out / w.name)
        (out / f"{w.stem}.txt").write_text(text + "\n", encoding="utf-8")
        kept += 1
    print(f"\n{kept} takes labelled in {out}")


if __name__ == "__main__":
    main()
