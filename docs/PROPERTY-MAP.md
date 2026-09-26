# Measured property map

Every value here was read from a real Coolray. Nothing is inferred.

Read via `CarPropertyManager` unless noted. See
[TOOLING.md](TOOLING.md) for the probe commands.

---

## Confirmed working — reads

| Property | ID | Measured | Notes |
|---|---|---|---|
| Outside temperature | `0x2140A377` | `136` → **28.0 °C** | Formula `(raw - 80) / 2`. Matches the car's own dashboard |
| Outside temperature (AOSP) | `0x11600703` | `25.0` | A **different sensor** — reads ~3° lower. The dashboard agrees with `0x2140A377`, so prefer that one |
| Gear (current) | `0x11400401` | `4` = PARK | `CURRENT_GEAR`. **Use this one.** `NEUTRAL=1, REVERSE=2, PARK=4, DRIVE=8`; `0x10`…`0x200` = gear 1…6 engaged. What DriveMode (`com.bjornfree.drivemode`) and `drive-card/` read |
| Gear (selection) | `289408001` = `0x11400400` | `4` = PARK; **`0`** in Park on 2026-09-25 | `GEAR_SELECTION`. Not reliable: read `0` while `0x11400401` read `4` |
| Vehicle speed | `291504647` | `0.0` parked | Float, km/h |
| HVAC setpoint | `0x15600503` | `17.0` → `23.0` live | **Area 1.** Float °C |
| HVAC fan | `0x15400500` | `0` → `1` when switched on | Integer |
| HVAC A/C on | `0x21401023` | toggles `1.0` / `2.0` | Float |
| Drive mode | `0x22010100` | see below | **Read only** |
| Remaining range | `0x11400308` | `592` → `588` → `571` | Live, in **km**. Owner confirmed plausible |
| Average consumption | `0x2740a665` | area 1 = `8.8`, area 2 = `6.7` | Two trip computers. L/100km. Unverified against dashboard |
| Altitude | via GPS | `95 m` | From the location provider, not a car property |

## Confirmed dead

| Property | ID | Reads | Why |
|---|---|---|---|
| Battery SoC (Geely) | `0x2140A6ED` | `0` | No HV battery |
| `EV_BATTERY_LEVEL` | `0x11600309` | `150000.0` | Stub value, not a measurement |
| Regeneration level | `0x20020500` | `0` at all areas | ICE car, no regen |
| **Fuel level** | `0x11600307` | `15000.0` | **Identical to `INFO_FUEL_CAPACITY`** — echoes tank capacity, not a reading |
| Fuel capacity | `0x11600104` | `15000.0` | Same value as above, which is how the stub was caught |
| Charging state / current / voltage | various | `0` | No charge port |

### The fuel-level trap

`FUEL_LEVEL` looks plausible at first — a stable float that could be millilitres.
It is not a reading:

```
0x11600104 INFO_FUEL_CAPACITY = 15000.0
0x11600307 FUEL_LEVEL         = 15000.0     ← identical
0x11600309 EV_BATTERY_LEVEL   = 150000.0    ← same stub pattern, on a car with no battery
```

It also never moved across three hours including engine-running time, while
`RANGE_REMAINING` moved by 21 km in the same window.

**Conclusion: there is no tank-level reading on this vehicle.** Range and
average consumption are the only real fuel-related data.

## Drive mode values

Physical button cycle, captured twice with nothing else writing:

```
570491137  →  570491138  →  570491201  →  570491139  →  (back to 137)
```

| Value | Hex | Platform constant | Owner's cockpit |
|---|---|---|---|
| 570491136 | `0x22010100` | `DM_FUNC_DRIVE_MODE_SELECT` (the id itself) | — |
| 570491137 | `0x22010101` | `DRIVE_MODE_SELECTION_ECO` | Eco |
| 570491138 | `0x22010102` | `DRIVE_MODE_SELECTION_COMFORT` | Comfort |
| 570491139 | `0x22010103` | `DRIVE_MODE_SELECTION_DYNAMIC` | *(unconfirmed — likely Sport)* |
| 570491201 | `0x22010141` | `DRIVE_MODE_SELECTION_ADAPTIVE` | "Dynamic / Intelligent" |
| 255 | `0xFF` | `DRIVE_MODE_SELECTION_UNKNOWN` | — |

Note the cockpit labels do **not** match the platform constant names. OEMs
rename. For a user-facing product, use the cockpit's wording.

Writes are impossible — see [DRIVE-MODE.md](DRIVE-MODE.md).

## Declared property configs

From `CarPropertyConfig`, read reflectively (`access`: `1`=READ, `2`=WRITE,
`3`=READ_WRITE):

```
0x22010100 PROP_DRIVE   -> NOT DECLARED in getPropertyList()
0x20020500 PROP_REGEN   -> NOT DECLARED in getPropertyList()
0x15600503 HVAC_TEMP    -> DECLARED Float   access=3 areas=[49,68]
0x15400500 HVAC_FAN     -> DECLARED Integer access=3 areas=[117]
0x2140A377 AMBIENT_TEMP -> DECLARED Integer access=3 areas=[]
```

Two things worth internalising:

**Drive mode is not a VHAL property at all.** It is an adapt-layer function id.
That is precisely why `setIntProperty` silently does nothing — there is no VHAL
config behind it to write to.

**Declared areas are not always the usable areas.** HVAC temp declares `[49,68]`,
but both return `null` through `CarPropertyManager`, while the undeclared **area
1** reads correctly and live. The adapt layer translates between them. Do not
"correct" working code to match the declared config.

## Adapt-layer function status

Queried with `isFunctionSupported` (see [HARDWARE.md](HARDWARE.md)):

| Function | ID | Status | Legal values |
|---|---|---|---|
| HVAC fan | `0x15400500` | **`active`** | `[0, 0x10020001 … 0x10020008]` |
| HVAC temp | `0x15600503` | **`active`** | needs a zone |
| Drive mode select | `0x22010100` | `notavailable` | `null` |
| Drive mode save | `0x22051400` | `notavailable` | `null` |
| Drive mode on key | `0x22051500` | `notavailable` | `null` |
| Regen | `0x20020500` | `notavailable` | `null` |
| Fuel tank (Geely) | `540070144` | `notavailable` | `null` |
| Fuel DTE (Geely) | `541129216` | `notavailable` | `null` |
| Trip fuel consumption | `612374784` | `notavailable` | `null` |

The HVAC rows are the **control** that makes the rest meaningful: `active` is
reachable, so `notavailable` reflects the vehicle's real configuration rather
than a broken probe.

## OEM packages present

`com.flyme.auto` (+ `.hvac`, `.settings`, `.launcher`, `.music`, `.gallery`,
`.weather`, `.appstore`, …), `com.geely.controlcenter`, `com.geely.lifecontrol`,
`com.geely.map`, `com.geely.linkhmi`, `com.geely.gc.cloudautoclient`.

**`com.flyme.auto.energy` is absent** — it exists on the EV sibling and is where
upstream `drive_assist` derived its battery and charging ids. Its absence is a
quick way to confirm you are on a petrol unit.
