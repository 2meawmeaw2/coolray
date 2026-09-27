# Geely Coolray (IHU624G) — head unit reference

Field notes from hands-on reverse engineering of a **Geely Coolray** head unit,
written so anyone — human or AI assistant — can pick up the work with no prior
context.

Everything here was **measured on a real vehicle**, not inferred from
documentation. Where something is unverified, it says so.

> **No vehicle-identifying data is recorded here.** No VIN, no device serial, no
> location, no network names. Keep it that way — these documents are meant to be
> shareable.

---

## Start here

| Document | What it answers |
|---|---|
| [docs/HARDWARE.md](docs/HARDWARE.md) | What the unit is, and why third-party apps can get system privileges on it |
| [docs/PROPERTY-MAP.md](docs/PROPERTY-MAP.md) | Every vehicle property tested — what reads, what writes, what is dead |
| [docs/DRIVE-MODE.md](docs/DRIVE-MODE.md) | The complete drive-mode investigation. Closed: read-only |
| [docs/TOOLING.md](docs/TOOLING.md) | Build setup, probe commands, and the Windows traps |
| [docs/UPSTREAM-BUGS.md](docs/UPSTREAM-BUGS.md) | Real bugs found in `drive_assist` upstream, with fixes |
| [docs/STOCK-UX.md](docs/STOCK-UX.md) | Keeping the stock launcher: where Drive Assist features fit into it, and what can be translated |
| [fonts/README.md](fonts/README.md) | Making IBM Plex Sans Arabic the system Arabic font |

**Setting up a car:** see [USER.md](USER.md): one file, `CoolraySetup.cmd`, runs on
any Windows laptop and puts everything on the car: the cockpit top widget, the cards,
the Cockpit app ([installer/](installer/README.md) builds it). The developer tool
behind the older `setup-car.cmd` is `./car.sh` (Git Bash). `./car.sh status`
reports on the connected car; `./car.sh install` puts the gear + drive mode card
([drive-card/](drive-card/README.md)), the instrument panel app with its eight
launcher cards ([cockpit/](cockpit/README.md)) and the launcher card whitelist on it,
checking first and asking before any change; `./car.sh rollback` removes them.
`./car.sh help` lists everything.

---

## The unit in one paragraph

An **IHU624G** running **Android 9 (API 28)** on ECARX's `ecarxp` platform. It is
a close sibling of the **IHU629G** found in the Geely EX2 / Geometry E, sharing
the same screen geometry, the same Android base, and the same ECARX adaptation
layer — but fitted to a **petrol** car rather than an EV. That distinction is the
single most important fact in this repository: platform-level code ports almost
unchanged, while anything touching the drivetrain does not.

---

## What we established

### Sideloading works, with full system privileges

The firmware is built with **public AOSP test keys** and ships with
`ro.control_privapp_permissions` empty. Consequences:

- An APK signed with the public AOSP platform key is accepted as
  `android.uid.system` (UID 1000)
- `signature|privileged` car permissions (`CAR_POWERTRAIN`, `CAR_ENERGY`) are
  granted to ordinary debug-signed APKs
- No root required, no `/system` modification required

Verified in practice, not just on paper: a companion app was installed and
confirmed running at `userId=1000`.

**This is also the security story.** Any app installed on this unit can reach
GPS, cameras, the local network and vehicle telemetry. The only real defence is
what the owner chooses to install.

### Reading vehicle data works well

Climate setpoint and fan, outside temperature, gear, speed, GPS altitude, drive
mode and remaining range all read reliably and live.

### Writing is mostly closed

Climate writes work. **Drive mode does not, and cannot** — see
[docs/DRIVE-MODE.md](docs/DRIVE-MODE.md). The adapt layer reports the function as
`notavailable` on this vehicle, engine off or running, through both available
APIs. This was confirmed against a control (HVAC fan reports `active` with legal
values), so it is a real capability gap rather than a broken probe.

### The EV/petrol split

| Works | Dead on this car |
|---|---|
| Climate (temp, fan, A/C) | Battery state of charge |
| Outside temperature | Charging sessions, kWh, charge cost |
| Gear, speed, altitude | Regeneration levels |
| Drive mode (**read only**) | A Better Routeplanner integration |
| Remaining range, avg consumption | Fuel **level** (see below) |

**There is no usable fuel gauge.** `FUEL_LEVEL` returns a value byte-identical to
`INFO_FUEL_CAPACITY`, and the EV battery property returns the same stub pattern
on a car with no battery. Range and average consumption are real; tank level is
not exposed.

---

## What was tried and failed

Recorded so nobody burns time repeating it.

| Attempt | Outcome |
|---|---|
| `CarPropertyManager.setIntProperty` on drive mode, every area | Silent no-op. Never throws, never takes effect |
| Same via the main app's own car connection | Same |
| Same via a privileged UID-1000 helper | Same |
| ECARX `ICarFunction.setFunctionValue` | Function reports `notavailable`; no legal values returned |
| The sibling functions `DRIVE_MODE_SAVE`, `DRIVE_MODE_ON_KEY` | Both `notavailable` |
| Retesting all of the above with the engine running | 49 consecutive samples, no change |
| Geely-specific fuel/trip function ids from the adapt layer | All `notavailable` |
| Generic AOSP `FUEL_LEVEL` | Returns the tank capacity constant, not a reading |

Still untried, and the only avenue left for drive mode: decompiling the OEM's own
drive-mode UI to see whether it uses a privileged service unavailable to
third-party apps. Low expected value.

---

## Hard-won lessons

These each cost real debugging time.

1. **`dumpsys car_service` does not list adapt-layer function ids.** A property
   missing from that dump may still read perfectly. Never conclude "absent" from
   it alone.
2. **A write that does not throw has not necessarily done anything.**
   `setIntProperty` returns `void`. The ECARX `setFunctionValue` returns a
   boolean and is the only path that reports success.
3. **Function values live in their own namespace.** HVAC fan is id `0x15400500`
   but its legal values are `0x10020001..8`. An id tells you nothing about its
   values.
4. **One sample cannot map an enum.** A mode value was initially misread as an
   "unavailable" sentinel because it happened to be selected during the first
   capture.
5. **Declared property areas are not always the usable ones.** Config declares
   HVAC areas `[49,68]`; those return null while an undeclared area reads fine.
   The adapt layer translates.
6. **Upstream constants can be mislabelled.** `drive_assist` calls `570491139`
   "Sport"; the platform header calls it `DRIVE_MODE_SELECTION_DYNAMIC`, and no
   `SPORT` constant exists at all.

---

## Context: the `drive_assist` port

This work began while porting
[SuspiciousRepair/drive_assist](https://github.com/SuspiciousRepair/drive_assist)
— a GPLv3 dashboard app written for the **EX2/Geometry E** — to the Coolray.

The port is running on the vehicle. Platform compatibility turned out to be
near-perfect; vehicle capability is where it diverges. Five genuine upstream bugs
were found in the process, two of them with real consequences on a live car (one
overrode the driver's own drive-mode button every four seconds; another disabled
USB debugging mid-session). See [docs/UPSTREAM-BUGS.md](docs/UPSTREAM-BUGS.md).

---

## Status

| Area | State |
|---|---|
| Hardware and privilege model | Fully mapped |
| Drive mode | **Closed** — read-only, cause understood |
| Climate | Working |
| Fuel | Range and consumption real; level unavailable |
| Stats / history | Schema still EV-shaped; rework outstanding |
| Home Assistant | Built, dormant, untested (no HA instance) |

Last updated: 2026-09-23.
