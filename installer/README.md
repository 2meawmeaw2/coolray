# installer/ — the one file that sets up a car

`out/CoolraySetup.cmd` is the whole product for a car, in one file. Hand it to
whoever installs. On any Windows 10/11 laptop they double-click it, with the car on
USB, ignition on, in **P**. It needs no Android SDK, JDK, Git Bash or signing keys.
The installer's guide is [USER.md](../USER.md).

| Inside | Package | What it is |
|---|---|---|
| `drive-card.apk` | `com.coolray.drivecard` | Gear and drive mode card ([drive-card/](../drive-card/README.md)) |
| `cockpit.apk` | `com.coolray.cockpit` | Full-screen panel and its 8 cards ([cockpit/](../cockpit/README.md)) |
| `weather-slot.apk` | `com.flyme.auto.weather` | The cockpit's top widget, in place of the stock weather tile ([cockpit/ "Top widget"](../cockpit/README.md#top-widget)) |
| `launcher-whitelist.apk` | `com.coolray.overlay.launcher.whitelist` | Makes the launcher offer the cards ([overlays/launcher-whitelist/](../overlays/launcher-whitelist/README.md)) |
| `voice.apk` | `com.baidu.iov.sal` | The steering-wheel voice assistant in Darija, French and English, wake word "Geely" ([voice/](../voice/README.md)) |
| `voice-models/…` | (files) | Its speech models, about 520 MB: Omnilingual fine-tuned on the owner's Darija, Silero VAD, the "Geely" keyword spotter, Vosk English and French |

Nothing touches `/system`. `CoolraySetup.cmd rollback` removes all five, brings the stock
weather tile back, and brings back the voice app the car had before.

## Build a release

Git Bash, on the development laptop (Android SDK, JDK 17, `~/.android/debug.keystore`,
and `../drive_assist/modehelper/platkey`):

```bash
bash installer/build.sh
```

It checks that the installer parses in Windows PowerShell 5.1, rebuilds the five
apps from this repo, and writes `installer/out/CoolraySetup.cmd` (about 700 MB, nearly
all of it the speech models from `voice/models/`, which must be there: voice/README.md).
`OMNI_MODEL=<folder>` picks the Darija model; the default is `omni2-dz-onnx`, the one
fine-tuned on the owner's voice (voice/train/README.md). The
version is date + commit, e.g. `2026.09.26-2308-d0e2997`. It ends in `+local` when the
apps' sources had uncommitted changes. Commit first for a release someone else can
rebuild. Every run logs its version.

## What it does

`CoolraySetup.cmd` is a batch header that runs `CoolraySetup.ps1` (appended right
after it) in Windows PowerShell. After the script come the apps: each is a line
`#FILE name package versionCode sha256` followed by its base64; model files have `-`
for a package. The script unpacks them to `%TEMP%` and checks every sha256 before
touching the car. The file is read as a stream (the header reads only the script, a
small compiled C# helper decodes the rest), so its size costs seconds, not memory.

1. **adb.** It uses `adb` from `PATH`, the Android SDK, or its own cache
   (`%LOCALAPPDATA%\CoolraySetup\platform-tools`). If there is none, it offers to
   download Google's platform-tools once from `dl.google.com`. adb is not bundled:
   Google's Android SDK license restricts redistributing it.
2. **Car.** Waits for exactly one unit, and explains an unanswered *Allow USB debugging*
   prompt. It checks model `IHU624G` (asks if different), Android 9 (stops if not),
   and the launcher version.
3. **Plan.** For each app: install, update (a higher versionCode), up to date, or
   skipped. The whitelist overlay is compared by sha256 with the installed one. It
   is skipped on a launcher other than `1.0.20250226G(72)`: the overlay repeats that
   version's stock card list, and a wrong list would hide stock cards. Then it asks
   once.
4. **Install.** The gear card first, which also tells it the gear, then the cockpit.
   Then, only in **P**, the two launcher-facing parts, with the home screen stopped
   before and restarted after: the stock drawer's crash (see the overlay's README) is
   avoided, and a crash is detected and restarted.
   - Weather slot: installed as an update of the stock weather app. That works only
     if the car's weather app is signed with the firmware's public platform key. If
     not (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`), it says so and carries on without it.
   - Voice assistant, any gear: checks free space on `/sdcard`. If the car has the
     Russian assistant in the same package as a normal app, it copies that APK to
     `/sdcard/CoolraySetup/backup/` on the car first and checks the copy's sha256
     (a `/system` copy needs none: removing ours brings it back). It installs `voice.apk`,
     then copies each model folder into the app's own files
     (`/sdcard/Android/data/com.baidu.iov.sal/files/models/{omni,kws,en,fr}`). Each folder
     gets a `.coolray-files` list of its files' sha256; a folder whose list already
     matches is not copied again. It opens the app's screen at the end.
5. **Check.** Versions, the gear card's reading, whether the launcher bound the top
   widget, and which cards are on the row. It ends with the hand steps: cards can
   only be placed from the car's screen.

A log of every run goes next to the file, in `CoolraySetup-logs\`, or to
`%LOCALAPPDATA%\CoolraySetup\logs` if that folder is read-only. It has no VIN or
location. It does have the adb transport name, which is the unit's serial for USB.

| Command | |
|---|---|
| `CoolraySetup.cmd` | install or update, asks first |
| `CoolraySetup.cmd status` | report, changes nothing |
| `CoolraySetup.cmd rollback` | remove everything, asks first |
| `-n` | dry run: every check, changes printed instead of made |
| `-y` | answer yes |

## Test without the car

`COOLRAY_TEST_DEVICE=1` accepts any device and skips the car checks; `COOLRAY_NO_PAUSE=1`
skips the final pause. With the emulator from
[cockpit/README.md](../cockpit/README.md#seeing-the-widgets-on-the-laptop-no-car)
running:

```powershell
$env:COOLRAY_TEST_DEVICE = '1'; $env:COOLRAY_NO_PAUSE = '1'
cmd /c "installer\out\CoolraySetup.cmd -y"
```

Checked on 2026-09-26: dry run, install, a second run ("Nothing to change"),
status and rollback on the `coolray_ihu` emulator. The home screen stand-in bound
`com.flyme.auto.weather/…OrdinaryAppWidgetProvider` in the top slot, as Flyme does,
and it showed the top widget live. **Not yet run on the car.** On the first car, run
it with `-n` first. Then check the weather-slot result, the P check and the launcher
restarts before handing it out.

The voice part (2026-09-27) is checked less: the script parses in PowerShell 5.1, the
unpacking was run on a test payload (files come out with the right sha256, a damaged
file is refused), and the full 700 MB file was unpacked on the laptop. The voice app
is arm64 only, so the x86 emulator cannot install it: its install, backup, model
copy and rollback have **not run on any device yet**. On the car, check them with `-n`,
then for real, then `status` and `rollback`.

## Keys, for the business

- `drive-card.apk` is signed with **this laptop's debug key** (`~/.android/debug.keystore`).
  An update must carry the same key. Keep a backup of that file. Without it, cars
  that already have the gear card would need it removed and re-added by hand.
- The other four are signed with the public AOSP platform key that the firmware itself
  trusts (`../drive_assist/modehelper/platkey`). `voice.apk` also runs as the system
  user (`sharedUserId android.uid.system`, like the Russian app it replaces). Anyone can sign with that key.
  That is why they install with system-level permissions, and also why the file
  should only be taken from you.
