# Coolray live RPM card

`com.coolray.rpm` provides a 432 × 144 Android AppWidget for the stock Flyme
launcher card row, alongside the gear / drive-mode card. The Chinese map tile
is unchanged. The standalone RPM preview remains available over adb.

## Telemetry

Read-only `android.car.CarPropertyManager`, using the same connection API as
`drive-card`. On this IHU624G:

| Property | Meaning | Measured |
|---|---|---|
| `0x2140a609` | EMS engine speed, integer quarter-RPM | 2842 → 711 RPM at idle |
| `0x2140a610` | EMS engine-speed validity | 0 with live readings |
| `0x11600305` | Standard Android `ENGINE_RPM` | Always 0 during the engine-running test; not used |

The owner independently reported approximately 0.7 × 1000 RPM on the instrument
cluster while the EMS property was about 2840. The reader divides the raw signal
by four, polls every 250 ms, and rejects negative values, raw values above 32000,
missing values and nonzero validity. Invalidity transitions have not been induced
on the vehicle. The scale is a display range of 0–8000 RPM, not a claimed redline.

A foreground service updates the widget only when its reading changes. It
reconnects after read failures, clears the display on errors or after two seconds
without a poll result, pauses sampling with the screen off, resumes on screen-on,
and stops 30 seconds after the last widget is removed. That grace period supports
Flyme's day/night widget rebinding. Boot and package updates restore the service
when a widget is placed. No cached reading is carried across process restarts.
The watchdog detects interrupted polling; it cannot independently detect a stuck
upstream ECU value that is still reported as valid.

The card has English, French and Arabic resources, RTL layout, and day/night
colors. The launcher supplies its background. Widget taps have no action.

## Build and install

From the repository root in PowerShell, with JDK 17, Android API 28 and build-tools
34.0.0 installed:

```powershell
.\rpm-widget\build.ps1
```

The script generates picker previews, runs the conversion/invalid-input checks,
compiles the APK and verifies its debug-key signature. Firmware stubs are only
used at compile time and are not packaged. Output: `rpm-widget/build/coolray-rpm.apk`.

Build the existing launcher whitelist overlay, which now includes
`com.coolray.rpm/com.coolray.rpm.RpmWidget`:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
& 'C:\Program Files\Git\bin\bash.exe' overlays/launcher-whitelist/build.sh
```

With the car parked in **P**, use the currently connected adb transport (specify
`adb -s ...` when more than one is connected):

```powershell
adb install -r rpm-widget\build\coolray-rpm.apk
adb shell input keyevent KEYCODE_HOME
adb install -r overlays\launcher-whitelist\build\launcher-whitelist.apk
adb shell cmd overlay enable --user 0 com.coolray.overlay.launcher.whitelist
adb shell input keyevent KEYCODE_HOME
```

The stock launcher may restart while its overlay changes. Its known Cloud plugin
restore crash is documented in `overlays/launcher-whitelist/README.md`; press Home
again after it settles. No launcher APK or `/system` files are modified.

Long-press a card, tap **Engine speed / Engine RPM** in the picker and submit. It
appends to the row; with the existing gear card last, the two become neighbors.
In Arabic the visual order is reversed. The launcher only permits editing in P.

## Inspect and remove

```powershell
adb shell dumpsys activity service com.coolray.rpm/.RpmWidgetService
adb shell logcat -d -s CoolrayRPM:I '*:S'
adb shell am start -n com.coolray.rpm/.PreviewActivity
```

The service dump reports `placed`, `reading`, `rpm`, and `sampleAgeMs`.

Remove the RPM card through the launcher's card editor, or uninstall only its app:

```powershell
adb uninstall com.coolray.rpm
```

The now-unused whitelist entry is harmless. Keep the whitelist overlay installed:
it is also used by the gear and tyre-pressure cards.
