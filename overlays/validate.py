"""Validate the W1 overlays against their target apps. Offline; never touches the car.

    py overlays/validate.py --targets <dir-with-target-apks-or-dumps> [--variant default]

<dir> holds, per overlay, `<short>.apk` (pulled from the car, read-only) or a ready
`<short>.res.txt` (`aapt dump --values resources`). Built overlays are read from
overlays/out/. Exit code 1 on any error; warnings do not fail.

Checks: package/target/hasCode in the built manifest; every overlaid string exists
in the target; configs are values-en/-fr/-ar only; the overlay wins resolution for
en-GB / fr-FR / ar-EG over the target's own configs; format specifiers, \\n and
HTML tags identical to the target's value; no CJK; source XML apostrophes/quotes
escaped; Arabic uses Arabic punctuation and no stray Latin words; French is not
left in English; voice-command strings untouched; launcher-whitelist/ is read,
never written.
"""
import argparse
import os
import re
import subprocess
import sys
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.dont_write_bytecode = True
sys.path.insert(0, os.path.join(HERE, "tools"))
import resdump  # noqa: E402

OVERLAYS = {  # short -> target package
    "controlcenter": "com.geely.controlcenter",
    "parking": "com.ecarx.parking",
    "settings": "com.flyme.auto.settings",
    "cloudauto": "com.geely.gc.cloudautoclient",
    "linkhmi": "com.geely.linkhmi",
    "systemuiplugin": "com.flyme.auto.systemuiplugin",
    "launcher": "com.flyme.auto.launcher",   # strings only; the whitelist array is launcher-whitelist's
    "map": "com.geely.map",
    "music": "com.flyme.auto.music",
    "hvac": "com.flyme.auto.hvac",
    "customize": "com.flyme.auto.customize",
    "connsettings": "com.flyme.auto.connectivitysettings",
    "systemui": "com.android.systemui",
}
ALIASES = {"systemuiplugin": ["sysuiplugin"]}  # other names a target dump may carry
# Prefixes the app joins straight onto another string (SmartBarController): they must
# end in a separator or the words run together ("backdesktop").
CONCAT_PREFIX = {"smartbar_go_text", "smartbar_quit"}
SDK = os.environ.get("ANDROID_SDK_ROOT", r"C:\Users\Orbitech\AppData\Local\Android\Sdk")
AAPT = os.path.join(SDK, "build-tools", "34.0.0", "aapt.exe")
AAPT2 = os.path.join(SDK, "build-tools", "35.0.0", "aapt2.exe")

CJK = re.compile(r"[\u3400-\u9fff\uf900-\ufaff\u3000-\u303f\uff00-\uffef]")
# No space or comma flags: they are never used in these apps, and allowing them turns
# prose like "20% or" / "20%, it" into fake placeholders that a translation cannot keep.
FMT = re.compile(r"%(?:\d+\$)?[-#+0(<]*\d*(?:\.\d+)?[a-zA-Z%]")
TAG = re.compile(r"</?[a-zA-Z][^>]*>")
VOICE = re.compile(r"^\s*\{\s*\"?data\"?\s*:")
LATIN_WORD = re.compile(r"[A-Za-z][A-Za-z.]*")
# Latin tokens allowed inside Arabic text (acronyms, gear letter, proper nouns)
AR_LATIN_OK = {"ACC", "ECU", "HUD", "USB", "P", "Super", "Launcher", "Flyme", "Link", "HiCar", "CarPlay", "3D",
               "ICC", "ESC", "ESP", "HDC", "NFC", "EQ", "FM", "VIN", "OTA", "OFF", "D", "wav",
               "Galaxy", "Meizu", "Kingston", "SanDisk", "Samsung", "HP", "Lenovo",
               "QQ", "VIP", "SD", "HQ", "SQ", "QR", "Geely", "APK", "SDK", "dex", "Google", "PIN", "IP", "MAC"}
# «…» marks a literal kept verbatim on purpose (a USB folder name, a spoken wake word)
AR_QUOTED = re.compile(r"«[^»]*»")
# French values allowed to equal the English ones
FR_SAME_OK = {"Auto", "Auto Hold", "Performance", "h", "min", "Flyme Link"}
REQ = {"en": ("en", "GB"), "fr": ("fr", "FR"), "ar": ("ar", "EG")}

errors, warnings = [], []


def err(m):
    errors.append(m)


def warn(m):
    warnings.append(m)


def load_target(short, tdir):
    for base in [short, OVERLAYS[short]] + ALIASES.get(short, []):
        txt = os.path.join(tdir, base + ".res.txt")
        if os.path.exists(txt):
            return resdump.parse(txt)
        apk = os.path.join(tdir, base + ".apk")
        if os.path.exists(apk):
            return resdump.parse_apk(apk, AAPT)
    sys.exit("no %s.apk or %s.res.txt in %s" % (short, short, tdir))


def cfg_score(cfg, lang, region):
    """Rough Android 7+ locale ranking for one request; None = does not match."""
    if cfg == "(default)":
        return 0
    if cfg.startswith("b+"):
        parts = cfg.split("+")[1:]
        if parts[0] != lang:
            return None
        return 3 if len(parts) > 1 and parts[1] == "001" and lang == "en" and region != "US" else 1
    m = re.match(r"^([a-z]{2,3})(?:-r([A-Z]{2}))?$", cfg)
    if not m or m.group(1) != lang:
        return None
    if m.group(2) is None:
        return 2
    return 4 if m.group(2) == region else 1


def best(cfgs, lang, region):
    scored = [(cfg_score(c, lang, region), c) for c in cfgs]
    scored = [s for s in scored if s[0] is not None]
    return max(scored) if scored else (None, None)


def fmt_sig(s):
    return (Counter(FMT.findall(s)), s.count("\n"), Counter(TAG.findall(s)))


def check_source_escaping(short):
    res = os.path.join(HERE, short, "res")
    for d in sorted(os.listdir(res)):
        p = os.path.join(res, d, "strings.xml")
        if not os.path.exists(p):
            continue
        for n, line in enumerate(open(p, encoding="utf-8"), 1):
            m = re.search(r"<string name=\"[^\"]+\">(.*)</string>", line)
            if not m:
                continue
            body = m.group(1)
            if len(body) >= 2 and body[0] == '"' and body[-1] == '"':
                body = body[1:-1]
            body = body.replace("\\\\", "")
            if re.search(r"(?<!\\)'", body) or re.search(r"(?<!\\)\"", body):
                err("%s/%s/strings.xml:%d unescaped quote or apostrophe" % (short, d, n))


def manifest_info(apk):
    out = subprocess.run([AAPT, "dump", "xmltree", apk, "AndroidManifest.xml"],
                         capture_output=True, text=True, encoding="utf-8").stdout
    pkg = re.search(r'A: package="([^"]+)"', out)
    tgt = re.search(r'android:targetPackage\([^)]*\)="([^"]+)"', out)
    hascode = re.search(r"android:hasCode\([^)]*\)=\(type 0x12\)0x0\b", out)
    return (pkg and pkg.group(1), tgt and tgt.group(1), bool(hascode))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--targets", default=os.environ.get("COOLRAY_TARGETS", os.path.join(HERE, "targets")))
    ap.add_argument("--variant", choices=["en", "default"], default="en")
    a = ap.parse_args()
    suffix = "-default" if a.variant == "default" else ""
    table_rows = []

    for short, target in OVERLAYS.items():
        apk = os.path.join(HERE, "out", short + suffix + ".apk")
        if not os.path.exists(apk):
            err("%s: %s not built" % (short, apk))
            continue
        pkg, tgt, nocode = manifest_info(apk)
        if pkg != "com.coolray.overlay." + short:
            err("%s: package is %s" % (short, pkg))
        if tgt != target:
            err("%s: targetPackage is %s, expected %s" % (short, tgt, target))
        if not nocode:
            err("%s: hasCode is not false" % short)
        check_source_escaping(short)
        d2 = subprocess.run([AAPT2, "dump", "resources", apk], capture_output=True,
                            text=True, encoding="utf-8").stdout
        if "Package name=com.coolray.overlay.%s id=7f" % short not in d2:
            err("%s: aapt2 dump does not show package com.coolray.overlay.%s" % (short, short))
        n2 = len(re.findall(r"^\s+resource 0x7f\S+ string/", d2, re.M))

        cache = os.path.join(HERE, "build", short + suffix)
        os.makedirs(cache, exist_ok=True)
        ov = resdump.parse_apk(apk, AAPT, cache_dir=cache)
        if n2 != len(ov):
            err("%s: aapt2 sees %d strings, aapt %d" % (short, n2, len(ov)))
        tg = load_target(short, a.targets)
        if tg.package != target:
            err("%s: target dump is %s" % (short, tg.package))
        counts = Counter()
        for (rtype, name), ocfgs in sorted(ov.items()):
            where = "%s:%s/%s" % (short, rtype, name)
            if (rtype, name) not in tg:
                err(where + " not in target")
                continue
            tcfgs = tg[(rtype, name)]
            src = tcfgs.get("(default)")
            if isinstance(src, str) and VOICE.search(src):
                err(where + " is a voice-command string")
            allowed = {"en", "fr", "ar"} | ({"(default)"} if suffix else set())
            for cfg, val in ocfgs.items():
                if cfg not in allowed:
                    err("%s unexpected config %s" % (where, cfg))
                    continue
                lang = "en" if cfg == "(default)" else cfg
                counts[lang] += 1
                if not isinstance(val, str):
                    err("%s[%s] not a plain string" % (where, cfg))
                    continue
                if name in CONCAT_PREFIX and not val[-1:].isspace():
                    err("%s[%s] is joined to a name by code; must end with a space: %r" % (where, cfg, val))
                if CJK.search(val):
                    err("%s[%s] still has CJK: %r" % (where, cfg, val))
                if isinstance(src, str) and fmt_sig(src) != fmt_sig(val):
                    err("%s[%s] placeholders/newlines/tags differ: %r vs %r" % (where, cfg, src, val))
                # resolution: overlay must beat every target config for this request
                l, r = REQ[lang]
                ts, tc = best(tcfgs, l, r)
                os_, _ = best(ocfgs, l, r)
                if ts is not None and os_ < ts:
                    err("%s[%s] loses to target config %s under %s-%s" % (where, cfg, tc, l, r))
                if lang == "ar":
                    if re.search(r"[,;?]", val):
                        err("%s[ar] Latin punctuation: %r" % (where, val))
                    stray = [w for w in LATIN_WORD.findall(AR_QUOTED.sub("", FMT.sub("", val)))
                             if w.rstrip(".") not in AR_LATIN_OK]
                    if stray:
                        err("%s[ar] Latin words %s" % (where, stray))
                if lang == "fr":
                    en = ocfgs.get("en") or ocfgs.get("(default)") or (src if isinstance(src, str) else None)
                    if val == en and val not in FR_SAME_OK:
                        err("%s[fr] identical to English: %r" % (where, val))
                if lang == "en" and isinstance(src, str) and len(src) <= 6 and len(val) > 18:
                    warn("%s[en] long label: %r (source %r)" % (where, val, src))
        table_rows.append((short, target, counts))

    # launcher-whitelist: read-only cross-check, never written
    lw = os.path.join(HERE, "launcher-whitelist", "AndroidManifest.xml")
    if os.path.exists(lw):
        man = open(lw, encoding="utf-8").read()
        if "com.flyme.auto.launcher" not in man:
            warn("launcher-whitelist manifest does not target the launcher")
    # A second overlay on the launcher is fine as long as it only holds strings: the
    # whitelist array must have exactly one owner, or the two overlays cancel each other.
    lo = os.path.join(HERE, "launcher", "res")
    if os.path.isdir(lo):
        for d in os.listdir(lo):
            for f in os.listdir(os.path.join(lo, d)):
                if f != "strings.xml":
                    err("launcher/res/%s/%s: the launcher strings overlay may hold strings.xml only" % (d, f))

    print("%-14s %-30s %5s %5s %5s" % ("overlay", "target", "en", "fr", "ar"))
    for short, target, c in table_rows:
        print("%-14s %-30s %5d %5d %5d" % (short, target, c["en"], c["fr"], c["ar"]))
    for w in warnings:
        print("WARN  " + w)
    for e in errors:
        print("ERROR " + e)
    print("%d error(s), %d warning(s)" % (len(errors), len(warnings)))
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
