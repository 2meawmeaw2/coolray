#!/usr/bin/env bash
# arabic-font.sh - make IBM Plex Sans Arabic the head unit's Arabic font.
#
# Run from Git Bash, with the car connected over adb (adb here runs as root):
#
#   ./arabic-font.sh status     what is staged, installed and in use now
#   ./arabic-font.sh stage      copy fonts + patched fonts.xml to /data (safe while driving)
#   ./arabic-font.sh try        parked: use them until the next reboot (restarts the Android UI)
#   ./arabic-font.sh install    after try: keep them (writes /system/etc/fonts.xml)
#   ./arabic-font.sh rollback   parked: back to stock Noto Naskh (restarts the Android UI)
#
# Options: -s SERIAL (choose the car), -y (do not ask).
#
# How it works. Every app gets its fonts from zygote, which reads /system/etc/fonts.xml
# once at start. Inter (the Latin UI font) has no Arabic, so Arabic comes from the first
# `und-Arab` fallback family. This adds one such family, IBM Plex Sans Arabic at 400,
# 500, 600 and 700, before the stock Noto Naskh ones (which stay, as a fallback).
#
# /system changes, in full: four new files in /system/fonts, and one block (between
# `coolray-arabic-font` markers) in /system/etc/fonts.xml. `try` first bind-mounts the
# patched fonts.xml from /data, so if the UI did not come back a reboot would restore
# stock. Only `install` makes it permanent, once the patched file has run.

set -uo pipefail
export MSYS_NO_PATHCONV=1   # Git Bash: leave /system/... paths in adb commands alone

HERE="$(cd "$(dirname "$0")" && pwd)"
FONT_DIR="$HERE/ibm-plex-sans-arabic"
WEIGHTS="400:Regular 500:Medium 600:SemiBold 700:Bold"

STAGE=/data/local/coolray-fonts          # on the car
SYS_XML=/system/etc/fonts.xml
SYS_FONTS=/system/fonts
MARK=coolray-arabic-font
ANCHOR='    <family lang="und-Arab" variant="elegant">'
LABEL=u:object_r:system_file:s0          # zygote and WebView read only system_file

SERIAL=""; YES=0
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT

if [ -t 1 ]; then B=$'\e[1m'; G=$'\e[32m'; Y=$'\e[33m'; R=$'\e[31m'; N=$'\e[0m'
else B=; G=; Y=; R=; N=; fi
section(){ printf '\n%s%s%s\n' "$B" "$*" "$N"; }
ok(){      printf '  %s✓%s %s\n' "$G" "$N" "$*"; }
warn(){    printf '  %s!%s %s\n' "$Y" "$N" "$*"; }
info(){    printf '    %s\n' "$*"; }
die(){     printf '\n%sstopped:%s %s\n' "$R" "$N" "$*" >&2; exit 1; }
usage(){   awk 'NR>1 && /^#/ {sub(/^# ?/, ""); print; next} NR>1 {exit}' "$0"; }
confirm(){ [ "$YES" = 1 ] && return 0; local a; read -r -p "  $1 [y/N] " a; [[ "$a" == [yY]* ]]; }
_w(){ if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi; }

adb_(){ adb -s "$SERIAL" "$@"; }
sh_(){ adb -s "$SERIAL" shell "$*" 2>/dev/null | tr -d '\r'; }
md5_(){ md5sum "$1" | cut -c1-32; }

pick_car(){
    if [ -z "$SERIAL" ]; then
        local ready=(); mapfile -t ready < <(adb devices | tr -d '\r' | awk 'NR>1 && $2 == "device" {print $1}')
        [ ${#ready[@]} -gt 0 ] || die "no car connected"
        SERIAL="${ready[0]}"
        local s; for s in "${ready[@]}"; do [[ "$s" == *:* ]] && SERIAL="$s"; done   # prefer Wi-Fi
    fi
    [ "$(sh_ getprop ro.product.model)" = IHU624G ] || die "$SERIAL is not an IHU624G"
    [ "$(sh_ id -u)" = 0 ] || die "adb on this unit is not root; nothing here can work"
}

# ─── Reading the car ──────────────────────────────────────────────────────────

staged(){      sh_ "[ -f $STAGE/fonts.xml ] && echo y"; }
bind_active(){ sh_ "grep -q ' $SYS_XML ' /proc/mounts && echo y"; }
sys_patched(){ sh_ "grep -q $MARK $SYS_XML && echo y"; }          # what zygote would read
state(){       # stock | trying | installed
    if [ "$(bind_active)" = y ]; then echo trying
    elif [ "$(sys_patched)" = y ]; then echo installed
    else echo stock; fi
}
ttfs_on_system(){
    local w f n=0
    for w in $WEIGHTS; do f="IBMPlexSansArabic-${w#*:}.ttf"
        [ "$(sh_ md5sum $SYS_FONTS/$f | cut -c1-32)" = "$(md5_ "$FONT_DIR/$f")" ] && n=$((n+1))
    done
    echo "$n"
}
in_use(){      # system_server maps every font zygote loaded
    local pid; pid="$(sh_ pidof system_server)"
    [ -n "$pid" ] && sh_ "grep -c IBMPlexSansArabic /proc/$pid/maps"
}

require_park(){   # try and rollback restart the whole Android UI: parked only
    local gear speed
    gear="$(sh_ dumpsys activity service com.coolray.drivecard/.DriveCardService | sed -n 's/^ *gear=//p')"
    speed="$(sh_ dumpsys car_service | sed -n 's/.*lastEvent:Property:0x11600207,.*floatValues: \[\([0-9.]*\)\].*/\1/p' | head -1)"
    if [ -n "$speed" ] && awk "BEGIN{exit !($speed >= 1)}"; then
        die "the car is moving (${speed%.*} km/h). Park, then run again"
    fi
    case "$gear" in
        "0x4 "*) ok "car is in P, speed ${speed:-unknown}" ;;
        0x*)     die "the car is not in P (gear ${gear#* }). Park, then run again" ;;
        *)       warn "could not read the gear (drive card not running?)"
                 confirm "Is the car parked, in P?" || die "nothing changed" ;;
    esac
}

restart_ui(){   # zygote_secondary's onrestart restarts zygote too: every app reloads fonts
    local old new i
    old="$(sh_ pidof system_server)"
    info "restarting the Android UI: the screen goes dark (14 s on the car)"
    sh_ setprop ctl.restart zygote_secondary
    for i in $(seq 1 90); do
        sleep 2
        new="$(sh_ pidof system_server)"
        [ -n "$new" ] && [ "$new" != "$old" ] && sh_ dumpsys window windows | grep -q 'mCurrentFocus=Window' && break
    done
    [ -n "$new" ] && [ "$new" != "$old" ] || die "system_server did not come back in 3 minutes. Reboot the head unit: that restores stock"
    sleep 5
    ok "UI is back (system_server $old -> $new)"
}

# ─── Commands ─────────────────────────────────────────────────────────────────

cmd_status(){
    pick_car
    section "Arabic font on $SERIAL"
    [ "$(staged)" = y ] && ok "staged in $STAGE" || info "not staged"
    info "Plex font files in $SYS_FONTS: $(ttfs_on_system) of 4"
    case "$(state)" in
        trying)    warn "trying: patched fonts.xml bind-mounted from /data (a reboot ends it)" ;;
        installed) ok "installed: $SYS_XML lists IBM Plex Sans Arabic" ;;
        *)         info "$SYS_XML is stock" ;;
    esac
    local n; n="$(in_use)"
    [ "${n:-0}" -gt 0 ] && ok "in use now: IBM Plex Sans Arabic" || info "in use now: stock Noto Naskh Arabic"
}

cmd_stage(){
    pick_car
    section "1. Fonts"
    (cd "$FONT_DIR" && sha256sum -c --quiet SHA256SUMS) || die "font files do not match SHA256SUMS"
    ok "IBM Plex Sans Arabic, 4 weights, checksums match"

    section "2. fonts.xml"
    local xml="$TMP/fonts.xml" out="$TMP/fonts.xml.plex"
    adb_ pull "$SYS_XML" "$(_w "$xml")" >/dev/null 2>&1 || die "could not read $SYS_XML"
    if grep -q "$MARK" "$xml"; then   # installed already: stage the stock text back out of it
        sed "/<!-- $MARK begin/,/<!-- $MARK end/d" "$xml" > "$TMP/stock" && mv "$TMP/stock" "$xml"
    fi
    [ "$(grep -cxF "$ANCHOR" "$xml")" = 1 ] || die "$SYS_XML has no single stock und-Arab family: unknown firmware"
    local block="    <!-- $MARK begin: IBM Plex Sans Arabic for Arabic script (fonts/arabic-font.sh).
         No variant, so it serves both compact and elegant text. Noto Naskh stays below. -->
    <family lang=\"und-Arab\">"
    local w; for w in $WEIGHTS; do
        block+=$'\n'"        <font weight=\"${w%%:*}\" style=\"normal\">IBMPlexSansArabic-${w#*:}.ttf</font>"
    done
    block+=$'\n'"    </family>"$'\n'"    <!-- $MARK end -->"
    BLOCK="$block" ANCHOR="$ANCHOR" awk '$0 == ENVIRON["ANCHOR"] {print ENVIRON["BLOCK"]} {print}' "$xml" > "$out"
    if command -v py >/dev/null 2>&1; then
        py -c "import sys, xml.dom.minidom as m; m.parse(sys.argv[1])" "$(_w "$out")" || die "patched fonts.xml is not valid XML"
    fi
    [ "$(sed "/<!-- $MARK begin/,/<!-- $MARK end/d" "$out" | md5sum | cut -c1-32)" = "$(md5_ "$xml")" ] \
        || die "patch is not a clean insertion"
    ok "patched: one family added before Noto Naskh ($(grep -c '<family' "$out") families)"

    section "3. Copy to $STAGE"
    sh_ "mkdir -p $STAGE && chmod 755 $STAGE"
    adb_ push "$(_w "$xml")" "$STAGE/fonts.xml.stock" >/dev/null || die "push failed"
    adb_ push "$(_w "$out")" "$STAGE/fonts.xml" >/dev/null || die "push failed"
    for w in $WEIGHTS; do adb_ push "$(_w "$FONT_DIR/IBMPlexSansArabic-${w#*:}.ttf")" "$STAGE/" >/dev/null || die "push failed"; done
    sh_ "chmod 644 $STAGE/*; chcon $LABEL $STAGE/*"
    [ "$(sh_ md5sum $STAGE/fonts.xml | cut -c1-32)" = "$(md5_ "$out")" ] || die "staged fonts.xml does not match"
    ok "staged. Nothing on screen changes until ./arabic-font.sh try"
}

cmd_try(){
    pick_car
    [ "$(staged)" = y ] || die "run ./arabic-font.sh stage first"
    case "$(state)" in
        installed) ok "already installed"; return 0 ;;
        trying)    [ "$(in_use)" -gt 0 ] 2>/dev/null && { ok "already trying: ./arabic-font.sh install to keep it"; return 0; } ;;
    esac
    section "Try IBM Plex Sans Arabic until the next reboot"
    require_park
    confirm "Restart the Android UI now (about 15 s)?" || die "nothing changed"

    local w f
    for w in $WEIGHTS; do f="IBMPlexSansArabic-${w#*:}.ttf"   # new names: stock fonts.xml ignores them
        sh_ "cp $STAGE/$f $SYS_FONTS/$f && chmod 644 $SYS_FONTS/$f && chcon $LABEL $SYS_FONTS/$f"
    done
    sh_ sync
    [ "$(ttfs_on_system)" = 4 ] || die "could not copy the fonts to $SYS_FONTS"
    ok "fonts copied to $SYS_FONTS (unused until fonts.xml lists them)"
    [ "$(bind_active)" = y ] || sh_ "mount -o bind $STAGE/fonts.xml $SYS_XML"
    [ "$(bind_active)" = y ] && [ "$(sys_patched)" = y ] || die "bind mount failed"
    ok "patched fonts.xml mounted over $SYS_XML (until reboot)"

    restart_ui
    [ "$(in_use)" -gt 0 ] 2>/dev/null || die "UI is back but not using Plex. Reboot to restore stock, then check logcat for Typeface"
    ok "in use: IBM Plex Sans Arabic. Look at the screen, then ./arabic-font.sh install to keep it"
}

cmd_install(){
    pick_car
    case "$(state)" in
        installed) ok "already installed"; return 0 ;;
        stock)     die "run ./arabic-font.sh try first (and keep the unit on)" ;;
    esac
    [ "$(in_use)" -gt 0 ] 2>/dev/null || die "the trial is mounted but the UI is not using Plex yet: run ./arabic-font.sh try"
    section "Keep IBM Plex Sans Arabic"
    confirm "Write the patched fonts.xml to /system?" || die "nothing changed"
    sh_ "umount $SYS_XML" && [ "$(bind_active)" != y ] || die "could not unmount the trial fonts.xml"
    sh_ "cp $STAGE/fonts.xml $SYS_XML && chmod 644 $SYS_XML && chcon $LABEL $SYS_XML && sync"
    [ "$(sh_ md5sum $SYS_XML | cut -c1-32)" = "$(sh_ md5sum $STAGE/fonts.xml | cut -c1-32)" ] \
        || die "write failed: restore with  adb shell cp $STAGE/fonts.xml.stock $SYS_XML"
    ok "installed. The running UI already uses the same file: no restart needed"
    info "undo: ./arabic-font.sh rollback"
}

cmd_rollback(){
    pick_car
    section "Back to stock Noto Naskh Arabic"
    require_park
    confirm "Remove IBM Plex Sans Arabic and restart the Android UI?" || die "nothing changed"
    [ "$(bind_active)" = y ] && sh_ "umount $SYS_XML"
    if [ "$(sys_patched)" = y ]; then
        sh_ "sed '/<!-- $MARK begin/,/<!-- $MARK end/d' $SYS_XML > $STAGE/fonts.xml.restore" \
            && [ "$(sh_ grep -c "$MARK" $STAGE/fonts.xml.restore)" = 0 ] || die "could not build the stock fonts.xml"
        sh_ "cp $STAGE/fonts.xml.restore $SYS_XML && chmod 644 $SYS_XML && chcon $LABEL $SYS_XML && sync"
        [ "$(sys_patched)" = y ] && die "$SYS_XML still lists Plex"
    fi
    ok "$SYS_XML is stock"
    local w; for w in $WEIGHTS; do sh_ "rm -f $SYS_FONTS/IBMPlexSansArabic-${w#*:}.ttf"; done
    sh_ "sync; rm -rf $STAGE"
    ok "font files and $STAGE removed"
    restart_ui
}

main(){
    local args=()
    while [ $# -gt 0 ]; do
        case "$1" in
            -s) SERIAL="${2:-}"; shift 2 ;;
            -y|--yes) YES=1; shift ;;
            -h|--help|help) usage; exit 0 ;;
            *) args+=("$1"); shift ;;
        esac
    done
    command -v adb >/dev/null 2>&1 || die "adb not found"
    case "${args[0]:-status}" in
        status)   cmd_status ;;
        stage)    cmd_stage ;;
        try)      cmd_try ;;
        install)  cmd_install ;;
        rollback) cmd_rollback ;;
        *)        usage; exit 1 ;;
    esac
}

main "$@"
