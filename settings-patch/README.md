# Language switch in the stock Settings → Display page

Adds a **Language** section (English · Français · العربية) to the car's own Settings app,
on the **Display** page, directly under *Display mode*. Nothing new appears in the app
list, and the left menu keeps its 10 stock items.

**Status: installed on the car 2026-09-25 (owner present, parked), `out/` sha256 `b9dd33eb…`.**
All three buttons switch the system locale (confirmed in `logcat -s CoolrayLang` and
`persist.sys.locale`), Settings recreates cleanly, and there were no crashes.

**What changes on screen today:** only this section's title (Language / Langue / اللغة),
plus right-to-left layout in Arabic. The Flyme apps ship English and Chinese text only;
Settings' `values-fr` / `values-ar` hold just 83 AndroidX strings out of 1,246. Under French
or Arabic, Android falls back to the English text. French and Arabic text needs the
translation overlays (`overlays/`, and T8 in `docs/PLAN.md`).

## What this is, and what it is not

It is **not a new app.** The IHU624G's Settings has no language page, no hidden one
that an overlay could switch on, and no AOSP language screen to link to
(`android.settings.LOCALE_SETTINGS` resolves to nothing). The button therefore has to
run code *inside* Settings. Android can only add code to an app by installing an
update of that app, so the output is:

| | Stock Settings | `out/GeelyAutoSettings.apk` |
|---|---|---|
| Package | `com.flyme.auto.settings` | same |
| versionCode | 25042719 | same |
| Signature | AOSP test platform key `C8:A2:E9:BC:…` | same |
| Runs as | `android.uid.system` | same |
| Resources (`resources.arsc`, layouts, strings) | factory | **byte-identical** |
| `classes2.dex`, libs, assets | factory | **byte-identical** |
| `classes.dex` | factory | factory + **1 smali line** in `DisplayFragment.onViewCreated` |
| `classes3.dex` | — | `com.coolray.settings.LanguageHook` (≈8 KB) |

Android installs it as an *update* of the stock Settings, the way Play updates a
preinstalled app. `/system` is not touched, and the factory copy stays where it is, so
one command rolls back to it (below).

The 140 MB size is simply Settings' own size. Every file except the two dex files is
copied from the factory APK byte for byte (`assemble.py`).

## What the driver sees

Settings → **Display**:

```
Display mode   ⓘ
[  Auto  |  Dark  |  Light  ]

Language                      ← new
[ English | Français | العربية ]

Brightness
…
```

- The title uses the page's own `TitleTextView.gray` style. The buttons are Settings'
  own segmented control (layout `include_live_drive_mode`, the same `FlymeButtonToggleGroup`
  as the page's Units selector), cut down to three and relabelled. Day/night theme and
  fonts follow the stock page.
- The current language is ticked. Tapping another one switches the system locale at
  once through `LocalePicker.updateLocales`, the same call AOSP's language screen uses,
  and the choice persists (`persist.sys.locale`). Settings redraws in the new language.
- **P gear only.** It reuses `SettingsActivity.isParking()`, the same check as the stock
  park-only items. While driving, the tick jumps back and a toast says
  "Please use this function in P gear" (in EN/FR/AR).
- Locale tags: `en-GB` (the car's current one), `fr-FR`, `ar-DZ` (Arabic with Western
  digits). The `overlays/` translations live in `values-fr` / `values-ar`, so they apply
  to any French or Arabic region.

Details that keep it safe:

- Every entry point catches `Throwable`. If anything is off, the page stays stock and
  Settings keeps running (`adb logcat -s CoolrayLang`).
- The reused stock buttons get fresh view ids (their stock ids also exist on the Quick
  page's drive-mode buttons) and have state saving turned off.
- Their stock `contentDescription`s are **voice-assistant command data** (Flyme voice
  reads them), so they are replaced. Otherwise a drive-mode voice command could press a
  language button.
- The whole Display layout is not inflated a second time. Its `SettingsSeekBar`s each
  start a `HandlerThread`, which would leak on every visit.

## Build

```bash
cd settings-patch
./fetch-inputs.sh     # once; read-only on the car -> in/GeelyAutoSettings.apk (sha256 checked)
./build.sh            # -> out/GeelyAutoSettings.apk + .sha256
```

`build.sh` refuses to run unless the input is exactly the factory Settings it was written
for (sha256 `fa114c2b…`), because `LanguageHook` uses that build's resource ids. It
also refuses unless apktool is the official 3.0.3 jar. It checks that exactly one hook
call is in `classes.dex`, that the dex stays under 64K methods, that no stub class
leaked into `classes3.dex`, and that the signing certificate is the platform one.
`patch.py` aborts if its anchor is not found exactly once in `onViewCreated`.

Toolchain: JDK 17, build-tools 35 (`d8`, `zipalign`, `apksigner`, `dexdump`),
`android-28/android.jar`, apktool 3.0.3, the `py` launcher. Override paths with
`APKTOOL`, `PLATKEY`, `ANDROID_HOME`.

## Install and rollback (owner present, parked)

Write down the rollback first. Settings closes while it installs.

```bash
# pre-flight: stock Settings, from /system, factory sha
adb -s AB1FRA00043787707 shell "pm path com.flyme.auto.settings; sha256sum /system/app/GeelyAutoSettings/GeelyAutoSettings.apk"

# install as an update of the stock app (same package + signature, so -r replaces in place)
adb -s AB1FRA00043787707 install -r settings-patch/out/GeelyAutoSettings.apk

# check: code now runs from /data, and the hook attached on the Display page
adb -s AB1FRA00043787707 shell "pm path com.flyme.auto.settings; dumpsys package com.flyme.auto.settings | grep -E 'codePath|versionCode|pkgFlags'"
adb -s AB1FRA00043787707 logcat -s CoolrayLang
```

**Rollback:** remove the update, which brings back the factory copy on `/system`. Same
versionCode, so its data is kept.

```bash
adb -s AB1FRA00043787707 uninstall com.flyme.auto.settings
adb -s AB1FRA00043787707 shell pm path com.flyme.auto.settings   # -> /system/app/GeelyAutoSettings/…
```

Never add `--user 0` there: that hides Settings for the user instead of removing the update.

Rolling back does **not** change the language: the locale is a system setting
(`persist.sys.locale`). Tap *English* on the Display page **before** uninstalling. If
Settings is already rolled back, set it with root and reboot:

```bash
adb -s AB1FRA00043787707 root
adb -s AB1FRA00043787707 shell setprop persist.sys.locale en-GB
adb -s AB1FRA00043787707 reboot
```

Notes:

- A future head-unit OTA that ships a newer Settings (higher versionCode) makes Android
  drop this update by itself. Rebuild against the new factory APK then; the resource
  ids in `LanguageHook` must be looked up again.
- The `overlays/settings/` translation overlay targets the same package. It keeps
  working, because the resources are byte-identical.
