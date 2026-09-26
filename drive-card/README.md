# Gear + drive mode card

A card for the stock Flyme launcher's card row (the row with "Application
Suggestion"). It shows the current gear and the drive mode, live.

| | |
|---|---|
| Package | `com.coolray.drivecard`, no activity: the card is the whole UI |
| Card component | `com.coolray.drivecard/com.coolray.drivecard.DriveCardWidget`, listed in [`overlays/launcher-whitelist`](../overlays/launcher-whitelist/README.md) |
| Size | 432 × 144 px, the size the Flyme row draws every card at ([LAUNCHER-WIDGETS.md](../docs/LAUNCHER-WIDGETS.md) §4) |
| Look | Stock card tokens, day and night, same styles as the Drive Assist cards |
| Languages | English, French, Arabic (RTL) |
| Signed | Laptop debug key. An ordinary app, not system |
| Touches `/system` | No |

## Where the values come from

Read the same way as the **DriveMode** app (`com.bjornfree.drivemode` 1.2.0,
which reads both correctly on this car): `android.car` `CarPropertyManager`,
`getIntProperty(prop, 0)` plus change callbacks. Checked from its bytecode on
2026-09-25.

| Shown | Property | Values |
|---|---|---|
| Gear | `0x11400401` `CURRENT_GEAR` | `4` P, `2` R, `1` N, `8` D; while driving, the gear engaged: `0x10`…`0x200` → 1…6 (`0x400` → 7 added, AOSP `GEAR_7`) |
| Drive mode | `0x22010100` `DM_FUNC_DRIVE_MODE_SELECT` | `0x22010101` Eco, `…102` Comfort, `…103` Sport, `…141` Adaptive (DriveMode's labels) |

**Not** `0x11400400` `GEAR_SELECTION` (listed in [PROPERTY-MAP.md](../docs/PROPERTY-MAP.md)):
on 2026-09-25 it read `0` in Park, while `0x11400401` read `4`.

`DriveCardService` is a foreground service. It re-reads both values every 2 s,
in case the car sends no change event for the drive-mode id (it is an adapt-layer
id, not a declared VHAL property), and pushes to the card only when a value
changes. It stops itself 30 s after the last card leaves the row, and starts again
when the launcher binds a card or the unit boots with a card placed.
Tag `DriveCard` in logcat.

## Build (Git Bash, from this directory)

```bash
bash build.sh               # -> out/drive-card.apk
java tools/RenderPreview.java   # only after changing layout/colours: redraws the edit-panel previews
```

Needs a JDK (17 works), the Android SDK with `platforms/android-28`, and
`~/.android/debug.keystore`.

## Install — owner present, car parked

**Easiest:** `./car.sh install` from the repo root. It builds, checks the car,
installs this app and the whitelist overlay, and restarts the launcher in a way
that avoids the app-drawer crash below. The manual steps follow.

The whitelist overlay must be installed too, or the card never appears in the
edit panel. Use the car's current wireless address (it changes with the network).

```bash
adb -s 10.195.160.88:5555 install out/drive-card.apk
```

```bash
adb -s 10.195.160.88:5555 install ../overlays/launcher-whitelist/build/launcher-whitelist.apk
```

```bash
adb -s 10.195.160.88:5555 shell cmd overlay enable com.coolray.overlay.launcher.whitelist
```

First read, before any card is placed (it also wakes the freshly installed app):

```bash
adb -s 10.195.160.88:5555 shell am broadcast -a android.appwidget.action.APPWIDGET_UPDATE -n com.coolray.drivecard/.DriveCardWidget --eia appWidgetIds 0
```

(`AppWidgetProvider` ignores an update that carries no ids, hence the dummy `0`.)

```bash
adb -s 10.195.160.88:5555 logcat -d -s DriveCard
```

Expect `gear=0x4 mode=0x2201…` within a couple of seconds. With no card placed
the service stops itself 30 s later; that is intended.

Then, on the screen, in **P**: long-press the Application Suggestion card
(~0.5 s) → edit panel → tap the **Gear / Drive mode** tile → Submit. If the tile is
missing, the launcher cached the whitelist at start; restart it (Android brings
it straight back as home):

```bash
adb -s 10.195.160.88:5555 shell am force-stop com.flyme.auto.launcher
```

## Test

First install, 2026-09-25 17:33, owner in the car: card added through edit mode
right after the whitelist overlay went on, no launcher force-stop needed. Rows
1–3 passed: the log followed P → N → D → N → R → N → D and Comfort →
Adaptive → Sport, and the card matched DriveMode's own panel (Sport). Enabling
the overlay crashed the launcher's app drawer once (stock bug, see
[the overlay README](../overlays/launcher-whitelist/README.md#install--owner-present-car-parked)).
Updating the app in place (`car.sh install`, 17:40) kept the card on the row.

| # | Step | Pass |
|---|---|---|
| 1 | Card placed, car in P | Gear **P**, drive mode matches the cluster |
| 2 | Press the drive-mode button through every mode | Card follows within ~2 s, same label as DriveMode |
| 3 | Foot on brake, R, N, D | Card follows |
| 4 | Drive a little | Gear shows the gear engaged (1…6), as DriveMode does |
| 5 | Day/night switch | Card comes back with the right colours, no blank card |
| 6 | Turn the car off and on | Card shows values again without opening anything |

## Rollback

```bash
adb -s 10.195.160.88:5555 uninstall com.coolray.drivecard
```

The launcher drops the card and deletes its row entry by itself
([LAUNCHER-WIDGETS.md](../docs/LAUNCHER-WIDGETS.md) §0.2). The whitelist overlay
has its own rollback in its README.
