# camera-l10n — translated text for the 360° camera (W4)

The 360° camera view (and, on this car, the reverse-camera view) is drawn by the root daemon
`evsapp`. Its text is baked into PNG files under `/system/etc/automotive/evsapp/`. This directory
builds English, French and Arabic copies of those images and has the scripts to bind-mount one
language over the stock directories at runtime. `/system` is never written: a reboot, or
`rollback.sh`, brings the Chinese images back.

**Status: built and checked on the laptop. Nothing has been deployed.**

```
fetch-inputs.sh   pull stock images + fonts from the car (read-only)  -> orig/, fonts/
build.sh [lang]   src/Gen.java (render) + src/verify.py (check)      -> out/<lang>/, out/contact-<lang>.png
deploy.sh <lang>  owner, parked: copy, label, bind-mount, reload
rollback.sh       unmount (a reboot does the same)
spec/layout.txt   where each text block is and how it is aligned
spec/strings.{zh,en,fr,ar}.txt   source transcription and translations
```

`orig/`, `fonts/` and `out/` are in `.gitignore`. They hold the OEM artwork, the system fonts and
generated PNGs. Tools needed: JDK 17 and Python 3, standard library only. Nothing is downloaded.

## 1. What is live

Evidence comes from the `evsapp` binary: the path tables `Avm_PngFiles` and `Avm_PngFiles_Night`
(148 entries each, with x/y/w/h), `main()` and the `AvmGui` functions. Details are in §3.

| Directory | Used? | When |
|---|---|---|
| `evsapp/avm_ss11_a2/` | **Live** | Day theme: `persist.sys.avm.DAY_NIGHT_MODE` ≠ 2. Used for both the 360° view and the reverse view, because this car runs the AVM configuration. |
| `evsapp/avm_ss11_a2_bk/` | **Live** | Night theme (`_bk` = black). Used when `DAY_NIGHT_MODE` = 2. It is not a backup. The day table also takes its obstacle-distance digits (`avm_obstacle_distance_*`, no text) from here. The property changes by itself during the day: it was 1 at 11:30 and 2 at 16:00 today. |
| `evsapp/rvc_ss11_a2/` | **Not on this car** | Only used when `persist.camera.type` = 0, which is the rear-camera-only trim (`RvcStateControl`). This car has `persist.camera.type` = 2, so `main()` builds `AvmStateControl` only. Not translated and not mounted. |
| `evs_engine/Assets/`, `ecarxp/avmdata/` | No text | The engine assets are the 3D car, guide lines and radar arcs. `ecarxp/avmdata/warning.png` is already English ("Warning! Check your surroundings for safety") and nothing in the EVS binaries references it. |

Each day/night directory has 38 images with text. 27 of them are referenced, so they are live; 11 are
not referenced anywhere in `evsapp` or the `libevs_*` libraries, so they are dead. `rvc_ss11_a2`
has 3 text images, none used on this car. **In total, 54 live text images (27 day + 27 night) are
translated.** Dead images are copied unchanged.

## 2. Inventory and translations (live images; the same file name exists in both day and night directories)

Format: RGBA 8-bit for all of them. "Clear" means a transparent background, with only the glyphs
opaque. Glyph colour was measured from the originals: day `#15191F` at 95 % alpha, night white,
unless stated otherwise.

| File | Size | Background / alpha | Chinese | English | Français | العربية |
|---|---|---|---|---|---|---|
| avm_aerial_text_front.png | 140×60 | day white 60 %, night black 60 %; text `#101010`/white | 前视图 | Front view | Vue avant | المنظر الأمامي |
| avm_aerial_text_rear.png | 140×60 | same | 后视图 | Rear view | Vue arrière | المنظر الخلفي |
| avm_aerial_text_wide_front.png | 140×60 | same | 前轮毂 (front wheel hubs) | Front wheels | Roues avant | العجلات الأمامية |
| avm_aerial_text_wide_rear.png | 140×60 | same | 后轮毂 | Rear wheels | Roues arrière | العجلات الخلفية |
| avm_calibration_button_action.png | 330×80 | opaque blue `#1368FB` | 应用 | Apply | Appliquer | تطبيق |
| avm_calibration_button_auto.png | 496×80 | day white 85 %, night `#15191F` 95 % | 4S全景标定 | Dealer 360° calibration | Calibrage 360° concessionnaire | معايرة 360° لدى الوكيل |
| avm_calibration_button_cancel.png | 586×80 | day blue, night dark | 返回 | Back | Retour | رجوع |
| avm_calibration_button_exit.png | 330×80 | white 85 % / dark | 退出 | Exit | Quitter | خروج |
| avm_calibration_button_mian_exit.png | 496×80 | white 85 % / dark | 退出 | Exit | Quitter | خروج |
| avm_calibration_button_restart.png | 330×80 | opaque blue | 重试 | Retry | Réessayer | إعادة المحاولة |
| avm_calibration_button_version.png | 496×80 | white 85 % / dark | 版本号 | Version | Version | رقم الإصدار |
| avm_calibration_text_auto.png | 209×39 | clear | 4S全景标定 | Dealer calibration ¹ | Calibrage concession | معايرة لدى الوكيل |
| avm_calibration_text_failed.png | 160×56 | clear | 标定失败 | Calibration failed | Échec du calibrage | فشلت المعايرة |
| avm_calibration_text_successful.png | 160×56 | clear | 标定成功 | Calibration successful | Calibrage réussi | نجحت المعايرة |
| avm_calibration_text_version.png | 117×38 | clear | 版本号 | Version | Version | رقم الإصدار |
| avm_camera_error_tip.png | 240×380 | clear; camera icon kept; text black/white 60 % | 该视图无法使用 | This view is unavailable | Cette vue est indisponible | هذا المنظر غير متاح |
| avm_camera_error_tip_all.png | 260×60 | clear; ⚠ kept | ⚠ 全景影像受限 | 360° camera limited | Caméra 360° limitée | كاميرا 360° محدودة |
| avm_camera_error_tip_single.png | 230×60 | clear; ⚠ kept | ⚠ 摄像头受限 | Camera limited | Caméra limitée | الكاميرا محدودة |
| avm_tip_360_limited.png | 260×60 | clear; ⚠ kept | ⚠ 全景影像受限 | 360° camera limited | Caméra 360° limitée | كاميرا 360° محدودة |
| avm_tip_camera_limited.png | 230×60 | clear; ⚠ kept | ⚠ 摄像头受限 | Camera limited | Caméra limitée | الكاميرا محدودة |
| avm_tip_uncalibration.png | 290×60 | clear; ⚠ kept | ⚠ 全景影像未标定 | 360° camera not calibrated | Caméra 360° non calibrée | كاميرا 360° غير معايرة |
| avm_radar_error_all_text.png | 500×60 | clear; ⚠ kept | ⚠ 泊车辅助系统故障，请及时维修 | Parking assist system fault / Please have it repaired promptly | Défaut de l’aide au stationnement / Faites-la réparer rapidement | عطل في نظام المساعدة على الركن / يرجى إصلاحه في أقرب وقت |
| avm_radar_error_front_text.png | 530×60 | clear; ⚠ kept | ⚠ 前泊车辅助系统故障，请及时维修 | Front parking assist system fault / … | Défaut de l’aide au stationnement avant / … | … الركن الأمامي / … |
| avm_radar_error_rear_text.png | 530×60 | clear; ⚠ kept | ⚠ 后泊车辅助系统故障，请及时维修 | Rear parking assist system fault / … | … arrière / … | … الركن الخلفي / … |
| avm_radar_warning_text.png | 106×35 | clear; red `#FF0000` opaque | 请停车 | STOP ² | STOP | توقف |
| avm_tip_normal_warning.png | 1920×144 | opaque; day `#D3DBE5`/`#1F2329`, night `#20272E`/white | 请注意周围环境，确保安全 | Please check your surroundings to ensure safety | Veuillez vérifier les alentours pour votre sécurité | يرجى الانتباه إلى المحيط لضمان السلامة |
| avm_setting_bg.png (7 blocks) | 1920×1080 | opaque; tab has a gradient | 设置 / 全景影像 / 透明车模 / 将车模透明显示方便观察周围环境 / 转向联动 / 速度小于30km/h时拨动转向杆，将开启360全景 / 障碍物触发 / 速度小于15km/h靠近障碍物时自动开启360全景 | Settings / 360° camera / Transparent car model / Shows the car model as transparent so you can see the surroundings / Indicator activation / Below 30 km/h, using the indicator stalk opens the 360° view / Obstacle activation / Below 15 km/h, the 360° view opens automatically near obstacles | see `spec/strings.fr.txt` | see `spec/strings.ar.txt` |

¹ The full string does not fit 209 px legibly next to the 38 px Chinese glyphs, so "360°" is
dropped. The button on the same screen keeps it.
² "Please stop" would need about 16 px in the 106×35 canvas. "STOP" is the usual wording in parking-sensor
displays.

**Not live, left unchanged** (day and night): `avm_calibration.png` 360全景未标定! (360° camera not
calibrated!), `avm_radar_error_close.png` 泊车辅助系统关闭 (Parking assist system off),
`avm_radar_error_f.png` 前泊车辅助系统故障, `avm_radar_error_fr.png` 泊车辅助系统故障,
`avm_radar_error_r.png` 后泊车辅助系统故障, `avm_setting_hill_start_assist.png` 上坡辅助 /
坡道行驶时自动开启360全景 (Hill assist / Opens the 360° view automatically on slopes),
`avm_setting_steering_linkage.png`, `avm_setting_transparent_car_model.png`,
`avm_setting_dock.png` 全景影像, `avm_steering_linkage_bg.png` 转向联动, `avm_setting_text.png` 设置.
**Not used on this car:** `rvc_ss11_a2/rvc_text_radar_cover.png` 后泊车雷达可能被遮挡，请清理
(Rear parking sensors may be blocked. Please clean them.), `rvc_text_radar_failure.png`
后泊车辅助系统故障，请及时维修, and `rvc_ss11_a2/avm_radar_warning_text.png` 请停车. The progress
digits, "%" and "cm" images are already language-neutral.

## 3. How evsapp loads the images: reload is needed, restart is not

These are the addresses in `/system/bin/evsapp`, disassembled with the NDK `llvm-objdump`.

- **Loaded on demand, then cached.** `AvmGui::DrawPNGTex` (0xabb8) checks `avmPngStatus[id]`. If
  the entry is 0, it calls `createTextureFromPng(path)`, taking the path from the day or night table,
  then keeps the GL texture and sets the flag. Nothing is read at startup, and no PNG file stays
  open: `/proc/315/fd` shows none.
- **The cache is cleared only by `AvmGui::setCurrentTheme`** (0xaa10), which runs
  `memset(avmPngStatus,0,…)`. It is called from two places:
  1. The `AvmRenderView` constructor (0xdc60). That runs once per process, because
     `AvmStateControl::updateLoop` always asks `configureEvsPipeline(1)`.
  2. `AvmRenderView::drawLayout` (0x11124), on every frame drawn, **if `persist.sys.avm.DAY_NIGHT_MODE`
     changed**. A value of 2 selects night, anything else selects day.

  So after a bind-mount, images that were already shown stay cached in the old language. They reload
  (a) when evsapp restarts, or (b) when the theme property changes while the 360° view is on screen.
  `deploy.sh` uses (b) by default: it flips the property to the other theme and back within 4 s. No
  process is restarted. The cache also refreshes by itself at the next natural day/night switch, and
  both themes are translated.
- **Mount visibility.** evsapp, evsengine, init and `adb shell` share one mount namespace
  (`mnt:[4026531840]`), so evsapp sees the bind mount at once. evsapp is started at `on init`,
  before `/data` exists, so the mount cannot be made before evsapp starts. It has to be redone after
  every boot.
- **No override path.** All paths are absolute literals in the tables. No property, environment
  variable or config file changes the base directory: `engine_config.json` only describes cameras.
  The only other path is the fallback `/system/etc/automotive/evs/avm_image_placeholder.png`, which
  is also on `/system` and missing on this car. The bind-mount is therefore the only route that does
  not write to `/system`.
- **Why a complete, valid directory matters.** In `createTextureFromPng` (0x1d140), a missing file
  falls back to the missing placeholder, then passes a NULL `FILE*` to `fread`. Any PNG that is not
  8-bit RGB or RGBA returns NULL, and the caller dereferences it. Either case crashes **evsapp, which
  also draws the reverse camera on this car**. For that reason `deploy.sh` mounts complete copies of
  both directories, and `verify.py` checks that every file is present and that each changed image
  keeps its size, uses RGBA-8 and is not interlaced. Textures use GL_NEAREST with straight alpha, so
  images keep the stock canvas size.
- **SELinux.** The stock files and directories are `u:object_r:system_file:s0`, `root:root`,
  `0644`/`0755`. evsapp runs enforcing as `u:r:evsapp:s0`. The copy on `/data` gets the same owner,
  mode and label. The `su` domain of `adb shell` is permissive: the loaded policy's permissive map
  contains only `su`. So `mount` and `chcon` from adb are allowed, and the mount is not what SELinux
  checks for evsapp.

## 4. Style and generator

- **Font.** `fonts.xml` sets `sans-serif` to **Inter**, the system UI Latin face that Flyme renders
  with. Weights used: Regular for body text and messages, Medium for buttons, view labels and
  setting titles, Bold for the settings heading and STOP. Arabic uses **Noto Naskh Arabic UI**
  Regular or Bold, the system's compact Arabic fallback, with Inter for digits, "°" and "/". All six
  fonts were pulled read-only from `/system/fonts`.
- **Measured, not guessed.** For each text block in `spec/layout.txt`, `Gen.java` finds the Chinese
  glyph box, its colour and alpha, and its height inside a search rectangle that excludes icons. It
  erases only that box: to transparent on clear backgrounds, or by per-row interpolation from the
  pixels on either side on opaque, semi-transparent and gradient backgrounds. It then draws the
  translation in the measured colour. Size: Latin text is 0.95 × the Chinese glyph height, Arabic
  1.10 ×. Latin cap height, or the Arabic lam-to-yeh extent, is centred on the Chinese glyph centre.
  Lines are left-aligned at the stock x, or centred on the stock centre. Long text first shrinks to
  62 % at most, or splits onto two lines where the canvas allows. If it still does not fit, **the
  build fails; text is never clipped**. `render-log.tsv` records the measured and chosen sizes.
- **Arabic.** Java2D `TextLayout` handles shaping through HarfBuzz and the bidi algorithm, with
  run direction RTL. Letters join correctly, checked on zoomed renders. A separate check lays out
  every Arabic string and confirms the words run right to left. Java's bidi left "°" at the RTL
  level and printed "°360", so the generator wraps number+degree in LRE/PDF, and the check now
  confirms "360°" in every string. Western digits and كم/س are used. Two-line Arabic blocks share
  their right edge. The stock layouts are left-to-right and are not mirrored: each Arabic line starts
  at the stock x.
- **Checks.** `verify.py` has its own PNG decoder, so it needs no Pillow. For all three sets it
  confirms: all 263 files are present; 209 are byte-identical to stock; 54 changed images keep
  their size and are RGBA-8, not interlaced; and every changed pixel lies inside the text rectangles.
  This also confirms that pixels outside the text, such as icons, bars and gradients, are identical
  to stock. It writes `orig.md5` (the stock set this was built from) and `files.md5`.
- **Review.** `out/contact-en.png`, `contact-fr.png` and `contact-ar.png` put each stock image on the
  left and the translation on the right, on the theme's own background colour. Large canvases are
  cropped to the changed area.

## 5. Deploying (owner, in the car)

Conditions: **parked on level ground, gear P, parking brake on, engine running.** The head unit
must stay up, and you shift to R at the end. One language at a time.

```
./build.sh en                      # laptop
./deploy.sh en --dry-run           # read-only checks; safe any time
./deploy.sh en                     # the real thing
```

What `deploy.sh <lang>` does:

1. Runs `verify.py` on `out/<lang>`.
2. **Aborts** if any of these is true: adb is not root; `persist.camera.type` ≠ 2; evsapp is not
   running; something is already mounted under `…/evsapp/`; **the md5 of every stock file on the car
   differs from `orig.md5`** (for example after a firmware update); the stock label is not
   `system_file`; `/data` has less than 20 MB free.
3. Asks for confirmation that the car is parked.
4. Pushes both complete directories to `/data/local/camera-l10n/<lang>/`. Sets them to
   `chown root:root`, `0755`/`0644`, and `chcon -R u:object_r:system_file:s0`. Then checks the md5
   of every file and every label on the car.
5. Runs `mount -o bind` and then `mount -o remount,bind,ro` over `avm_ss11_a2` and
   `avm_ss11_a2_bk`. It checks `/proc/mounts`, the md5 of a translated file read through the
   `/system` path, and the label of the mount point.
6. Reload. By default it asks you to open the 360° view with the car's own button, then flips
   `DAY_NIGHT_MODE` to the other value and back. The text should change on screen.
   `--reload-only` repeats just this step. `--reload=restart` runs `stop evsapp; start evsapp`
   instead. **That restarts the reverse-camera drawer, so use it only if the flip does not work.**
   `--reload=none` leaves the cache as it is.
7. **Check the reverse camera immediately.** Close the 360° view with its ✕. With your foot on the
   brake, shift to R while the car is stationary. The camera image and guide lines must appear at
   once, now with translated labels. Then shift back to P. If the image is missing, black or frozen,
   or evsapp's pid changed: run `./rollback.sh` and restart the car.

The mount does not persist across reboots. After every head-unit restart the Chinese images are
back; run `./deploy.sh <lang>` again, parked.

**Rollback.** `./rollback.sh` unmounts both directories, falling back to a lazy unmount, checks
that the stock file is visible, and offers the same theme flip to drop the cached translations.
`--purge` also deletes `/data/local/camera-l10n`. **A reboot of the head unit restores the stock
images as well.** To switch language, run `rollback.sh` and then `deploy.sh <other>`.

## 6. Risks and open points

- **The reverse camera shares evsapp.** A crash there means no reverse image until init restarts
  it, and a bad file would crash it again. Mitigations: complete directories, format and md5 checks
  before mounting, a read-only mount, reload by the theme flip rather than a restart, and a reverse
  check straight after. Never deploy while moving or away from P.
- **Not tested on the car.** The loading behaviour comes from disassembly, not observation. The
  first deploy should use `--dry-run`, then the real run with the owner watching both views.
- **`--reload=restart`.** Whether the EVS HAL (`android.hardware.automotive.evs@1.0-service`)
  cleanly hands the cameras to a restarted evsapp has not been verified. If the reverse camera does
  not come back, restart the car.
- **Theme flip.** It writes `persist.sys.avm.DAY_NIGHT_MODE` twice and ends on the original value.
  If another component sets it at the same moment, the theme can end up wrong until the next
  natural switch. The script warns if the final value differs.
- **Firmware updates** can change the images or the paths. The md5 pre-check then refuses to
  deploy; re-run `fetch-inputs.sh` and `build.sh`.
- **Fit.** Some strings are smaller than the Chinese: the "Front wheels" label is 19–21 px against
  a 25.6 px nominal. Long messages use two lines in 60 px canvases. Review the contact sheets
  before deploying.
- **Arabic** renders reliably: shaping, joining and order were checked. It keeps the stock
  left-to-right layout, which is not mirrored. The icons stay on the left, and single lines start
  next to them. A native speaker should review the wording.
- **Unused text** is not translated: `rvc_ss11_a2` and the 11 unreferenced images. If a future firmware makes the rear-camera-only path live (`persist.camera.type`
  = 0), `rvc_ss11_a2` would need translating, and `deploy.sh` would refuse to run anyway.
