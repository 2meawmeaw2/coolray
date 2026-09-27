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
#   ./car-voice.sh record on        save each voice-button take (for tuning the Darija recognizer); dry run:
#                                   commands are understood and chimed but nothing on the car moves
#   ./car-voice.sh record live|off|clear   record while acting on the car / stop / delete the takes on the car
#   ./car-voice.sh wake on|off      the wake word "Geely" (on by default once push-models.sh kws has run)
#   ./car-voice.sh pull             copy the saved recordings to ../bakeoff/recordings/car-<time>/
#   ./car-voice.sh logs             follow the app's log (Ctrl+C to stop)
#   ./car-voice.sh update           car already runs ours: install a new out/voice.apk only (no models)
#   ./car-voice.sh rollback         remove ours: the Russian assistant comes back (asks first)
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
OURS_VERSION=10000   # build.gradle versionCode; the Russian builds are 76 and 9999 (Community Pack)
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

_w(){ if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi; }   # laptop path for adb.exe
A(){ if [ -n "$SERIAL" ]; then adb -s "$SERIAL" "$@"; else adb "$@"; fi; }
sh(){ A shell "$@" | tr -d '\r'; }

need_car() {
  A get-state >/dev/null 2>&1 || die "no car on adb (USB, or ../../car.sh connect IP). If the screen asks to allow USB debugging, allow it."
  local m; m=$(sh getprop ro.product.model)
  [ "$m" = IHU624G ] || warn "model is '$m', not IHU624G"
}

installed_path() { sh pm path $PKG | sed -n 's/^package://p' | head -1; }
installed_version() { sh dumpsys package $PKG | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -1; }
is_ours() { local v; v=$(installed_version); [ -n "$v" ] && [ "$v" -ge "$OURS_VERSION" ]; }
# the /system copy (factory or Community Pack) that an installed update hides, if any
system_copy() { sh dumpsys package $PKG | sed -n '/^Hidden system packages:/,$ s/^ *codePath=//p' | head -1; }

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
    if is_ours; then ok "ours (versionCode $v)"; else ok "the Russian assistant (versionCode $v)"; fi
    [ -n "$(system_copy)" ] && info "installed as an update over $(system_copy); rollback restores that copy"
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
  is_ours && { ok "the car already runs ours; the backup here is what rollback uses"; return; }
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
  local out
  out=$(A install -r "$APK" 2>&1); printf '%s\n' "$out" | sed 's/^/    /'
  if printf '%s' "$out" | grep -q VERSION_DOWNGRADE; then
    warn "the car has a higher versionCode ($(installed_version)) than ours; retrying as a downgrade (debuggable builds only)"
    A install -r -d "$APK" || die "install failed; the Russian app is untouched"
  else
    printf '%s' "$out" | grep -q '^Success' || die "install failed; the Russian app is untouched"
  fi
  ok "installed versionCode $(installed_version)"
  ./push-models.sh || warn "model push failed; the app will say the model is missing until it is pushed"
  sh am start -n $PKG/.MainActivity >/dev/null
  ok "started; its test screen is open on the car"
}

cmd_update() {
  need_car
  [ -f "$APK" ] || die "no $APK; run ./build.sh first"
  is_ours || die "the car does not run ours yet; use ./car-voice.sh install"
  A install -r "$APK" | tail -1 || die "update failed"
  sh am start -n $PKG/.MainActivity >/dev/null
  ok "updated to $(sh sha256sum "$(installed_path)" | cut -c1-12)… (versionCode $(installed_version))"
}

cmd_run() {
  need_car
  local text="$1" t
  # a file keeps Arabic intact on the way through adb; adb.exe needs a Windows path to it
  local f; f=$(mktemp)
  printf '%s' "$text" > "$f"
  A push "$(_w "$f")" /data/local/tmp/voice-cmd.txt >/dev/null || die "could not copy the command to the car"
  rm -f "$f"
  # adb re-splits a command on the device: quote the whole line so the space in the time survives
  t=$(sh "date +'%m-%d %H:%M:%S.000'")
  sh 'am broadcast -a com.baidu.iov.sal.RUN --es text "$(cat /data/local/tmp/voice-cmd.txt)"' >/dev/null
  sleep 2
  sh "logcat -d -T '$t' -s VoiceAssistant:I VoiceCar:I VoiceVehicle:I VoiceApps:I VoiceMedia:I" | grep -v "^---------"
}

cmd_record() {
  need_car
  local n; n=$(sh "ls $FILES/recordings/*.wav 2>/dev/null | wc -l")
  case "${1:-}" in
    on|live)
      sh mkdir -p $FILES; sh touch $FILES/save-audio
      if [ "$1" = on ]; then
        sh touch $FILES/dry-run
        ok "recording each press of the voice button into $FILES/recordings (dry run: nothing on the car moves)"
      else
        sh rm -f $FILES/dry-run
        ok "recording each press of the voice button into $FILES/recordings (live: commands act on the car)"
      fi
      info "a take ends 2.5 s after you stop talking; already on the car: $n recordings" ;;
    off) sh rm -f $FILES/save-audio $FILES/dry-run; ok "recording off ($n recordings on the car; ./car-voice.sh pull)" ;;
    clear)
      info "deletes the $n recordings on the car (pull them first)"
      ask "Delete them?" || die "nothing changed"
      sh rm -rf $FILES/recordings; ok "cleared" ;;
    *) die "record on|live|off|clear" ;;
  esac
}

cmd_pull() {
  need_car
  local d="../bakeoff/recordings/car-$(date +%Y%m%d-%H%M)" f
  mkdir -p "$d"
  A pull "$FILES/recordings/." "$d/" >/dev/null || die "nothing to pull (is recording on?)"
  ok "$(ls "$d"/*.wav 2>/dev/null | wc -l) recordings in $d"
  for f in "$d"/*.wav; do   # what the car heard in each take, in order
    [ -f "$f" ] || continue
    printf '    %s  %s
' "$(basename "$f" .wav)" "$(grep -m3 '^heard:' "${f%.wav}.txt" 2>/dev/null | sed 's/^heard: //' | paste -sd'|' -)"
  done
  info "next: ../.venv/Scripts/python.exe -X utf8 ../bakeoff/make_refs.py $d"
}

cmd_rollback() {
  need_car
  is_ours || die "the car does not run ours (versionCode $(installed_version)); nothing to roll back"
  local sys f
  sys=$(system_copy)
  section "Rollback"
  if [ -n "$sys" ]; then
    # ours is an update over a /system copy: removing the update brings that copy back as it was
    info "removes our update; Android goes back to the Russian assistant in $sys (never modified)"
    info "its app data is reset, so it unpacks its models again on first start"
    ask "Roll back now?" || die "nothing changed"
    A uninstall $PKG || die "removing our update failed"
  else
    f=$(ls "$BACKUP_DIR"/$PKG-v*.apk 2>/dev/null | head -1)
    [ -n "$f" ] || die "no backup in $BACKUP_DIR/"
    info "reinstalls $f (the Russian assistant). Speech models stay in $FILES/models; they are harmless."
    ask "Roll back now?" || die "nothing changed"
    A install -r -d "$f" || die "rollback install failed"
  fi
  sh am start -n $PKG/.MainActivity >/dev/null
  ok "back to versionCode $(installed_version) ($(installed_path))"
}

case "${1:-}" in
  check) cmd_check ;;
  backup) cmd_backup ;;
  install) cmd_install ;;
  update) cmd_update ;;
  run) [ -n "${2:-}" ] || die 'run "TEXT"'; cmd_run "$2" ;;
  listen) need_car; sh am broadcast -a com.baidu.iov.sal.TOGGLE >/dev/null; ok "toggled" ;;
  record) cmd_record "${2:-}" ;;
  wake) need_car
    case "${2:-}" in
      on|off) sh am broadcast -a com.baidu.iov.sal.WAKE --ez on "$([ "$2" = on ] && echo true || echo false)" >/dev/null
              ok "wake word $2"; A logcat -d -s VoiceAssistant:I VoiceWake:I | tail -3 ;;
      *) die "wake on|off" ;;
    esac ;;
  pull) cmd_pull ;;
  logs) need_car; A logcat -s $(for t in $TAGS; do printf '%s:V ' "$t"; done) ;;
  rollback) cmd_rollback ;;
  *) usage; exit 1 ;;
esac
