# Translation overlays (W1)

Runtime Resource Overlays (RROs) that put English, French and Arabic text into
stock Flyme apps on the IHU624G (Android 9). Resource-only APKs in `/data`: no code,
no `/system` change, and `pm uninstall` removes each one.

**Status: built and checked offline. On the car (2026-09-25): `settings` only, installed
and enabled with the owner present, parked. French confirmed on screen. The others are
not installed.** (`launcher-whitelist`, built by another session, is also enabled.)

Known side effect of changing language: the Flyme launcher logs a `system_app_crash`
("connection is null" in `bindService`) and restarts itself. The same crash was already
in the log at 16:53 and 17:15, before any language work, so it is the launcher's own bug.

| Overlay dir | Overlay package | Target app | en | fr | ar | Restart needed |
|---|---|---|---:|---:|---:|---|
| `controlcenter/` | `com.coolray.overlay.controlcenter` | `com.geely.controlcenter` (pull-down Control Center) | 100 | 143 | 145 | reboot |
| `parking/` | `com.coolray.overlay.parking` | `com.ecarx.parking` (360° camera app: fault toasts) | 20 | 21 | 21 | reboot (persistent app) |
| `settings/` | `com.coolray.overlay.settings` | `com.flyme.auto.settings` (all of Settings in fr/ar + 3 clipped en labels) | 3 | 828 | 842 | reopen Settings |
| `cloudauto/` | `com.coolray.overlay.cloudauto` | `com.geely.gc.cloudautoclient` (cloud home card) | 5 | 5 | 5 | reboot |
| `linkhmi/` | `com.coolray.overlay.linkhmi` | `com.geely.linkhmi` (Flyme Link home card) | 3 | 4 | 4 | reboot |
| `systemuiplugin/` | `com.coolray.overlay.systemuiplugin` | `com.flyme.auto.systemuiplugin` (dock label, status bar, bottom-bar and control-center editors, quick tiles) | 2 | 138 | 143 | reboot |
| `launcher/` | `com.coolray.overlay.launcher` | `com.flyme.auto.launcher` (all launcher text: tabs incl. *Super Launcher*, card editor, app list, Flyme Link dialogs). **Strings only**: the card whitelist array stays in `launcher-whitelist/` | 0 | 183 | 186 | reboot |
| `music/` | `com.coolray.overlay.music` | `com.flyme.auto.music` (QQ Music + the home music card; not its `vr_*` voice phrases, `wns_*` QQ login errors or debug text) | 0 | 273 | 278 | reopen Music |
| `hvac/` | `com.coolray.overlay.hvac` | `com.flyme.auto.hvac` (climate screen, seats, fragrance, knob messages) | 0 | 110 | 113 | reopen Climate |
| `customize/` | `com.coolray.overlay.customize` | `com.flyme.auto.customize` (themes, wallpapers, theme-install errors) | 0 | 161 | 163 | reopen Customize |
| `connsettings/` | `com.coolray.overlay.connsettings` | `com.flyme.auto.connectivitysettings` (Wi-Fi, Bluetooth, car hotspot, 4G). Not the AOSP SettingsLib leftovers (developer options, TTS, users, battery) that its pages never show | 0 | 148 | 151 | reopen Settings |
| `systemui/` | `com.coolray.overlay.systemui` | `com.android.systemui` (Flyme additions only: volume panel labels, theme, QS editor; AOSP fr/ar already present) | 0 | 21 | 21 | reboot |
| `map/` | `com.coolray.overlay.map` | `com.geely.map` (only its name, 地图 → Map / Carte / الخريطة; the app itself is China-only and Chinese-only) | 4 | 5 | 5 | reboot |

### Translating another app

```bash
py tools/l10n_gen.py inventory <short> <target .apk|.res.txt>  # -> <short>/l10n/<short>.src.txt (what to translate)
# write <short>/l10n/<short>.fr.txt and .ar.txt: one `name = text` per line, plain text, \n for line breaks
py tools/l10n_gen.py gen <short> <target .apk|.res.txt>        # -> <short>/res/values-fr, values-ar
# add <short> to W1_OVERLAYS in build.sh and OVERLAYS in validate.py, write <short>/AndroidManifest.xml
./build.sh <short> && py validate.py --targets <dir>
```

**Which apps fall back to Chinese.** Under French or Arabic, a string with no fr/ar falls
back to the app's *default* config. Launcher, music, climate, Customize, the SystemUI
plugin and the Wi-Fi/Bluetooth settings default to English. Flyme Link, the cloud card,
Control Center and the map default to **Chinese**, so those must be translated first or
French looks worse than English.

**Not text: widget previews.** In the launcher's card editor, the "add a card" list shows
each card's `previewImage`. Music (每日推荐 / 立即听歌) and the cloud card have Chinese
baked into those PNGs. An overlay can replace a drawable per locale (`drawable-fr/`), but
that means redrawing each preview. Not done yet. Placed cards render real text, which
the overlays do translate.

Counts are strings per locale directory (`values-en`, `values-fr`, `values-ar`).
EN covers what shows **Chinese** under en-GB. FR/AR also cover strings whose
default is English, because a French or Arabic user would otherwise see English.

**Not built here: `launcher-whitelist/`.** That overlay (package
`com.coolray.overlay.launcher.whitelist`, target `com.flyme.auto.launcher`,
`array/all_aicy_widget_whitelist`) is owned by a separate session and has its own
build. `build.sh` skips it explicitly, even if asked by name, so there is exactly one
source for that APK. Two overlays on the same array would silently cancel each other.
`validate.py` only reads that directory.

## Build and validate

```bash
cd overlays
./build.sh                  # -> out/<name>.apk for all six
./build.sh settings         # one overlay
./build.sh --en-as-default  # fallback variant, see "Config strategy"

# Targets: <short>.apk pulled read-only from the car, or <short>.res.txt dumps
py validate.py --targets <dir>
```

Toolchain: build-tools 35.0.0 `aapt2` → `aapt2 link` (`-I android-28/android.jar`,
min/target SDK 28, `--no-resource-removal` so strings with no default config survive)
→ `zipalign -p 4` → `apksigner` (v2/v3, no v4) with the AOSP test platform key from
`drive_assist/modehelper/platkey/`. The script checks the resulting certificate digest
is `C8:A2:E9:BC:…:2A:B8`. The Windows traps from `docs/TOOLING.md` are handled
(`.bat` lookup, `cygpath -m`, `JAVA_HOME` pinned to JDK 17). Override paths with
`ANDROID_SDK_ROOT`, `BUILD_TOOLS`, `JDK17`, `PLATKEY_DIR`.

The platform key is required, not just convenient: Android 9's PackageManager refuses
a non-preinstalled overlay unless it is signed with the platform certificate.

## Config strategy: `values-en/`, not `values/`

**Decision: every translation lives in a locale directory (`values-en`, `values-fr`,
`values-ar`), even where the target keeps its Chinese in the default `values/`.**

How Android 9 picks the value: since Pie, Java `Resources` sit on `AssetManager2`.
An enabled overlay's package joins the target's package group. The idmap maps target
entries to overlay entries by **name**, not by config. `FindEntry()` then walks the
target and every overlay together and keeps the **best-matching configuration across
all of them**. The overlay wins only a tie (same config). So for an en-GB request:

- overlay `en` vs target default → `en` matches better → English shown;
- for a zh-CN request, overlay `en` does not match at all → target's Chinese shown,
  unchanged. The Chinese UI and Chinese voice stay intact;
- `com.ecarx.parking` ships its Chinese **inside its own `values-en`**. Overlay
  `values-en` ties with it and wins the tie. An overlay `values/` would lose, so
  parking stays in `values-en`.

`values/` would also work for en on the other four targets, but it would also replace
the Chinese for a zh-CN user. The validator checks, per string and per locale
(en-GB, fr-FR, ar-EG), that no target config outranks the overlay's.

**Fallback, if needed:** `./build.sh --en-as-default` builds `out/<name>-default.apk`
with `values-en` folded into `values/` for all except parking. Same package names, so
install one or the other, never both. **Test the normal build first.** Only if
`cmd overlay list` shows it enabled after a reboot and the English still does not
appear, try the `-default` variant. That result settles the config question.

## Per overlay

### controlcenter → `com.geely.controlcenter`
All real UI strings: notification centre, gesture guide, quick tiles, toasts.
Voice-command JSON (`description_notification_detail`,
`fa__dialog_close_button_description`) and `sensors_analytics_*` SDK strings are
excluded. `time_format_for_chinese` (a `SimpleDateFormat` pattern) is skipped: no code
reads it. `time_flag_am/pm` are Arabic-only (ص/م); French keeps AM/PM.
**Check:** pull down from the top. The header reads *Notifications*, the empty state
reads *No notifications*, and tile labels read *Sentry mode*, *Boot*, *3D audio* and so on.

### parking → `com.ecarx.parking`
The 20 APA / radar / over-speed toasts, translated literally (safety messages), plus
`app_name` in fr/ar (its default is `360全景`; en already says *Around View Monitor*).
Terms: 全景影像 = *Around view* (matching the app's English name), 超声波雷达 =
*ultrasonic sensors*, 系统无法进入 = *System cannot be activated*.
**Check:** the toasts only appear on real faults or when the speed is too high. Do not
provoke them. Confirm with `cmd overlay list` only. **Never open the 360° camera over
adb.**

### settings → `com.flyme.auto.settings`
Settings is already English (its `values/` is English). Only the three clipped labels
on the *Quick* page, found through the layout (`fb_trip_statistics`, `auto_hold`,
the quick card's `itemTitle`):

| Key | Stock | New en | fr | ar |
|---|---|---|---|---|
| `space_effect` | Spatial sound effects (shown "Spatial s…") | 3D audio | Son 3D | صوت مجسّم |
| `trip_statistics` | Mileage statistics | Trip stats | Trajets | الرحلات |
| `auto_hold_title_live` | Automatic parking | Auto Hold | Auto Hold | التثبيت التلقائي |

*Automatic parking* is a mistranslation: the tile is AUTO HOLD (the (A) icon, and
`auto_hold_title` reads "Auto Hold for Automatic Parking"). The tile fits about 10
characters on one line. The card fits about 11. `space_effect` is also the title of
the sound-space page. Alternative for it: *Spatial FX*. Voice-command strings (`adas_*`,
`vr_*`, `car_control_*` JSON) are untouched in every language.

**Full French and Arabic (2026-09-25).** `values-fr` and `values-ar` now cover every
on-screen string of Settings: 828 fr, 842 ar (fr leaves out the ~14 whose French equals
the English, e.g. *Jazz*, *Bluetooth*, *HUD*). They come from `settings/l10n/`:

```bash
# edit settings/l10n/settings.fr.txt or settings.ar.txt (one `name = text` per line), then:
py settings/l10n/gen.py <Settings .apk or aapt .res.txt>   # writes res/values-fr, res/values-ar
./build.sh settings && py validate.py --targets <dir>
```

- **Left out on purpose:** 178 voice-command entries, the `sensors_analytics_*` SDK
  debug strings, AndroidX/Material library strings (they already have fr/ar), the wake
  word `default_wakeup_word`, and `disable_vts`.
- **Meaning over wording:** Settings' English is often a literal machine translation of
  the Chinese. The translations follow the meaning: *motion* → Sport / رياضي,
  *skylight* → toit ouvrant / فتحة السقف, *open/close* → activer/désactiver, *sure* → OK,
  *standard/dynamics* (range) → Standard/Dynamique.
- **Arabic:** Arabic punctuation, Western digits (as in Algeria), كم/س and ث for units.
  Latin text is kept only for acronyms (ACC, HUD, NFC…), brands, and quoted literals
  such as the USB folder «Lock Car Sound» or the spoken wake words «Hello Geely».
- The two string-arrays are not overlaid: `default_wakeup_words` is the wake word, and
  `light_attr` (close / 10s … 60s) still shows *close* in fr/ar.

**Check:** Settings in French or Arabic (Display → Language), every page.

### cloudauto → `com.geely.gc.cloudautoclient`
**Most of this card cannot be fixed with a string overlay.**
- The title `无界空间` is literal text inside `layout/widget_cloud` in all six
  resolution variants. It is not a string resource.
- The not-logged-in line `立即登录` is a Java literal in
  `CloudWidgetUtils.setAppTips()`.

What the overlay changes: the logged-in and initial subtitle (`widget_tv_title_normal*`,
*Endless fun in the cloud*). `widget_tv_title_guest` is included but the current code
does not read it. Fixing the title needs a layout overlay (fragile) and fixing the
login line needs a code patch. STOCK-UX's advice stands: removing this card from the
row is the better fix. The app also updates itself from `/data`. Overlays map by name,
so they survive updates as long as the names stay the same.

### linkhmi → `com.geely.linkhmi`
Unpaired card: `flymelink_card_tips` (*Any phone, no barriers*; the source is a
marketing line, 突破壁垒，打破手机生态) and the `connection_connect` button (*Connect*).
Paired-phone card: `connect_once` (*Quick connect*). In fr/ar only,
`connection_connected` (its default is already *Connected*). The title *Flyme Link* is
a proper noun. In the paired state the title is the phone's name, set by code. The
subtitle view is `singleLine` with no right constraint, so a subtitle much longer than
~24 characters would run under the Connect button.
**Check:** the second home card.

### systemuiplugin → `com.flyme.auto.systemuiplugin` (dock label)
The dock's `backdesktop` comes from `SmartBarController` in this package, not from the
media centre. Every use of the two strings (read from `sysuiplugin.dump.txt`):
- `updateResource()` stores `smartbar_go_text` in `mGoBackPreString`,
  `smartbar_quit` in `mQuitString`, and `smartbar_home_name` / `smartbar_relax_name` /
  `smartbar_camping_name` as the names of alive entries 1 / 2 / 3.
- `refreshSmartBar()` sets the dock label by **plain concatenation, prefix first**, no
  separator and no format:
  - `mGoBackPreString` + the last app's display name (e.g. "Music");
  - `mGoBackPreString` + an alive name (home, relax or camping space);
  - `mQuitString` + the relax or camping name, when a scene space is active.
- `smartbar_home_name` is never shown on its own. It is also compared with `equals()`
  against a fresh `getString()` of itself, which stays consistent.

So the separator has to live at the end of `smartbar_go_text`, and the text must read
well before an app name too. That rules out French elision (*Retour à l'…*).

| | `smartbar_go_text` | `smartbar_home_name` | Dock reads |
|---|---|---|---|
| en | `Back to ` | `Home` | Back to Home · Back to Music |
| fr | `Retour : ` (no-break space before the colon) | `Accueil` | Retour : Accueil · Retour : Musique |
| ar | `العودة إلى ` | `الرئيسية` | العودة إلى الرئيسية · العودة إلى + app name |

Trailing spaces are kept by quoting in the XML. `validate.py` fails any value of a
concatenated prefix that does not end in a space. zh-CN is untouched. This build's
`zh-rCN` for these keys is already English ("return to" / "desktop"), and the overlay
only adds `en`/`fr`/`ar`. `smartbar_quit` ("quit" + "relax space") has the same missing
separator. It shows only inside scene spaces and is left as is here. The relax and
camping names stay the app's own English in fr/ar. The package is loaded into
SystemUI as a plugin, so the change shows only after a reboot. Whether SystemUI's
plugin context picks up the overlay is the one thing to confirm on the car.
**Check:** the dock's left-hand label after returning from an app or the home screen.

## Owner steps (in the car, parked)

Always pass `-s AB1FRA00043787707`. `<name>` is one of the five overlays. Start with
**controlcenter**.

```bash
# install (to /data; installed overlays start disabled)
adb -s AB1FRA00043787707 install -r overlays/out/controlcenter.apk

# enable
adb -s AB1FRA00043787707 shell cmd overlay enable --user 0 com.coolray.overlay.controlcenter

# verify: [x] next to it, under its target package
adb -s AB1FRA00043787707 shell cmd overlay list
adb -s AB1FRA00043787707 shell dumpsys overlay | grep -A8 coolray

# make the target reload its UI: reboot the head unit
# (faster, but only if you accept a brief restart of that app:
#  adb -s AB1FRA00043787707 shell am force-stop com.geely.controlcenter)

# rollback
adb -s AB1FRA00043787707 shell cmd overlay disable --user 0 com.coolray.overlay.controlcenter
adb -s AB1FRA00043787707 shell pm uninstall com.coolray.overlay.controlcenter
```

| Overlay | Package to enable/disable | What to restart |
|---|---|---|
| controlcenter | `com.coolray.overlay.controlcenter` | reboot (it draws the pull-down; a force-stop leaves no pull-down until it respawns) |
| parking | `com.coolray.overlay.parking` | reboot (`PERSISTENT` app) |
| settings | `com.coolray.overlay.settings` | close and reopen Settings (reboot if still old) |
| cloudauto | `com.coolray.overlay.cloudauto` | reboot (the card updates only when the app pushes a new RemoteViews) |
| linkhmi | `com.coolray.overlay.linkhmi` | reboot (same reason) |
| systemuiplugin | `com.coolray.overlay.systemuiplugin` | reboot (plugin runs inside SystemUI; never force-stop SystemUI) |

Enabling an overlay makes Android push new resources into running processes, but
views already on screen keep their old text until they are rebuilt. That is why
each row above needs a restart.

## Arabic: RTL risks

All six targets declare `android:supportsRtl="true"`. With an Arabic system locale,
Android mirrors their layouts, not only their text. What to check:
- **Mirrored layouts.** Anything built with `start`/`end` flips. Anything with absolute
  `left`/`right` does not. The Flyme Link card uses `alignParentLeft`/`marginLeft`, so
  it stays left-aligned while the text runs RTL. Check that the subtitle does not
  collide with *اتصال*.
- **Mixed direction.** Latin tokens inside Arabic (`P`, `ACC`, `ECU`, `HUD`, `USB`,
  `360°`, `%1d`, *Super Launcher*) are reordered by the bidi algorithm. The order
  was kept simple, but each one needs a look.
- **Mirrored icons.** Arrows and chevrons can end up pointing the wrong way, and
  parking diagrams can be flipped left↔right. Check the 360° camera's own view: it is
  native and does not mirror, but its Android toasts do.
- **Fonts.** `NotoNaskhArabicUI` is present in `/system/fonts`, so glyphs will render.
  Line height is taller than Latin text, so two-line tiles may clip.
  [fonts/](../fonts/README.md) swaps it for IBM Plex Sans Arabic (an even taller line box).
- **Mixed UI.** Most of the system (Settings, launcher) has no Arabic yet, so the
  screen will mix Arabic, English and mirrored layouts until later phases.
- Whether the unit's language picker offers Arabic or French at all is unverified.

## Translation notes

- **UK English, concise.** *Boot*, *Front boot*, *Fuel flap*, *Glovebox*, *Control
  Centre*. Settings itself says "trunk"; switching to *Trunk* is a one-word change if
  consistency with Settings matters more.
- **Reused car terms:** *Sentry mode*, *Parking guard*, *Left/Right child lock*,
  *Live/Map/Wallpaper desktop*, *Camping space*, *Relax space*, *Intelligence* (the
  drive mode), *Super Launcher*, *This feature cannot be used while driving*.
- **P gear:** *only available in P* (fr *en P*, ar *في وضع P*).
- **French:** ` ` before `?` and `:` and inside `20 %`. ASCII apostrophes,
  escaped.
- **Arabic:** Modern Standard Arabic with Arabic punctuation (، ؟).
- **Long labels** (validator warnings): *Passenger ventilation*, *Notification
  settings*, *Smart range extender*. Several Arabic tile labels are also long
  (*إبقاء الطاقة قيد التشغيل*, *التثبيت التلقائي*). Check these on the glass.
- **`smartbar_go_text` / `smartbar_quit`** are prefixes that code joins directly to a
  name. The fr/ar values carry a trailing space in quotes (*Retour : Accueil*).
- **Left alone:** `editor_unable_enter_tips` is already English but broken ("Please
  edit during P-file"). It is out of EN scope. The fr/ar versions are correct.

## Found along the way (not built)

- The dock's `backdesktop` label turned out to be a resource bug. It is now fixed by
  `systemuiplugin/` (above).
- The cloud app's launcher label `app_name` is `无界空间` (a string resource). It is not
  on the card, but it shows in app lists and possibly in the launcher's edit panel.

## Files

- `build.sh`: the build. `validate.py`: the checks. `tools/resdump.py`: parser for
  `aapt dump --values resources` (aapt v1, because `aapt2 dump` fails on the launcher).
- `<name>/AndroidManifest.xml` and `<name>/res/values-{en,fr,ar}/strings.xml`: the
  sources. An XML comment above each entry holds the target's own value (Chinese, or
  English plus zh-rCN), for review.
- `out/` holds the signed APKs and `build/` holds intermediates. Neither is committed
  (`*.apk`, `build/`).
