# Arabic font: IBM Plex Sans Arabic

Makes **IBM Plex Sans Arabic** the Arabic font everywhere on the IHU624G: Settings,
launcher, Control Center, notifications, and every other app, in any system language.
Latin text keeps the stock **Inter**.

```bash
cd fonts
./arabic-font.sh stage      # copy to /data on the car; safe while driving
./arabic-font.sh try        # parked, in P: use it until the next reboot
./arabic-font.sh install    # keep it (writes /system/etc/fonts.xml)
./arabic-font.sh status
./arabic-font.sh rollback   # parked: back to stock Noto Naskh Arabic
```

`try` and `rollback` restart the Android UI (zygote). The screen went dark for **14 s**
on the car; Bluetooth audio reconnected by itself, and the app on screen has to be
reopened. Both refuse to run unless the drive card reads P and the speed is 0.

**Status: installed on the car, 2026-09-26.** The same steps as `try` then `install`,
run by hand while a passenger worked and the driver agreed to the restart.
`system_server` maps all four Plex files, and `/system/etc/fonts.xml` matches the
staged copy.

## How it works

Android 9 reads `/system/etc/fonts.xml` once, in zygote, and every app inherits the
loaded fonts. There is no per-user or `/data` font path on this firmware, and a Runtime
Resource Overlay cannot add fonts. The Latin family `sans-serif` is Inter, which has no
Arabic, so every Arabic character falls through to the first `und-Arab` fallback family.

The change adds one family, ahead of the stock ones:

```xml
<!-- coolray-arabic-font begin: … -->
<family lang="und-Arab">
    <font weight="400" style="normal">IBMPlexSansArabic-Regular.ttf</font>
    <font weight="500" style="normal">IBMPlexSansArabic-Medium.ttf</font>
    <font weight="600" style="normal">IBMPlexSansArabic-SemiBold.ttf</font>
    <font weight="700" style="normal">IBMPlexSansArabic-Bold.ttf</font>
</family>
<!-- coolray-arabic-font end -->
```

- **No `variant`**, so Minikin scores it equal to Noto Naskh for both compact and
  elegant text, and the earlier family wins the tie.
- **Four weights.** Flyme uses `sans-serif-medium` heavily. Stock Noto has only 400 and
  700, so medium Arabic text was drawn at 400 next to Inter Medium. It now gets Plex Medium.
- **Noto Naskh stays** after it, for any Arabic-script character Plex lacks.
- **Latin is unaffected.** Plex Sans Arabic also contains Latin glyphs, but Minikin always
  takes a character from the first family (Inter) when that family has it.

What `/system` gains, in full: four new files in `/system/fonts` and the marked block in
`fonts.xml`. Noto Naskh is not touched. Removing the block gives back the stock file
byte for byte; `stage` checks this before pushing anything.

## Why `/system` is written here

[STOCK-UX.md](../docs/STOCK-UX.md) says not to edit `/system` in place, because verified
boot might reject it. Measured on 2026-09-26:

- `/system` has already been modified by the Community Pack: Google apps and
  permissions in `/system/etc`, Vosk and ONNX libraries in `/system/lib64`, all dated
  after the factory build. The unit has booted normally since.
- `/system` is mounted straight from `mmcblk0p41`, read-write, with no `dm-*` device.
  The `verify` flag appears only in the `recoveryonly` fstab entries. Nothing checks
  `/system` blocks at runtime.

So an in-place write survives a reboot. The real risk is a `fonts.xml` that zygote cannot
parse: every boot would stop at the logo, and fixing it would need USB adb. Hence the two
steps. `try` copies the four fonts (unused until `fonts.xml` lists them) and
**bind-mounts** the patched `fonts.xml` from `/data`, which a reboot removes. Only after
the UI has come back up using Plex does `install` copy that same file into `/system`.

## What to check on the screen

- **Line height.** Plex's line box is 1.50 em. Noto Naskh UI's is 1.36 em and Inter's
  1.21 em. Apps built for Android 9 grow a line to fit the fallback font, so Arabic
  lines are about 10% taller than before. Look at two-line tiles in Control Center,
  Settings' *Quick* page and the home cards.
- **Digits.** Western digits in Arabic text come from Inter. Arabic-Indic digits and `،`
  `؟` come from Plex.
- **WebView** reads `fonts.xml` itself, so it follows the same change.

## Files

- `ibm-plex-sans-arabic/`: the four TTFs, unmodified, from Google Fonts
  ([google/fonts `ofl/ibmplexsansarabic`](https://github.com/google/fonts/tree/main/ofl/ibmplexsansarabic)),
  with `OFL.txt` and `SHA256SUMS`. © 2019 IBM Corp., SIL Open Font License 1.1. The OFL
  reserves the name *Plex*, so the files are used as they are, not re-cut (for instance,
  to tighten the line height).
- `arabic-font.sh`: the whole procedure.
- On the car: `/data/local/coolray-fonts/` holds the staged files and the stock
  `fonts.xml.stock`. `rollback` deletes it.
