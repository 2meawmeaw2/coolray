"""Run every candidate recognizer over a folder of recordings.

    .venv/Scripts/python.exe bakeoff/transcribe.py <recordings_dir> [--models vosk-tn,omni,hadra,whisper]

Any audio format ffmpeg reads is accepted (phone m4a, WhatsApp opus, wav...).
Writes bakeoff/out/transcripts.csv, one row per (file, model).
Laptop timings only rank the models against each other; car timings come later.
"""
import argparse
import csv
import json
import subprocess
import sys
import time
from pathlib import Path

import numpy as np
import imageio_ffmpeg

VOICE = Path(__file__).resolve().parent.parent
MODELS = VOICE / "models"
OUT = VOICE / "bakeoff" / "out"
AUDIO_EXT = {".wav", ".m4a", ".mp3", ".ogg", ".opus", ".aac", ".3gp", ".amr", ".flac", ".webm", ".mp4", ".wma"}
SR = 16000


def load_audio(path: Path) -> np.ndarray:
    """Decode any file to 16 kHz mono float32 in [-1, 1]."""
    cmd = [imageio_ffmpeg.get_ffmpeg_exe(), "-nostdin", "-v", "error", "-i", str(path),
           "-ac", "1", "-ar", str(SR), "-f", "f32le", "-"]
    raw = subprocess.run(cmd, capture_output=True, check=True).stdout
    return np.frombuffer(raw, dtype=np.float32).copy()


class VoskTn:
    name = "vosk-tn"

    def __init__(self, grammar=None):
        import vosk
        vosk.SetLogLevel(-1)
        self.vosk = vosk
        self.model = vosk.Model(str(MODELS / "vosk-model-small-ar-tn-0.1-linto"))
        self.grammar = grammar

    def __call__(self, audio):
        args = (self.model, SR) + ((json.dumps(self.grammar, ensure_ascii=False),) if self.grammar else ())
        rec = self.vosk.KaldiRecognizer(*args)
        pcm = (np.clip(audio, -1, 1) * 32767).astype("<i2").tobytes()
        for i in range(0, len(pcm), 8000):
            rec.AcceptWaveform(pcm[i:i + 8000])
        return json.loads(rec.FinalResult()).get("text", "")


class Omni:
    name = "omni"

    def __init__(self):
        import sherpa_onnx
        d = next(MODELS.glob("sherpa-onnx-omnilingual-asr-*"))
        self.rec = sherpa_onnx.OfflineRecognizer.from_omnilingual_asr_ctc(
            model=str(d / "model.int8.onnx"), tokens=str(d / "tokens.txt"), num_threads=4)

    def __call__(self, audio):
        s = self.rec.create_stream()
        s.accept_waveform(SR, audio)
        self.rec.decode_stream(s)
        return s.result.text


class HfWhisper:
    """openai/whisper-small, optionally with the Hadra Algerian LoRA adapter merged in."""

    def __init__(self, adapter: bool):
        import torch
        from transformers import WhisperForConditionalGeneration, WhisperProcessor
        base = MODELS / "openai__whisper-small"
        self.torch = torch
        # Hadra's own processor config is broken on current transformers (its model card
        # says so); the base processor is identical apart from that.
        self.proc = WhisperProcessor.from_pretrained(base)
        model = WhisperForConditionalGeneration.from_pretrained(base)
        if adapter:
            from peft import PeftModel
            model = PeftModel.from_pretrained(model, MODELS / "algerian-nlp__Hadra-ASR-whisper-small").merge_and_unload()
        self.model = model.eval()
        self.name = "hadra" if adapter else "whisper"

    def __call__(self, audio):
        feats = self.proc(audio, sampling_rate=SR, return_tensors="pt").input_features
        with self.torch.no_grad():
            ids = self.model.generate(feats, language="ar", task="transcribe", max_new_tokens=96)
        return self.proc.batch_decode(ids, skip_special_tokens=True)[0].strip()


def darija_grammar(max_per_term=12):
    """Vosk grammar: every vocabulary word that a Darija/French lexicon term can match,
    plus [unk] to absorb the rest. Keeps the search to command words."""
    sys.path.insert(0, str(VOICE / "nlu"))
    from nlu import fold, load_raw
    raw = load_raw("ar-DZ")
    terms = set()

    def walk(x):
        if isinstance(x, str):
            terms.add(x)
        elif isinstance(x, list):
            for y in x:
                walk(y)
        elif isinstance(x, dict):
            for k, y in x.items():
                if k in ("words",):
                    terms.update(y.keys())
                elif k not in ("lang", "comment", "include", "intent_order", "promote"):
                    walk(y)
    walk({k: v for k, v in raw.items()})
    vocab = [l.split()[0] for l in open(MODELS / "vosk-model-small-ar-tn-0.1-linto" / "graph" / "words.txt", encoding="utf-8")]
    by_fold = {}
    for w in vocab:
        by_fold.setdefault(fold(w), []).append(w)
    folded = sorted(by_fold)
    import bisect
    words = set()
    for t in terms:
        for piece in t.split():
            piece = piece.strip("^=_")
            if not piece or any(c in piece for c in "()[]?|\\*+"):
                continue
            f = fold(piece)
            k = bisect.bisect_left(folded, f)
            n = 0
            while k < len(folded) and folded[k].startswith(f) and n < max_per_term:
                words.update(by_fold[folded[k]])
                k += 1
                n += 1
    words.update(str(i) for i in range(0, 101))
    return sorted(w for w in words if not w.startswith("<")) + ["[unk]"]


FACTORIES = {
    "vosk-tn": VoskTn,
    "vosk-tn-g": lambda: VoskTn(grammar=darija_grammar()),
    "omni": Omni,
    "hadra": lambda: HfWhisper(adapter=True),
    "whisper": lambda: HfWhisper(adapter=False),
}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("recordings", type=Path)
    ap.add_argument("--models", default=",".join(FACTORIES))
    ap.add_argument("--out", type=Path, default=OUT / "transcripts.csv")
    a = ap.parse_args()

    files = sorted(p for p in a.recordings.rglob("*") if p.suffix.lower() in AUDIO_EXT)
    if not files:
        sys.exit(f"no audio files under {a.recordings}")
    audio = {}
    for f in files:
        audio[f] = load_audio(f)
    print(f"{len(files)} files, {sum(len(x) for x in audio.values()) / SR:.0f} s of audio")

    a.out.parent.mkdir(parents=True, exist_ok=True)
    rows = []
    for key in a.models.split(","):
        t0 = time.perf_counter()
        asr = FACTORIES[key]()
        print(f"\n== {key} (loaded in {time.perf_counter() - t0:.1f} s)")
        for f in files:
            t0 = time.perf_counter()
            text = asr(audio[f])
            dt = time.perf_counter() - t0
            dur = len(audio[f]) / SR
            rows.append({"file": f.relative_to(a.recordings).as_posix(), "model": key, "text": text,
                         "seconds": round(dt, 2), "audio_seconds": round(dur, 2)})
            print(f"  {f.name:28} {dt:5.2f}s  {text}")
        del asr

    with open(a.out, "w", newline="", encoding="utf-8-sig") as fh:
        w = csv.DictWriter(fh, fieldnames=list(rows[0]))
        w.writeheader()
        w.writerows(rows)
    print(f"\nwrote {a.out}")


if __name__ == "__main__":
    main()
