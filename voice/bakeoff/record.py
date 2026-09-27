"""Record the command list on the laptop mic, for the bake-off now and fine-tuning later.

    .venv/Scripts/python.exe -X utf8 bakeoff/record.py [--takes 3] [--only 1,2,3] [--device N]
        [--no-live] [--list-devices]

For each command of the recording list (voice/README.md): press Enter, say it the way you would
in the car, press Enter again. After each take it shows what Omnilingual v2 heard and what the
parser made of it (--no-live to skip). Keys after a take: Enter = keep, r = redo, s = skip the
rest of this command, q = quit. Kept takes stay.

Takes go to bakeoff/recordings/laptop-<date>/NNx.wav (01a, 01b, ...), which score.py reads
without a refs.csv; running it again the same day adds takes after the existing ones. Vary
the takes the way you really talk (الكليم / لاكليم / la clim, 22 / vingt-deux), and read the
command, not the hint.
"""
import argparse
import sys
import time
import wave
from datetime import date
from pathlib import Path

import numpy as np
import sounddevice as sd

BAKEOFF = Path(__file__).resolve().parent
sys.path.insert(0, str(BAKEOFF))
sys.path.insert(0, str(BAKEOFF.parent / "nlu"))

# voice/README.md recording list; the Darija hints only say what is meant
COMMANDS = {
    1: ("turn on the A/C", "شعل الكليم"),
    2: ("turn off the A/C", "طفي الكليم"),
    3: ("set the temperature to 22", "دير الكليم على 22"),
    4: ("warmer / colder", "سخن شوية / برد شوية"),
    5: ("fan speed up", "زيد الريح"),
    6: ("blow the air on the windscreen", "دير الريح على الباربريز"),
    7: ("open the driver's window", "حل الطاقة تاعي"),
    8: ("close all the windows", "سكر الطاقات قاع"),
    9: ("open the window a little / halfway", "حل الطاقة شوية"),
    10: ("open the sunroof", "حل التوا"),
    11: ("heat the driver's seat", "سخن الكرسي تاعي"),
    12: ("turn on seat massage", "شعل الماساج"),
    13: ("open the trunk", "حل الكوفر"),
    14: ("turn on the headlights", "شعل الضو"),
    15: ("make the screen brighter", "ضوي الشاشة"),
    16: ("sport / eco mode", "حط سبور"),
    17: ("open the navigation / the music", "حل الخريطة"),
    18: ("two at once: A/C on and close the windows", "شعل الكليم و سكر الطاقات"),
    19: ("open Spotify (or YouTube)", "حل سبوتيفاي"),
    20: ("next song", "الغنية الجاية"),
}
SR = 16000


def record(device):
    """Records until Enter; returns (int16 samples, rate)."""
    info = sd.query_devices(device, "input")
    rate = SR
    try:
        sd.check_input_settings(device=device, samplerate=SR, channels=1, dtype="int16")
    except Exception:
        rate = int(info["default_samplerate"])   # saved as is; transcribe.py resamples with ffmpeg
    chunks = []
    with sd.InputStream(device=device, samplerate=rate, channels=1, dtype="int16",
                        callback=lambda data, n, t, status: chunks.append(data.copy())):
        input("  ● recording… Enter to stop ")
    return (np.concatenate(chunks)[:, 0] if chunks else np.zeros(0, np.int16)), rate


def save(path, pcm, rate):
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(pcm.tobytes())


def next_name(folder, n):
    used = {p.stem for p in folder.glob(f"{n:02d}*.wav")}
    for c in "abcdefghijklmnopqrstuvwxyz":
        if f"{n:02d}{c}" not in used:
            return f"{n:02d}{c}"
    raise SystemExit(f"command {n}: 26 takes already")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--takes", type=int, default=3, help="takes per command this run")
    ap.add_argument("--only", default="", help="command numbers, e.g. 1,2,3")
    ap.add_argument("--device", type=int, help="input device index (--list-devices)")
    ap.add_argument("--list-devices", action="store_true")
    ap.add_argument("--no-live", action="store_true", help="don't decode each take")
    ap.add_argument("--out", type=Path, default=BAKEOFF / "recordings" / f"laptop-{date.today():%Y%m%d}")
    a = ap.parse_args()

    if a.list_devices:
        print(sd.query_devices())
        return
    device = a.device if a.device is not None else sd.default.device[0]
    print(f"mic: {sd.query_devices(device, 'input')['name']}   (--list-devices / --device N to change)")
    a.out.mkdir(parents=True, exist_ok=True)
    print(f"takes go to {a.out}\n")

    live = None
    if not a.no_live:
        from nlu import parse
        from transcribe import Omni, load_audio
        print("loading Omnilingual v2 for live feedback…")
        asr = Omni("omni2")

        def live(path):
            text = asr(load_audio(path))
            return text, "; ".join(f"{c.intent} {c.entities}" for c in parse(text, "ar-DZ") if c.intent) or "—"

    todo = [int(x) for x in a.only.split(",") if x] or list(COMMANDS)
    kept = 0
    quit_ = False
    for n in todo:
        if quit_:
            break
        what, hint = COMMANDS[n]
        print(f"\n━━ {n:2d}. {what}      (e.g. {hint})")
        t = 0
        while t < a.takes:
            name = next_name(a.out, n)
            k = input(f"  take {name}: Enter to start (s = next command, q = quit) ").strip().lower()
            if k in ("s", "q"):
                quit_ = k == "q"
                break
            pcm, rate = record(device)
            secs = len(pcm) / rate
            peak = np.abs(pcm.astype(np.int32)).max() / 32768 if len(pcm) else 0
            db = 20 * np.log10(max(peak, 1e-6))
            warn = "  ⚠ very quiet: move closer / raise the mic level" if db < -30 else ("  ⚠ clipped: lower the mic level" if peak > 0.99 else "")
            path = a.out / f"{name}.wav"
            save(path, pcm, rate)
            print(f"  {secs:.1f} s, peak {db:.0f} dBFS{warn}")
            if live and secs >= 0.3:
                text, parsed = live(path)
                print(f"  heard: {text}\n  → {parsed}")
            k = input("  Enter = keep, r = redo, s = next command, q = quit ").strip().lower()
            if k == "r":
                path.unlink()
                continue
            kept += 1
            t += 1
            if k in ("s", "q"):
                quit_ = k == "q"
                break
    print(f"\n{kept} takes kept in {a.out}")
    print("next: .venv/Scripts/python.exe -X utf8 bakeoff/bench.py " + a.out.relative_to(BAKEOFF.parent).as_posix())


if __name__ == "__main__":
    main()
