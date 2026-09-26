#!/usr/bin/env bash
# Build the W1 translation overlays (Git Bash on Windows, or Linux/macOS).
#
#   ./build.sh                    # all six W1 overlays, locale-qualified (values-en/-fr/-ar)
#   ./build.sh controlcenter      # just one
#   ./build.sh --en-as-default    # fallback variant: values-en -> values (see README)
#
# Per overlay: aapt2 compile -> aapt2 link -> zipalign -> apksigner (platform key)
# -> out/<name>.apk (or out/<name>-default.apk with --en-as-default).
#
# launcher-whitelist/ is NOT built here. It belongs to a separate session with its
# own build; there must be exactly one source for that APK.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
W1_OVERLAYS=(controlcenter parking settings cloudauto linkhmi systemuiplugin launcher map music hvac customize connsettings systemui)
EXCLUDED=(launcher-whitelist)
# Targets whose own values-en holds the Chinese: an overlay in values/ would lose
# to it, so they always stay in values-en.
PINNED_EN=(parking)

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/c/Users/Orbitech/AppData/Local/Android/Sdk}}"
BT="${BUILD_TOOLS:-$SDK/build-tools/35.0.0}"
ANDROID_JAR="${ANDROID_JAR:-$SDK/platforms/android-28/android.jar}"
JDK17="${JDK17:-/c/Program Files/Eclipse Adoptium/jdk-17.0.20.101-hotspot}"
KEYDIR="${PLATKEY_DIR:-$HERE/../../drive_assist/modehelper/platkey}"
# SHA-256 of the AOSP test platform certificate the firmware is signed with.
EXPECT_CERT="c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8"

# --- Windows traps (docs/TOOLING.md) -----------------------------------------
_bt(){ for c in "$BT/$1" "$BT/$1.exe" "$BT/$1.bat"; do [ -f "$c" ] && { echo "$c"; return; }; done; echo "$BT/$1"; }
_w(){ if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi; }
AAPT2="$(_bt aapt2)"; ZIPALIGN="$(_bt zipalign)"; APKSIGNER="$(_bt apksigner)"
if [ -d "$JDK17" ]; then           # apksigner.bat honours JAVA_HOME; pin it to 17
  export JAVA_HOME="$(_w "$JDK17")"; export PATH="$JDK17/bin:$PATH"
fi

MODE=en; NAMES=()
for a in "$@"; do
  case "$a" in
    --en-as-default) MODE=default ;;
    -h|--help) sed -n '2,13p' "$0"; exit 0 ;;
    *) NAMES+=("$a") ;;
  esac
done
[ ${#NAMES[@]} -eq 0 ] && NAMES=("${W1_OVERLAYS[@]}")

for f in "$AAPT2" "$ZIPALIGN" "$APKSIGNER" "$ANDROID_JAR" "$KEYDIR/platform.pk8" "$KEYDIR/platform.x509.pem"; do
  [ -f "$f" ] || { echo "missing: $f" >&2; exit 1; }
done

in_list(){ local x="$1"; shift; for y in "$@"; do [ "$x" = "$y" ] && return 0; done; return 1; }

mkdir -p "$HERE/out"
for name in "${NAMES[@]}"; do
  if in_list "$name" "${EXCLUDED[@]}"; then
    echo "skip $name: owned by another session, built by its own script" >&2; continue
  fi
  in_list "$name" "${W1_OVERLAYS[@]}" || { echo "unknown W1 overlay: $name" >&2; exit 1; }
  src="$HERE/$name"
  [ -f "$src/AndroidManifest.xml" ] && [ -d "$src/res" ] || { echo "$name: no manifest/res" >&2; exit 1; }

  suffix=""; [ "$MODE" = default ] && suffix="-default"
  work="$HERE/build/$name$suffix"
  rm -rf "$work"; mkdir -p "$work"
  cp -r "$src/res" "$work/res"
  if [ "$MODE" = default ] && ! in_list "$name" "${PINNED_EN[@]}" && [ -d "$work/res/values-en" ]; then
    [ -e "$work/res/values" ] && { echo "$name: already has values/, cannot fold values-en" >&2; exit 1; }
    mv "$work/res/values-en" "$work/res/values"
  fi

  "$AAPT2" compile --dir "$(_w "$work/res")" -o "$(_w "$work/compiled.zip")"
  # --no-resource-removal: keep strings that have no default config (RRO build).
  # --no-resource-deduping / --no-auto-version: keep each config exactly as written.
  "$AAPT2" link -o "$(_w "$work/unsigned.apk")" \
    -I "$(_w "$ANDROID_JAR")" --manifest "$(_w "$src/AndroidManifest.xml")" \
    --min-sdk-version 28 --target-sdk-version 28 \
    --no-resource-removal --no-resource-deduping --no-auto-version \
    "$(_w "$work/compiled.zip")"
  "$ZIPALIGN" -p -f 4 "$(_w "$work/unsigned.apk")" "$(_w "$work/aligned.apk")"
  out="$HERE/out/$name$suffix.apk"
  "$APKSIGNER" sign --v4-signing-enabled false --key "$(_w "$KEYDIR/platform.pk8")" --cert "$(_w "$KEYDIR/platform.x509.pem")" \
    --out "$(_w "$out")" "$(_w "$work/aligned.apk")"
  cert="$("$APKSIGNER" verify --print-certs "$(_w "$out")" | tr -d '\r' | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)"
  [ "$cert" = "$EXPECT_CERT" ] || { echo "$name: signed with unexpected cert $cert" >&2; exit 1; }
  "$ZIPALIGN" -c -p 4 "$(_w "$out")" >/dev/null || { echo "$name: not aligned" >&2; exit 1; }
  echo "built out/$name$suffix.apk  ($(wc -c < "$out") bytes, platform cert OK)"
done
