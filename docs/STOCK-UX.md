# Keeping the stock UX — Drive Assist features on the Flyme launcher, and translation

**Goal:** keep the car's original Flyme Auto interface as the home screen, and
bring Drive Assist's useful features *into* it instead of replacing it.

**Status: feasibility mapped, nothing installed.** Everything below was read off
the car on 2026-09-24. Where something is inferred from decompiled code rather
than exercised on the car, it says so.

---

## Verdict

| Question | Answer |
|---|---|
| Is the stock launcher still home? | **Yes.** `HOME` resolves to `com.flyme.auto.launcher/.main.LauncherActivity`. Drive Assist is a normal app (`LAUNCHER` category only) |
| Can Drive Assist put cards on the stock home screen? | **Yes, via one resource overlay.** The launcher's card row hosts standard Android AppWidgets, gated by a string-array whitelist (§2.1) |
| Can it put things in the stock status bar? | **Already does.** Outside temperature (icon id 15) is live on the stock bar right now (§2.2) |
| Can the stock apps be translated? | **Mostly, with no `/system` change** — a resource overlay covers Control Center, the camera app's warning toasts, the cloud and Flyme Link cards, and Settings' clipped labels (§3) |
| The 360° camera screen? | **Harder.** Its text is baked into PNGs drawn by a native daemon, on a verity-enforcing `/system` (§3.3) |

---

## 1. Drive Assist feature inventory — what is worth carrying over

Status on **this** car (petrol Coolray), not on the EX2 the app was written for.

### Worth bringing onto the stock UI

| Feature | Coolray status | Stock surface it maps to |
|---|---|---|
| Fuel card — range + trip A/B average | **Works** (Coolray-specific addition) | Launcher card (AppWidget) |
| Outside temperature | **Works, live** | Status-bar icon — already there |
| Comfort Ruler — one cooler↔warmer climate scale | **Works** (climate writes land) | Launcher card with Cooler/Warmer buttons + readout. RemoteViews has no slider on Android 9, so it cannot be a live drag bar on a card. The floating button (below) can keep the full scale |
| Daily stats — distance, drive time, speed bands, altitude | **Partly.** Speed/distance/altitude real; energy/SoC fields EV-shaped | Summary card; tap opens Drive Assist's full stats screen |
| Floating quick-access button | Works technically; its Turbo half is dead | Keep as-is, climate only |
| Crack window when a door opens | Reads return values (§4); **writes never tested** | Headless background service, no UI |
| Dashcam (EVS capture, 5-min segments, subtitles, USB export) | **Untested here.** The renderer service `bdstar.render.engine` exists; no recordings on disk | Status-bar recording indicator (`flag_status_icon_remote_view` makes it tappable) |
| Home Assistant — telemetry, gate, doorbell panel | Built, dormant (no HA instance) | Card, if ever enabled |

### Already covered by the stock UI — drop

| Feature | Why |
|---|---|
| Drive-mode display | The stock launcher already shows a `Driving mode: …` chip |
| Wi-Fi status icon | Stock status bar already has one |
| Spotify card | Stock music card + dock media controls |
| Themes, skyline art, hidden Noturno theme | Drive Assist's own look; meaningless once the stock UI is kept |

### Dead on this car — drop

| Feature | Why |
|---|---|
| Drive-mode memory / picker | Read-only — see [DRIVE-MODE.md](DRIVE-MODE.md) |
| Turbo (timed Sport boost) | Needs a drive-mode write |
| Regeneration levels | Petrol car |
| AEB / AVAS toggles | AEB id absent on this car; AVAS is an EV pedestrian sound |
| Charging history, cost, energy balance, battery % icon | No HV battery |
| ABRP, OBD2 BMS reading | EV-only as implemented |
| Ambient-light flash | Function `537528576` reports `notavailable` (unverified further) |

### Infrastructure — keep in ModeHelper, invisible to the driver

Silent OTA (gated off), ADB guard, trusted-Wi-Fi keep-alive, Bluetooth pairing
helper, cleanup screen.

> **Do not run `bt-pin-fix` on this unit.** It edits `/system`, and this unit's
> `/system` is verity-enforcing behind a locked bootloader (§3.3).

---

## 2. Stock-UI extension points, measured

### 2.1 The launcher card row is a standard AppWidget host — behind a whitelist

`dumpsys appwidget` shows the four bottom cards are ordinary AppWidgets on host
`2048` of `com.flyme.auto.launcher`; the top-right weather tile is host `1000`:

```
620  com.geely.gc.cloudautoclient/.CloudWidgetProvider          无界空间 (cloud desktop)
621  com.geely.linkhmi/…carUi.appwidget.AicyAppWidget           Flyme Link
622  com.flyme.auto.music/…appwidget.MusicRecommendWidget      Daily recommendation
623  com.flyme.auto.launcher/.widget.RecentApplicationWidget   Application suggestion
```

The launcher has a full card **edit mode** (`main.aicy.*`: `EditPanelTransitionController`,
`AllWidgetAdapter`, `DragListView`, a horizontally scrolling row). The "all widgets"
list is filtered by `WidgetViewModel.mAllWidgetWhiteList`, which
`initWidgetWhiteList()` loads from a **resource**:

```
array/all_aicy_widget_whitelist   (default config only, 9 entries)
array/default_aicy_widget         (the 5 cards bound on first boot)
array/recommend_aicy_widget       (empty)
```

`default_aicy_widget` lists `com.flyme.auto.energy/…DischargingAppWidget` — the EV
energy card. That package does not exist on this car, which is why the row shows
four cards, not five.

**Consequence:** a Runtime Resource Overlay on `com.flyme.auto.launcher` that
appends Drive Assist's widget components to `all_aicy_widget_whitelist` makes them
appear in the launcher's own edit mode. The driver adds, removes and orders them
with the stock gesture. Nothing in `/system` changes; `pm uninstall` reverts it.

The same overlay can unlock two **stock** widgets that exist but are not whitelisted:
`com.flyme.auto.settings/.receiver.TirePressureWidget` and
`.receiver.AtmosphereLightWidget`.

*Evidence level:* the whitelist-to-edit-panel path is read from decompiled code
(names, resource ids, call sites); the edit gesture itself has not been exercised.

### 2.2 Status bar — works today

Drive Assist's `OutTempService` posts a notification with `flag_status_icon_*`
extras; the Flyme SystemUI plugin renders it in the stock bar. `dumpsys
notification` confirms icon id `15` live alongside the system's `3` and `14`.
Contract and free ranks: upstream `docs/STATUS-ICONS.md`.

New here: the plugin also reads **`flag_status_icon_remote_view`** — an icon can
carry a RemoteViews, i.e. a tappable mini-layout rather than a bitmap.

### 2.3 Floating overlay

`OverlayService` (`SYSTEM_ALERT_WINDOW`, self-granted) draws over any app. Works
on the stock UI; currently switched off.

### 2.4 The dock (SmartBar) — closed

The bottom dock is SystemUI's `CarNavigationBar`, filled by
`com.flyme.auto.systemuiplugin`'s `SmartBarController` from built-in plugins
(`pluginimpl.*`). No third-party entry point was found.

The dock's odd **`backdesktop`** label is two string resources of
`com.flyme.auto.systemuiplugin` joined with no separator: `smartbar_go_text` =
`back` + `smartbar_home_name` = `desktop` (the Chinese 返回 + 桌面 reads naturally
without a space). A resource overlay fixes it. *Corrected 2026-09-25: an earlier
version of this note blamed a media title from the ECARX media centre; that was
wrong.*

### 2.5 Everything is signed with the public platform key

Launcher, SystemUI plugin, Control Center, Settings, the camera app, Flyme Link and
the cloud client are all signed with the AOSP test platform key
(`C8:A2:E9:BC:…:2A:B8`, see [HARDWARE.md](HARDWARE.md)). Any overlay or system-app
update we build can carry the same signature, so no signature or overlay policy
check can refuse it.

---

## 3. Translation

Locale is `en-GB` (`ro.product.locale` is `zh-CN`). Resources resolve per string:
`en-rGB` → `en` → default. A string is counted "Chinese on screen" when that
chain ends on a Chinese value. SDK strings and voice-command data are excluded.

| App | Package | Chinese on screen (real UI) | Fix tier |
|---|---|---|---|
| Launcher | `com.flyme.auto.launcher` | 0 | — |
| SystemUI + Flyme plugin | `com.android.systemui`, `…systemuiplugin` | 0 | — |
| Climate | `com.flyme.auto.hvac` | 0 | — |
| Customize center | `com.flyme.auto.customize` | 0 | — |
| **Settings** | `com.flyme.auto.settings` | 0 in resources — but labels clip, see §3.4 | 1 |
| **Control Center** (pull-down) | `com.geely.controlcenter` | **101** — 通知中心, 暂无通知, gesture guide | 1 |
| **360° camera** — Android part | `com.ecarx.parking` | **20** — APA / radar fault toasts. The `values-en` file itself holds Chinese | 1 |
| **360° camera** — the view itself | native `evsapp` | ~20 text **images** | 2 |
| Flyme Link card + app | `com.geely.linkhmi` | 168 — mostly Chinese-phone pairing guides | 1, low value |
| Cloud-desktop card 无界空间 | `com.geely.gc.cloudautoclient` | 85 — a China-only cloud service | Better removed from the row than translated |

### 3.1 Do not translate: Settings' voice-command data

Settings has 42 Chinese strings that look untranslated, but they are Baidu voice
assistant grammar, not UI:

```
adas_10 = {data:[{id:140014,func:open,value:[智能提醒]}]}
```

Translating them breaks the Chinese voice commands. Leave them.

### 3.2 Tier 1 — Runtime Resource Overlay (recommended)

One overlay APK per target package, containing only `values-en/strings.xml` (and
the launcher's whitelist array). Install to `/data`, enable with
`cmd overlay enable`, remove with `pm uninstall`. No `/system` change. Covers
Control Center, the camera app's toasts, Settings label shortening, and the
launcher whitelist.

Evidence it will work: the overlay manager is live (`cmd overlay list` shows
`com.android.systemui.theme.dark` enabled); Android 9 has no `overlayable` policy;
and the platform key removes any signature question. **Not yet done:** installing
a `/data` overlay and seeing it take effect. That is the first proof-of-concept.

### 3.3 Tier 2 — the 360° camera view is native, image-based, on `/system`

Opening `com.ecarx.parking/.MainAvmActivity` does not produce an Android window.
The view is composited by root daemons `evsengine` and `evsapp`, and its text is
**PNG artwork**:

```
/system/etc/automotive/evsapp/avm_ss11_a2/avm_tip_normal_warning.png   请注意周围环境，确保安全
/system/etc/automotive/evsapp/avm_ss11_a2/avm_aerial_text_front.png    前视图
/system/etc/automotive/evsapp/avm_ss11_a2/avm_radar_error_all_text.png 泊车辅助系统故障，请及时维修
… about 20 *_text / *_tip images, plus rvc_ss11_a2/ for the reverse camera
```

Paths are hardcoded in the binaries. `avm_ss11_a2_bk/` is a *different* image set
(checksums differ), not a backup.

**`/system` must not be edited in place:**

```
ro.boot.veritymode        = enforcing
ro.boot.verifiedbootstate = green
ro.boot.flash.locked      = 1
```

`/system` is mounted directly from `mmcblk0p41` (no dm-verity mapping visible at
runtime), so a write might not be caught until the next verified boot. What
happens then is unknown. An unbootable head unit also loses the reverse camera.

> **Update 2026-09-26:** the verified-boot question is answered. The Community Pack
> had already written to `/system` (Google apps in `/system/etc`, Vosk/ONNX libraries
> in `/system/lib64`), and the unit boots normally. `verify` is set only on the
> `recoveryonly` fstab entries, and `/system` is mounted read-write. Nothing checks
> `/system` at boot. The remaining risk is a file that breaks boot (an unparseable
> `fonts.xml`, a bad library). So test through a bind mount first, and make it
> permanent only once it has run. [fonts/](../fonts/README.md) follows that pattern.

**Safe variant:** bind-mount an English copy of the directory from `/data` over
the original at runtime (adb root can), labelled with the same SELinux context,
then restart `evsapp` **while parked**. The partition is untouched; a reboot
restores Chinese. Untested; needs same-size PNGs with matching alpha.

### 3.4 Settings — English text overflows

The labels are English but the layouts were sized for Chinese: `Spatial s…`, and
`Mileage statistics` / `Automatic parking` are cut off at the bottom of their
tiles. Tier-1 overlay: shorter strings for those keys (not yet identified).

### 3.5 Tier 3 — Chinese hardcoded in code

Settings has ~1,000 distinct Chinese literals in its dex, Control Center ~200.
Most are logs and SDK internals, but a few read like UI (`恢复出厂设置`,
`当前已是最新版本`, `取消`). Those need a code patch shipped as a system-app update,
signed with the platform key; `pm uninstall <pkg>` rolls back to the factory
copy. Do this only for strings actually seen on screen.

---

## 4. Other measurements this session

Read-only, through ModeHelper's `ProbeReceiver`, with the HVAC fan as control
(`active`, 8 legal values):

| Property | Id | Reads | Notes |
|---|---|---|---|
| Door position | `0x16400B00` | `2` at areas 1, 4, 16, 64 | `2` = closed — plausible, parked |
| Window position | `0x13400BC0` | area 16 = `100`, 64 = `100`, 256 = `0`, 1024 = `0` | **Owner confirmed:** both fronts were open, both rears closed. Same scale as the EX2 — `100` = fully open, `0` = closed |
| Both | — | not declared in `getPropertyList()`; adapt layer reports `notavailable` | Reads resolve anyway — same shape as drive mode. Writes untested |

---

## 5. Gotchas

1. **Do not open the 360° camera over adb.** `evsapp` reads the touchscreen from
   `/sys/.../input` directly: `input tap`, Back and Home never reach it. Someone
   has to tap its ✕ on the glass. `closeAvm` exists but only behind an ECARX
   binder API.
2. **`uiautomator dump` sees only the focused app window** — not the dock, status
   bar or the camera layer. Use `dumpsys window windows` to find a surface's owner.
3. **A string living in the `values-en` file can still be Chinese.** The camera
   app ships Chinese inside its English file; checking config presence alone
   under-counts.
4. **`aapt2 dump` fails on the launcher** (`failed to find resource name for
   overlayable resource`). `aapt` v1 `dump --values resources` works.

## 6. Next steps, in order

1. **PoC overlay:** Control Center, `values-en` only, a handful of strings. Proves
   Tier 1 end-to-end. Fully reversible.
2. **Launcher whitelist overlay** + one Drive Assist widget (fuel/range). Proves
   the card path.
3. Camera toasts and Settings label overlays.
4. Decide on the 360° image bind-mount, parked, with a rollback plan.
