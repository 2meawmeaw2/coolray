#!/usr/bin/env bash
# Pull the generator's inputs from the car. READ-ONLY on the car (adb pull, md5sum, getprop).
#   ./fetch-inputs.sh            -> orig/ (stock image dirs) and fonts/
# Neither directory is committed (see .gitignore): the stock images are the OEM's artwork.
set -euo pipefail
export MSYS_NO_PATHCONV=1                      # Git Bash on Windows: do not rewrite /system/... paths
SERIAL="${ADB_SERIAL:-AB1FRA00043787707}"
cd "$(dirname "$0")"
EVS=/system/etc/automotive/evsapp

adb -s "$SERIAL" get-state >/dev/null
mkdir -p orig fonts
for d in avm_ss11_a2 avm_ss11_a2_bk rvc_ss11_a2; do
  rm -rf "orig/$d"
  adb -s "$SERIAL" pull "$EVS/$d" orig/ >/dev/null
done
for f in Inter-Regular.ttf Inter-Medium.otf Inter-Bold.otf Inter-Light.otf \
         NotoNaskhArabicUI-Regular.ttf NotoNaskhArabicUI-Bold.ttf; do
  adb -s "$SERIAL" pull "/system/fonts/$f" fonts/ >/dev/null
done

# pulled copy must match the car byte for byte
adb -s "$SERIAL" shell "cd $EVS && md5sum avm_ss11_a2/* avm_ss11_a2_bk/* rvc_ss11_a2/*" | tr -d '\r*' | awk '{print $1, $2}' | sort -k2 > /tmp/car.$$
(cd orig && md5sum avm_ss11_a2/* avm_ss11_a2_bk/* rvc_ss11_a2/*) | tr -d '*' | awk '{print $1, $2}' | sort -k2 > /tmp/loc.$$
if diff -q /tmp/car.$$ /tmp/loc.$$ >/dev/null; then echo "orig/ matches the car ($(wc -l < /tmp/loc.$$) files)"; else echo "MISMATCH between car and orig/"; exit 1; fi
rm -f /tmp/car.$$ /tmp/loc.$$
