# Launcher card whitelist overlay

Adds cards to the stock Flyme launcher's card edit mode. It adds nothing to the
home screen by itself: the driver still picks cards with the launcher's own gesture.

| | |
|---|---|
| Package | `com.coolray.overlay.launcher.whitelist` |
| Target | `com.flyme.auto.launcher` (`/system/priv-app/GeelyAutoLauncher`, 1.0.20250226G(72)) |
| Replaces | `array/all_aicy_widget_whitelist` — the 9 stock entries, verbatim, plus 14 |
| Adds | Stock tyre-pressure card (F4); Drive Assist fuel, climate and trip cards (F1–F3), inert until `drivemem` ships them; the gear + drive mode card from [`drive-card/`](../../drive-card/README.md); the live RPM card from [`rpm-widget/`](../../rpm-widget/README.md); the eight instrument-panel cards from [`cockpit/`](../../cockpit/README.md#launcher-cards) |
| Signed | AOSP platform test key, `C8:A2:E9:BC:…:2A:B8`, the same as the car's system apps |
| Touches `/system` | No. The APK lives in `/data/app` |

Background: [STOCK-UX.md §2.1](../../docs/STOCK-UX.md), [PLAN.md](../../docs/PLAN.md) F1–F4.

## Unknowns before the first install

- The tyre widget declares **no size**: its provider XML has no `minWidth`/`minHeight`,
  and `dumpsys appwidget` shows `min=(0x0)`. Whether the edit panel accepts it, and
  at what size, is being worked out in `docs/LAUNCHER-WIDGETS.md` (W2).
- Whether the launcher re-reads the whitelist on overlay enable or only at start.
- Whether removing the overlay also drops a card already placed on the row.

## Build

Git Bash: `bash build.sh` (also what `../../car.sh install` runs). It aborts if
the APK is not signed with the car's platform key.

PowerShell, from this directory:

```powershell
$bt  = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0"
$aj  = "$env:LOCALAPPDATA\Android\Sdk\platforms\android-28\android.jar"
$key = "..\..\..\drive_assist\modehelper\platkey"
New-Item -ItemType Directory -Force build | Out-Null
& "$bt\aapt2.exe" compile --dir res -o build\res.zip
& "$bt\aapt2.exe" link -o build\unsigned.apk -I $aj --manifest AndroidManifest.xml `
    --min-sdk-version 28 --target-sdk-version 28 build\res.zip
& "$bt\zipalign.exe" -f 4 build\unsigned.apk build\aligned.apk
& "$bt\apksigner.bat" sign --key "$key\platform.pk8" --cert "$key\platform.x509.pem" `
    --v2-signing-enabled true --v3-signing-enabled true `
    --out build\launcher-whitelist.apk build\aligned.apk
```

`apksigner verify` reports only v3 for SDK 28. The v2 block is still present:
check it with `--min-sdk-version 24 --max-sdk-version 27`.

## Install — owner present, car parked

Two adb transports are usually live, so always pass `-s`.

**Measured 2026-09-25, first enable on the car:** enabling (and so, presumably,
disabling) the overlay makes Android relaunch the launcher's activities. The app
drawer (`AppListActivity`) cannot survive that. It restores a Cloud plugin fragment
(`com.geely.gc.cloudautoclient.plugins.CloudSpacePsdPluginImpl`) through the
launcher's own class loader, gets `ClassNotFoundException`, and the launcher
process dies twice before it settles. It restarts by itself, but the home screen
only comes back when **Home** is pressed. This is a stock bug. To avoid it,
leave the app drawer (`backdesktop` → home) before enabling.

```bash
adb -s AB1FRA00043787707 install build/launcher-whitelist.apk
adb -s AB1FRA00043787707 shell cmd overlay list com.flyme.auto.launcher     # expect [ ] com.coolray.overlay.launcher.whitelist
adb -s AB1FRA00043787707 shell cmd overlay enable com.coolray.overlay.launcher.whitelist
adb -s AB1FRA00043787707 shell cmd overlay list com.flyme.auto.launcher     # expect [x]
```

Then open the card row's edit mode on the screen and look for the tyre card.

If the card does not appear, the launcher probably cached the whitelist at start.
Restart it; Android relaunches it as home at once:

```bash
adb -s AB1FRA00043787707 shell am force-stop com.flyme.auto.launcher
```

## Rollback

Rollback works over adb and does not depend on the launcher being usable.

```bash
# instant, keeps the APK installed
adb -s AB1FRA00043787707 shell cmd overlay disable com.coolray.overlay.launcher.whitelist

# full removal
adb -s AB1FRA00043787707 uninstall com.coolray.overlay.launcher.whitelist
```

If a card placed through the overlay stays on the row after rollback, remove it
through edit mode first, or wait for W2's `filterValidCustomBoundWidgets` finding.
