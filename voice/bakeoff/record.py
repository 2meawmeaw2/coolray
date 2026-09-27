"""Record a test set on the laptop mic: the command list said your own way, never trained on.

    .venv/Scripts/python.exe -X utf8 bakeoff/record.py [--takes 2] [--only 1,2,3] [--device N] [--list-devices]

Opens a window (terminals on Windows draw Arabic unjoined and back to front) with one command
of the list in English and an example in the owner's words. Say it the way you would in the
car: the example only says what is meant. SPACE starts recording, SPACE again stops and saves;
R records the last take again; S skips the command; Q or closing the window stops.
Redo a take only when you misspoke, never because of what a model might make of it: that is
why the window shows no transcript (a test redone until the model gets it right measures nothing).

Takes go to bakeoff/recordings/laptop-<date>/NNx.wav (01a, 01b, ...); score.py reads the command
from the file name. Commands that already have their takes in that folder are skipped, so it
can be run again the same day. Never copy these into train/data: a take trained on is no test.
"""
import argparse
import sys
import tkinter as tk
import wave
from datetime import date
from pathlib import Path

import numpy as np
import sounddevice as sd

BAKEOFF = Path(__file__).resolve().parent
SR = 16000
TAIL_MS = 250   # keep recording a moment after SPACE: the last syllable often ends on the key

# voice/README.md recording list, examples in the owner's words (train/prompts.py). The numbers
# never change, because score.py reads them from file names: 20 (next song) was dropped on
# 2026-09-27 (the product plays no music) and is not reused.
COMMANDS = {
    1: ("turn on the A/C", "شعل لاكليم"),
    2: ("turn off the A/C", "طفي لاكليم"),
    3: ("set the temperature to 22", "دير لاكليم على اثنين و عشرين"),
    4: ("warmer / colder", "سخن شوية / برد شوية"),
    5: ("fan speed up", "زيد الريح"),
    6: ("blow the air on the windscreen", "دير الريح على الباربريز"),
    7: ("open the driver's window", "حل التاقة تاعي"),
    8: ("close all the windows", "اغلق التاقات قاع"),
    9: ("open the window a little / halfway", "حل التاقة شوية"),
    10: ("open the sunroof", "حل الطوا"),
    11: ("heat the driver's seat", "سخن الكرسي تاعي"),
    12: ("turn on seat massage", "شعل الماساج"),
    13: ("open the trunk", "حل لامال"),
    14: ("turn on the headlights", "شعل الفار"),
    15: ("make the screen brighter", "ضوي الشاشة"),
    16: ("sport / eco mode", "دير مود سبور"),
    17: ("open the navigation", "حل الخريطة"),
    18: ("two at once: A/C on and close the windows", "شعل لاكليم واغلق التاقات"),
    19: ("open YouTube", "حل يوتوب"),
    21: ("set the temperature to 18", "دير لاكليم على ثمنطاش"),
    22: ("set the temperature to 25", "دير لاكليم على خمسة و عشرين"),
    23: ("fan to level 3", "دير الفونتيلاتور على ثلاثة"),
    24: ("turn on the fog lights", "شغل الضو تاع الضباب"),
    25: ("open the fuel flap", "حل الغطا تاع ليصانص"),
    26: ("close the trunk", "اغلق لامال"),
    27: ("turn off the headlights", "طفي الفار"),
}


class Recorder:
    def __init__(self, a):
        self.takes = a.takes
        self.out = a.out
        self.out.mkdir(parents=True, exist_ok=True)
        self.todo = [int(x) for x in a.only.split(",") if x] or list(COMMANDS)
        unknown = [n for n in self.todo if n not in COMMANDS]
        if unknown:
            sys.exit(f"no command {unknown} in the list")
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
        self.last = None          # the last take, for R
        self.saved_now = 0

        self.root = tk.Tk()
        self.root.title("Darija test set — say it your way")
        self.root.geometry("1100x520")
        self.root.configure(bg="#111")
        self.top = tk.Label(self.root, fg="#aaa", bg="#111", font=("Segoe UI", 14))
        self.top.pack(pady=(18, 0))
        self.task = tk.Label(self.root, fg="#fff", bg="#111", font=("Segoe UI", 36, "bold"), wraplength=1040)
        self.task.pack(expand=True)
        self.hint = tk.Label(self.root, fg="#888", bg="#111", font=("Segoe UI", 24), wraplength=1040)
        self.hint.pack(pady=(0, 18))
        self.meter = tk.Canvas(self.root, width=600, height=14, bg="#222", highlightthickness=0)
        self.meter.pack()
        self.bar = self.meter.create_rectangle(0, 0, 0, 14, fill="#3c3", width=0)
        self.status = tk.Label(self.root, fg="#ddd", bg="#111", font=("Segoe UI", 16))
        self.status.pack(pady=(10, 4))
        self.keys = tk.Label(self.root, fg="#777", bg="#111", font=("Segoe UI", 12),
                             text="SPACE start / stop and save     R redo last take     S skip command     Q quit")
        self.keys.pack(pady=(0, 16))
        self.root.bind("<space>", lambda e: self.space())
        self.root.bind("<Key-r>", lambda e: self.redo())
        self.root.bind("<Key-s>", lambda e: self.skip())
        self.root.bind("<Key-q>", lambda e: self.quit())
        self.root.protocol("WM_DELETE_WINDOW", self.quit)
        mic = sd.query_devices(self.device, "input")["name"]
        self.advance()
        self.say(f"Mic: {mic}.   SPACE, then say it your way: the grey line is only an example.")
        self.tick()

    # ---- takes ------------------------------------------------------------------

    def have(self, n):
        return len(list(self.out.glob(f"{n:02d}?.wav")))

    def advance(self):
        """Moves to the first command from here that still needs takes."""
        while self.pos < len(self.todo) and self.have(self.todo[self.pos]) >= self.takes:
            self.pos += 1
        if self.pos >= len(self.todo):
            self.task.config(text="✓", fg="#3c3")
            self.hint.config(text="")
            self.top.config(text=f"All commands have {self.takes} takes in {self.out.name}.")
            self.say("Done. Close the window.")
            return False
        n = self.todo[self.pos]
        what, example = COMMANDS[n]
        done = sum(min(self.have(k), self.takes) for k in self.todo)
        self.task.config(text=what, fg="#fff")
        self.hint.config(text=example)
        self.top.config(text=f"command {n}   ·   take {self.have(n) + 1} of {self.takes}   ·   "
                             f"{done} of {len(self.todo) * self.takes} takes done")
        return True

    def say(self, s, color="#ddd"):
        self.status.config(text=s, fg=color)

    # ---- keys -------------------------------------------------------------------

    def space(self):
        if self.stream is None:
            if self.pos >= len(self.todo):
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
        if voice < -55:
            self.say("No voice in that take, not saved. Is the mic on? SPACE to try again.", "#f55")
            return
        n = self.todo[self.pos]
        used = {p.stem for p in self.out.glob(f"{n:02d}?.wav")}
        name = next(f"{n:02d}{c}" for c in "abcdefghijklmnopqrstuvwxyz" if f"{n:02d}{c}" not in used)
        wav = self.out / f"{name}.wav"
        with wave.open(str(wav), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(self.rate)
            w.writeframes(pcm.tobytes())
        self.last = wav
        self.saved_now += 1
        db = 20 * np.log10(max(peak, 1e-6))
        warn = ("   ⚠ very quiet: come closer to the laptop" if db < -30 else
                "   ⚠ too loud (clipped): move back a little" if peak > 0.99 else "")
        self.advance()
        self.say(f"Saved {name} ({secs:.1f} s).{warn}   SPACE for the next one, R only if you misspoke.",
                 "#fa0" if warn else "#3c3")

    def redo(self):
        if self.stream is not None or self.last is None:
            return
        self.last.unlink(missing_ok=True)
        self.saved_now -= 1
        name = self.last.stem
        self.last = None
        self.pos = self.todo.index(int(name[:2]))
        self.advance()
        self.say(f"Removed {name}. SPACE to record it again.", "#fa0")

    def skip(self):
        if self.stream is not None or self.pos >= len(self.todo):
            return
        self.pos += 1
        self.last = None
        if self.advance():
            self.say("Skipped. SPACE to record this one.")

    def quit(self):
        if self.stream is not None:
            self.stream.abort()
            self.stream.close()
        print(f"{self.saved_now} takes saved now, {len(list(self.out.glob('*.wav')))} in {self.out}")
        print("next: .venv/Scripts/python.exe -X utf8 bakeoff/bench.py "
              f"{self.out.relative_to(BAKEOFF.parent).as_posix()} --models omni2,omni2-dz-onnx")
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
    ap.add_argument("--takes", type=int, default=2, help="takes per command")
    ap.add_argument("--only", default="", help="command numbers, e.g. 1,2,3")
    ap.add_argument("--device", type=int, help="input device index (--list-devices)")
    ap.add_argument("--list-devices", action="store_true")
    ap.add_argument("--out", type=Path, default=BAKEOFF / "recordings" / f"laptop-{date.today():%Y%m%d}")
    a = ap.parse_args()
    if a.list_devices:
        print(sd.query_devices())
        return
    Recorder(a).root.mainloop()


if __name__ == "__main__":
    main()
