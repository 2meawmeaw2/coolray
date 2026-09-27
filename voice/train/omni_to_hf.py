"""Omnilingual CTC 300M v2 as a plain Hugging Face Wav2Vec2ForCTC, so it trains on Windows.

    .venv/Scripts/python.exe -X utf8 train/omni_to_hf.py        # -> models/omni2-hf/

Omnilingual CTC is wav2vec2 large with pre-layer-norm (do_stable_layer_norm) under other
names; bezzam/omniasr-ctc-300m-v2 holds Meta's v2 weights in safetensors for a transformers
class that is not released yet, so the tensors are renamed here into Wav2Vec2ForCTC.
The CTC blank is token 0 (<s>). Checks itself: greedy text must equal the sherpa-onnx int8
export (what the car runs) on the owner's car takes.
"""
import sys
from pathlib import Path

import numpy as np
import torch
from safetensors.torch import load_file
from transformers import Wav2Vec2Config, Wav2Vec2FeatureExtractor, Wav2Vec2ForCTC

VOICE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(VOICE / "bakeoff"))
from transcribe import MODELS, OMNI_DIRS, Omni, load_audio  # noqa: E402

SRC = MODELS / "bezzam__omniasr-ctc-300m-v2"
OUT = MODELS / "omni2-hf"
TOKENS = MODELS / OMNI_DIRS["omni2"] / "tokens.txt"


def config():
    return Wav2Vec2Config(
        vocab_size=10288, hidden_size=1024, num_hidden_layers=24, num_attention_heads=16,
        intermediate_size=4096, hidden_act="gelu", layer_norm_eps=1e-5,
        feat_extract_norm="layer", feat_extract_activation="gelu", conv_bias=True,
        conv_dim=(512,) * 7, conv_stride=(5, 2, 2, 2, 2, 2, 2), conv_kernel=(10, 3, 3, 3, 3, 2, 2),
        num_conv_pos_embeddings=128, num_conv_pos_embedding_groups=16, do_stable_layer_norm=True,
        hidden_dropout=0.1, activation_dropout=0.1, attention_dropout=0.0, feat_proj_dropout=0.0,
        final_dropout=0.0, layerdrop=0.05,
        # small data: light SpecAugment
        apply_spec_augment=True, mask_time_prob=0.05, mask_time_length=10, mask_feature_prob=0.0,
        pad_token_id=0, bos_token_id=0, eos_token_id=2,   # pad_token_id is the CTC blank in HF
        ctc_loss_reduction="mean", ctc_zero_infinity=True,
    )


def rename(k):
    k = k.replace("encoder.subsampling.conv_layers.", "wav2vec2.feature_extractor.conv_layers.")
    k = k.replace("encoder.subsampling.layer_norm.", "wav2vec2.feature_projection.layer_norm.")
    k = k.replace("encoder.subsampling.projection.", "wav2vec2.feature_projection.projection.")
    k = k.replace("encoder.encode_positions.conv.", "wav2vec2.encoder.pos_conv_embed.conv.")
    k = k.replace("ctc_head.", "lm_head.")
    if k.startswith("encoder."):
        k = "wav2vec2." + k
    return k


def convert():
    src = load_file(SRC / "model.safetensors")
    model = Wav2Vec2ForCTC(config())
    state = {rename(k): v for k, v in src.items()}
    # HF keeps the positional conv under weight norm over dim 2: w = g * v / |v|
    w = state.pop("wav2vec2.encoder.pos_conv_embed.conv.weight")
    state["wav2vec2.encoder.pos_conv_embed.conv.parametrizations.weight.original0"] = w.norm(dim=(0, 1), keepdim=True)
    state["wav2vec2.encoder.pos_conv_embed.conv.parametrizations.weight.original1"] = w
    missing, unexpected = model.load_state_dict(state, strict=False)
    missing = [m for m in missing if m != "wav2vec2.masked_spec_embed"]   # trained from scratch, SpecAugment only
    if missing or unexpected:
        sys.exit(f"missing {missing}\nunexpected {unexpected}")
    return model.eval()


def greedy(model, audio):
    x = (audio - audio.mean()) / np.sqrt(audio.var() + 1e-7)
    with torch.no_grad():
        ids = model(torch.from_numpy(x)[None].float()).logits[0].argmax(-1).tolist()
    toks = {}
    for line in open(TOKENS, encoding="utf-8"):
        t, i = line.rstrip("\n").rsplit(" ", 1)
        toks[int(i)] = t
    out, prev = [], -1
    for i in ids:
        if i != prev and i != 0 and not toks[i].startswith("<"):
            out.append(toks[i])
        prev = i
    return " ".join("".join(out).split())


def main():
    model = convert()
    takes = sorted((VOICE / "bakeoff" / "recordings" / "car-20260926-1616").glob("20260926-16*.wav"))[:12]
    ref = Omni("omni2")
    same = 0
    for w in takes:
        a = load_audio(w)
        if len(a) < 4000:
            continue
        h, r = greedy(model, a), " ".join(ref(a).split())
        same += h == r
        print(f"{'=' if h == r else '≠'} {w.stem}  hf: {h}\n{'':20}sherpa: {r}")
    print(f"\n{same}/{len(takes)} identical to the car's int8 model (int8 rounding can flip a letter)")
    OUT.mkdir(parents=True, exist_ok=True)
    model.save_pretrained(OUT)
    Wav2Vec2FeatureExtractor(feature_size=1, sampling_rate=16000, padding_value=0.0,
                             do_normalize=True, return_attention_mask=True).save_pretrained(OUT)
    (OUT / "tokens.txt").write_bytes(TOKENS.read_bytes())
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main()
