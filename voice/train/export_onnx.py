"""A fine-tuned model -> the file the car's app loads (sherpa-onnx Omnilingual layout).

    .venv/Scripts/python.exe -X utf8 train/export_onnx.py omni2-dz      # -> models/omni2-dz-onnx/

Writes model.int8.onnx + tokens.txt with the same input (x: normalized 16 kHz samples), output
(logits) and metadata as the sherpa-onnx export the car runs now, so the app needs no change:
bakeoff/bench.py scores it as model "omni2-dz-onnx", and
OMNI_MODEL=omni2-dz-onnx app/push-models.sh omni puts it on the car.
An XLSR base works the same way: its "|" word break becomes a space in tokens.txt.
"""
import json
import sys
from pathlib import Path

import onnx
import torch
from onnxruntime.quantization import QuantType, quantize_dynamic
from transformers import Wav2Vec2ForCTC

VOICE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(VOICE / "bakeoff"))
from transcribe import MODELS, OMNI_DIRS  # noqa: E402


class Logits(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.model = model

    def forward(self, x):
        return self.model(x).logits


def tokens(src: Path, out: Path):
    if (src / "tokens.txt").exists():
        (out / "tokens.txt").write_bytes((src / "tokens.txt").read_bytes())
        return
    vocab = json.loads((src / "vocab.json").read_text(encoding="utf-8"))
    with open(out / "tokens.txt", "w", encoding="utf-8", newline="\n") as fh:
        for t, i in sorted(vocab.items(), key=lambda kv: kv[1]):
            fh.write(f"{' ' if t == '|' else t} {i}\n")


def main():
    name = sys.argv[1] if len(sys.argv) > 1 else "omni2-dz"
    src, out = MODELS / name, MODELS / f"{name}-onnx"
    out.mkdir(parents=True, exist_ok=True)
    model = Wav2Vec2ForCTC.from_pretrained(src).eval()
    fp32 = out / "model.onnx"
    torch.onnx.export(Logits(model), (torch.randn(1, 16000 * 3),), str(fp32),
                      input_names=["x"], output_names=["logits"], opset_version=17, dynamo=False,
                      dynamic_axes={"x": {0: "N", 1: "num_samples"}, "logits": {0: "N", 1: "num_frames"}})
    # the car's loader reads these; copy them from the export it runs today
    ref = onnx.load(str(MODELS / OMNI_DIRS["omni2"] / "model.int8.onnx"), load_external_data=False)
    meta = {p.key: p.value for p in ref.metadata_props}
    meta.update(vocab_size=str(model.config.vocab_size), comment=f"fine-tuned: {name}")
    m = onnx.load(str(fp32))
    del m.metadata_props[:]
    for k, v in meta.items():
        m.metadata_props.add(key=k, value=v)
    onnx.save(m, str(fp32))
    # MatMul only, like the car's export: int8 convolutions on the raw waveform ran 3x slower
    # and lost 4 of 41 car takes
    quantize_dynamic(str(fp32), str(out / "model.int8.onnx"), weight_type=QuantType.QInt8,
                     op_types_to_quantize=["MatMul"])
    fp32.unlink()
    tokens(src, out)
    size = (out / "model.int8.onnx").stat().st_size / 1e6
    print(f"wrote {out} (model.int8.onnx {size:.0f} MB)")
    print(f"next: .venv/Scripts/python.exe -X utf8 bakeoff/bench.py bakeoff/recordings/car-20260926-1616 --models omni2,{name}-onnx")


if __name__ == "__main__":
    main()
