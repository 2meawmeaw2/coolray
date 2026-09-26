#!/usr/bin/env bash
# Pull the factory Settings APK from the car. READ-ONLY on the car (adb pull, sha256sum).
#   ./fetch-inputs.sh   -> in/GeelyAutoSettings.apk   (not committed: it is the OEM's app)
# Always pulls the /system original, even when a patched update is installed on /data.
set -euo pipefail
export MSYS_NO_PATHCONV=1                      # Git Bash on Windows: do not rewrite /system/... paths
SERIAL="${ADB_SERIAL:-AB1FRA00043787707}"
cd "$(dirname "$0")"
SYS=/system/app/GeelyAutoSettings/GeelyAutoSettings.apk

adb -s "$SERIAL" get-state >/dev/null
mkdir -p in
adb -s "$SERIAL" pull "$SYS" in/GeelyAutoSettings.apk >/dev/null

# pulled copy must match the car byte for byte
car=$(adb -s "$SERIAL" shell sha256sum "$SYS" | tr -d '\r' | awk '{print $1}')
loc=$(sha256sum in/GeelyAutoSettings.apk | awk '{print $1}')
if [ "$car" = "$loc" ]; then echo "in/GeelyAutoSettings.apk matches the car ($loc)"; else echo "MISMATCH car=$car local=$loc"; exit 1; fi
