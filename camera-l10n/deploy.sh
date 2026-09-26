#!/usr/bin/env bash
# Put a translated 360-degree-camera image set on the car by bind-mounting it over the stock
# directories. Runs on the laptop, drives the car over adb. /system is not modified; a reboot of the
# head unit (or ./rollback.sh) brings the Chinese images back.
#
#   ./deploy.sh <en|fr|ar> --dry-run      read-only checks only (safe at any time)
#   ./deploy.sh <en|fr|ar>                deploy; reload by day/night flip with the 360 view open (default)
#   ./deploy.sh <en|fr|ar> --reload=restart   reload by restarting evsapp instead (see README: riskier)
#   ./deploy.sh <en|fr|ar> --reload=none      mount only; text changes at the next day/night switch
#   ./deploy.sh <en|fr|ar> --reload-only      already mounted: just redo the day/night flip (360 view open)
#
# OWNER, BEFORE RUNNING (not --dry-run):
#   * In the car, parked on level ground, gear in P, parking brake ON, nobody near the car.
#   * Engine RUNNING (or at least ignition ON / ready). The head unit must stay up, and you need to be
#     able to shift to R at the end to test the reverse camera.
#   * Only one language at a time: to switch, run ./rollback.sh first.
#   * If ANYTHING looks wrong afterwards: ./rollback.sh, or simply restart the car / head unit.
set -euo pipefail
export MSYS_NO_PATHCONV=1
SERIAL="${ADB_SERIAL:-AB1FRA00043787707}"
cd "$(dirname "$0")"

LANG_ID="${1:-}"; shift || true
DRY=0; RELOAD=theme; RELOAD_ONLY=0
for a in "$@"; do
  case "$a" in
    --dry-run) DRY=1 ;;
    --reload-only) RELOAD_ONLY=1 ;;
    --reload=theme|--reload=restart|--reload=none) RELOAD="${a#--reload=}" ;;
    *) echo "unknown option $a"; exit 2 ;;
  esac
done
case "$LANG_ID" in en|fr|ar) ;; *) echo "usage: $0 <en|fr|ar> [--dry-run] [--reload=theme|restart|none]"; exit 2 ;; esac

EVS=/system/etc/automotive/evsapp
DIRS="avm_ss11_a2 avm_ss11_a2_bk"          # rvc_ss11_a2 is NOT used on this car (persist.camera.type=2)
DATA=/data/local/camera-l10n
SRC="$DATA/$LANG_ID"
OUT="out/$LANG_ID"
LABEL=u:object_r:system_file:s0             # label of the stock files and dirs (ls -Z)

car()  { adb -s "$SERIAL" shell "$@" | tr -d '\r'; }
mounts() { car "grep -c ' $EVS/' /proc/mounts; true"; }   # how many of our bind mounts exist
die()  { echo; echo "ABORT: $*"; echo "Nothing further was changed. (Anything already done is undone by ./rollback.sh or a reboot.)"; exit 1; }
step() { echo; echo "== $*"; }
ask()  { local r; read -r -p "$1 [y/N] " r; [ "$r" = y ] || [ "$r" = Y ]; }

# ---------------------------------------------------------------- 1. laptop-side checks
step "1. Local set out/$LANG_ID"
[ -d "$OUT/avm_ss11_a2" ] && [ -f "$OUT/files.md5" ] && [ -f "$OUT/orig.md5" ] || die "out/$LANG_ID missing: run ./build.sh $LANG_ID"
PY=python3; command -v py >/dev/null 2>&1 && PY=py
"$PY" src/verify.py "$LANG_ID" . | tail -1 | grep -q "verify OK" || die "src/verify.py failed for $LANG_ID"
echo "verify OK"

# ---------------------------------------------------------------- 2. car-side read-only checks
step "2. Car checks (read-only)"
adb -s "$SERIAL" get-state >/dev/null 2>&1 || die "car $SERIAL not connected"
[ "$(car id -u)" = 0 ] || die "adb shell is not root"
[ "$(car getprop persist.camera.type)" = 2 ] || die "persist.camera.type is not 2 (AVM); the analysis in README only covers the AVM configuration"
PID=$(car pidof evsapp); [ -n "$PID" ] || die "evsapp is not running"
echo "evsapp pid $PID, theme persist.sys.avm.DAY_NIGHT_MODE=$(car getprop persist.sys.avm.DAY_NIGHT_MODE)"

if [ $RELOAD_ONLY = 1 ]; then
  [ "$(mounts)" = 2 ] || die "--reload-only: the set is not mounted"
  [ "$(car "cat $DATA/deployed 2>/dev/null; true" | awk '{print $1}')" = "$LANG_ID" ] || die "--reload-only: mounted language is not $LANG_ID"
  RELOAD=theme
else
[ "$(mounts)" = 0 ] || die "something is already mounted under $EVS (earlier deploy?). Run ./rollback.sh first."

# the stock files must be exactly the ones the set was built from
car "cd $EVS && md5sum $(for d in $DIRS; do printf '%s/* ' "$d"; done)" | awk '{print $1, $2}' | sort -k2 > /tmp/car_orig.$$
awk '{print $1, $2}' "$OUT/orig.md5" | sort -k2 > /tmp/built_orig.$$
if ! diff -q /tmp/car_orig.$$ /tmp/built_orig.$$ >/dev/null; then
  diff /tmp/car_orig.$$ /tmp/built_orig.$$ | head; rm -f /tmp/*_orig.$$
  die "stock images on the car differ from the ones this set was built from (firmware update?). Re-run ./fetch-inputs.sh and ./build.sh."
fi
rm -f /tmp/*_orig.$$
echo "stock checksums match ($(wc -l < "$OUT/orig.md5") files)"
for d in $DIRS; do
  z=$(car ls -Zd "$EVS/$d" | awk '{print $1}')
  [ "$z" = "$LABEL" ] || die "$EVS/$d is labelled $z, expected $LABEL"
done
FREE_KB=$(car df -k /data | awk 'NR==2{print $4}')
[ "${FREE_KB:-0}" -gt 20000 ] || die "less than 20 MB free on /data"

fi
if [ $DRY = 1 ]; then echo; echo "DRY RUN OK - nothing was changed on the car."; exit 0; fi
if [ $RELOAD_ONLY = 0 ]; then

# ---------------------------------------------------------------- 3. confirmation
step "3. Confirm"
cat <<EOF
About to: copy the $LANG_ID set to $SRC, label it like the stock files, and bind-mount it
read-only over $EVS/{avm_ss11_a2,avm_ss11_a2_bk}. /system is not written.
Car must be: PARKED, gear P, parking brake ON, engine running.
EOF
ask "Car is parked in P with the parking brake on. Continue?" || die "cancelled by owner"

# ---------------------------------------------------------------- 4. copy + label
step "4. Copy to $SRC"
car "rm -rf $SRC && mkdir -p $SRC" || die "mkdir failed"
for d in $DIRS; do adb -s "$SERIAL" push "$OUT/$d" "$SRC/" >/dev/null || die "push $d failed"; done
car "chown -R root:root $SRC && find $SRC -type d -exec chmod 0755 {} + && find $SRC -type f -exec chmod 0644 {} + && chcon -R $LABEL $SRC" || die "chown/chmod/chcon failed"
car "cd $SRC && md5sum $(for d in $DIRS; do printf '%s/* ' "$d"; done)" | awk '{print $1, $2}' | sort -k2 > /tmp/car_new.$$
awk '{print $1, $2}' "$OUT/files.md5" | sort -k2 | diff -q - /tmp/car_new.$$ >/dev/null || { rm -f /tmp/car_new.$$; die "copied files do not match out/$LANG_ID/files.md5"; }
rm -f /tmp/car_new.$$
BADLABEL=$(car "ls -Z $SRC/avm_ss11_a2 $SRC/avm_ss11_a2_bk | grep '\.png' | grep -vc '^$LABEL '; true")
[ "$BADLABEL" = 0 ] || die "$BADLABEL copied files are not labelled $LABEL"
echo "copied and verified; owner root:root, 0755/0644, $LABEL"

# ---------------------------------------------------------------- 5. bind-mount
step "5. Bind-mount"
for d in $DIRS; do
  car "mount -o bind $SRC/$d $EVS/$d && mount -o remount,bind,ro $EVS/$d" || die "mount of $d failed (run ./rollback.sh)"
done
[ "$(mounts)" = 2 ] || die "mounts not visible in /proc/mounts (run ./rollback.sh)"
for d in $DIRS; do
  want=$(grep " $d/avm_tip_normal_warning.png\$" "$OUT/files.md5" | awk '{print $1}')
  got=$(car md5sum "$EVS/$d/avm_tip_normal_warning.png" | awk '{print $1}')
  [ "$want" = "$got" ] || die "$EVS/$d does not show the translated files (run ./rollback.sh)"
  [ "$(car ls -Zd "$EVS/$d" | awk '{print $1}')" = "$LABEL" ] || die "mounted $d has the wrong label (run ./rollback.sh)"
done
echo "mounted: $(car "grep ' $EVS/' /proc/mounts" | awk '{print $2}' | tr '\n' ' ')"
car "echo '$LANG_ID $(date +%Y-%m-%dT%H:%M)' > $DATA/deployed"
fi   # RELOAD_ONLY

# ---------------------------------------------------------------- 6. make evsapp re-read the images
step "6. Reload ($RELOAD)"
case "$RELOAD" in
  theme)
    # evsapp caches each texture after its first draw and drops the whole cache when
    # persist.sys.avm.DAY_NIGHT_MODE changes WHILE the 360 view is being drawn (README, "Loading").
    # Flip the theme and flip it back: no daemon is restarted.
    echo "Open the 360-degree view now with the car's own 360 button (still parked in P)."
    read -r -p "Press Enter when the 360 view is on the screen... " _
    V=$(car getprop persist.sys.avm.DAY_NIGHT_MODE); [ "$V" = 2 ] && T=1 || T=2
    car setprop persist.sys.avm.DAY_NIGHT_MODE "$T"; sleep 2
    car setprop persist.sys.avm.DAY_NIGHT_MODE "$V"; sleep 2
    [ "$(car getprop persist.sys.avm.DAY_NIGHT_MODE)" = "$V" ] || echo "WARNING: DAY_NIGHT_MODE is not back to $V - set it with: adb shell setprop persist.sys.avm.DAY_NIGHT_MODE $V"
    echo "The 360 view text should now be translated. If it is still Chinese, the view was not on screen:"
    echo "open it and run:  ./deploy.sh $LANG_ID --reload-only   (or close/reopen after the next day/night switch)"
    ;;
  restart)
    echo "WARNING: this stops and restarts evsapp, the process that draws the 360 AND the reverse camera."
    echo "The reverse camera is unavailable until it is back (normally 1-2 s)."
    ask "Parked in P, parking brake on. Restart evsapp now?" || die "cancelled by owner (mount stays; run ./rollback.sh to undo)"
    car "stop evsapp; sleep 1; start evsapp"; sleep 3
    NEW=$(car pidof evsapp); [ -n "$NEW" ] || die "evsapp did not come back. Reboot the head unit NOW (restores everything)."
    echo "evsapp restarted: pid $PID -> $NEW"; PID=$NEW
    ;;
  none) echo "Not reloaded. Images already cached by evsapp stay Chinese until the next day/night switch or reboot." ;;
esac
sleep 1
[ "$(car pidof evsapp)" = "$PID" ] || echo "WARNING: evsapp pid changed ($PID -> $(car pidof evsapp)) - it restarted. Run ./rollback.sh and report."

# ---------------------------------------------------------------- 7. owner checks
step "7. CHECK THE REVERSE CAMERA NOW"
cat <<EOF
  1. Close the 360 view with its X on the screen.
  2. Foot on the brake, shift to R (car still stationary). The reverse camera must appear at once,
     with its image and guide lines, and the labels in the new language.
  3. Shift back to P, parking brake on.
If the reverse camera is missing, black, frozen or evsapp restarted: ./rollback.sh, then restart
the car. A reboot always restores the stock (Chinese) images.
EOF
echo; echo "Deployed $LANG_ID. Not persistent: after every head-unit reboot the stock images are back; run ./deploy.sh $LANG_ID again."
