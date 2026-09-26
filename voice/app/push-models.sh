#!/usr/bin/env bash
# Copies speech models into the voice app's own files folder on the car:
#   /sdcard/Android/data/com.baidu.iov.sal/files/models/{en,fr,ar}
# Nothing else on the car is touched. The app picks the folder that matches the system
# language (ar = Darija). Needs adb connected to the car; run with the owner present.
#
#   ./push-models.sh            all three
#   ./push-models.sh ar         one
set -euo pipefail
cd "$(dirname "$0")"
MODELS=../models
DEST=/sdcard/Android/data/com.baidu.iov.sal/files/models
PY=../.venv/Scripts/python.exe

src() {
  case "$1" in
    en) echo vosk-model-small-en-us-0.15 ;;
    fr) echo vosk-model-small-fr-0.22 ;;
    ar) echo vosk-model-small-ar-tn-0.1-linto ;;    # until the bake-off says otherwise
    *) echo "unknown language $1" >&2; exit 1 ;;
  esac
}

adb get-state >/dev/null
for l in ${@:-en fr ar}; do
  s="$MODELS/$(src "$l")"
  [ -d "$s" ] || { echo "missing $s (see voice/README.md)"; exit 1; }
  echo "== $l <- $s ($(du -sh "$s" | cut -f1))"
  adb shell "rm -rf $DEST/$l && mkdir -p $DEST/$l"
  adb push "$s/." "$DEST/$l/"
  if [ "$l" = ar ]; then
    # restrict Darija recognition to command words (bake-off: faster, fewer wild guesses)
    "$PY" -X utf8 -c "import json,sys; sys.path.insert(0,'../bakeoff'); from transcribe import darija_grammar; print(json.dumps(darija_grammar(), ensure_ascii=False))" > "$MODELS/grammar-ar.json"
    adb push "$MODELS/grammar-ar.json" "$DEST/ar/grammar.json"
  fi
done
adb shell ls -la "$DEST"
