# Bugs found in `drive_assist` upstream

Found while porting
[SuspiciousRepair/drive_assist](https://github.com/SuspiciousRepair/drive_assist)
(GPLv3, written for the Geely EX2 / Geometry E) to the Coolray.

These are **upstream bugs**, not porting artefacts. Two of them had real,
observable consequences on a live vehicle. Anyone running that app — on either
car — should know about them.

Ordered by severity.

---

## 1. The helper overrode the driver's own drive-mode button

**Severity: high.** Observed on a moving-capable vehicle.

`ModeHelperService.enforceModeParked()` ran every 4 seconds while parked:

```java
int drive = p.getInt("drive", CarMode.DRIVE_ECO);   // no contains() guard
Integer cd = car.readDrive();
if (cd != null && cd != drive) { car.writeDrive(drive); }
```

With no preference ever set, `getInt` falls back to `DRIVE_ECO` and the helper
asserts Eco **forever**, overwriting whatever the driver just selected on the
physical button. Caught in the act:

```
20:06:02  modo: drive 570491139 -> 570491137
```

The driver pressed Sport; four seconds later it was forced back to Eco.

Notably the sibling method `enforceAeb()` immediately below it **does** guard
correctly (`if (!p.contains("aeb")) return;`). Drive and regen simply never got
the same treatment.

**Fix:** only enforce a preference that was explicitly set.

```java
if (p.contains("drive") && cd != null) { ... }
```

---

## 2. Infinite write retry against unsupported hardware

**Severity: high** on any vehicle lacking a feature the app assumes.

The same method rewrote regeneration level on **every** tick:

```
20:06:06  modo: regen 0 -> 537003266
20:06:10  modo: regen 0 -> 537003266
20:06:14  modo: regen 0 -> 537003266   ... forever
```

A petrol car has no regeneration; the property reads a constant `0`, never
matches the target, and the write is discarded. `writeRegen()` swallows every
exception and never reads back, so nothing upstream can notice. The result is a
permanent write loop against the vehicle bus.

**Fix:** give up after N failed attempts, and log once.

```java
private static final int WRITE_GIVE_UP = 3;
```

Applies to drive mode too — same silent-failure shape.

---

## 3. Auto-updater silently reverts local changes

**Severity: high for forks.**

`Updater.DEFAULT_URL` points at upstream's GitHub `latest`, and
`autoCheckIfDue()` derives `modehelper.apk` from the same directory. It has **no
enable gate** — only a 24-hour throttle — and fires from
`ComfortActivity.onResume`. An update dialog appeared on the car within a minute
of install.

For a fork this is destructive: accepting replaces your build with upstream's,
including restoring any privileged receivers you deliberately removed.

Setting the `update_url` preference to empty does **not** disable it:

```java
u = pfUrl.getString("update_url", DEFAULT_URL);
if (u.trim().isEmpty()) u = DEFAULT_URL;   // falls right back
```

**Fix:** gate the unattended check behind an explicit opt-in, default off.

---

## 4. "Network adb auto-off" also kills USB adb

**Severity: medium.** Cost a live debugging session.

`AdbControl` is documented as a network-adb safety timer. It writes:

```java
Settings.Global.putInt(ctx.getContentResolver(), Settings.Global.ADB_ENABLED, on ? 1 : 0);
```

`ADB_ENABLED` is the **master** switch, not network-only. `BootReceiver` arms a
5-minute auto-off on `MY_PACKAGE_REPLACED` — so a routine app reinstall silently
severs USB debugging five minutes later, mid-session.

Upstream never sees this because they work over Wi-Fi, where "adb off" costs only
the network port.

**Fix:** gate the automatic timer behind an opt-in (default off) and have the
gate also cancel any already-armed alarm. Keep explicit user-initiated disable
working.

---

## 5. The UI claimed writes succeeded

**Severity: low, but actively misleading.**

`pickDrive()` set the live value optimistically:

```java
CarActor.get(this).cast("drive_mode", v);
// Trusted as sent, not waited on
liveDrive = v; driveKnown = true;
```

The card border means "what the car reports". Setting it before the car has
responded makes it jump to the request, then snap back seconds later when the
real reading disagrees. On a vehicle where the write never lands — as on the
Coolray — this reads as a UI glitch rather than as the car refusing.

**Fix:** let the border show only confirmed readings. Mark the pick pending, and
either confirm it when a live reading matches or report plainly that the car did
not accept it.

---

## Not a bug, but worth knowing

`Modes.DRIVE_SPORT = 570491139` does not match the platform header. ECARX's own
constant for that value is `DRIVE_MODE_SELECTION_DYNAMIC`, and there is **no**
`DRIVE_MODE_SELECTION_SPORT` anywhere in `AdapterAPI.jar`. The EX2's UI may well
present it as "Sport"; the underlying name differs.

---

## Fairness

The upstream project is genuinely well engineered — the comments are unusually
candid about hardware traps, `enforceAeb()` shows the author understood the
guard that drive mode was missing, and `docs/` is more thorough than most
commercial code. Its own audit even flags the exported write-test receiver that
prompted us to strip it.

Bugs 1, 2 and 4 are all the same underlying shape: **a write whose failure is
invisible**, because `setIntProperty` returns `void`. That is an Android
Automotive API design trap, and the repo's own header warns about it:

> A WRITE THAT DOES NOT THROW HAS NOT NECESSARILY DONE ANYTHING.

Anything built on this platform should treat every write as unconfirmed until a
read-back proves otherwise — or use the ECARX `setFunctionValue`, which at least
returns a boolean.
