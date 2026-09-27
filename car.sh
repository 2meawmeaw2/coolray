#!/usr/bin/env bash
# car.sh - set up and check a Geely Coolray head unit (IHU624G) from the laptop.
#
# Run from Git Bash in this folder, with the car connected over adb:
#
#   ./car.sh wireless        car on USB: switch its adb to Wi-Fi and connect
#   ./car.sh connect IP      connect to a car already on wireless adb (port 5555)
#   ./car.sh status          report: car, launcher, card, live gear + drive mode
#   ./car.sh install         build if needed, then set everything up (asks first)
#   ./car.sh watch           follow gear + drive mode live (Ctrl+C to stop)
#   ./car.sh rollback        remove everything install added (asks first)
#
# Options, anywhere on the line:
#   -s SERIAL   choose the car when several different units are connected
#   -n          dry run: do every check, print each change instead of making it
#   -y          do not ask before making changes
#
# What install puts on the car. Each step is skipped when it is already done:
#   1. Card app  com.coolray.drivecard: the gear + drive mode card (drive-card/)
#   2. Cockpit app  com.coolray.cockpit: the instrument panel and its eight
#      launcher cards, speed/RPM to tyres (cockpit/)
#   3. Launcher card whitelist overlay: makes the launcher offer those cards and
#      the stock tyre-pressure card in its edit mode (overlays/launcher-whitelist/)
# Then add the cards on the car: in P, long-press a card on the home screen.
# Nothing touches /system. rollback removes all three.

set -uo pipefail
export MSYS_NO_PATHCONV=1   # Git Bash: leave /system/... paths in adb commands alone

# ─── 1. What this script manages ─────────────────────────────────────────────

ROOT="$(cd "$(dirname "$0")" && pwd)"

CARD_PKG=com.coolray.drivecard
CARD_DIR="$ROOT/drive-card"
CARD_APK="$CARD_DIR/out/drive-card.apk"
CARD_SERVICE="$CARD_PKG/.DriveCardService"
CARD_WIDGET="$CARD_PKG/.DriveCardWidget"

COCKPIT_PKG=com.coolray.cockpit
COCKPIT_DIR="$ROOT/cockpit"
COCKPIT_APK="$COCKPIT_DIR/out/cockpit.apk"
COCKPIT_SERVICE="$COCKPIT_PKG/.CardService"

WL_PKG=com.coolray.overlay.launcher.whitelist
WL_DIR="$ROOT/overlays/launcher-whitelist"
WL_APK="$WL_DIR/build/launcher-whitelist.apk"

LAUNCHER=com.flyme.auto.launcher
LAUNCHER_KNOWN="1.0.20250226G(72)"   # the overlay repeats this version's stock card list
MODEL_KNOWN=IHU624G

SERIAL=""; DRY=0; YES=0
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT

# ─── 2. Output ────────────────────────────────────────────────────────────────

if [ -t 1 ]; then B=$'\e[1m'; G=$'\e[32m'; Y=$'\e[33m'; R=$'\e[31m'; D=$'\e[2m'; N=$'\e[0m'
else B=; G=; Y=; R=; D=; N=; fi
section(){ printf '\n%s%s%s\n' "$B" "$*" "$N"; }
ok(){      printf '  %s✓%s %s\n' "$G" "$N" "$*"; }
warn(){    printf '  %s!%s %s\n' "$Y" "$N" "$*"; }
bad(){     printf '  %s✗%s %s\n' "$R" "$N" "$*"; }
info(){    printf '    %s\n' "$*"; }
die(){     printf '\n%sstopped:%s %s\n' "$R" "$N" "$*" >&2; exit 1; }
usage(){   awk 'NR>1 && /^#/ {sub(/^# ?/, ""); print; next} NR>1 {exit}' "$0"; }

confirm(){   # confirm "question" -> 0 = yes
    { [ "$YES" = 1 ] || [ "$DRY" = 1 ]; } && return 0
    local a; read -r -p "  $1 [y/N] " a; [[ "$a" == [yY]* ]]
}

# ─── 3. Laptop tools ──────────────────────────────────────────────────────────

_w(){ if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi; }
if [ -z "${ANDROID_HOME:-}" ]; then
    if [ -n "${LOCALAPPDATA:-}" ] && command -v cygpath >/dev/null 2>&1; then
        ANDROID_HOME="$(cygpath -u "$LOCALAPPDATA")/Android/Sdk"
    else
        ANDROID_HOME="$HOME/Android/Sdk"
    fi
fi
newest_tool(){   # newest build-tools that has $1
    local d c
    for d in $(ls -d "$ANDROID_HOME"/build-tools/*/ 2>/dev/null | sort -rV); do
        for c in "$d$1" "$d$1.exe"; do [ -f "$c" ] && { echo "$c"; return 0; }; done
    done
    return 1
}
ADB="$(command -v adb || echo "$ANDROID_HOME/platform-tools/adb")"
AAPT="$(newest_tool aapt || true)"     # v1: aapt2 cannot dump the stock launcher
AAPT2="$(newest_tool aapt2 || true)"

# ─── 4. adb ───────────────────────────────────────────────────────────────────

adb_(){ "$ADB" -s "$SERIAL" "$@"; }
sh_(){ "$ADB" -s "$SERIAL" shell "$*" 2>/dev/null | tr -d '\r'; }   # queries only

change(){   # anything that changes the car goes through here, so -n can hold it back
    if [ "$DRY" = 1 ]; then printf '  %s[dry run]%s %s\n' "$D" "$N" "$*" >&2; return 0; fi
    "$@"
}

pick_car(){
    if [ -n "$SERIAL" ]; then
        [ "$("$ADB" -s "$SERIAL" get-state 2>/dev/null)" = device ] || die "$SERIAL is not connected"
        return 0
    fi
    local list; list="$("$ADB" devices | tr -d '\r' | awk 'NR>1 && NF {print $1, $2}')"
    echo "$list" | grep -q ' unauthorized$' && \
        die "accept the \"Allow USB debugging\" prompt on the car screen, then run again"
    local ready=(); mapfile -t ready < <(echo "$list" | awk '$2 == "device" {print $1}')
    [ ${#ready[@]} -gt 0 ] || die "no car connected. USB: plug in and accept the prompt on the car screen. Wi-Fi: ./car.sh connect <ip>"
    if [ ${#ready[@]} -gt 1 ]; then
        # The same unit is often on USB and Wi-Fi at once; that is fine.
        local units; units=$(for s in "${ready[@]}"; do "$ADB" -s "$s" shell getprop ro.serialno | tr -d '\r'; done | sort -u | wc -l)
        [ "$units" -eq 1 ] || die "several different units connected (${ready[*]}); choose one with -s"
    fi
    SERIAL="${ready[0]}"
    local s; for s in "${ready[@]}"; do [[ "$s" == *:* ]] && SERIAL="$s"; done   # prefer Wi-Fi
}

# ─── 5. Reading the car ───────────────────────────────────────────────────────

pkg_version(){      sh_ dumpsys package "$1" | sed -n 's/^ *versionName=//p' | head -1; }
pkg_version_code(){ sh_ dumpsys package "$1" | sed -n 's/^ *versionCode=\([0-9]*\).*/\1/p' | head -1; }
apk_version_code(){ "$AAPT2" dump badging "$(_w "$1")" 2>/dev/null | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p"; }

arsc_hash(){ unzip -p "$1" resources.arsc 2>/dev/null | sha256sum | cut -c1-16; }
installed_arsc_hash(){   # hash of the resources in the package installed on the car
    local p; p="$(sh_ pm path "$1" | sed -n 's/^package://p' | head -1)"
    [ -n "$p" ] && adb_ pull "$p" "$(_w "$TMP/$1.apk")" >/dev/null 2>&1 && arsc_hash "$TMP/$1.apk"
}

overlay_state(){   # enabled | disabled | absent
    case "$(sh_ cmd overlay list "$LAUNCHER" | grep " $WL_PKG\$")" in
        "[x]"*) echo enabled ;; "[ ]"*) echo disabled ;; *) echo absent ;;
    esac
}

wake_card(){   # starts the card service; it stops itself 30 s later if no card is placed
    sh_ am broadcast -a android.appwidget.action.APPWIDGET_UPDATE -n "$CARD_WIDGET" --eia appWidgetIds 0 >/dev/null
}

# Prints the card service's own report: connected= placed= gear=0x.. X  mode=0x.. Name
card_reading(){
    local out i
    for i in 1 2 3 4 5 6 7 8; do
        out="$(sh_ dumpsys activity service "$CARD_SERVICE" | sed -n 's/^ *\(connected=\|placed=\|gear=\|mode=\)/\1/p')"
        if echo "$out" | grep -q '^gear=0x'; then echo "$out"; return 0; fi
        [ "$i" = 1 ] && wake_card
        sleep 1
    done
    [ -n "$out" ] && echo "$out"
    return 1
}
field(){ echo "$1" | sed -n "s/^$2=//p"; }   # field "$reading" gear -> "0x4 P"

card_placed(){   # a card bound by any host (the launcher's card row is host 2048)
    sh_ dumpsys appwidget | grep -q "provider=ProviderId{.*cmp:ComponentInfo{$CARD_PKG/"
}

require_park(){   # the launcher restarts during the whitelist step: parked only
    local r gear
    r="$(card_reading)"; gear="$(field "$r" gear)"
    case "$gear" in
        "0x4 "*) ok "car is in P" ;;
        0x*)     die "the car is not in P (gear ${gear#* }). Park, then run again" ;;
        *)       [ "$DRY" = 1 ] && { warn "gear not readable (dry run: would ask whether the car is in P)"; return 0; }
                 warn "could not read the gear"
                 confirm "Is the car parked, in P?" || die "nothing more changed" ;;
    esac
}

# The overlay replaces the launcher's whole card list, so it has to start with this
# launcher's own stock list, verbatim. Known version: fine. Otherwise pull and compare.
launcher_list_matches(){
    local ver; ver="$(pkg_version "$LAUNCHER")"
    [ -n "$ver" ] || { bad "no Flyme launcher ($LAUNCHER) on this unit"; return 1; }
    [ "$ver" = "$LAUNCHER_KNOWN" ] && { ok "launcher $ver: the version the whitelist was written for"; return 0; }
    warn "launcher $ver, whitelist written for $LAUNCHER_KNOWN: comparing stock card lists"
    [ -n "$AAPT" ] || { bad "aapt (v1) not found in $ANDROID_HOME/build-tools"; return 1; }
    local apk; apk="$(sh_ pm path "$LAUNCHER" | sed -n 's/^package://p' | head -1)"
    adb_ pull "$apk" "$(_w "$TMP/launcher.apk")" >/dev/null 2>&1 || { bad "could not pull the launcher"; return 1; }
    "$AAPT" dump --values resources "$(_w "$TMP/launcher.apk")" 2>/dev/null | awk '
        /array\/all_aicy_widget_whitelist: <bag>/ {on = 1; next}
        on && /^ *resource 0x/ {exit}
        on && /\(string(8|16)\) "/ {s = $0; sub(/^[^"]*"/, "", s); sub(/"$/, "", s); print s}
    ' > "$TMP/stock.txt"
    grep -o '<item>[^<]*</item>' "$WL_DIR/res/values/arrays.xml" | sed 's#</*item>##g' > "$TMP/ours.txt"
    local n; n=$(wc -l < "$TMP/stock.txt")
    [ "$n" -gt 0 ] || { bad "could not read this launcher's card list"; return 1; }
    if head -n "$n" "$TMP/ours.txt" | diff -q - "$TMP/stock.txt" >/dev/null; then
        ok "same stock card list ($n entries)"; return 0
    fi
    bad "this launcher's stock card list differs from the one in the overlay:"
    head -n "$n" "$TMP/ours.txt" | diff - "$TMP/stock.txt" | sed 's/^/      /'
    info "Update the stock entries in overlays/launcher-whitelist/res/values/arrays.xml, then run again."
    return 1
}

# ─── 6. Changing the launcher safely ──────────────────────────────────────────
#
# Any overlay change on the launcher relaunches its activities. The stock app
# drawer crashes on that relaunch, and a relaunch did not reload the card list
# (overlays/launcher-whitelist/README.md, 2026-09-25). So: stop the launcher,
# which closes the drawer, bring home back, make the change, then stop and restart
# it once more so it starts fresh on the new list.

CHANGE_T0=""
restart_launcher(){
    change adb_ shell am force-stop "$LAUNCHER"
    change adb_ shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null
    [ "$DRY" = 1 ] && return 0
    local i; for i in 1 2 3 4 5 6 7 8 9 10; do
        [ -n "$(sh_ pidof "$LAUNCHER")" ] && return 0; sleep 1
    done
    bad "the launcher did not come back: press Home on the car"; return 1
}
launcher_safely(){   # launcher_safely <command...>
    CHANGE_T0="$(sh_ "date +'%m-%d %H:%M:%S.000'")"
    restart_launcher || return 1
    "$@" || return 1
    [ "$DRY" = 1 ] || sleep 2
    restart_launcher || return 1
    [ "$DRY" = 1 ] && return 0
    sleep 3
    local crashes; crashes=$(sh_ "logcat -d -b crash -v time -T '$CHANGE_T0'" | grep -c "Process: $LAUNCHER,")
    if [ "$crashes" -gt 0 ]; then
        warn "the launcher crashed $crashes time(s) during the change (stock bug); restarting it again"
        restart_launcher
    else
        ok "launcher restarted cleanly"
    fi
}
launcher_offers_card(){   # after launcher_safely: did the fresh launcher load our card?
    local i; for i in 1 2 3 4 5 6 7 8; do
        sh_ "logcat -d -v time -T '$CHANGE_T0' -s WidgetViewModel" | grep 'load all widget' | tail -1 \
            | grep -q "$CARD_PKG/" && return 0
        sleep 1
    done
    return 1
}

# ─── 7. Modules ───────────────────────────────────────────────────────────────

# 7a. Card app (drive-card/)
card_build_if_stale(){
    if [ ! -f "$CARD_APK" ] || [ -n "$(find "$CARD_DIR/src" "$CARD_DIR/res" "$CARD_DIR/AndroidManifest.xml" -newer "$CARD_APK" -print -quit)" ]; then
        (unset MSYS_NO_PATHCONV; bash "$CARD_DIR/build.sh") | tail -1 || return 1
    else
        ok "card app: build is current"
    fi
}
apk_todo(){   # apk_todo PKG APK -> install | update | none
    local have want; have="$(pkg_version_code "$1")"; want="$(apk_version_code "$2")"
    if [ -z "$have" ]; then echo install
    elif [ -n "$want" ] && [ "$want" -gt "$have" ]; then echo update
    else echo none; fi
}
card_todo(){ apk_todo "$CARD_PKG" "$CARD_APK"; }
card_apply(){
    change adb_ install -r "$(_w "$CARD_APK")" >/dev/null || { bad "card app install failed"; return 1; }
    [ "$DRY" = 1 ] || ok "card app installed ($(apk_version_code "$CARD_APK"))"
}

# 7c. Cockpit app (cockpit/): the instrument panel and its eight launcher cards.
# Platform-signed (cockpit/build.sh), an ordinary app otherwise.
cockpit_build_if_stale(){
    if [ ! -f "$COCKPIT_APK" ] || [ -n "$(find "$COCKPIT_DIR/src" "$COCKPIT_DIR/res" "$COCKPIT_DIR/AndroidManifest.xml" -newer "$COCKPIT_APK" -print -quit)" ]; then
        (unset MSYS_NO_PATHCONV; bash "$COCKPIT_DIR/build.sh") | tail -1 || return 1
    else
        ok "cockpit app: build is current"
    fi
}
cockpit_todo(){ apk_todo "$COCKPIT_PKG" "$COCKPIT_APK"; }
cockpit_apply(){
    change adb_ install -r "$(_w "$COCKPIT_APK")" >/dev/null || { bad "cockpit app install failed"; return 1; }
    [ "$DRY" = 1 ] || ok "cockpit app installed ($(apk_version_code "$COCKPIT_APK"))"
}
show_cockpit(){
    local have placed
    have="$(pkg_version "$COCKPIT_PKG")"
    if [ -z "$have" ]; then info "cockpit app: not installed"; return 0; fi
    if [ "$(cockpit_todo)" = update ]; then warn "cockpit app $have: a newer build is on the laptop (install updates it)"
    else ok "cockpit app $have"; fi
    # CardService runs only while a card is placed; its report lists them with what they show
    placed="$(sh_ dumpsys activity service "$COCKPIT_SERVICE" | sed -n 's/^ *placed  //p' | tr '\n' ' ')"
    if [ -n "$placed" ]; then ok "cards on the home screen: $placed"
    else info "no cockpit card on the home screen"; fi
}

# 7b. Launcher card whitelist (overlays/launcher-whitelist/)
wl_build_if_stale(){
    if [ ! -f "$WL_APK" ] || [ -n "$(find "$WL_DIR/res" "$WL_DIR/AndroidManifest.xml" -newer "$WL_APK" -print -quit)" ]; then
        (unset MSYS_NO_PATHCONV; bash "$WL_DIR/build.sh") | tail -1 || return 1
    else
        ok "whitelist overlay: build is current"
    fi
}
wl_todo(){   # install | enable | none
    local st; st="$(overlay_state)"
    if [ "$st" = absent ]; then echo install
    elif [ "$(installed_arsc_hash "$WL_PKG")" != "$(arsc_hash "$WL_APK")" ]; then echo install
    elif [ "$st" = enabled ]; then echo none
    else echo enable; fi
}
wl_apply(){   # wl_apply install|enable - run inside launcher_safely
    if [ "$1" = install ]; then
        change adb_ install -r "$(_w "$WL_APK")" >/dev/null || { bad "overlay install failed"; return 1; }
    fi
    change adb_ shell cmd overlay enable "$WL_PKG" || { bad "overlay enable failed"; return 1; }
    [ "$DRY" = 1 ] || ok "whitelist overlay on"
}
wl_remove(){ change adb_ uninstall "$WL_PKG" >/dev/null; }

# ─── 8. Commands ──────────────────────────────────────────────────────────────

show_car(){   # returns 1 when the unit cannot run any of this
    MODEL="$(sh_ getprop ro.product.model)"
    local api rel prot
    api="$(sh_ getprop ro.build.version.sdk)"; rel="$(sh_ getprop ro.build.version.release)"
    info "adb $SERIAL"
    if [ "$MODEL" = "$MODEL_KNOWN" ]; then ok "model $MODEL"
    else warn "model $MODEL; everything here was built and tested on $MODEL_KNOWN"; fi
    if [ "$api" = 28 ]; then ok "Android $rel (API $api)"
    else bad "Android $rel (API $api); the card and the overlay are built for API 28"; return 1; fi
    prot="$(sh_ pm list permissions -f | awk '/permission:android.car.permission.CAR_POWERTRAIN$/ {f = 1; next}
             f && /protectionLevel:/ {sub(/.*protectionLevel:/, ""); print; exit}')"
    if [ "$prot" = normal ]; then ok "car data permission (CAR_POWERTRAIN) is open to apps"
    else warn "CAR_POWERTRAIN is '$prot' here, not normal: the card may get no readings"; fi
}

show_launcher(){
    local ver; ver="$(pkg_version "$LAUNCHER")"
    if [ -z "$ver" ]; then bad "no Flyme launcher"; return 1; fi
    if [ "$ver" = "$LAUNCHER_KNOWN" ]; then ok "Flyme launcher $ver"
    else warn "Flyme launcher $ver (whitelist written for $LAUNCHER_KNOWN; install compares the lists)"; fi
    case "$(overlay_state)" in
        enabled)  ok "card whitelist overlay: on" ;;
        disabled) warn "card whitelist overlay: installed but off" ;;
        *)        info "card whitelist overlay: not installed" ;;
    esac
}

show_card(){
    local have r
    have="$(pkg_version "$CARD_PKG")"
    if [ -z "$have" ]; then info "card app: not installed"; return 0; fi
    if [ "$(card_todo)" = update ]; then warn "card app $have: a newer build is on the laptop (install updates it)"
    else ok "card app $have"; fi
    if card_placed; then ok "card is on the home screen"
    else info "card is not on the home screen yet"; fi
    if r="$(card_reading)"; then
        ok "reading now: gear $(field "$r" gear | cut -d' ' -f2-), drive mode $(field "$r" mode | cut -d' ' -f2-)"
    else
        warn "no reading. An older card build has no status report (install updates it), or the car service is not answering"
    fi
}

next_steps(){
    if card_placed; then ok "the card is on the home screen"; return; fi
    info "On the car, in P: long-press any card on the home screen (~0.5 s),"
    info "tap the Gear / Drive mode tile in the panel, then Submit."
    info "The stock tyre-pressure card and the eight Cockpit cards are in the same panel."
}

cmd_status(){
    pick_car
    section "Car";      show_car
    section "Launcher"; show_launcher
    section "Card";     show_card
    section "Cockpit";  show_cockpit
}

cmd_install(){
    pick_car
    [ "$DRY" = 1 ] && section "DRY RUN: checks run, changes are only printed"

    section "Build (laptop)"
    card_build_if_stale    || die "card app build failed"
    cockpit_build_if_stale || die "cockpit app build failed"
    wl_build_if_stale      || die "whitelist overlay build failed"

    section "Checks"
    show_car || die "this head unit is not supported"
    if [ "$MODEL" != "$MODEL_KNOWN" ]; then confirm "Continue on a $MODEL anyway?" || die "nothing changed"; fi
    local card cockpit wl
    card="$(card_todo)"
    cockpit="$(cockpit_todo)"
    if launcher_list_matches; then wl="$(wl_todo)"; else wl=skip; fi

    section "Plan"
    info "1. card app:           $card"
    info "2. cockpit app:        $cockpit"
    info "3. launcher whitelist: $wl$( [ "$wl" != none ] && [ "$wl" != skip ] && echo ' (restarts the launcher twice; car must be in P)')"
    if [ "$card" = none ] && [ "$cockpit" = none ] && { [ "$wl" = none ] || [ "$wl" = skip ]; }; then
        section "Nothing to change"; next_steps; return 0
    fi
    confirm "Make these changes on the car?" || die "nothing changed"

    section "1. Card app"
    if [ "$card" = none ]; then ok "up to date"; else card_apply || die "card app not installed"; fi
    local r; r="$(card_reading)"
    if [ -n "$(field "$r" gear)" ] && [ "$(field "$r" gear)" != "null —" ]; then
        ok "reading: gear $(field "$r" gear | cut -d' ' -f2-), drive mode $(field "$r" mode | cut -d' ' -f2-)"
    elif [ "$DRY" = 0 ]; then
        warn "no reading yet from the card app (logs: ./car.sh watch)"
    fi

    # Before the whitelist, so the freshly restarted launcher already finds the cards.
    # An update in place keeps placed cards (drive-card test, 2026-09-25).
    section "2. Cockpit app"
    if [ "$cockpit" = none ]; then ok "up to date"; else cockpit_apply || die "cockpit app not installed"; fi

    section "3. Launcher card whitelist"
    case "$wl" in
        none) ok "already on" ;;
        skip) warn "skipped: see the card-list check above" ;;
        *)    require_park
              launcher_safely wl_apply "$wl" || die "whitelist step failed; ./car.sh status shows where it stopped"
              if [ "$DRY" = 0 ]; then
                  if launcher_offers_card; then ok "the launcher now offers the cards"
                  else warn "the launcher has not listed the cards yet; press Home on the car, then check the edit panel"; fi
              fi ;;
    esac

    section "Next"
    next_steps
}

cmd_rollback(){
    pick_car
    local card cockpit wl
    card=$([ -n "$(pkg_version "$CARD_PKG")" ] && echo remove || echo none)
    cockpit=$([ -n "$(pkg_version "$COCKPIT_PKG")" ] && echo remove || echo none)
    wl=$([ "$(overlay_state)" != absent ] && echo remove || echo none)
    section "Plan"
    info "1. launcher whitelist: $wl$( [ "$wl" = remove ] && echo ' (restarts the launcher twice; placed tyre / card tiles go too)')"
    info "2. card app:           $card"
    info "3. cockpit app:        $cockpit$( [ "$cockpit" = remove ] && echo ' (the full-screen panel too, not only its cards)')"
    if [ "$card" = none ] && [ "$cockpit" = none ] && [ "$wl" = none ]; then ok "nothing installed"; return 0; fi
    confirm "Remove these from the car?" || die "nothing changed"
    if [ "$wl" = remove ]; then
        section "1. Launcher card whitelist"
        require_park
        launcher_safely wl_remove || die "whitelist removal failed"
        [ "$DRY" = 1 ] || ok "whitelist overlay removed"
    fi
    if [ "$card" = remove ]; then
        section "2. Card app"
        change adb_ uninstall "$CARD_PKG" >/dev/null || die "card app removal failed"
        [ "$DRY" = 1 ] || ok "card app removed"
    fi
    if [ "$cockpit" = remove ]; then
        section "3. Cockpit app"
        change adb_ uninstall "$COCKPIT_PKG" >/dev/null || die "cockpit app removal failed"
        [ "$DRY" = 1 ] || ok "cockpit app removed"
    fi
}

cmd_watch(){
    pick_car
    section "Gear and drive mode as the card sees them: a line per change (Ctrl+C to stop)"
    local r t0
    if r="$(card_reading)"; then
        ok "now: gear $(field "$r" gear | cut -d' ' -f2-), drive mode $(field "$r" mode | cut -d' ' -f2-)"
    else
        warn "no reading yet"
    fi
    t0="$(sh_ "date +'%m-%d %H:%M:%S.000'")"
    adb_ logcat -v time -T "$t0" -s DriveCard:I | sed -u \
        -e 's/\r$//' -e '/^--------- beginning of/d' \
        -e 's/gear=0x1 /gear=N /; s/gear=0x2 /gear=R /; s/gear=0x4 /gear=P /; s/gear=0x8 /gear=D /' \
        -e 's/gear=0x10 /gear=1 /; s/gear=0x20 /gear=2 /; s/gear=0x40 /gear=3 /; s/gear=0x80 /gear=4 /' \
        -e 's/gear=0x100 /gear=5 /; s/gear=0x200 /gear=6 /; s/gear=0x400 /gear=7 /' \
        -e 's/mode=0x22010101$/mode=Eco/; s/mode=0x22010102$/mode=Comfort/' \
        -e 's/mode=0x22010103$/mode=Sport/; s/mode=0x22010141$/mode=Adaptive/'
}

cmd_wireless(){
    local usb="$SERIAL"
    if [ -z "$usb" ]; then
        local list=(); mapfile -t list < <("$ADB" devices | tr -d '\r' | awk 'NR>1 && $2 == "device" && $1 !~ /:/ {print $1}')
        [ ${#list[@]} -eq 1 ] || die "connect exactly one car by USB (accept the prompt on its screen), or pass -s"
        usb="${list[0]}"
    fi
    local ip; ip="$("$ADB" -s "$usb" shell ip -f inet addr show wlan0 | tr -d '\r' | sed -n 's/.*inet \([0-9.]*\)\/.*/\1/p' | head -1)"
    [ -n "$ip" ] || die "the car has no Wi-Fi address. Join it to a network (a phone hotspot works), then run again"
    change "$ADB" -s "$usb" tcpip 5555 >/dev/null || die "could not switch adb to Wi-Fi"
    [ "$DRY" = 1 ] || sleep 3
    change "$ADB" connect "$ip:5555" | tr -d '\r'
    [ "$DRY" = 1 ] && return 0
    [ "$("$ADB" -s "$ip:5555" get-state 2>/dev/null)" = device ] || die "switched, but could not connect to $ip:5555. Same network as the laptop?"
    ok "wireless adb on $ip:5555. USB can be unplugged. Next time: ./car.sh connect $ip"
    info "(wireless adb stays on until the head unit reboots)"
}

cmd_connect(){
    local ip="${1:-}"
    [ -n "$ip" ] || die "usage: ./car.sh connect <car-ip>   (./car.sh wireless over USB prints it)"
    [[ "$ip" == *:* ]] || ip="$ip:5555"
    "$ADB" connect "$ip" | tr -d '\r'
    [ "$("$ADB" -s "$ip" get-state 2>/dev/null)" = device ] \
        || die "could not connect to $ip. Is wireless adb on (./car.sh wireless over USB), and is the laptop on the car's network?"
    ok "connected to $ip"
}

# ─── 9. Main ──────────────────────────────────────────────────────────────────

main(){
    local args=()
    while [ $# -gt 0 ]; do
        case "$1" in
            -s) SERIAL="${2:-}"; shift 2 ;;
            -n|--dry-run) DRY=1; shift ;;
            -y|--yes) YES=1; shift ;;
            -h|--help|help) usage; exit 0 ;;
            *) args+=("$1"); shift ;;
        esac
    done
    [ -x "$ADB" ] || [ -f "$ADB.exe" ] || die "adb not found (install Android platform-tools, or set ANDROID_HOME)"
    [ -n "$AAPT2" ] || die "Android build-tools not found under $ANDROID_HOME"
    case "${args[0]:-status}" in
        status)   cmd_status ;;
        install)  cmd_install ;;
        rollback) cmd_rollback ;;
        watch)    cmd_watch ;;
        wireless) cmd_wireless ;;
        connect)  cmd_connect "${args[1]:-}" ;;
        *)        usage; exit 1 ;;
    esac
}

main "$@"
