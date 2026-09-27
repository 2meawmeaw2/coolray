#!/usr/bin/env bash
# Builds out/cockpit.apk (com.coolray.cockpit) and out/weather-slot.apk (its top
# widget under the stock weather app's package). Does NOT install.
# Plain javac + aapt2 + d8 like drive-card/build.sh; no Gradle. Runs tests/SignalsTest first.
# Signed with the AOSP test platform key the firmware uses: that is what grants the
# signature|privileged car read permissions (vendor ids, odometer, tyres). It is not
# sharedUserId=system, so it stays an ordinary app otherwise.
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
# JDK 17: d8 rejects JDK 21 class files (docs/TOOLING.md)
JDK17="${JDK17:-/c/Program Files/Eclipse Adoptium/jdk-17.0.20.101-hotspot}"
if [ -d "$JDK17" ]; then export JAVA_HOME="$(_w "$JDK17")"; export PATH="$JDK17/bin:$PATH"; fi
KEYDIR="${PLATKEY_DIR:-$HOME/Desktop/drive_assist/modehelper/platkey}"   # AOSP public test platform key
EXPECT_CERT="c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8"
[ -f "$KEYDIR/platform.pk8" ] || { echo "no platform key in $KEYDIR (set PLATKEY_DIR)"; exit 1; }

# versionCode = minutes since epoch, versionName = date + git SHA, as drive-card does
VC=$(( $(date +%s) / 60 ))
VN="$(date +%Y%m%d-%H%M)-$(git rev-parse --short HEAD 2>/dev/null || echo nogit)"
echo "build-tools $(basename "$BT"), version $VC / $VN"

rm -rf build out; mkdir -p build/gen build/stubs build/classes build/dex build/tests out

# decoders first: plain JVM, no Android
javac -encoding UTF-8 -d build/tests src/com/coolray/cockpit/Signals.java tests/SignalsTest.java
java -cp build/tests com.coolray.cockpit.SignalsTest

# A card missing from the launcher whitelist overlay never shows in Flyme's edit panel.
WL="../overlays/launcher-whitelist/res/values/arrays.xml"
for c in $(sed -n 's/.*android:name="\.\([A-Za-z]*Card\)".*/\1/p' AndroidManifest.xml); do
  grep -q ">com.coolray.cockpit/com.coolray.cockpit.$c<" "$WL" \
    || { echo "card $c is not in $WL: add it, rebuild and reinstall the overlay"; exit 1; }
done

"$AAPT2" compile --dir res -o build/res.zip
"$AAPT2" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml \
  --java build/gen --min-sdk-version 28 --target-sdk-version 28 \
  --version-code "$VC" --version-name "$VN" --replace-version build/res.zip

# android.car is on the car's boot classpath: compile against stubs, never ship them
javac -nowarn -source 8 -target 8 -classpath "$AJ" -d build/stubs $(find stubs -name '*.java') 2>&1 | grep -v '^warning' || true
jar cf build/stubs.jar -C build/stubs .
javac -encoding UTF-8 -Xlint:-options -source 8 -target 8 -classpath "$AJ${CPSEP}build/stubs.jar" -d build/classes \
  $(find src build/gen -name '*.java')
"$D8" --min-api 28 --lib "$AJ" --classpath build/stubs.jar --output build/dex $(find build/classes -name '*.class')

cp build/base.apk build/unsigned.apk
jar ufM build/unsigned.apk -C build/dex classes.dex   # JDK jar: Git Bash ships no zip
"$ZIPALIGN" -f 4 build/unsigned.apk build/aligned.apk
"$APKSIGNER" sign --v4-signing-enabled false --key "$(_w "$KEYDIR/platform.pk8")" \
  --cert "$(_w "$KEYDIR/platform.x509.pem")" --out out/cockpit.apk build/aligned.apk
cert="$("$APKSIGNER" verify --print-certs out/cockpit.apk | tr -d '\r' | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)"
[ "$cert" = "$EXPECT_CERT" ] || { echo "signed with the wrong key: $cert"; exit 1; }
echo "OK -> $(pwd)/out/cockpit.apk  ($(wc -c < out/cockpit.apk) bytes, platform cert OK)"

# The top widget again, under the stock weather app's package, for the launcher's
# top-right slot (weather-slot/, README.md "Top widget"). Same code and resources;
# R stays com.coolray.cockpit. It installs as an update of the stock weather app, so
# its version must be above any stock one: 2100000000 + the minutes stamp.
SVC=$(( 2100000000 + VC ))
mkdir -p build/slot/gen build/slot/classes build/slot/dex
"$AAPT2" link -o build/slot/base.apk -I "$AJ" --manifest weather-slot/AndroidManifest.xml \
  --java build/slot/gen --custom-package com.coolray.cockpit --min-sdk-version 28 --target-sdk-version 28 \
  --version-code "$SVC" --version-name "cockpit-top-$VN" --replace-version build/res.zip
javac -encoding UTF-8 -Xlint:-options -source 8 -target 8 -classpath "$AJ${CPSEP}build/stubs.jar" -d build/slot/classes \
  $(find src weather-slot/src build/slot/gen -name '*.java')
"$D8" --min-api 28 --lib "$AJ" --classpath build/stubs.jar --output build/slot/dex $(find build/slot/classes -name '*.class')
cp build/slot/base.apk build/slot/unsigned.apk
jar ufM build/slot/unsigned.apk -C build/slot/dex classes.dex
"$ZIPALIGN" -f 4 build/slot/unsigned.apk build/slot/aligned.apk
"$APKSIGNER" sign --v4-signing-enabled false --key "$(_w "$KEYDIR/platform.pk8")" \
  --cert "$(_w "$KEYDIR/platform.x509.pem")" --out out/weather-slot.apk build/slot/aligned.apk
cert="$("$APKSIGNER" verify --print-certs out/weather-slot.apk | tr -d '\r' | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)"
[ "$cert" = "$EXPECT_CERT" ] || { echo "weather-slot signed with the wrong key: $cert"; exit 1; }
echo "OK -> $(pwd)/out/weather-slot.apk  ($(wc -c < out/weather-slot.apk) bytes, com.flyme.auto.weather $SVC)"
