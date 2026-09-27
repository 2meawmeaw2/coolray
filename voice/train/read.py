"""Read the training sentences aloud; each take is saved with its sentence as the transcript.

    .venv/Scripts/python.exe -X utf8 train/read.py [--takes 2] [--only 1-40] [--device N] [--where laptop]

Opens a window with one line of train/prompts.tsv in large Arabic (terminals on Windows draw
Arabic unjoined and back to front). SPACE starts recording, SPACE again stops and saves;
R records the last take again; S skips the line; Q or closing the window stops. Read it the
way you speak: the written spelling is only the transcript ("la clim" is fine for الكليم).
Saves train/data/<where>-<date>/<id><take>.wav + .txt (001a.wav, 001b.wav, ...). Run it again
any time, any day: lines that already have their takes in any <where>-* folder are skipped.
Test recordings (bakeoff/record.py) stay out of this folder: a take trained on is no test.
"""
import argparse
import tkinter as tk
import wave
from datetime import date
from pathlib import Path

import numpy as np
import sounddevice as sd

HERE = Path(__file__).resolve().parent
SR = 16000
TAIL_MS = 250   # keep recording a moment after SPACE: the last syllable often ends on the key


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


class Reader:
    def __init__(self, a):
        self.takes = a.takes
        self.where = a.where
        self.out = HERE / "data" / f"{a.where}-{date.today():%Y%m%d}"
        self.out.mkdir(parents=True, exist_ok=True)
        keep = wanted(a.only, len(prompts()))
        self.rows = [r for r in prompts() if int(r[0]) in keep]
        self.pos = 0
        self.device = a.device if a.device is not None else sd.default.device[0]
        self.rate = SR
        try:
            sd.check_input_settings(device=self.device, samplerate=SR, channels=1, dtype="int16")
        except Exception:
            self.rate = int(sd.query_devices(self.device, "input")["default_samplerate"])
        self.stream = None
        self.stopping = False
        self.chunks = []
        self.level = 0.0
        self.last = None          # (wav, txt) of the last take, for R
        self.saved_now = 0

        self.root = tk.Tk()
        self.root.title("Darija training — read aloud")
        self.root.geometry("1100x520")
        self.root.configure(bg="#111")
        self.top = tk.Label(self.root, fg="#aaa", bg="#111", font=("Segoe UI", 14))
        self.top.pack(pady=(18, 0))
        self.text = tk.Label(self.root, fg="#fff", bg="#111", font=("Segoe UI", 40, "bold"), wraplength=1040)
        self.text.pack(expand=True)
        self.meter = tk.Canvas(self.root, width=600, height=14, bg="#222", highlightthickness=0)
        self.meter.pack()
        self.bar = self.meter.create_rectangle(0, 0, 0, 14, fill="#3c3", width=0)
        self.status = tk.Label(self.root, fg="#ddd", bg="#111", font=("Segoe UI", 16))
        self.status.pack(pady=(10, 4))
        self.keys = tk.Label(self.root, fg="#777", bg="#111", font=("Segoe UI", 12),
                             text="SPACE start / stop and save     R redo last take     S skip line     Q quit")
        self.keys.pack(pady=(0, 16))
        self.root.bind("<space>", lambda e: self.space())
        self.root.bind("<Key-r>", lambda e: self.redo())
        self.root.bind("<Key-s>", lambda e: self.skip())
        self.root.bind("<Key-q>", lambda e: self.quit())
        self.root.protocol("WM_DELETE_WINDOW", self.quit)
        mic = sd.query_devices(self.device, "input")["name"]
        self.advance()
        self.say(f"Mic: {mic}.   Press SPACE and read the sentence.")
        self.tick()

    # ---- takes ------------------------------------------------------------------

    def have(self, i):
        """Takes of line i in any folder of this mic, from any day."""
        return sum(len(list(d.glob(f"{i}?.wav"))) for d in (HERE / "data").glob(f"{self.where}-*"))

    def advance(self):
        """Moves to the first line from here that still needs takes."""
        while self.pos < len(self.rows) and self.have(self.rows[self.pos][0]) >= self.takes:
            self.pos += 1
        if self.pos >= len(self.rows):
            self.text.config(text="✓", fg="#3c3")
            self.top.config(text=f"All lines have {self.takes} takes.  {self.total()} takes in train/data.")
            self.say("Done. Close the window, then train: train/finetune.py")
            return False
        i, t, _ = self.rows[self.pos]
        done = sum(min(self.have(r[0]), self.takes) for r in self.rows)
        self.text.config(text=t, fg="#fff")
        self.top.config(text=f"line {i} of {len(prompts())}   ·   take {self.have(i) + 1} of {self.takes}   ·   "
                             f"{done} of {len(self.rows) * self.takes} takes done")
        return True

    def total(self):
        return len(list((HERE / "data").rglob("*.wav")))

    def say(self, s, color="#ddd"):
        self.status.config(text=s, fg=color)

    # ---- keys -------------------------------------------------------------------

    def space(self):
        if self.stream is None:
            if self.pos >= len(self.rows):
                return
            self.chunks = []
            self.stream = sd.InputStream(device=self.device, samplerate=self.rate, channels=1, dtype="int16",
                                         callback=self.on_audio)
            self.stream.start()
            self.say("● Recording…  SPACE when you have finished", "#f55")
        elif not self.stopping:
            self.stopping = True
            self.say("saving…")
            self.root.after(TAIL_MS, self.finish)

    def on_audio(self, data, frames, t, status):
        self.chunks.append(data.copy())
        self.level = float(np.abs(data.astype(np.int32)).max()) / 32768

    def finish(self):
        self.stopping = False
        self.stream.stop()
        self.stream.close()
        self.stream = None
        pcm = np.concatenate(self.chunks)[:, 0] if self.chunks else np.zeros(0, np.int16)
        secs = len(pcm) / self.rate
        if secs < 0.4:
            self.say("Too short, not saved. SPACE to try again.", "#fa0")
            return
        peak = np.abs(pcm.astype(np.int32)).max() / 32768
        x = pcm[:len(pcm) // 320 * 320].astype(np.float32).reshape(-1, 320) / 32768
        voice = 20 * np.log10(max(float(np.percentile(np.sqrt((x ** 2).mean(1)), 95)), 1e-6))
        if voice < -55:   # a silent take (the mic dropped out once: 027a, 2026-09-27) must not be trained on
            self.say("No voice in that take, not saved. Is the mic on? SPACE to try again.", "#f55")
            return
        i, text, _ = self.rows[self.pos]
        used = {p.stem for p in self.out.glob(f"{i}?.wav")}
        name = next(f"{i}{c}" for c in "abcdefghij" if f"{i}{c}" not in used)
        wav, txt = self.out / f"{name}.wav", self.out / f"{name}.txt"
        with wave.open(str(wav), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(self.rate)
            w.writeframes(pcm.tobytes())
        txt.write_text(text + "\n", encoding="utf-8")
        self.last = (wav, txt)
        self.saved_now += 1
        db = 20 * np.log10(max(peak, 1e-6))
        warn = ("   ⚠ very quiet: come closer to the laptop" if db < -30 else
                "   ⚠ too loud (clipped): move back a little" if peak > 0.99 else "")
        self.advance()
        self.say(f"Saved {name} ({secs:.1f} s).{warn}   SPACE for the next one, R to redo it.",
                 "#fa0" if warn else "#3c3")

    def redo(self):
        if self.stream is not None or self.last is None:
            return
        for f in self.last:
            f.unlink(missing_ok=True)
        self.saved_now -= 1
        name = self.last[0].stem
        self.last = None
        # back to the line of the removed take
        self.pos = next(k for k, r in enumerate(self.rows) if r[0] == name[:-1])
        self.advance()
        self.say(f"Removed {name}. SPACE to record it again.", "#fa0")

    def skip(self):
        if self.stream is not None or self.pos >= len(self.rows):
            return
        self.pos += 1
        self.last = None
        if self.advance():
            self.say("Skipped. SPACE to record this one.")

    def quit(self):
        if self.stream is not None:
            self.stream.abort()
            self.stream.close()
        print(f"{self.saved_now} takes saved now, {self.total()} in train/data")
        self.root.destroy()

    def tick(self):
        """Level meter: green while recording, grey otherwise."""
        on = self.stream is not None
        w = int(600 * min(1.0, (self.level * 1.6) if on else 0))
        self.meter.coords(self.bar, 0, 0, w, 14)
        self.meter.itemconfig(self.bar, fill="#f55" if self.level > 0.95 else "#3c3")
        if not on:
            self.level = 0.0
        self.root.after(50, self.tick)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--takes", type=int, default=2)
    ap.add_argument("--only", default="", help="line numbers, e.g. 1-40,120")
    ap.add_argument("--device", type=int, help="input device (bakeoff/record.py --list-devices)")
    ap.add_argument("--where", default="laptop", help="which mic, kept in the folder name")
    a = ap.parse_args()
    Reader(a).root.mainloop()


if __name__ == "__main__":
    main()
