#!/usr/bin/env bash
# car-voice.sh - the Darija / French / English voice assistant on the car (IHU624G).
#
# Run from Git Bash in this folder, with the car connected over adb (USB is fastest for models):
#
#   ./car-voice.sh check            read-only: what is in com.baidu.iov.sal now, space, Spotify/YouTube, media center
#   ./car-voice.sh backup           copy the car's current com.baidu.iov.sal APK here (read-only on the car)
#   ./car-voice.sh install          backup, then install out/voice.apk over it and push the speech models (asks first)
#   ./car-voice.sh run "TEXT"       run TEXT as a command, exactly as if it had been heard, and show the result
#   ./car-voice.sh listen           start / stop listening, like the steering-wheel voice button
#   ./car-voice.sh record on|off    save what the car's microphone hears (for tuning the Darija recognizer)
#   ./car-voice.sh pull             copy the saved recordings to ../bakeoff/recordings/car-<time>/
#   ./car-voice.sh logs             follow the app's log (Ctrl+C to stop)
#   ./car-voice.sh rollback         reinstall the backed-up APK: the Russian assistant comes back (asks first)
#
# Options, anywhere on the line:  -s SERIAL  choose the car;  -y  do not ask before changes
#
# Nothing here touches /system. install replaces only the com.baidu.iov.sal package (same
# signature and uid as the Russian app it replaces) and writes models into that app's own folder.

set -uo pipefail
export MSYS_NO_PATHCONV=1   # Git Bash: leave /sdcard/... paths in adb commands alone
cd "$(dirname "$0")"

PKG=com.baidu.iov.sal
APK=out/voice.apk
OURS_VERSION=100
BACKUP_DIR=backup
FILES=/sdcard/Android/data/$PKG/files
TAGS="VoiceAssistant VoiceCar VoiceVehicle VoiceMedia VoiceMediaRelay VoiceApps VoiceMusicClient VoiceRecordings VoiceOverlay"

SERIAL=""; YES=0; ARGS=()
while [ $# -gt 0 ]; do
  case "$1" in
    -s) SERIAL="$2"; shift 2 ;;
    -y) YES=1; shift ;;
    *) ARGS+=("$1"); shift ;;
  esac
done
set -- "${ARGS[@]+"${ARGS[@]}"}"

if [ -t 1 ]; then B=$'\e[1m'; G=$'\e[32m'; Y=$'\e[33m'; R=$'\e[31m'; N=$'\e[0m'; else B=; G=; Y=; R=; N=; fi
section(){ printf '\n%s%s%s\n' "$B" "$*" "$N"; }
ok(){      printf '  %s✓%s %s\n' "$G" "$N" "$*"; }
warn(){    printf '  %s!%s %s\n' "$Y" "$N" "$*"; }
info(){    printf '    %s\n' "$*"; }
die(){     printf '\n%sstopped:%s %s\n' "$R" "$N" "$*" >&2; exit 1; }
usage(){   awk 'NR>1 && /^#/ {sub(/^# ?/, ""); print; next} NR>1 {exit}' "$0"; }
ask(){     [ "$YES" = 1 ] && return 0; local a; read -r -p "  $* [y/N] " a </dev/tty; [ "$a" = y ] || [ "$a" = Y ]; }

A(){ if [ -n "$SERIAL" ]; then adb -s "$SERIAL" "$@"; else adb "$@"; fi; }
sh(){ A shell "$@" | tr -d '\r'; }

need_car() {
  A get-state >/dev/null 2>&1 || die "no car on adb (USB, or ../../car.sh connect IP). If the screen asks to allow USB debugging, allow it."
  local m; m=$(sh getprop ro.product.model)
  [ "$m" = IHU624G ] || warn "model is '$m', not IHU624G"
}

installed_path() { sh pm path $PKG | sed -n 's/^package://p' | head -1; }
installed_version() { sh dumpsys package $PKG | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -1; }

cmd_check() {
  need_car
  section "Car"
  info "model $(sh getprop ro.product.model), abi $(sh getprop ro.product.cpu.abi), language $(sh getprop persist.sys.locale)"
  info "free: $(sh df -h /data | awk 'NR==2 {print $4}') on /data, $(sh df -h /sdcard | awk 'NR==2 {print $4}') on /sdcard"
  section "What is in $PKG now"
  local p v
  p=$(installed_path); v=$(installed_version)
  if [ -z "$p" ]; then warn "not installed"; else
    info "path $p"
    sh dumpsys package $PKG | grep -E "versionName|firstInstallTime|lastUpdateTime|installerPackageName|pkgFlags=" | sed 's/^ */    /' | head -8
    if [ "$v" = "$OURS_VERSION" ]; then ok "ours (versionCode $v)"; else ok "the Russian assistant (versionCode $v)"; fi
    info "sha256 $(sh sha256sum "$p" | cut -d' ' -f1)"
    sh dumpsys activity services $PKG | grep -q ServiceRecord && ok "service running" || warn "service not running"
  fi
  section "Around it"
  for q in com.spotify.music com.google.android.youtube ecarx.xsf.mediacenter; do
    if [ -n "$(sh pm path $q)" ]; then ok "$q"; else warn "$q missing"; fi
  done
  local models; models=$(sh ls $FILES/models 2>/dev/null | tr '\n' ' ')
  [ -n "$models" ] && ok "speech models on the car: $models" || info "no speech models pushed yet"
  [ -n "$(ls "$BACKUP_DIR"/*.apk 2>/dev/null)" ] && ok "backup here: $(ls "$BACKUP_DIR"/*.apk | tr '\n' ' ')" || warn "no backup here yet (./car-voice.sh backup)"
}

cmd_backup() {
  need_car
  local p v f
  p=$(installed_path); v=$(installed_version)
  [ -n "$p" ] || die "$PKG is not installed; nothing to back up"
  [ "$v" != "$OURS_VERSION" ] || { ok "the car already runs ours; the backup here is what rollback uses"; return; }
  mkdir -p "$BACKUP_DIR"
  f="$BACKUP_DIR/$PKG-v$v.apk"
  [ -f "$f" ] && { ok "already backed up: $f"; return; }
  A pull "$p" "$f" >/dev/null || die "pull failed"
  local here there
  here=$(sha256sum "$f" | cut -d' ' -f1); there=$(sh sha256sum "$p" | cut -d' ' -f1)
  [ "$here" = "$there" ] || die "backup does not match the car's copy"
  ok "backed up $f ($(du -h "$f" | cut -f1), sha256 $here)"
}

cmd_install() {
  need_car
  [ -f "$APK" ] || die "no $APK; run ./build.sh first"
  cmd_backup
  section "Install"
  info "replaces the Russian assistant in $PKG with ours ($APK), then copies the speech models (~400 MB)"
  info "undo any time: ./car-voice.sh rollback"
  ask "Install now?" || die "nothing changed"
  A install -r "$APK" || die "install failed; the Russian app is untouched"
  ok "installed versionCode $(installed_version)"
  ./push-models.sh || warn "model push failed; the app will say the model is missing until it is pushed"
  sh am start -n $PKG/.MainActivity >/dev/null
  ok "started; its test screen is open on the car"
}

cmd_run() {
  need_car
  local text="$1" t
  printf '%s' "$text" > "${TMPDIR:-/tmp}/voice-cmd.txt"
  A push "${TMPDIR:-/tmp}/voice-cmd.txt" /data/local/tmp/voice-cmd.txt >/dev/null
  t=$(sh date +'%m-%d %H:%M:%S.000')
  sh 'am broadcast -a com.baidu.iov.sal.RUN --es text "$(cat /data/local/tmp/voice-cmd.txt)"' >/dev/null
  sleep 2
  sh logcat -d -T "$t" -s VoiceAssistant:I VoiceCar:I VoiceVehicle:I VoiceApps:I VoiceMedia:I | grep -v "^---------"
}

cmd_record() {
  need_car
  case "${1:-}" in
    on) sh mkdir -p $FILES; sh touch $FILES/save-audio; ok "recording each listening session into $FILES/recordings" ;;
    off) sh rm -f $FILES/save-audio; ok "recording off" ;;
    *) die "record on|off" ;;
  esac
}

cmd_pull() {
  need_car
  local d="../bakeoff/recordings/car-$(date +%Y%m%d-%H%M)"
  mkdir -p "$d"
  A pull "$FILES/recordings/." "$d/" >/dev/null || die "nothing to pull (is recording on?)"
  ok "$(ls "$d"/*.wav 2>/dev/null | wc -l) recordings in $d"
}

cmd_rollback() {
  need_car
  local f
  f=$(ls "$BACKUP_DIR"/$PKG-v*.apk 2>/dev/null | grep -v "v$OURS_VERSION.apk" | head -1)
  [ -n "$f" ] || die "no backup in $BACKUP_DIR/"
  section "Rollback"
  info "reinstalls $f (the Russian assistant). Speech models stay in $FILES/models; they are harmless."
  ask "Roll back now?" || die "nothing changed"
  A install -r -d "$f" || die "rollback install failed"
  sh am start -n $PKG/.MainActivity >/dev/null
  ok "back to versionCode $(installed_version)"
}

case "${1:-}" in
  check) cmd_check ;;
  backup) cmd_backup ;;
  install) cmd_install ;;
  run) [ -n "${2:-}" ] || die 'run "TEXT"'; cmd_run "$2" ;;
  listen) need_car; sh am broadcast -a com.baidu.iov.sal.TOGGLE >/dev/null; ok "toggled" ;;
  record) cmd_record "${2:-}" ;;
  pull) cmd_pull ;;
  logs) need_car; A logcat -s $(for t in $TAGS; do printf '%s:V ' "$t"; done) ;;
  rollback) cmd_rollback ;;
  *) usage; exit 1 ;;
esac
