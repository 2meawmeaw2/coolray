"""Speak and see what the car would do: the words the model heard and the command they make.

    .venv/Scripts/python.exe -X utf8 bakeoff/live.py [--model omni2-dz-onnx] [--compare omni2] [--device N] [--no-wake]

A window; SPACE is the steering-wheel button, and saying "Geely" does the same, with the car's
keyword spotter and keyword file (bakeoff/wake.py, app/kws-keywords.txt): the mic stays open
while it waits, and the second before "Geely" was spotted goes into the session, as in the car. It listens the way the car's app does
(app/.../asr/OmniEngine.java, VoiceAssistantService.java): Silero VAD finds where you pause,
everything since your first word is decoded with 0.3 s of silence around it, and the parser
runs on that. Once the car would act on it (✓) it stops listening, like the car; otherwise it keeps
listening until 5 s after you stop talking (7.5 s if you say nothing, 15 s at most), or SPACE.
--compare shows what a second model hears in the same audio (--compare "" for none).
Every press is kept in bakeoff/recordings/live-<date>/ (wav + live.tsv, not in git), so a
wrong one can be looked at later. They are not training data: train/read.py records those.
"""
import argparse
import csv
import queue
import sys
import threading
import time
import tkinter as tk
import wave
from datetime import date, datetime
from pathlib import Path

import numpy as np
import sherpa_onnx
import sounddevice as sd

BAKEOFF = Path(__file__).resolve().parent
sys.path.insert(0, str(BAKEOFF))
sys.path.insert(0, str(BAKEOFF.parent / "nlu"))
from nlu import parse  # noqa: E402
from transcribe import MODELS, SR, Omni  # noqa: E402
from wake import CAR_KEYWORDS, spotter  # noqa: E402

# the car's numbers (OmniEngine.java, VoiceAssistantService.java)
WINDOW = 512                 # Silero VAD frame, 32 ms
PRE_ROLL = int(0.4 * SR)     # audio kept from before the VAD said "speech"
POST_ROLL = int(0.3 * SR)    # and after it said "silence"
PAD = int(0.3 * SR)          # silence added on both sides of the clip
MAX_DECODE = 8 * SR          # decode at most the last 8 s
NOTHING_SAID = 7.5           # seconds
AFTER_SPEECH = 5.0
MAX_SESSION = 15.0


def vad_config():
    cfg = sherpa_onnx.VadModelConfig()
    cfg.silero_vad.model = str(MODELS / "silero_vad.onnx")
    cfg.silero_vad.threshold = 0.5
    cfg.silero_vad.min_silence_duration = 0.8   # 0.6 s cut 'دير الكليم على … 22' before the number
    cfg.silero_vad.min_speech_duration = 0.25
    cfg.silero_vad.max_speech_duration = 10
    cfg.silero_vad.window_size = WINDOW
    cfg.sample_rate = SR
    cfg.num_threads = 1
    return cfg


def commands(text):
    return [c for c in parse(text, "ar-DZ") if c.intent]


def acts(c):
    """Whether the car's CarControl.run would do this (or refuse it for a reason worth saying)
    rather than answer NOT_UNDERSTOOD, which keeps the car listening. A summary of
    app/.../car/CarControl.java: keep the two in step."""
    e, i = c.entities, c.intent
    a, v, u = e.get("action"), e.get("value"), e.get("unit")
    if i in ("ac_control", "window_control", "trunk_control", "light_control"):
        return a in ("set", "unset")
    if i == "change_ac_temp":
        setpoint = v is not None and 15 <= v <= 30 and u != "percent"
        return a in ("unset", "increase", "decrease") or setpoint or (u == "percent" and v in (1, 50, 100))
    if i == "change_fan_speed":
        return any(e.get(k) for k in ("dir_face", "dir_feet", "dir_windscreen", "dir_all")) or             a in ("increase", "decrease", "unset") or (v is not None and u == "number")
    if i == "exterior_light_control":
        return any(e.get(k) for k in ("fog", "parking", "headlights")) and a in ("set", "unset")
    if i == "screen_brightness":
        return bool(e.get("auto")) or a in ("increase", "decrease", "unset") or v is not None
    # these always act, or refuse with a reason (no massage seats, drive mode read-only here)
    return i in ("seat_heat", "seat_ventilation", "fuel_door_open", "open_app", "media_control",
                 "seat_massage", "drive_mode", "play_text")


def describe(cmds):
    out = []
    for c in cmds:
        ents = ", ".join(f"{k}: {v}" for k, v in c.entities.items())
        out.append(("✓ " if acts(c) else "? ") + (f"{c.intent} ({ents})" if ents else c.intent))
    return "   +   ".join(out) or "no command"


def color(cmds, bright=True):
    """Green: the car acts. Orange: parsed, but the car would not know what to do. Red: nothing."""
    if any(acts(c) for c in cmds):
        return "#3c3" if bright else "#6a6"
    return ("#fa0" if bright else "#a80") if cmds else ("#e66" if bright else "#a55")


class Session:
    """One button press, as OmniEngine: feed 16 kHz audio, get a decode at every pause."""

    def __init__(self, cfg, model, compare=None):
        self.vad = sherpa_onnx.VoiceActivityDetector(cfg, buffer_size_in_seconds=30)
        self.model, self.compare = model, compare
        self.chunks, self.pending = [], np.zeros(0, np.float32)
        self.first = None          # where the first word starts, minus the pre-roll
        self.spoke = None          # time of the last frame the VAD called speech

    def feed(self, x):
        self.chunks.append(x)
        self.pending = np.concatenate([self.pending, x])
        while len(self.pending) >= WINDOW:
            self.vad.accept_waveform(self.pending[:WINDOW])
            self.pending = self.pending[WINDOW:]
            if self.vad.is_speech_detected():
                self.spoke = time.monotonic()
        return self.drain()

    def flush(self):
        self.vad.flush()
        return self.drain()

    def audio(self):
        return np.concatenate(self.chunks) if self.chunks else np.zeros(0, np.float32)

    def drain(self):
        """(text, commands, compare text, compare commands) for each segment end."""
        out = []
        while not self.vad.empty():
            seg = self.vad.front
            start, n = seg.start, len(seg.samples)   # read before pop(): pop frees the segment
            self.vad.pop()
            heard = self.audio()
            if self.first is None:
                self.first = max(0, start - PRE_ROLL)
            end = min(len(heard), start + n + POST_ROLL)
            a = max(self.first, end - MAX_DECODE)
            if end - a < SR // 4:
                continue
            z = np.zeros(PAD, np.float32)
            clip = np.concatenate([z, heard[a:end], z])
            text = self.model(clip).strip()
            ctext = self.compare(clip).strip() if self.compare else ""
            out.append((text, commands(text), ctext, commands(ctext)))
        return out


class Live:
    def __init__(self, a):
        print(f"loading {a.model}" + (f" and {a.compare}" if a.compare else "") + " …")
        self.name, self.cname = a.model, a.compare
        self.model = Omni(a.model)
        self.compare = Omni(a.compare) if a.compare else None
        self.kws = None if a.no_wake else spotter("zh-en", keywords_file=CAR_KEYWORDS)
        self.closing = False
        self.cfg = vad_config()
        self.out = BAKEOFF / "recordings" / f"live-{date.today():%Y%m%d}"
        self.device = a.device if a.device is not None else sd.default.device[0]
        self.rate = SR
        try:
            sd.check_input_settings(device=self.device, samplerate=SR, channels=1, dtype="int16")
        except Exception:
            self.rate = int(sd.query_devices(self.device, "input")["default_samplerate"])
        self.state = "idle"        # idle -> listening -> finishing -> idle
        self.stream = None
        self.audio = queue.Queue()   # mic -> worker
        self.ui = queue.Queue()      # worker -> window
        self.level = 0.0

        self.root = tk.Tk()
        self.root.title("Darija voice — try it")
        self.root.geometry("1100x640")
        self.root.configure(bg="#111")
        small = dict(bg="#111", font=("Segoe UI", 13))
        keys = 'Say "Geely", or SPACE (the steering-wheel button)' if self.kws else "SPACE = the steering-wheel button"
        tk.Label(self.root, fg="#aaa", text=f"{keys}      Q = quit", **small).pack(pady=(14, 6))
        tk.Label(self.root, fg="#777", text=f"{a.model} heard:", **small).pack()
        self.heard = tk.Label(self.root, fg="#fff", bg="#111", font=("Segoe UI", 38, "bold"), wraplength=1040)
        self.heard.pack(pady=(4, 4))
        self.cmd = tk.Label(self.root, fg="#777", bg="#111", font=("Segoe UI", 20), wraplength=1040)
        self.cmd.pack(pady=(0, 18))
        if self.compare:
            tk.Label(self.root, fg="#777", text=f"{a.compare} heard:", **small).pack()
            self.cheard = tk.Label(self.root, fg="#bbb", bg="#111", font=("Segoe UI", 22), wraplength=1040)
            self.cheard.pack()
            self.ccmd = tk.Label(self.root, fg="#777", bg="#111", font=("Segoe UI", 14), wraplength=1040)
            self.ccmd.pack(pady=(0, 10))
        self.meter = tk.Canvas(self.root, width=600, height=14, bg="#222", highlightthickness=0)
        self.meter.pack(side="bottom", pady=(0, 20))
        self.bar = self.meter.create_rectangle(0, 0, 0, 14, fill="#3c3", width=0)
        self.status = tk.Label(self.root, fg="#ddd", bg="#111", font=("Segoe UI", 16), wraplength=1040)
        self.status.pack(side="bottom", pady=(0, 8))
        self.root.bind("<space>", lambda e: self.space())
        self.root.bind("<Key-q>", lambda e: self.quit())
        self.root.protocol("WM_DELETE_WINDOW", self.quit)
        mic = sd.query_devices(self.device, "input")["name"]
        self.say(f"Mic: {mic}.   Press SPACE, then speak.")
        if self.kws:   # the mic stays open, as in the car
            self.open_mic()
            threading.Thread(target=self.wake_loop, daemon=True).start()
            self.say(f'Mic: {mic}.   Say "Geely", or press SPACE, then speak.')
        self.tick()

    def again(self):
        return 'Say "Geely" or SPACE to try again.' if self.kws else "SPACE to try again."

    def open_mic(self):
        self.stream = sd.InputStream(device=self.device, samplerate=self.rate, channels=1, dtype="int16",
                                     callback=self.on_audio)
        self.stream.start()

    def say(self, s, color="#ddd"):
        self.status.config(text=s, fg=color)

    def show(self, text, cmds, ctext, ccmds):
        self.heard.config(text=text or "…")
        self.cmd.config(text=describe(cmds), fg=color(cmds))
        if self.compare:
            self.cheard.config(text=ctext or "…")
            self.ccmd.config(text=describe(ccmds), fg=color(ccmds, bright=False))

    # ---- button -----------------------------------------------------------------

    def space(self):
        if self.state == "idle":
            while not self.audio.empty():
                self.audio.get_nowait()
            self.show("", [], "", [])
            self.heard.config(text="")
            self.cmd.config(text="")
            if self.compare:
                self.cheard.config(text="")
                self.ccmd.config(text="")
            if self.stream is None:
                self.open_mic()
            self.state = "listening"
            threading.Thread(target=self.session, daemon=True).start()
            self.say("● Listening…", "#f55")
        elif self.state == "listening":
            self.state = "finishing"   # the worker decodes what is left, then says "end"
            self.say("…")

    def on_audio(self, data, frames, t, status):
        x = data[:, 0].astype(np.float32) / 32768
        self.level = float(np.abs(x).max())
        if self.rate != SR:
            n = int(round(len(x) * SR / self.rate))
            x = np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x).astype(np.float32)
        self.audio.put(x)

    def wake_loop(self):
        """Worker thread: while idle, listens for "Geely" as the car's WakeWord.java does."""
        s, ring = self.kws.create_stream(), np.zeros(0, np.float32)
        while not self.closing:
            if self.state != "idle":
                time.sleep(0.05)
                continue
            try:
                x = self.audio.get(timeout=0.05)
            except queue.Empty:
                continue
            ring = np.concatenate([ring, x])[-SR:]   # the last second, handed to the session
            s.accept_waveform(SR, x)
            woke = False
            while self.kws.is_ready(s):
                self.kws.decode_stream(s)
                if self.kws.get_result(s):
                    self.kws.reset_stream(s)
                    woke = True
            if woke and self.state == "idle":
                self.state = "listening"
                self.ui.put(("wake",))
                self.save_wake(ring)
                threading.Thread(target=self.session, args=(ring.copy(),), daemon=True).start()
                s, ring = self.kws.create_stream(), np.zeros(0, np.float32)

    def save_wake(self, ring):
        """Each wake-up's last second, to tune the spotter on (wake.py --pos)."""
        d = self.out / "wake"
        d.mkdir(parents=True, exist_ok=True)
        with wave.open(str(d / f"{datetime.now():%H%M%S}.wav"), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(SR)
            w.writeframes((np.clip(ring, -1, 1) * 32767).astype("<i2").tobytes())

    def session(self, preroll=None):
        """Worker thread: one press (or "Geely"), with the car's rules for when to stop listening."""
        s = Session(self.cfg, self.model, self.compare)
        t0, last, found = time.monotonic(), None, False
        while self.state == "listening":
            if preroll is not None:
                x, preroll = preroll, None
            else:
                try:
                    x = self.audio.get(timeout=0.05)
                except queue.Empty:
                    x = None
            if x is not None:
                for r in s.feed(x):
                    last = r
                    self.ui.put(("heard", r))
                    found = found or any(acts(c) for c in r[1])
            now = time.monotonic()
            if found:
                break
            if now - t0 > MAX_SESSION or (s.spoke is None and now - t0 > NOTHING_SAID) or \
                    (s.spoke is not None and now - s.spoke > AFTER_SPEECH):
                break
        if not found:   # the last words, as the car does when nothing ran yet
            while not self.audio.empty():
                s.feed(self.audio.get_nowait())
            for r in s.flush():
                last = r
                self.ui.put(("heard", r))
                found = found or any(acts(c) for c in r[1])
        self.ui.put(("end", found, last))
        self.save(s.audio(), last)

    def save(self, audio, last):
        if len(audio) < SR // 2:
            return
        self.out.mkdir(parents=True, exist_ok=True)
        name = f"{datetime.now():%H%M%S}.wav"
        with wave.open(str(self.out / name), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(SR)
            w.writeframes((np.clip(audio, -1, 1) * 32767).astype("<i2").tobytes())
        log = self.out / "live.tsv"
        new = not log.exists()
        text, cmds, ctext, ccmds = last or ("", [], "", [])
        with open(log, "a", encoding="utf-8", newline="") as fh:
            wr = csv.writer(fh, delimiter="\t")
            if new:
                wr.writerow(["file", "model", "heard", "command", "compare", "compare heard", "compare command"])
            wr.writerow([name, self.name, text, describe(cmds), self.cname or "", ctext,
                         describe(ccmds) if self.compare else ""])

    # ---- window -----------------------------------------------------------------

    def tick(self):
        while not self.ui.empty():
            kind, *rest = self.ui.get_nowait()
            if kind == "heard":
                self.show(*rest[0])
            elif kind == "wake":
                self.show("", [], "", [])
                self.heard.config(text="")
                self.cmd.config(text="")
                self.say('● "Geely" heard: listening…', "#f55")
            else:
                found, last = rest
                if not self.kws:
                    self.stream.stop()
                    self.stream.close()
                    self.stream = None
                self.state = "idle"
                if found:
                    self.say(f"✓ The car would do this and stop listening.   {self.again()}", "#3c3")
                elif last and last[1]:
                    self.say(f"? A command, but not enough for the car to act on (no on/off, no value).   {self.again()}", "#fa0")
                elif last and last[0]:
                    self.say(f"✗ No command in that: the car would keep listening, then give up.   {self.again()}", "#e66")
                else:
                    self.show("", [], "", [])
                    self.say(f"Heard nothing.   {self.again()}", "#fa0")
        on = self.stream is not None
        w = int(600 * min(1.0, (self.level * 1.6) if on else 0))
        self.meter.coords(self.bar, 0, 0, w, 14)
        self.meter.itemconfig(self.bar, fill="#f55" if self.level > 0.95 else "#3c3")
        if not on:
            self.level = 0.0
        self.root.after(50, self.tick)

    def quit(self):
        self.closing = True
        self.state = "idle"
        if self.stream is not None:
            self.stream.abort()
            self.stream.close()
        self.root.destroy()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", default="omni2-dz-onnx", help="a sherpa-onnx Omnilingual dir in models/, or omni / omni2")
    ap.add_argument("--compare", default="omni2", help='a second model on the same audio, "" for none')
    ap.add_argument("--device", type=int, help="input device (bakeoff/record.py --list-devices)")
    ap.add_argument("--no-wake", action="store_true", help='SPACE only, no "Geely" (and no open mic while idle)')
    a = ap.parse_args()
    Live(a).root.mainloop()


if __name__ == "__main__":
    main()
