#!/usr/bin/env bash
# Builds out/voice.apk: com.baidu.iov.sal (Darija / French / English), signed with the AOSP
# test platform key the car's firmware uses, so it installs as an update of the Russian app
# in the same package. Does NOT install. Speech models are pushed separately (push-models.sh).
#
#   ./build.sh        gradle assembleRelease + unit tests -> zipalign -> apksigner -> digest check
set -euo pipefail
_w(){ if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi; }
cd "$(dirname "$0")"

JDK17="${JDK17:-/c/Program Files/Eclipse Adoptium/jdk-17.0.20.101-hotspot}"
PLATKEY="${PLATKEY:-$HOME/Desktop/drive_assist/modehelper/platkey}"               # AOSP public test platform key
PLATCERT_SHA=c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8   # the car's framework-res and the Russian app

if [ -z "${ANDROID_HOME:-}" ]; then
  ANDROID_HOME="$(cygpath -u "${LOCALAPPDATA:-$HOME/AppData/Local}")/Android/Sdk"
fi
BT="$ANDROID_HOME/build-tools/35.0.0"
_bt(){ for c in "$BT/$1" "$BT/$1.exe" "$BT/$1.bat"; do [ -f "$c" ] && { echo "$c"; return; }; done; echo "$BT/$1"; }
ZIPALIGN=$(_bt zipalign); APKSIGNER=$(_bt apksigner)
[ -d "$JDK17" ] && { export JAVA_HOME="$(_w "$JDK17")"; export PATH="$JDK17/bin:$PATH"; }
[ -f local.properties ] || echo "sdk.dir=$(_w "$ANDROID_HOME")" > local.properties

# sherpa-onnx (Omnilingual ASR + Silero VAD), not kept in git
SHERPA_AAR=../tools/sherpa-onnx-static-link-onnxruntime-1.13.8.aar
SHERPA_SHA=b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471
if [ ! -f "$SHERPA_AAR" ]; then
  mkdir -p ../tools
  curl -fsSL -o "$SHERPA_AAR" https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-static-link-onnxruntime-1.13.8.aar
fi
[ "$(sha256sum "$SHERPA_AAR" | cut -d' ' -f1)" = "$SHERPA_SHA" ] || { echo "$SHERPA_AAR: wrong sha256"; rm -f "$SHERPA_AAR"; exit 1; }

./gradlew.bat assembleRelease testReleaseUnitTest --console=plain -q

mkdir -p out
UNSIGNED=build/outputs/apk/release/voice-release-unsigned.apk
"$ZIPALIGN" -p -f 4 "$UNSIGNED" out/voice-aligned.apk
"$APKSIGNER" sign --key "$(_w "$PLATKEY/platform.pk8")" --cert "$(_w "$PLATKEY/platform.x509.pem")" \
  --v4-signing-enabled false --out out/voice.apk out/voice-aligned.apk
rm -f out/voice-aligned.apk

got=$("$APKSIGNER" verify --print-certs out/voice.apk | sed -n 's/.*SHA-256 digest: //p' | head -1)
[ "$got" = "$PLATCERT_SHA" ] || { echo "signed with the wrong key: $got"; exit 1; }
echo "out/voice.apk  $(du -h out/voice.apk | cut -f1)  platform-signed ($got)"
