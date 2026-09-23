# Drive mode — full investigation record

**Status: CLOSED. Drive mode is READ-ONLY on this vehicle.**
Reads are perfect and live. Writes are impossible through every path available to
a third-party app. This document records what was tried, what the evidence was,
and what remains untried, so nobody repeats the work.

Investigation date: 2026-09-23. Car parked throughout; the write tests were run
both engine-off and engine-running.

---

## 1. The vehicle

| | |
|---|---|
| Head unit | **IHU624G** (ECARX `ecarxp`, MediaTek), Android 9 / API 28 |
| Build | `GEELY/full_IHU624G/IHU624G:9/PQ2A.190405.003/412:user/test-keys` |
| Display | 1920x1080 @ density 160 |
| Drivetrain | **Petrol** (`FUEL_LEVEL`, `AVERAGE_FUEL_CONSUMPTION` present; no HV battery) |

Upstream `drive_assist` targets the **Geely EX2 / Geometry E** with an **IHU629G**
— a sibling head unit on the same ECARX platform, but an **EV**. Most platform
plumbing is identical; the vehicle capabilities are not.

---

## 2. The four drive modes

This car has **four** modes, not three. The physical button cycles:

```
570491137  ->  570491138  ->  570491201  ->  570491139  ->  (back to 137)
0x22010101     0x22010102     0x22010141     0x22010103
```

Captured cleanly twice, with ModeHelper's enforcement loop disabled so nothing
was fighting the reads.

### Official ECARX constants vs upstream vs the cockpit

Extracted from `/system/framework/AdapterAPI.jar`:

| Value | Hex | Official ECARX constant | Upstream `Modes.java` | Owner's cockpit |
|---|---|---|---|---|
| 570491136 | 0x22010100 | `DM_FUNC_DRIVE_MODE_SELECT` (the function id) | `PROP_DRIVE` | — |
| 570491137 | 0x22010101 | `DRIVE_MODE_SELECTION_ECO` | `DRIVE_ECO` | Eco |
| 570491138 | 0x22010102 | `DRIVE_MODE_SELECTION_COMFORT` | `DRIVE_COMFORT` | Comfort |
| 570491139 | 0x22010103 | `DRIVE_MODE_SELECTION_DYNAMIC` | `DRIVE_SPORT` ← **mislabelled** | *(unconfirmed — likely Sport)* |
| 570491201 | 0x22010141 | `DRIVE_MODE_SELECTION_ADAPTIVE` | *(absent)* | "Dynamic / Intelligent" |
| 255 | 0xFF | `DRIVE_MODE_SELECTION_UNKNOWN` | — | — |
| 570491157 | 0x22010115 | `DRIVE_MODE_SPORT_PLUS` | — | — |

**There is no `DRIVE_MODE_SELECTION_SPORT` in the API.** Upstream's
`DRIVE_SPORT = 570491139` is officially DYNAMIC. OEM cockpit labels differ from
platform constant names, which is normal — the fork's UI uses the **owner's
cockpit labels** because that is the screen they read.

Related function ids (all also unavailable, see §4):
`DM_FUNC_DRIVE_MODE_SAVE = 0x22051400`, `DM_FUNC_DRIVE_MODE_ON_KEY = 0x22051500`.

---

## 3. What DOES work

Reading drive mode is completely reliable, by either path:

```bash
# via CarPropertyManager (ModeHelper ProbeReceiver, read-only)
adb shell "am broadcast -a com.geely.modehelper.READPROP \
  -n com.geely.modehelper/.ProbeReceiver --es ids '0x22010100' --ei area 0"
adb logcat -d -s ModeHelper:*      # -> probe 0x22010100 area=0 int=570491138
```

Reads work at areas 0, 1, 2 and 16777216 — all return the same value. Changes
made with the physical button appear within the 4s poll.

---

## 4. Everything tried for WRITES — all failed

### 4.1 `CarPropertyManager.setIntProperty` — silent no-op

Upstream's path (`CarMode.writeDrive` → all of areas `{0, 1, 16777216}`):

```java
void writeDrive(int v) {
    for (int a : DRIVE_AREAS) { try { cpm.setIntProperty(PROP_DRIVE, a, v); } catch (Throwable ignored) {} }
}
```

Tested end-to-end through the real production path:

```
pref drive=570491201
ModeHelper logged: "modo: drive 570491137 -> 570491201"
property still reads:  570491137
```

**Neither throws nor takes effect.** `setIntProperty` returns `void`, so there is
nothing to check — which is exactly why upstream never noticed. The repo's own
`CarAccess` header warns about this:

> A WRITE THAT DOES NOT THROW HAS NOT NECESSARILY DONE ANYTHING.

Also tried via `drivemem`'s own `CarActor.cast("drive_mode", v)` (normal UID,
holds `CAR_POWERTRAIN`): same silent failure.

### 4.2 Why 4.1 fails — the property is not declared

Dumped the declared `CarPropertyConfig` (read-only, reflective, via a
`describeProp()` added to `ProbeReceiver`, `--ez config true`):

```
0x22010100 PROP_DRIVE   -> NOT DECLARED in getPropertyList()
0x20020500 PROP_REGEN   -> NOT DECLARED in getPropertyList()
0x15600503 HVAC_TEMP    -> DECLARED Float   access=3 changeMode=1 areas=[49,68]
0x15400500 HVAC_FAN     -> DECLARED Integer access=3 changeMode=1 areas=[117]
0x2140A377 AMBIENT_TEMP -> DECLARED Integer access=3 changeMode=1 areas=[]
```

**`PROP_DRIVE` is not a VHAL property at all** — it is a Geely adapt-layer
function id. The adapt layer resolves *reads*, but there is no VHAL config
behind it, so `setIntProperty` has nothing to write to. The contrast with HVAC
(declared `access=3`, READ_WRITE) is what proves the point.

### 4.3 The adapt layer's own setter — function reports `notavailable`

Decompiled `/system/framework/AdapterAPI.jar` (dexdump, 1372 classes). The real
API is **not** `CarPropertyManager`:

```java
ICar car        = Car.create(ctx);            // com.ecarx.xui.adaptapi.car.Car
ICarFunction fn = car.getICarFunction();      // com.ecarx.xui.adaptapi.car.base.ICarFunction
boolean ok      = fn.setFunctionValue(fid, value);        // (II)Z
boolean ok      = fn.setFunctionValue(fid, zone, value);  // (III)Z
```

`setFunctionValue` **returns boolean** — real feedback, unlike `setIntProperty`.
Read-only companions: `getFunctionValue`, `getSupportedFunctionValue` (legal
values), `getSupportedFunctionZones`, `isFunctionSupported`.

Probed read-only (`--ez fn true`), **engine running**:

```
0x22010100 DM_FUNC_DRIVE_MODE_SELECT  -> supported=notavailable  value=570491138  legalValues=null
0x22051400 DM_FUNC_DRIVE_MODE_SAVE    -> supported=notavailable  value=255
0x22051500 DM_FUNC_DRIVE_MODE_ON_KEY  -> supported=notavailable  value=255
0x20020500 (regen)                    -> supported=notavailable  value=-2147483648
```

`FunctionStatus` is an enum of `active | notactive | notavailable | error`, so
`notavailable` is a state, not an error.

**`setFunctionValue` was never called.** There was no point: the function
reports unavailable and `getSupportedFunctionValue` returns `null`, i.e. there is
no legal value to send. Attempting a write into a function the layer says is
unavailable, on a real vehicle, would be guessing.

### 4.4 Engine state is NOT the gate — the decisive test

Initial hypothesis: the cockpit shows modes as "Unavailable" with the engine off,
so maybe the function only wakes with the engine running.

**Tested with the engine running, parked: 49 consecutive samples over 2m37s
(20:50:36 → 20:53:13). Every single one `notavailable`.** No transient flip.

### 4.5 The control that makes all of the above trustworthy

The probe itself was validated against a function that demonstrably works:

```
0x15400500 HVAC fan -> supported=ACTIVE
   legalValues=[0, 268566785, 268566786, ... 268566792]    # off + 8 speeds
```

So `active` **is** reachable through this API and the probe reports it correctly.
Drive mode is genuinely gated off for this vehicle's configuration — the function
exists in `AdapterAPI.jar` because that is a shared Geely platform library, not
because this car implements it.

---

## 5. Gotchas discovered along the way

Each of these cost real time; none are obvious.

1. **`dumpsys car_service` does not list adapt-layer function ids.** Concluding a
   property is "absent" from that dump is wrong. `PROP_DRIVE` is missing from it
   yet reads fine. Probe through the adapt layer instead.
2. **Function VALUES live in their own namespace.** HVAC fan is id `0x15400500`
   but its legal values are `0x10020001..0x10020008`. An id and its values look
   unrelated; do not infer one from the other.
3. **`SET_MODE` is a dynamically-registered receiver** inside `ModeHelperService`,
   not a manifest one. `am broadcast -n com.geely.modehelper/.ModeHelperService`
   silently does nothing. Omit `-n` entirely.
4. **A single sample cannot map a mode.** `570491201` was initially misread as an
   "engine off / unavailable" sentinel because it happened to be the selected
   mode during the first capture. It is a real mode.
5. **The declared HVAC areas are not the usable ones.** Config says `[49,68]` for
   temp, but those return `null` while upstream's area `1` reads fine and live.
   The adapt layer translates. Do **not** "fix" upstream's HVAC areas to match
   the declared config.

---

## 6. Bugs found in upstream while investigating (all fixed in this fork)

| Bug | Effect | Fix |
|---|---|---|
| `enforceModeParked()` had no `contains()` guard (its sibling `enforceAeb()` does) | Asserted `DRIVE_ECO` every 4s on a fresh install, overriding the driver's own physical button | Only enforce a preference explicitly set |
| No give-up on writes that never land | `regen 0 -> 537003266` rewritten every tick forever on a car with no regen | Give up after 3 attempts, drive and regen both |
| `Updater.DEFAULT_URL` → upstream GitHub `latest`, auto-check with no enable gate | Offered to replace the fork with the EX2 build **and restore deleted write-test receivers**; setting `update_url` empty does not help (falls back to `DEFAULT_URL`) | Gated behind `ota_auto_check`, default false |
| `AdbControl` writes `Settings.Global.ADB_ENABLED` — the **master** switch, not network-only as the docs claim | ModeHelper's boot path arms a 5-minute auto-off; a routine reinstall killed **USB** adb mid-session | `scheduleAutoOff()` gated behind `adb_auto_off`, default false, and cancels any pending alarm |
| `pickDrive()` set `liveDrive = v` optimistically ("trusted as sent, not waited on") | The border, which means "what the car reports", jumped to the request then snapped back — read as a UI glitch rather than the car refusing | Border shows only reality; a pick goes pending and either confirms or says "Car did not accept X — still Y" |

---

## 7. What the fork's UI does now

- Drive-mode row shows **one** fact: the mode the car reports, as an animated
  fill (220ms cross-fade). No border — `selDrive` is still saved and still sent
  to ModeHelper, it just has nothing honest to display.
- Four cards: Eco / Comfort / Dynamic / Sport, ordered to match the physical
  button's cycle.
- Regeneration keeps upstream's fill/border order on purpose: `liveRegen` reads a
  constant 0 here, matching no card, so swapping it would blank all three.
- `Modes.regenName(0)` returns an em dash rather than `?(0)`.

---

## 8. What is left untried

Only one avenue remains, and it is not promising:

- **Decompile the OEM's own drive-mode UI** (the app that owns the cockpit's mode
  screen) and see what it calls. If it uses a privileged service or a signature-
  protected binder rather than `ICarFunction`, it is out of reach for a
  third-party app regardless.

Not worth attempting unless drive-mode control matters enough to justify it.

---

## 9. How to re-run any of this

ModeHelper's `ProbeReceiver` is **read-only** in all three modes.

```bash
# current value
adb shell "am broadcast -a com.geely.modehelper.READPROP \
  -n com.geely.modehelper/.ProbeReceiver --es ids '0x22010100' --ei area 0"

# declared VHAL config (access flags, areas)
adb shell "am broadcast -a com.geely.modehelper.READPROP \
  -n com.geely.modehelper/.ProbeReceiver --es ids '0x22010100' --ez config true"

# adapt-layer function status + legal values
adb shell "am broadcast -a com.geely.modehelper.READPROP \
  -n com.geely.modehelper/.ProbeReceiver --es ids '0x22010100' --ez fn true"

# control — this one SHOULD come back active, proving the probe works
adb shell "am broadcast -a com.geely.modehelper.READPROP \
  -n com.geely.modehelper/.ProbeReceiver --es ids '0x15400500' --ez fn true"

adb logcat -d -s ModeHelper:*
```

Re-extracting the constants:

```bash
adb pull /system/framework/AdapterAPI.jar
unzip -o AdapterAPI.jar -d api_x
"$ANDROID_SDK/build-tools/34.0.0/dexdump.exe" -f api_x/classes.dex > dump.txt
grep -A3 "name          : '.*DRIVE_MODE.*'" dump.txt
```

**Build reminder:** JDK 17 is mandatory — `d8` in build-tools 34 rejects JDK 21
output ("Unsupported class file major version 65").
