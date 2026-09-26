#!/usr/bin/env bash
# Undo deploy.sh: unmount the translated image set so evsapp sees the stock (Chinese) images again.
#   ./rollback.sh            unmount + reload (day/night flip with the 360 view open)
#   ./rollback.sh --no-reload   unmount only (cached translated textures stay until the next
#                               day/night switch or reboot)
#   ./rollback.sh --purge    also delete the copy in /data/local/camera-l10n
# A REBOOT OF THE HEAD UNIT ALSO RESTORES EVERYTHING: the bind mounts are not persistent.
# Car: parked, P, parking brake on (same as deploy).
set -euo pipefail
export MSYS_NO_PATHCONV=1
SERIAL="${ADB_SERIAL:-AB1FRA00043787707}"
EVS=/system/etc/automotive/evsapp
DATA=/data/local/camera-l10n
RELOAD=1; PURGE=0
for a in "$@"; do case "$a" in --no-reload) RELOAD=0 ;; --purge) PURGE=1 ;; *) echo "unknown option $a"; exit 2 ;; esac; done

car()    { adb -s "$SERIAL" shell "$@" | tr -d '\r'; }
mounts() { car "grep -c ' $EVS/' /proc/mounts; true"; }

adb -s "$SERIAL" get-state >/dev/null 2>&1 || { echo "car $SERIAL not connected - a reboot of the head unit restores the stock images"; exit 1; }
echo "mounted before: $(mounts)"
for d in avm_ss11_a2_bk avm_ss11_a2 rvc_ss11_a2; do
  if [ "$(car "grep -c ' $EVS/$d ' /proc/mounts; true")" != 0 ]; then
    car "umount $EVS/$d" || car "umount -l $EVS/$d" || { echo "umount $d FAILED - reboot the head unit to restore"; exit 1; }
    echo "unmounted $EVS/$d"
  fi
done
[ "$(mounts)" = 0 ] || { echo "still mounted - reboot the head unit to restore"; exit 1; }
car "cat $DATA/deployed 2>/dev/null; rm -f $DATA/deployed; true" >/dev/null
echo "stock image dirs are visible again: $(car md5sum $EVS/avm_ss11_a2/avm_tip_normal_warning.png | awk '{print $1}') (stock avm_tip_normal_warning.png)"

if [ $RELOAD = 1 ]; then
  echo "evsapp still has the translated textures cached. Open the 360-degree view with the car's own button (parked)."
  read -r -p "Press Enter when the 360 view is on the screen (or type s + Enter to skip)... " r
  if [ "$r" != s ]; then
    V=$(car getprop persist.sys.avm.DAY_NIGHT_MODE); [ "$V" = 2 ] && T=1 || T=2
    car setprop persist.sys.avm.DAY_NIGHT_MODE "$T"; sleep 2
    car setprop persist.sys.avm.DAY_NIGHT_MODE "$V"; sleep 2
    echo "Reloaded (DAY_NIGHT_MODE back to $(car getprop persist.sys.avm.DAY_NIGHT_MODE)). Close the 360 view with its X."
  fi
fi
[ $PURGE = 1 ] && car "rm -rf $DATA" && echo "deleted $DATA"
echo "Now check the reverse camera: foot on brake, shift to R, image must appear; back to P."
echo "Rollback done. (A reboot of the head unit gives the same result.)"
