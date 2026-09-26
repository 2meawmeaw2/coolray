#!/usr/bin/env bash
# Install + enable built overlays on the car, then list them. CAR-SIDE: run only with the
# owner present and parked. Rollback for any of them: see "Owner steps" in README.md.
#   ./install.sh launcher music map hvac          # named overlays from out/
#   ADB_SERIAL=10.x.x.x:5555 ./install.sh ...      # other transport (default: USB serial)
set -euo pipefail
export MSYS_NO_PATHCONV=1
SERIAL="${ADB_SERIAL:-AB1FRA00043787707}"
cd "$(dirname "$0")"
[ $# -gt 0 ] || { echo "usage: $0 <overlay>..." >&2; exit 1; }
adb -s "$SERIAL" get-state >/dev/null
for name in "$@"; do
  apk="out/$name.apk"; [ -f "$apk" ] || { echo "no $apk (run ./build.sh $name)" >&2; exit 1; }
  echo "== $name"; adb -s "$SERIAL" install -r "$apk" | tail -1
  adb -s "$SERIAL" shell cmd overlay enable --user 0 "com.coolray.overlay.$name"
done
adb -s "$SERIAL" shell "cmd overlay list | grep -B1 coolray"
echo "SystemUI, the dock and the launcher pick up new text after a reboot: adb -s $SERIAL reboot"
