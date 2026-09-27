#!/usr/bin/env bash
# Copies speech models into the voice app's own files folder on the car:
#   /sdcard/Android/data/com.baidu.iov.sal/files/models/{en,fr,ar,omni,kws}
# Nothing else on the car is touched. The app picks the folder that matches the system
# language; Darija uses omni (Omnilingual 300M + Silero VAD) when it is there, else ar (Vosk).
# Needs adb connected to the car; run with the owner present.
#
#   ./push-models.sh            all five (~800 MB)
#   ./push-models.sh omni       one
#   OMNI_MODEL=omni2-dz-onnx ./push-models.sh omni    a fine-tuned Darija model (voice/train/)
#   ./push-models.sh kws        the "Geely" wake word (keyword spotter, 5 MB; kws-keywords.txt)
# The one-file car installer (installer/build.sh) carries the same files.
set -euo pipefail
export MSYS_NO_PATHCONV=1   # Git Bash: leave /sdcard/... paths in adb commands alone
cd "$(dirname "$0")"
MODELS=../models
DEST=/sdcard/Android/data/com.baidu.iov.sal/files/models
PY=../.venv/Scripts/python.exe

src() {
  case "$1" in
    en) echo vosk-model-small-en-us-0.15 ;;
    fr) echo vosk-model-small-fr-0.22 ;;
    ar) echo vosk-model-small-ar-tn-0.1-linto ;;    # fallback when omni is not on the car
    # v2 (Meta, Dec 2025): same size and speed as v1, 30/41 owner car takes right against 20/41.
    # OMNI_MODEL=<folder in models/> pushes a fine-tuned one instead (voice/train/export_onnx.py)
    omni) echo "${OMNI_MODEL:-sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-v2-int8-2026-02-05}" ;;
    # zh-en: English and Mandarin sounds, so "Geely" can be written as جيلي sounds (bakeoff/wake.py)
    kws) echo sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20 ;;
    *) echo "unknown language $1" >&2; exit 1 ;;
  esac
}

adb get-state >/dev/null
for l in ${@:-en fr ar omni kws}; do
  s="$MODELS/$(src "$l")"
  [ -d "$s" ] || { echo "missing $s (see voice/README.md)"; exit 1; }
  echo "== $l <- $s ($(du -sh "$s" | cut -f1))"
  adb shell "rm -rf $DEST/$l && mkdir -p $DEST/$l"
  if [ "$l" = omni ]; then
    [ -f "$MODELS/silero_vad.onnx" ] || curl -fsSL -o "$MODELS/silero_vad.onnx"       https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx
    adb push "$s/model.int8.onnx" "$s/tokens.txt" "$MODELS/silero_vad.onnx" "$DEST/$l/"
    continue
  fi
  if [ "$l" = kws ]; then   # the names WakeWord.java opens
    e=epoch-13-avg-2-chunk-16-left-64
    adb push "$s/encoder-$e.int8.onnx" "$DEST/kws/encoder.int8.onnx"
    adb push "$s/decoder-$e.onnx" "$DEST/kws/decoder.onnx"
    adb push "$s/joiner-$e.int8.onnx" "$DEST/kws/joiner.int8.onnx"
    adb push "$s/tokens.txt" kws-keywords.txt "$DEST/kws/"
    adb shell "mv $DEST/kws/kws-keywords.txt $DEST/kws/keywords.txt"
    continue
  fi
  adb push "$s/." "$DEST/$l/"
  if [ "$l" = ar ]; then
    # restrict Darija recognition to command words (bake-off: faster, fewer wild guesses)
    "$PY" -X utf8 -c "import json,sys; sys.path.insert(0,'../bakeoff'); from transcribe import darija_grammar; print(json.dumps(darija_grammar(), ensure_ascii=False))" > "$MODELS/grammar-ar.json"
    adb push "$MODELS/grammar-ar.json" "$DEST/ar/grammar.json"
  fi
done
adb shell ls -la "$DEST"
