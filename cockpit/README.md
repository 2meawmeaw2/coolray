# cockpit/ — instrument panel app

`com.coolray.cockpit`, shown in the app list as **Cockpit** / **لوحة العدادات**.
A full-screen, read-only copy of the instrument cluster for the head unit: it fills
the 1920 × 896 area between the status bar and the dock. The same values also come
as eight cards for the stock launcher's card row ([Launcher cards](#launcher-cards)) and
as one larger widget for its top-right corner ([Top widget](#top-widget)).

| Area | Shows | Property |
|---|---|---|
| Left dial | Engine speed, 0–8000, red from 6000 | `0x2140a609` ÷ 4, only while `0x2140a610` = 0 |
| Centre | P R N D strip + current gear | `0x11400401` CURRENT_GEAR |
| | Drive mode | `0x22010100` (read only) |
| | Fuel bar, litres | `0x2140a569` REMAINING_OIL |
| | Coolant bar, °C | `0x21408017` |
| | Range, outside temp | `0x11400308`, `0x2140a377` |
| Right dial | Speed, 0–200 km/h | `0x11600207` PERF_VEHICLE_SPEED |
| Tiles | Trip A / B: distance, time, avg speed, avg fuel | `0x2740a679/67a/318/665`, areas 1 and 2 |
| | Odometer, next service, battery V, cabin temp | `0x11400204`, `0x2140a564/673`, `0x21408006`, `0x2140a379` |
| | Tyre pressures, kPa | `0x2140a456..459`, warnings `0x2140a464..467` |
| | Parking brake (EPB), seat belts, doors | `0x2140a606`, `0x2140a594/595`, `0x264020a9` + `0x21402013` |

The app polls only while it is on screen: fast values every 200 ms, the rest every
second. A value it cannot read shows as a dash, never as a stale or made-up number.
It contains no setters.

## Where the scales come from

`src/.../Signals.java` tags every decoder with its source:

- **adapt**: copied from the car's own `/system/framework/AdapterAPIImpl.jar`
  (`TripModule`, `NativeModule`). Covers odometer ×0.1 km, range (over 1999 = none),
  tyres ×1.373 kPa, trip distance ×0.1 km, trip average consumption ×0.1 L/100 km,
  trip average speed (255 = none).
- **map**: already measured, [docs/PROPERTY-MAP.md](../docs/PROPERTY-MAP.md).
  Covers speed, gear, drive mode and outside temperature, (raw − 80) ÷ 2.
- **guess**: plausible from live values, not yet checked against the cluster.

Two traps, both seen on the car on 2026-09-26:

- The adapt layer **intercepts** range, odometer, tyres and the trip ids and returns
  a finished `Float` (odometer `3230.3` km, tyre `274.6` kPa). The same ids read raw
  are `Integer`. The decoders scale only `Integer`s.
- This VHAL tags live vendor values with **status 3**, not 0. Treating anything but
  0 as unavailable blanked RPM, coolant and drive mode. Only 1 (unavailable) and
  2 (error) are dropped; the tailgate id `0x21402013` really is status 1.

### Confirmed on the road (2026-09-26)

| Value | Result |
|---|---|
| Engine speed ÷ 4 | 808–852 rpm at idle in D, ~990 at 12 km/h |
| Trip time = minutes | 8475 min over 3210 km = 22.7 km/h; the car's own trip average reads 21 |
| Doors | all four read 2 while driving: 2 = closed, 1 = open |
| Parking brake | `PARKING_BRAKE_ON` (`0x2140800c`) is **not** the EPB: it goes 1 at every stop. The app reads `ESC_EPB_STS` (`0x2140a606`) |

### To confirm at the car (parked)

| Value | Current guess | How to check |
|---|---|---|
| Coolant | 0.75 × raw − 48 °C (Bosch/Geely EMS scale); raw 171 → 80 °C | Warm engine should settle near 90 °C |
| Fuel | raw = litres (22 with 173 km range); bar full at 45 L | Compare the bar with the cluster's fuel gauge |
| Parking brake | `0x2140a606` 0 = released | Apply the EPB while parked |
| Battery | raw × 0.1 V; 139 → 13.9 V with the engine running | ~12.5 V engine off |
| Seat belts | 2 = fastened, 1 = unfastened (Geely 1 on / 2 off, as `IPKWARN_AIRBAG` 2) | Driver read 1 all drive; the car_service event log says 2. Unbuckle while parked |

`adb shell dumpsys activity activity com.coolray.cockpit` prints every raw value
next to its decoded value, while the app is on screen.

## Build, install, remove

```bash
./build.sh                                   # tests, then out/cockpit.apk
adb -s <car> install -r out/cockpit.apk
adb -s <car> shell am start -n com.coolray.cockpit/.CockpitActivity
adb -s <car> uninstall com.coolray.cockpit   # rollback: nothing else is touched
```

Uninstalling also takes its cards off the row; the launcher deletes their entries
by itself ([LAUNCHER-WIDGETS.md](../docs/LAUNCHER-WIDGETS.md) §0.2).

It is signed with the AOSP test platform key that the firmware itself uses
(`../drive_assist/modehelper/platkey`, override with `PLATKEY_DIR`). That grants the
`signature|privileged` read permissions `CAR_VENDOR_EXTENSION`, `CAR_MILEAGE` and
`CAR_TIRES`, which the vendor ids need. It is **not** `sharedUserId=system`: it
installs as an ordinary app (its own uid) and replaces nothing.

## Launcher cards

The same readings as eight cards for the stock Flyme launcher's card row, beside
the gear + drive mode card from [drive-card/](../drive-card/README.md). The row
draws every card at 432 × 144 px and has no wider card
([LAUNCHER-WIDGETS.md](../docs/LAUNCHER-WIDGETS.md) §4), so the panel is cut into
card-sized pieces and the driver picks which go on the row.

| Card | Shows | Warns |
|---|---|---|
| Speed and RPM (`SpeedCard`) | km/h with a 0–200 bar; rpm with a 0–8000 bar, red zone from 6000 | rpm red above 6000 |
| Fuel and range (`FuelCard`) | litres, bar to 45 L; range | amber below 15 % of the tank |
| Coolant and battery (`EngineCard`) | °C, bar 40–130; volts | amber above 112 °C |
| Trip A, Trip B (`TripACard`, `TripBCard`) | distance, time h:mm, average speed, average consumption | — |
| Tire pressure (`TireCard`) | four kPa beside a car seen from above | amber on the car's warning or below 210 kPa |
| Vehicle (`VehicleCard`) | odometer, next service km · days, outside, cabin | — |
| Status (`StatusCard`) | parking brake, doors, driver and passenger belt | amber: brake on, a door open, a belt unfastened |

Decoders and limits are the panel's own (`Signals`), so the "To confirm" list above
applies to the cards too. Gear and drive mode stay with drive-card.

- `CardService`, a foreground service, reads the car through the same
  `VehicleSource` while any card is placed and the screen is on. It pushes a card
  only when what it shows changes: Speed and RPM at most every 400 ms, the others
  at most once a second.
- A value it cannot read is a dash. Polling that stalls for 2 s, the screen going
  off, or a service restart puts every card back on dashes: no reading is kept.
- It stops 30 s after the last card leaves the row (Flyme re-binds every card at
  each day/night switch), and restarts at boot or after an update when a card is placed.
- Cards are RemoteViews with the stock Flyme type sizes and day/night colours and no
  background of their own (the launcher paints the card). English, French, Arabic;
  mirrored in Arabic, except numbers, bars and the car outline. Taps do nothing.

`adb shell dumpsys activity service com.coolray.cockpit/.CardService` lists the
placed cards and what each shows. Log tag `CockpitCards`.

## Top widget

The whole cockpit at a glance in one 432 × 240 panel, made for the launcher's
top-right slot, where the weather tile sits (`TopWidget`, `layout/top_widget.xml`):

- Left, a gauge: engine speed as a 240° arc round the road speed, blue up to 6000 rpm
  and red past it, with the rpm figure in the arc's opening.
- Right, what the panel's centre column shows: P R N D with the gear engaged lit
  (and the gear number while driving, "D4"), drive mode, outside temperature, fuel
  with range and a bar, coolant with battery voltage and a bar. Amber for low fuel
  and hot coolant, as on the cards.
- A tap opens the full-screen panel. Day and night, English, French, Arabic.

RemoteViews cannot draw an arc on Android 9, so the dial is a vector
(`top_dial.xml`, generated from the geometry) and the live arc is a ProgressBar drawing
a ring (`top_ring.xml`): no bitmaps cross to the launcher. `CardService` keeps it live
with the cards, at most every 400 ms.

**The slot on the car.** The launcher builds that slot itself
(`LauncherActivity`, `weather_container` in `activity_launcher.xml`): its own
AppWidgetHost, id 1000, the widget at top-right (end 52, top 72 px), sized to its
content, no background, padding 0. It binds exactly one component, hard-coded in the
code: `com.flyme.auto.weather/com.flyme.auto.weather.module.ipcservice.appwidget.OrdinaryAppWidgetProvider`.
A resource overlay cannot change code, so unlike the card row there is no whitelist
to extend. The top widget takes the slot the other way: `build.sh` also builds
`out/weather-slot.apk`, this app's code and resources under the package
`com.flyme.auto.weather`, with that provider class
(`weather-slot/`; `Cards.component()` routes the top widget to it). The owner decided
on 2026-09-26 that the weather tile can go. It is installed as an update of the stock
weather app, so it only installs if the car's weather app is signed with the
firmware's public platform key. **Not yet known on the car.** The installer tries,
and reports `INSTALL_FAILED_UPDATE_INCOMPATIBLE` if not. `adb uninstall
com.flyme.auto.weather` (or the installer's rollback) removes the update and brings
the stock weather app back. The two builds poll the car independently.

## Seeing the widgets on the laptop, no car

An emulator shaped like the head unit (1920 × 1080, density 160; AVD `coolray_ihu`
on this laptop) shows the real widgets moving. Start it from Android Studio's Device
Manager, or:

```bash
"$LOCALAPPDATA/Android/Sdk/emulator/emulator.exe" -avd coolray_ihu
```

Install the app, switch on the simulated drive, let the app bind widgets, open the
home screen stand-in:

```bash
adb -s emulator-5554 install -r out/cockpit.apk
adb -s emulator-5554 shell am broadcast -n com.coolray.cockpit/.DemoReceiver --ez on true
adb -s emulator-5554 shell appwidget grantbind --package com.coolray.cockpit --user 0
adb -s emulator-5554 shell am start -n com.coolray.cockpit/.LauncherStandInActivity
```

- `LauncherStandInActivity` stands in for the Flyme home screen. It hosts the real
  widgets through Android's widget framework, as the launcher does, where the
  launcher puts them: the top widget in the weather slot, the cards in the row
  (432 × 144 px on the launcher's card colour, scrolling sideways), over a drawn map,
  with the stock map tile as a placeholder. It re-binds everything at a day/night
  switch, as Flyme does. `adb -s emulator-5554 shell cmd uimode night yes` (or `no`)
  switches.
- The simulated drive (`Demo.java`) is a 100 s loop: parked, pull away through the
  gears to 110 km/h, cruise, brake to a stop, with the engine warming and the trips
  counting. Raw values go through the same decoders as the car's. Every screen says
  "simulated drive". It only switches on where `android.car` is missing, so it can
  never run on the car; `--ez on false` switches it off.
- The full-screen panel (`CockpitActivity`) runs on the simulated drive too.

`CardPreviewActivity` shows every widget at once, day and night side by side, from the
RemoteViews the launcher gets. Live values on the car, the simulated drive on an
emulator, or fixed samples, labelled as samples:

```bash
adb shell am start -n com.coolray.cockpit/.CardPreviewActivity --ez sample true
```

```bash
adb shell am start -n com.coolray.cockpit/.CardPreviewActivity --ez sample true --ez warnings true
```

The picker previews in `res/drawable-nodpi` and `res/drawable-night-nodpi` come
from that screen. After changing a widget, redraw them on the emulator, then rebuild:

```bash
adb shell am start -n com.coolray.cockpit/.CardPreviewActivity --ez sample true --ez save true
adb pull /sdcard/Android/data/com.coolray.cockpit/files/cards cards
cp cards/day/*.png res/drawable-nodpi/ && cp cards/night/*.png res/drawable-night-nodpi/
```

Checked on that emulator, 2026-09-26: every card and the top widget in English,
French and Arabic, day and night, with and without warnings; bound by the emulator's
own launcher and by `LauncherStandInActivity`, live on the simulated drive through
day/night switches; a tap on the top widget opened the panel. **Not yet run on the car.**

## Install on the car

The one file [`installer/out/CoolraySetup.cmd`](../installer/README.md) installs this
app, the weather-slot build, the gear card and the whitelist overlay, from any Windows
laptop, asking first; the car must be in **P**. For developers, `./car.sh install`
(repo root) does the same minus the weather slot. `build.sh` refuses to build if a
card is missing from the whitelist, because the launcher only offers listed cards.

Then, on the car in **P**: long-press any card on the home screen (~0.5 s), tap
the new tiles in the edit panel, Submit. `CoolraySetup.cmd status` lists the placed cards.

| # | Step | Pass |
|---|---|---|
| 0 | Home screen after the installer | The top widget at top right, where the weather tile was; tapping it opens the panel |
| 1 | Edit panel, in P | Eight new tiles, previews in the current theme |
| 2 | Add Speed and RPM, engine idling in P | ~800 rpm, 0 km/h; the dump matches the full-screen panel |
| 3 | Drive | Speed and rpm follow within about half a second |
| 4 | Day/night switch | Cards come back within ~1 s in the right colours, no blank card |
| 5 | Screen off and on; car off and on | Values again without opening anything |
| 6 | Arabic, French | Card order mirrors, numbers and the car outline do not; nothing cut off |
