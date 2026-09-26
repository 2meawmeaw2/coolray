# Plan — Drive Assist features and English / French / Arabic on the stock Flyme UI

Companion to [STOCK-UX.md](STOCK-UX.md), which holds the evidence. This file is the
work breakdown. Written 2026-09-25.

**Ground rules for all work on this plan**

- The Flyme launcher stays home. Nothing replaces a stock app.
- Offline first. Everything is built and checked on the laptop. Nothing is
  installed, enabled, mounted or written on the car until the owner says so, in
  the car, parked.
- Every car-side change must have a one-command rollback, written down *before*
  it is used.
- Two adb transports are live: USB `AB1FRA00043787707` and wireless
  `172.20.10.3:5555`. Always pass `-s`.

---

## Feature list

| # | Feature | Stock surface | Mechanism | Workstream | Needs car test |
|---|---|---|---|---|---|
| F1 | Fuel card — range + trip A/B | Launcher card row | Drive Assist AppWidget + launcher whitelist overlay | W3 + WL | Yes |
| F2 | Climate card — readout + Cooler / Warmer | Launcher card row | AppWidget buttons → Comfort Ruler | W3 + WL | Yes |
| F3 | Trip card — today's km, time, climb | Launcher card row | AppWidget, tap → Drive Assist stats | W3 + WL | Yes |
| F4 | Tire-pressure card (stock, hidden) | Launcher card row | Whitelist overlay only | WL | Yes |
| F5 | Outside temperature | Status bar | Already live (icon id 15) | — | Done |
| F6 | Floating quick-access button, climate only | Overlay window | Existing `OverlayService`, drop the Turbo half | later | Yes |
| F7 | Crack window when a door opens | None (background) | Needs a working window write path | W5 research | Yes, supervised |
| F8 | Dashcam + status-bar recording icon | Status bar | ModeHelper `DashRecorder` on this unit's EVS | W5 research | Yes, supervised |
| F9 | Gear + drive mode card (read only) | Launcher card row | Standalone app `drive-card/` (`com.coolray.drivecard`) + WL overlay entry | drive-card | Yes |
| T1 | Control Center in EN/FR/AR (101 Chinese strings + FR/AR of the rest) | Pull-down panel | Resource overlay | W1 | Yes |
| T2 | 360° camera app fault messages (20 strings) | Toasts | Resource overlay | W1 | Yes |
| T3 | Settings — clipped labels | Settings tiles | Resource overlay, shorter strings | W1 | Yes |
| T4 | Home cards — cloud card, Flyme Link card | Launcher card row | Resource overlay, card-visible strings only | W1 | Yes |
| T5 | 360° camera view text (~20 images) | Native camera layer | EN/FR/AR image sets, one deployed at a time + runtime bind-mount | W4 | Yes, parked |
| T8 | Full FR/AR for the other stock apps (launcher strings, SystemUI plugin, climate, dialer, music, gallery, customize, account, …). **Done 2026-09-25:** Settings (828 fr / 842 ar, installed), and built but not yet installed: launcher, SystemUI plugin (dock/status bar), SystemUI, climate, Customize, Wi-Fi/Bluetooth, music, map name. Per-app lists in `overlays/<app>/l10n/`, tool `overlays/tools/l10n_gen.py`. **Left:** Flyme Link and cloud card in full (Chinese default), phone, gallery, weather, account, app store, widget preview images | Everywhere | One overlay per app | This session; rest unassigned | Yes |
| T6 | Chinese hardcoded in app code | Various | System-app code patch | deferred | — |
| T7 | Dock `backdesktop` label | Dock | Resource overlay on `com.flyme.auto.systemuiplugin` (`smartbar_go_text` + `smartbar_home_name`) | W1 | Yes |
| T9 | Language switch EN / FR / AR | Settings → **Display** page, under *Display mode* | One smali line + a hook class in the car's own Settings, installed as an update of `com.flyme.auto.settings`. Not a separate app, and no new left-menu item | `settings-patch/` | Yes, parked |

Dropped (see STOCK-UX.md §1): drive-mode memory and picker, Turbo, regen, AEB/AVAS,
charging, battery icon, ABRP, OBD2 BMS, themes.

## Workstreams

| | Scope | Output | Touches car |
|---|---|---|---|
| **W1** | Overlay toolchain + translation overlays (T1–T4) | `overlays/` — sources, `build.sh`, signed APKs in `overlays/out/`, README with install and rollback | Read-only |
| **WL** | Launcher whitelist overlay for F1–F4 — **owned by a separate session** ("Running installer in emulator"). Only one overlay may target `all_aicy_widget_whitelist`; two cancel each other | `overlays/launcher-whitelist/`, package `com.coolray.overlay.launcher.whitelist` | Read-only |
| **W2** | Launcher card-row spec: what a widget needs to appear, fit and look native | `docs/LAUNCHER-WIDGETS.md` | Read-only |
| **W3** | Drive Assist widgets F1–F3 | Code in `drive_assist/drivemem`, a compiled APK, not installed | No |
| **W4** | English image set for the 360° view + bind-mount script | `camera-l10n/` — generator, review sheet, deploy/rollback script | Read-only |
| **W5** | Window write path + dashcam on this unit — research and test plans. **Not launched** | `docs/WINDOWS-AND-DASHCAM.md` | Read-only |

W3 builds against a first-guess card size (432 × 144 px, measured from a screenshot)
and is re-tuned when W2's spec lands.

### Translation overlays — one owner per target package

Two overlays that define the same resource in the same config fight over it, so each
target package has exactly one translation overlay, carrying all three languages
(`values-en/` where Chinese shows, `values-fr/`, `values-ar/`):

| Target package | Overlay | Owner |
|---|---|---|
| `com.geely.controlcenter` | `overlays/controlcenter/` | W1 |
| `com.ecarx.parking` | `overlays/parking/` | W1 |
| `com.flyme.auto.settings` | `overlays/settings/` | W1 (clipped labels now; full FR/AR is T8) |
| `com.geely.gc.cloudautoclient` | `overlays/cloudauto/` | W1 (card strings) |
| `com.geely.linkhmi` | `overlays/linkhmi/` | W1 (card strings) |
| `com.flyme.auto.launcher` | `overlays/launcher-whitelist/` (array only) | WL — a launcher **strings** overlay for FR/AR must be coordinated with it, or merged into it |
| `com.flyme.auto.systemuiplugin` | `overlays/systemuiplugin/` | W1 (dock label now; full FR/AR is T8) |
| everything else | — | unassigned (T8): claim here before starting |

Not every Flyme app has the same default language: launcher, Settings, climate and
SystemUI ship English in `values/` (Chinese in `zh-rCN`), while controlcenter,
cloudauto and linkhmi ship **Chinese** in `values/`. Check each target.

### Component names — the contract between WL and W3

```
com.geely.drivemem/com.geely.drivemem.widget.FuelWidget
com.geely.drivemem/com.geely.drivemem.widget.ClimateWidget
com.geely.drivemem/com.geely.drivemem.widget.TripWidget
```

## Car-side rollout, in order (owner present, parked)

1. One overlay (Control Center) → `cmd overlay enable` → look → `pm uninstall` to
   prove rollback. Proves the overlay path.
2. Remaining translation overlays.
3. Drive Assist with widgets + the launcher whitelist overlay → add a card through
   the launcher's own edit mode (long-press a card ~0.5 s, **Park only**). Launch
   Drive Assist once first so its widgets get a first update. Rollback is clean
   but lossy: removing the overlay (or Drive Assist) deletes the placed cards from
   the launcher's database; they must be re-added by hand afterwards
   ([LAUNCHER-WIDGETS.md](LAUNCHER-WIDGETS.md) §0).
4. Window write test (W5 plan), a single window, small step, read-back.
5. 360° image bind-mount (W4 plan).
6. Dashcam (W5 plan).
