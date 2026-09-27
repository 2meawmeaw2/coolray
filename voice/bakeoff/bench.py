"""Transcribe a folder of takes with every candidate and score the commands, in one go.

    .venv/Scripts/python.exe -X utf8 bakeoff/bench.py bakeoff/recordings/laptop-20260926 [--models omni,omni2,xlsr-dz]

Uses <folder>/refs.csv when there is one (car takes), else the take names (01a -> command 1).
Writes bakeoff/out/<folder>.csv (transcripts) and bakeoff/out/<folder>.md (score).
"""
import argparse
import subprocess
import sys
from pathlib import Path

BAKEOFF = Path(__file__).resolve().parent


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("folder", type=Path)
    ap.add_argument("--models", default="omni,omni2,omni2-hot3,xlsr-dz,hadra")
    a = ap.parse_args()

    out = BAKEOFF / "out"
    csv = out / f"{a.folder.name}.csv"
    py = [sys.executable, "-u", "-X", "utf8"]
    subprocess.run(py + [str(BAKEOFF / "transcribe.py"), str(a.folder), "--models", a.models, "--out", str(csv)], check=True)
    refs = a.folder / "refs.csv"
    subprocess.run(py + [str(BAKEOFF / "score.py"), "--transcripts", str(csv), "--out", str(out / f"{a.folder.name}.md")]
                   + (["--refs", str(refs)] if refs.exists() else []), check=True)


if __name__ == "__main__":
    main()
