#!/usr/bin/env bash
# Builds out/GeelyAutoSettings.apk: the car's OWN Settings app (com.flyme.auto.settings) with a
# Language section added to its Display page. Not a new app: same package, same versionCode,
# same platform signature, so it installs as an update of the stock Settings. Does NOT install.
#
#   ./fetch-inputs.sh   once, read-only on the car  -> in/GeelyAutoSettings.apk
#   ./build.sh                                       -> out/GeelyAutoSettings.apk
#
# apktool d -r (code only: resources.arsc is never rebuilt) -> patch.py adds one line to
# DisplayFragment.smali -> apktool b reassembles classes.dex -> javac + d8 the hook into its own
# classes3.dex -> assemble.py copies every other factory entry byte for byte -> zipalign -> sign.
set -euo pipefail
# Git Bash paths (/c/...) mean nothing to the native Windows tools: convert.
_w(){ if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi; }
cd "$(dirname "$0")"

FACTORY=in/GeelyAutoSettings.apk
FACTORY_SHA=fa114c2bd14bdb47afcefb37447cdbb2c7b88459edb83b2da847b62db50502ea    # IHU624G, versionCode 25042719
APKTOOL="${APKTOOL:-$HOME/Desktop/apktool-test/apktool.jar}"
APKTOOL_SHA=dbf930b076c6b9be08d57c449cacefc3bdd6b71ebd59b3066fc0e1f5b14f9423    # official apktool 3.0.3 release
PLATKEY="${PLATKEY:-$HOME/Desktop/drive_assist/modehelper/platkey}"               # AOSP public test platform key
PLATCERT_SHA=c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8   # what the car's Settings is signed with

if [ -z "${ANDROID_HOME:-}" ]; then
  if [ -n "${LOCALAPPDATA:-}" ] && command -v cygpath >/dev/null 2>&1; then
    ANDROID_HOME="$(cygpath -u "$LOCALAPPDATA")/Android/Sdk"
  else
    ANDROID_HOME="$HOME/Android/Sdk"
  fi
fi
# newest build-tools that actually has d8 (an empty 36.1.0 dir exists here)
BT=""
for d in $(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -rV); do
  if [ -f "$d/d8" ] || [ -f "$d/d8.bat" ]; then BT="${d%/}"; break; fi
done
[ -n "$BT" ] || { echo "no build-tools with d8 under $ANDROID_HOME"; exit 1; }
# d8 and apksigner are .bat on Windows; bash never appends .bat by itself.
_bt(){ for c in "$BT/$1" "$BT/$1.exe" "$BT/$1.bat"; do [ -f "$c" ] && { echo "$c"; return; }; done; echo "$BT/$1"; }
D8=$(_bt d8); ZIPALIGN=$(_bt zipalign); APKSIGNER=$(_bt apksigner); DEXDUMP=$(_bt dexdump)
AJ="$(_w "$ANDROID_HOME/platforms/android-28/android.jar")"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) CPSEP=';';; *) CPSEP=':';; esac
# the Windows "python3" alias is a Store stub; the py launcher is the real interpreter here
PY=$(command -v py || command -v python3)

[ -f "$FACTORY" ] || { echo "missing $FACTORY - run ./fetch-inputs.sh"; exit 1; }
echo "$FACTORY_SHA *$FACTORY" | sha256sum -c --quiet - \
  || { echo "$FACTORY is not the factory Settings this patch was written for (resource ids differ)"; exit 1; }
echo "$APKTOOL_SHA *$APKTOOL" | sha256sum -c --quiet - || { echo "$APKTOOL is not apktool 3.0.3"; exit 1; }
for f in platform.pk8 platform.x509.pem; do [ -f "$PLATKEY/$f" ] || { echo "no $PLATKEY/$f"; exit 1; }; done
echo "build-tools $(basename "$BT")"

rm -rf build out; mkdir -p build/stubs build/classes build/hookdex build/rb out

echo "== decode (code only, ~1-2 min)"
java -jar "$(_w "$APKTOOL")" d -r -f -o build/dec "$FACTORY" >/dev/null
SMALI=build/dec/smali/com/flyme/auto/settings/fragment/display/DisplayFragment.smali
cp "$SMALI" build/DisplayFragment.smali.orig
"$PY" patch.py "$SMALI"
diff --strip-trailing-cr build/DisplayFragment.smali.orig "$SMALI" || true

echo "== reassemble classes.dex"
java -Xmx4g -jar "$(_w "$APKTOOL")" b -f -o build/rebuilt.apk build/dec >/dev/null
unzip -o -q build/rebuilt.apk classes.dex -d build/rb
n=$("$DEXDUMP" -d build/rb/classes.dex 2>/dev/null | grep -c "LanguageHook;.attach:(Landroid/view/View;)V" || true)
[ "$n" = 1 ] || { echo "expected 1 LanguageHook.attach call in classes.dex, found $n"; exit 1; }
m=$("$DEXDUMP" -f build/rb/classes.dex 2>/dev/null | awk '/method_ids_size/{print $3}')
[ "$m" -lt 65536 ] || { echo "classes.dex over the 64K method limit ($m)"; exit 1; }
echo "classes.dex: 1 hook call, $m method refs"

echo "== hook -> classes3.dex"
# Flyme classes are in Settings' own dex at runtime: compile against stubs, never ship them
javac -nowarn -source 8 -target 8 -classpath "$AJ" -d build/stubs $(find stubs -name '*.java') 2>&1 | grep -v '^warning' || true
jar cf build/stubs.jar -C build/stubs .
javac -encoding UTF-8 -Xlint:-options -source 8 -target 8 -classpath "$AJ${CPSEP}build/stubs.jar" \
  -d build/classes $(find src -name '*.java')
"$D8" --release --min-api 28 --lib "$AJ" --classpath build/stubs.jar --output build/hookdex \
  $(find build/classes -name '*.class')
if "$DEXDUMP" build/hookdex/classes.dex 2>/dev/null | grep "Class descriptor" | grep -v "Lcom/coolray/settings/"; then
  echo "a stub class leaked into the hook dex"; exit 1
fi

echo "== assemble, align, sign"
"$PY" assemble.py "$FACTORY" build/rb/classes.dex build/hookdex/classes.dex build/unsigned.apk
"$ZIPALIGN" -p -f 4 build/unsigned.apk build/aligned.apk
"$APKSIGNER" sign --key "$(_w "$PLATKEY/platform.pk8")" --cert "$(_w "$PLATKEY/platform.x509.pem")" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false \
  --min-sdk-version 28 --out out/GeelyAutoSettings.apk build/aligned.apk
"$APKSIGNER" verify --min-sdk-version 18 --print-certs -v out/GeelyAutoSettings.apk > build/verify.txt
grep -E "^Verified using v[123] " build/verify.txt
grep -q "certificate SHA-256 digest: $PLATCERT_SHA" build/verify.txt \
  || { echo "signed with the wrong certificate"; exit 1; }
sha256sum out/GeelyAutoSettings.apk | tee out/GeelyAutoSettings.apk.sha256
echo "OK -> $(pwd)/out/GeelyAutoSettings.apk"
