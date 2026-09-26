#!/usr/bin/env bash
# Builds out/drive-card.apk (com.coolray.drivecard). Does NOT install.
# Plain javac + aapt2 + d8, the same pipeline as drive_assist's ModeHelper; no Gradle.
# Signed with the laptop's Android debug key: an ordinary app, not system.
set -euo pipefail
# Git Bash paths (/c/...) mean nothing to the native Windows tools: convert.
_w(){ if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi; }
cd "$(dirname "$0")"

if [ -z "${ANDROID_HOME:-}" ]; then
  if [ -n "${LOCALAPPDATA:-}" ] && command -v cygpath >/dev/null 2>&1; then
    ANDROID_HOME="$(cygpath -u "$LOCALAPPDATA")/Android/Sdk"
  else
    ANDROID_HOME="$HOME/Android/Sdk"
  fi
fi
# newest build-tools that actually has aapt2 (an empty 36.1.0 dir exists here)
BT=""
for d in $(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -rV); do
  if [ -f "$d/aapt2" ] || [ -f "$d/aapt2.exe" ]; then BT="${d%/}"; break; fi
done
[ -n "$BT" ] || { echo "no build-tools with aapt2 under $ANDROID_HOME"; exit 1; }
# d8 and apksigner are .bat on Windows; bash never appends .bat by itself.
_bt(){ for c in "$BT/$1" "$BT/$1.exe" "$BT/$1.bat"; do [ -f "$c" ] && { echo "$c"; return; }; done; echo "$BT/$1"; }
AAPT2=$(_bt aapt2); D8=$(_bt d8); ZIPALIGN=$(_bt zipalign); APKSIGNER=$(_bt apksigner)
AJ="$(_w "$ANDROID_HOME/platforms/android-28/android.jar")"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) CPSEP=';';; *) CPSEP=':';; esac
KEYSTORE="${KEYSTORE:-$HOME/.android/debug.keystore}"
[ -f "$KEYSTORE" ] || { echo "no debug keystore at $KEYSTORE (build once in Android Studio, or set KEYSTORE)"; exit 1; }

# versionCode = minutes since epoch, versionName = date + git SHA, as drive_assist does
VC=$(( $(date +%s) / 60 ))
VN="$(date +%Y%m%d-%H%M)-$(git rev-parse --short HEAD 2>/dev/null || echo nogit)"
echo "build-tools $(basename "$BT"), version $VC / $VN"

rm -rf build out; mkdir -p build/gen build/stubs build/classes build/dex out
"$AAPT2" compile --dir res -o build/res.zip
"$AAPT2" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml \
  --java build/gen --min-sdk-version 28 --target-sdk-version 28 \
  --version-code "$VC" --version-name "$VN" --replace-version build/res.zip

# android.car is on the car's boot classpath: compile against stubs, never ship them
javac -nowarn -source 8 -target 8 -classpath "$AJ" -d build/stubs $(find stubs -name '*.java') 2>&1 | grep -v '^warning' || true
jar cf build/stubs.jar -C build/stubs .
javac -Xlint:-options -source 8 -target 8 -classpath "$AJ${CPSEP}build/stubs.jar" -d build/classes \
  $(find src build/gen -name '*.java')
"$D8" --min-api 28 --lib "$AJ" --classpath build/stubs.jar --output build/dex $(find build/classes -name '*.class')

cp build/base.apk build/unsigned.apk
jar ufM build/unsigned.apk -C build/dex classes.dex   # JDK jar: Git Bash ships no zip
"$ZIPALIGN" -f 4 build/unsigned.apk build/aligned.apk
"$APKSIGNER" sign --ks "$(_w "$KEYSTORE")" --ks-pass pass:android --ks-key-alias androiddebugkey \
  --key-pass pass:android --out out/drive-card.apk build/aligned.apk
"$APKSIGNER" verify out/drive-card.apk
echo "OK -> $(pwd)/out/drive-card.apk"
