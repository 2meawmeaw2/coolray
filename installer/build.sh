#!/usr/bin/env bash
# Builds out/CoolraySetup.cmd: ONE file that sets up a car from any Windows laptop.
# It holds the installer (CoolraySetup.ps1) and everything it installs, base64:
#   drive-card.apk          com.coolray.drivecard      gear + drive mode card
#   cockpit.apk             com.coolray.cockpit        panel + 8 cards
#   weather-slot.apk        com.flyme.auto.weather     top widget in the weather slot
#   launcher-whitelist.apk  (overlay)                  the card list for the launcher
#   voice.apk               com.baidu.iov.sal          voice assistant, wake word "Geely"
#   voice-models/...        (files)                    its speech models (~520 MB, voice/models)
# Rebuilds each app first, from this repo, on this laptop (it needs the SDK, JDK 17,
# the debug keystore and ../drive_assist's platform key). installer/README.md.
# OMNI_MODEL=<folder in voice/models> picks the Darija model (default: the fine-tuned one).
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$(cd .. && pwd)"
_w(){ if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi; }

if [ -z "${ANDROID_HOME:-}" ]; then
  if [ -n "${LOCALAPPDATA:-}" ] && command -v cygpath >/dev/null 2>&1; then
    ANDROID_HOME="$(cygpath -u "$LOCALAPPDATA")/Android/Sdk"
  else
    ANDROID_HOME="$HOME/Android/Sdk"
  fi
fi
AAPT2=""
for d in $(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -rV); do
  for c in "$d/aapt2" "$d/aapt2.exe"; do [ -f "$c" ] && { AAPT2="$c"; break 2; }; done
done
[ -n "$AAPT2" ] || { echo "no aapt2 under $ANDROID_HOME/build-tools"; exit 1; }
JDK17="${JDK17:-/c/Program Files/Eclipse Adoptium/jdk-17.0.20.101-hotspot}"
[ -d "$JDK17" ] && export JAVA_HOME="$(_w "$JDK17")" && export PATH="$JDK17/bin:$PATH"

# The installer must parse in Windows PowerShell 5.1, the one every laptop has.
powershell -NoProfile -Command '$e = $null; [void][System.Management.Automation.PSParser]::Tokenize((Get-Content -Raw CoolraySetup.ps1), [ref]$e); if ($e.Count) { $e | ForEach-Object { "CoolraySetup.ps1:" + $_.Token.StartLine + ": " + $_.Message }; exit 1 }' \
  || { echo "CoolraySetup.ps1 does not parse"; exit 1; }

echo "== building the apps"
bash "$ROOT/drive-card/build.sh" | tail -1
bash "$ROOT/cockpit/build.sh" | tail -2
bash "$ROOT/overlays/launcher-whitelist/build.sh" | tail -1
bash "$ROOT/voice/app/build.sh" | tail -1

# the voice assistant's models, as the app looks for them (voice/app/push-models.sh)
VM="$ROOT/voice/models"
OMNI="$VM/${OMNI_MODEL:-omni2-dz-onnx}"
KWS="$VM/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20"
KWS_EPOCH=epoch-13-avg-2-chunk-16-left-64
MODEL_SPECS=(
  "voice-models/omni/model.int8.onnx|$OMNI/model.int8.onnx"
  "voice-models/omni/tokens.txt|$OMNI/tokens.txt"
  "voice-models/omni/silero_vad.onnx|$VM/silero_vad.onnx"
  "voice-models/kws/encoder.int8.onnx|$KWS/encoder-$KWS_EPOCH.int8.onnx"
  "voice-models/kws/decoder.onnx|$KWS/decoder-$KWS_EPOCH.onnx"
  "voice-models/kws/joiner.int8.onnx|$KWS/joiner-$KWS_EPOCH.int8.onnx"
  "voice-models/kws/tokens.txt|$KWS/tokens.txt"
  "voice-models/kws/keywords.txt|$ROOT/voice/app/kws-keywords.txt"
)
for lang in en:vosk-model-small-en-us-0.15 fr:vosk-model-small-fr-0.22; do
  d="$VM/${lang#*:}"
  [ -d "$d" ] || { echo "missing $d (voice/README.md)" >&2; exit 1; }
  while IFS= read -r f; do MODEL_SPECS+=("voice-models/${lang%%:*}/${f#$d/}|$f"); done < <(find "$d" -type f | sort)
done

# date + commit; "+local" when the apps' sources have uncommitted changes, so a
# build that cannot be reproduced from git says so in its name and in every log
VERSION="$(date +%Y.%m.%d-%H%M)-$(git -C "$ROOT" rev-parse --short HEAD 2>/dev/null || echo nogit)"
if [ -n "$(git -C "$ROOT" status --porcelain -- drive-card cockpit overlays/launcher-whitelist installer voice/app voice/nlu 2>/dev/null)" ]; then
  VERSION="$VERSION+local"
fi

mkdir -p out
OUT=out/CoolraySetup.cmd
{
  sed "s/__VERSION__/$VERSION/" header.cmd
  sed "s/__VERSION__/$VERSION/" CoolraySetup.ps1
  echo "#PAYLOAD  apps for CoolraySetup $VERSION: #FILE name package versionCode sha256, then base64"
  for spec in \
      "drive-card.apk|$ROOT/drive-card/out/drive-card.apk" \
      "cockpit.apk|$ROOT/cockpit/out/cockpit.apk" \
      "weather-slot.apk|$ROOT/cockpit/out/weather-slot.apk" \
      "launcher-whitelist.apk|$ROOT/overlays/launcher-whitelist/build/launcher-whitelist.apk" \
      "voice.apk|$ROOT/voice/app/out/voice.apk"; do
    name="${spec%%|*}"; apk="${spec#*|}"
    [ -f "$apk" ] || { echo "missing $apk" >&2; exit 1; }
    badging="$("$AAPT2" dump badging "$(_w "$apk")" 2>/dev/null | head -1)"
    pkg="$(echo "$badging" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")"   # the first name=, not platformBuildVersionName=
    vc="$(echo "$badging" | sed -n "s/.* versionCode='\([0-9]*\)'.*/\1/p")"
    sha="$(sha256sum "$apk" | cut -d' ' -f1)"
    echo "#FILE $name $pkg ${vc:-0} $sha"
    base64 -w 76 "$apk"
  done
  for spec in "${MODEL_SPECS[@]}"; do
    name="${spec%%|*}"; f="${spec#*|}"
    [ -f "$f" ] || { echo "missing $f" >&2; exit 1; }
    echo "#FILE $name - 0 $(sha256sum "$f" | cut -d' ' -f1)"
    base64 -w 76 "$f"
  done
  echo "#END"
} | sed 's/\r*$/\r/' > "$OUT"   # CRLF: cmd.exe reads batch files line by line
echo "OK -> $(pwd)/$OUT  ($(wc -c < "$OUT") bytes, version $VERSION)"
