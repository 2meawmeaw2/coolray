"""Fine-tune the Darija speech model on the owner's recordings (laptop GPU).

    .venv/Scripts/python.exe -X utf8 train/finetune.py [--base omni2-hf] [--out omni2-dz]
        [--epochs 20] [--lr 1e-5] [--freeze-layers 12] [--batch-seconds 40] [--commands-only]

Reads every train/data/**/<name>.wav with its <name>.txt transcript (train/read.py writes
them). A tenth of the sentences (all their takes) is held out; after each epoch it reports
the held-out character error and, for lines of prompts.tsv, whether they still parse to the
right command, and keeps the best epoch in models/<out>/ (Hugging Face format).
Then train/export_onnx.py makes the car's file, and bakeoff/bench.py compares it.

--base: omni2-hf (train/omni_to_hf.py) or khier12__xlsr53-algerian (any Wav2Vec2ForCTC dir in
models/). Fits the RTX 3060's 6 GB: feature encoder and the lower --freeze-layers transformer
layers frozen, gradient checkpointing, bf16.
"""
import argparse
import json
import math
import random
import re
import sys
import time
import unicodedata
from pathlib import Path

import jiwer
import numpy as np
import torch
from transformers import Wav2Vec2ForCTC

HERE = Path(__file__).resolve().parent
VOICE = HERE.parent
sys.path.insert(0, str(VOICE / "bakeoff"))
sys.path.insert(0, str(VOICE / "nlu"))
from transcribe import MODELS, SR, load_audio  # noqa: E402
from nlu import parse  # noqa: E402


class Vocab:
    """Characters <-> CTC ids of the base model; the blank is id 0 in both bases."""

    def __init__(self, base: Path):
        if (base / "tokens.txt").exists():          # Omnilingual: one token per line, " " is a word break
            self.id = {}
            for line in open(base / "tokens.txt", encoding="utf-8"):
                t, i = line.rstrip("\n").rsplit(" ", 1)
                self.id[t] = int(i)
            self.space = " "
        else:                                        # HF wav2vec2 vocab.json, "|" is a word break
            self.id = json.loads((base / "vocab.json").read_text(encoding="utf-8"))
            self.space = "|"
        self.tok = {i: t for t, i in self.id.items()}

    def encode(self, text):
        ids = []
        for ch in text:
            ch = self.space if ch == " " else ch
            if ch not in self.id:
                return None, ch
            ids.append(self.id[ch])
        return ids, None

    def decode(self, ids):
        out, prev = [], -1
        for i in ids:
            if i != prev and i != 0:
                t = self.tok.get(i, "")
                if not t.startswith("<"):
                    out.append(" " if t == self.space else t)
            prev = i
        return " ".join("".join(out).split())


def clean(text):
    """The spelling rules of prompts.py: no diacritics, no tatweel, no punctuation."""
    text = unicodedata.normalize("NFC", text)
    text = "".join(c for c in text if unicodedata.category(c) != "Mn").replace("ـ", "")
    text = re.sub(r"[^\w\s]", " ", text)
    return " ".join(text.split())


def load_data(vocab):
    expect = {}
    tsv = HERE / "prompts.tsv"
    if tsv.exists():
        for line in open(tsv, encoding="utf-8"):
            i, t, e = line.rstrip("\n").split("\t")
            expect[clean(t)] = None if e == "-" else e
    items = []
    for wav in sorted((HERE / "data").rglob("*.wav")):
        txt = wav.with_suffix(".txt")
        if not txt.exists():
            continue
        text = clean(txt.read_text(encoding="utf-8"))
        ids, bad = vocab.encode(text)
        if ids is None:
            print(f"  skipped {wav.name}: '{bad}' is not in the model's alphabet")
            continue
        audio = load_audio(wav)
        if len(audio) < SR // 4:
            continue
        # takes of one sentence share a group, so a held-out sentence is never heard in training
        group = re.sub(r"[a-j]$", "", wav.stem) if text in expect else wav.stem
        items.append({"audio": audio, "ids": ids, "text": text, "group": f"{wav.parent.name}/{group}",
                      "expect": expect.get(text, "?")})
    return items


def batches(items, seconds, shuffle):
    order = sorted(items, key=lambda x: len(x["audio"]))
    out, cur, cur_len = [], [], 0
    for it in order:
        n = len(it["audio"])
        if cur and (len(cur) + 1) * max(n, cur_len) > seconds * SR:
            out.append(cur)
            cur, cur_len = [], 0
        cur.append(it)
        cur_len = max(cur_len, n)
    if cur:
        out.append(cur)
    if shuffle:
        random.shuffle(out)
    return out


def collate(batch, device):
    n = max(len(b["audio"]) for b in batch)
    x = torch.zeros(len(batch), n)
    mask = torch.zeros(len(batch), n, dtype=torch.long)
    for k, b in enumerate(batch):
        a = b["audio"]
        a = (a - a.mean()) / np.sqrt(a.var() + 1e-7)
        x[k, :len(a)] = torch.from_numpy(a)
        mask[k, :len(a)] = 1
    m = max(len(b["ids"]) for b in batch)
    labels = torch.full((len(batch), m), -100, dtype=torch.long)
    for k, b in enumerate(batch):
        labels[k, :len(b["ids"])] = torch.tensor(b["ids"])
    return x.to(device), mask.to(device), labels.to(device)


def command_ok(text, expect):
    if expect in (None, "?"):
        return not any(c.intent for c in parse(text, "ar-DZ")) if expect is None else None
    cmds = [c for c in parse(text, "ar-DZ") if c.intent]
    want = expect.split("+")
    if len(cmds) != len(want):
        return False
    for c, w in zip(cmds, want):
        intent, _, action = w.partition(":")
        if c.intent != intent or (action and c.entities.get("action") != action):
            return False
    return True


def evaluate(model, items, vocab, device, seconds):
    model.eval()
    hyps, refs, ok, n = [], [], 0, 0
    with torch.no_grad():
        for batch in batches(items, seconds, shuffle=False):
            x, mask, _ = collate(batch, device)
            with torch.autocast("cuda", dtype=torch.bfloat16, enabled=device == "cuda"):
                logits = model(x, attention_mask=mask).logits
            for k, b in enumerate(batch):
                h = vocab.decode(logits[k].argmax(-1).tolist())
                hyps.append(h or "∅")
                refs.append(b["text"])
                r = command_ok(h, b["expect"])
                if r is not None:
                    ok += r
                    n += 1
    model.train()
    return jiwer.cer(refs, hyps), ok, n


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="omni2-hf")
    ap.add_argument("--out", default="omni2-dz")
    ap.add_argument("--epochs", type=int, default=20)
    ap.add_argument("--lr", type=float, default=1e-5, help="Meta's recipe for further CTC training uses 1e-5")
    ap.add_argument("--dropout", type=float, default=0.0, help="hidden/activation dropout and layerdrop; SpecAugment already regularizes")
    ap.add_argument("--freeze-layers", type=int, default=12, help="lower transformer layers kept as they are (of 24)")
    ap.add_argument("--batch-seconds", type=float, default=40)
    ap.add_argument("--accumulate", type=int, default=2)
    ap.add_argument("--held-out", type=float, default=0.1)
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument("--commands-only", action="store_true",
                    help="leave the everyday sentences out of training (they still count in the held-out check)")
    a = ap.parse_args()

    random.seed(a.seed)
    torch.manual_seed(a.seed)
    device = "cuda" if torch.cuda.is_available() else "cpu"
    if device == "cpu":
        print("⚠ no CUDA GPU: training on the CPU will take hours (install torch 2.14.0+cu126, voice/train/README.md)")
    base = MODELS / a.base
    vocab = Vocab(base)
    items = load_data(vocab)
    groups = sorted({it["group"] for it in items})
    random.Random(a.seed).shuffle(groups)
    held = set(groups[:max(1, int(len(groups) * a.held_out))])
    train = [it for it in items if it["group"] not in held]
    if a.commands_only:
        train = [it for it in train if it["expect"] is not None]
    test = [it for it in items if it["group"] in held]
    mins = sum(len(it["audio"]) for it in train) / SR / 60
    print(f"{len(train)} takes to train on ({mins:.1f} min), {len(test)} held out, base {a.base}, {device}")
    if len(train) < 20:
        sys.exit("too few recordings: train/read.py first")

    model = Wav2Vec2ForCTC.from_pretrained(base, hidden_dropout=a.dropout, activation_dropout=a.dropout,
                                           layerdrop=a.dropout)
    model.config.ctc_zero_infinity = True
    model.freeze_feature_encoder()
    for layer in model.wav2vec2.encoder.layers[:a.freeze_layers]:
        layer.requires_grad_(False)
    model.gradient_checkpointing_enable()
    model.to(device).train()
    params = [p for p in model.parameters() if p.requires_grad]
    print(f"training {sum(p.numel() for p in params) / 1e6:.0f}M of {sum(p.numel() for p in model.parameters()) / 1e6:.0f}M parameters")
    opt = torch.optim.AdamW(params, lr=a.lr, weight_decay=0.0)
    steps = a.epochs * math.ceil(len(batches(train, a.batch_seconds, False)) / a.accumulate)
    warm = max(1, steps // 10)
    sched = torch.optim.lr_scheduler.LambdaLR(opt, lambda s: min((s + 1) / warm, max(0.0, (steps - s) / (steps - warm))))

    cer0, ok0, n0 = evaluate(model, test, vocab, device, a.batch_seconds)
    print(f"before: held-out CER {cer0:.1%}, commands {ok0}/{n0}")
    best = (cer0, -1)
    out = MODELS / a.out
    t0 = time.time()
    for epoch in range(a.epochs):
        total, count = 0.0, 0
        for k, batch in enumerate(batches(train, a.batch_seconds, shuffle=True)):
            x, mask, labels = collate(batch, device)
            with torch.autocast("cuda", dtype=torch.bfloat16, enabled=device == "cuda"):
                loss = model(x, attention_mask=mask, labels=labels).loss / a.accumulate
            loss.backward()
            total += loss.item() * a.accumulate
            count += 1
            if (k + 1) % a.accumulate == 0:
                torch.nn.utils.clip_grad_norm_(params, 1.0)
                opt.step()
                sched.step()
                opt.zero_grad(set_to_none=True)
        cer, ok, n = evaluate(model, test, vocab, device, a.batch_seconds)
        mark = ""
        if cer < best[0]:
            best = (cer, epoch)
            model.save_pretrained(out)
            for f in ("tokens.txt", "vocab.json", "preprocessor_config.json", "tokenizer_config.json", "special_tokens_map.json"):
                if (base / f).exists():
                    (out / f).write_bytes((base / f).read_bytes())
            mark = "  ← kept"
        print(f"epoch {epoch + 1:2d}/{a.epochs}  loss {total / max(count, 1):.3f}  held-out CER {cer:.1%}  "
              f"commands {ok}/{n}  {(time.time() - t0) / 60:.0f} min{mark}", flush=True)
    if best[1] < 0:
        print("no epoch beat the base model on the held-out takes: nothing saved")
    else:
        print(f"\nbest: epoch {best[1] + 1}, held-out CER {best[0]:.1%} (base {cer0:.1%}) -> {out}")
        print(f"next: .venv/Scripts/python.exe -X utf8 train/export_onnx.py {a.out}")


if __name__ == "__main__":
    main()
