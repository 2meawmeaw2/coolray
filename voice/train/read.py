"""Read the training sentences aloud; each take is saved with its sentence as the transcript.

    .venv/Scripts/python.exe -X utf8 train/read.py [--takes 2] [--only 1-40] [--device N] [--where car]

Shows a line of train/prompts.tsv, you press Enter, read it the way you speak (the written
spelling is only the transcript: say "la clim" if that is how you say it), press Enter again.
Saves train/data/<where>-<date>/<id><take>.wav + .txt (001a.wav, 001b.wav, ...). Run it again
any time: lines that already have their takes are skipped, so it can be done in several
sittings. Keys after a take: Enter = keep, r = redo, s = skip the line, q = quit.
Test recordings (bakeoff/record.py) stay out of this folder: a take trained on is no test.
"""
import argparse
import sys
from datetime import date
from pathlib import Path

import numpy as np
import sounddevice as sd

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "bakeoff"))
from record import record, save  # noqa: E402  (bakeoff/record.py: Enter-to-stop recording)


def prompts():
    rows = []
    for line in open(HERE / "prompts.tsv", encoding="utf-8"):
        i, text, expect = line.rstrip("\n").split("\t")
        rows.append((i, text, expect))
    return rows


def wanted(spec, n):
    if not spec:
        return set(range(1, n + 1))
    out = set()
    for part in spec.split(","):
        a, _, b = part.partition("-")
        out.update(range(int(a), int(b or a) + 1))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--takes", type=int, default=2)
    ap.add_argument("--only", default="", help="line numbers, e.g. 1-40,120")
    ap.add_argument("--device", type=int)
    ap.add_argument("--where", default="laptop", help="laptop or car: which mic, kept in the folder name")
    a = ap.parse_args()

    rows = prompts()
    keep = wanted(a.only, len(rows))
    out = HERE / "data" / f"{a.where}-{date.today():%Y%m%d}"
    out.mkdir(parents=True, exist_ok=True)
    device = a.device if a.device is not None else sd.default.device[0]
    print(f"mic: {sd.query_devices(device, 'input')['name']}\ntakes go to {out}\n")

    kept = 0
    for i, text, expect in rows:
        if int(i) not in keep:
            continue
        have = sorted(out.glob(f"{i}?.wav"))
        if len(have) >= a.takes:
            continue
        print(f"\n━━ {i}/{len(rows)}   {text}")
        stop = False
        while len(sorted(out.glob(f"{i}?.wav"))) < a.takes:
            name = f"{i}{'abcdefghij'[len(sorted(out.glob(f'{i}?.wav')))]}"
            k = input(f"  take {name}: Enter to start (s = skip line, q = quit) ").strip().lower()
            if k in ("s", "q"):
                stop = k == "q"
                break
            pcm, rate = record(device)
            peak = np.abs(pcm.astype(np.int32)).max() / 32768 if len(pcm) else 0
            db = 20 * np.log10(max(peak, 1e-6))
            warn = "  ⚠ very quiet" if db < -30 else ("  ⚠ clipped" if peak > 0.99 else "")
            print(f"  {len(pcm) / rate:.1f} s, peak {db:.0f} dBFS{warn}")
            k = input("  Enter = keep, r = redo ").strip().lower()
            if k == "r" or len(pcm) < rate // 4:
                continue
            save(out / f"{name}.wav", pcm, rate)
            (out / f"{name}.txt").write_text(text + "\n", encoding="utf-8")
            kept += 1
        if stop:
            break
    total = len(list(out.glob("*.wav")))
    print(f"\n{kept} takes kept now, {total} in {out}")


if __name__ == "__main__":
    main()
