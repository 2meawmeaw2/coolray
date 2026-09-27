"""Build refs.csv (file,cmd) for score.py from the order of car recordings.

    .venv/Scripts/python.exe -X utf8 bakeoff/make_refs.py bakeoff/recordings/car-<time> [--takes 2]
        [--skip 20260926-155501 ...] [--first 1] [--commands 20]

The car names each take by its time (yyyyMMdd-HHmmss.wav), so sorted names are the order the
owner spoke them: the recording list in voice/README.md, --takes times each, in list order
(01a 01b 02a 02b ...). --skip drops takes the owner flagged (a stray press, a false start)
before numbering. Writes <dir>/refs.csv and prints each take with its length, what the car
heard, and whether that already parsed to the expected command, so a take that slipped out
of order stands out.
"""
import argparse
import csv
import sys
import wave
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "nlu"))
from nlu import parse  # noqa: E402
from score import EXPECTED, judge  # noqa: E402


def heard(wav: Path) -> str:
    txt = wav.with_suffix(".txt")
    if not txt.exists():
        return ""
    lines = txt.read_text(encoding="utf-8").splitlines()
    return " | ".join(l[len("heard: "):] for l in lines if l.startswith("heard: "))


def seconds(wav: Path) -> float:
    with wave.open(str(wav)) as w:
        return w.getnframes() / w.getframerate()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("dir", type=Path)
    ap.add_argument("--takes", type=int, default=2)
    ap.add_argument("--first", type=int, default=1, help="command number of the first take")
    ap.add_argument("--commands", type=int, default=len(EXPECTED))
    ap.add_argument("--skip", nargs="*", default=[], help="take names (with or without .wav) to leave out")
    ap.add_argument("--lang", default="ar-DZ")
    a = ap.parse_args()

    skip = {s.removesuffix(".wav") for s in a.skip}
    wavs = sorted(p for p in a.dir.glob("*.wav") if p.stem not in skip)
    rows = []
    print(f"{'#':>3}  {'take':6} {'file':22} {'secs':>5}  car heard  ->  already right?")
    for i, w in enumerate(wavs):
        cmd = a.first + i // a.takes
        take = f"{cmd:02d}{chr(ord('a') + i % a.takes)}"
        if cmd > a.first + a.commands - 1:
            print(f"{i + 1:3}  {'extra':6} {w.name:22} {seconds(w):5.1f}  {heard(w)}")
            continue
        h = heard(w)
        full, intent = judge(parse(h, a.lang), EXPECTED[cmd]) if h and cmd in EXPECTED else (False, False)
        mark = "yes" if full else ("intent" if intent else "")
        print(f"{i + 1:3}  {take:6} {w.name:22} {seconds(w):5.1f}  {h}  ->  {mark}")
        rows.append({"file": w.name, "cmd": cmd, "take": take})

    want = a.commands * a.takes
    if len(wavs) != want:
        print(f"\n!! {len(wavs)} takes, expected {want}: check the list above for a stray or missing take (--skip NAME)")
    out = a.dir / "refs.csv"
    with open(out, "w", newline="", encoding="utf-8") as fh:
        wr = csv.DictWriter(fh, fieldnames=["file", "cmd", "take"])
        wr.writeheader()
        wr.writerows(rows)
    print(f"\nwrote {out} ({len(rows)} takes)")


if __name__ == "__main__":
    main()
