#!/usr/bin/env bash
# Builds build/launcher-whitelist.apk. Does NOT install. Same steps as the
# PowerShell block in README.md, for Git Bash (and car.sh, which calls this).
# Signed with the AOSP platform test key the car's system apps use.
set -euo pipefail
_w(){ if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi; }
cd "$(dirname "$0")"

if [ -z "${ANDROID_HOME:-}" ]; then
  if [ -n "${LOCALAPPDATA:-}" ] && command -v cygpath >/dev/null 2>&1; then
    ANDROID_HOME="$(cygpath -u "$LOCALAPPDATA")/Android/Sdk"
  else
    ANDROID_HOME="$HOME/Android/Sdk"
  fi
fi
BT=""
for d in $(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -rV); do
  if [ -f "$d/aapt2" ] || [ -f "$d/aapt2.exe" ]; then BT="${d%/}"; break; fi
done
[ -n "$BT" ] || { echo "no build-tools with aapt2 under $ANDROID_HOME"; exit 1; }
_bt(){ for c in "$BT/$1" "$BT/$1.exe" "$BT/$1.bat"; do [ -f "$c" ] && { echo "$c"; return; }; done; echo "$BT/$1"; }
AAPT2=$(_bt aapt2); ZIPALIGN=$(_bt zipalign); APKSIGNER=$(_bt apksigner)
AJ="$(_w "$ANDROID_HOME/platforms/android-28/android.jar")"
KEY="${PLATKEY_DIR:-../../../drive_assist/modehelper/platkey}"
EXPECT_CERT="c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8"
for f in "$KEY/platform.pk8" "$KEY/platform.x509.pem"; do
  [ -f "$f" ] || { echo "missing $f (set PLATKEY_DIR)"; exit 1; }
done

mkdir -p build
"$AAPT2" compile --dir res -o build/res.zip
"$AAPT2" link -o build/unsigned.apk -I "$AJ" --manifest AndroidManifest.xml \
  --min-sdk-version 28 --target-sdk-version 28 build/res.zip
"$ZIPALIGN" -f 4 build/unsigned.apk build/aligned.apk
"$APKSIGNER" sign --key "$KEY/platform.pk8" --cert "$KEY/platform.x509.pem" \
  --v2-signing-enabled true --v3-signing-enabled true \
  --out build/launcher-whitelist.apk build/aligned.apk
rm -f build/res.zip build/unsigned.apk build/aligned.apk
"$APKSIGNER" verify --print-certs build/launcher-whitelist.apk | grep -qi "$EXPECT_CERT" \
  || { echo "ABORT: signed with a key other than the car's platform key"; exit 2; }
echo "OK -> $(pwd)/build/launcher-whitelist.apk"
