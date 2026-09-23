# Tooling

## ADB

The unit accepts USB `adb` out of the box once developer options are on. No root
needed for anything in this repository.

```bash
adb devices -l        # -> model:IHU624G
```

### If adb suddenly dies mid-session

Almost certainly software on the unit turned it off. `Settings.Global.ADB_ENABLED`
is the **master** switch — flipping it kills USB as well as network adb. See
[UPSTREAM-BUGS.md](UPSTREAM-BUGS.md); `drive_assist`'s ModeHelper does exactly
this on a 5-minute timer.

Recovery, in order of effort:

1. Re-enable USB debugging in the unit's developer options
2. Power-cycle the head unit — some apps re-enable adb for a few minutes at boot
3. Engineering menu via the dialler (see below)

### Engineering menu

Dial a **dynamic password** in the car's phone dialler:

```
#*  +  (month + 10)  +  day  +  hour in 12-hour format
```

Every field two digits, zero-padded. The hour is **last** and in 12-hour form
(21h → `09`, 13h → `01`). Example: 23 September at 19:xx → `#*192307`.

**It changes every hour.** Use the car's clock, not a laptop's. The menu contains
`U盘升级` (USB upgrade) and `无线网络` (Wi-Fi settings).

## Reading vehicle data

Any app with the car permissions can read properties. The probe commands below
assume a helper app exposing a read-only receiver — adapt to whatever you have.

```bash
# a property's current value
adb shell "am broadcast -a <your.app>.READPROP --es ids '0x22010100' --ei area 0"

# its declared CarPropertyConfig (access flags, areas)
adb shell "am broadcast -a <your.app>.READPROP --es ids '0x22010100' --ez config true"

# adapt-layer function status + legal values
adb shell "am broadcast -a <your.app>.READPROP --es ids '0x22010100' --ez fn true"

adb logcat -d -s <YourTag>:*
```

**Always run a control.** `0x15400500` (HVAC fan) should come back `active` with
eight legal values. If it does not, the probe is broken, not the car.

### Gotcha: dynamically-registered receivers

If a receiver is registered in code rather than the manifest, `am broadcast -n
pkg/.Component` silently does nothing — you cannot component-target a dynamic
receiver, and you cannot broadcast to a `Service` at all. Omit `-n`.

This wasted real time: a write test appeared to fail when the broadcast was
simply never delivered.

## Decompiling the adapt layer

```bash
adb pull /system/framework/AdapterAPI.jar
unzip -o AdapterAPI.jar -d api_x
$ANDROID_SDK/build-tools/34.0.0/dexdump -f api_x/classes.dex > dump.txt

# constants by name, with values
grep -A3 "name          : '.*FUEL.*'" dump.txt \
  | grep -E "name|value" | paste - -

# a class's methods
awk "/Class descriptor  : 'Lcom\/ecarx\/xui\/adaptapi\/car\/base\/ICarFunction;'/,/^  source_file_idx/" dump.txt \
  | grep -E "name +: |type +: " | paste - -
```

`strings` does **not** work on a dex string table — use `dexdump`.

## Screenshots

```bash
adb shell "screencap -p /sdcard/s.png"
adb pull /sdcard/s.png ./shot.png
adb shell "rm -f /sdcard/s.png"
```

If the capture comes back ~10 KB and black, SystemUI's standby shield is up:

```bash
adb shell "settings put system set_back_light 1"   # dismiss
adb shell "settings put system set_back_light 0"   # restore
```

---

## Building Android apps for this unit (Windows)

Five traps, all cost real time. None are specific to this car — they bite any
Linux-authored Android build run on Windows.

**1. JDK 17 is mandatory.** JDK 21 compiles fine, then `d8` from build-tools 34
rejects the output:

```
Unsupported class file major version 65
```

Keep `JAVA_HOME` pinned to 17 per-build; do not rely on the system default.

**2. `d8` and `apksigner` are `.bat` files.** Git Bash auto-appends `.exe` when
resolving a bare path but never `.bat`, so `"$BT/d8"` fails outright. Resolve
each tool's real filename:

```bash
_bt(){ for c in "$BT/$1" "$BT/$1.exe" "$BT/$1.bat"; do [ -f "$c" ] && { echo "$c"; return; }; done; echo "$BT/$1"; }
```

**3. Java splits `-classpath` on `;` on Windows, not `:`.** Left as `:`, a
two-entry classpath is read as one bogus path and *every* `android.jar` symbol
goes missing — hundreds of "cannot find symbol" errors all lying about the cause.

```bash
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) CPSEP=';';; *) CPSEP=':';; esac
```

**4. MSYS paths are unreadable by the native tools.** `javac`, `aapt2`, `d8` and
`apksigner` are Windows binaries and cannot open `/c/Users/...`. Convert:

```bash
_w(){ if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi; }
```

**5. Git Bash ships no `zip`.** Use the JDK's `jar` instead — `jar ufM archive
file` adds to an existing archive without injecting a manifest.

### Also worth knowing

- `adb pull /sdcard/...` from Git Bash mangles the remote path into a Windows
  path. Run pulls from PowerShell, or set `MSYS_NO_PATHCONV=1`.
- PowerShell's `>` redirection corrupts binaries with a BOM. Never
  `adb exec-out screencap -p > file.png` there; pull the file instead.
- Set `core.autocrlf=false` on any repo containing shell scripts, or a checkout
  turns them CRLF and bash dies on the `\r`.
