"""Build the unsigned patched Settings APK from the FACTORY apk.

Every entry is copied from the factory apk byte-for-byte (same data, same compression),
except: classes.dex (replaced by the rebuilt, patched one), classes3.dex (added: the
LanguageHook code) and the old JAR signature files (dropped; apksigner re-signs).
Usage: assemble.py FACTORY.apk PATCHED_classes.dex HOOK_classes.dex OUT_unsigned.apk
"""
import re
import sys
import zipfile

SIG = re.compile(r"^META-INF/([^/]+\.(SF|RSA|DSA|EC)|MANIFEST\.MF)$", re.I)


def main(factory, patched_dex, hook_dex, out):
    src = zipfile.ZipFile(factory)
    names = src.namelist()
    if "classes3.dex" in names:
        sys.exit("ABORT: factory apk already has classes3.dex; hook dex number must change")
    if "classes.dex" not in names or "classes2.dex" not in names:
        sys.exit("ABORT: unexpected dex layout")
    dropped, copied = [], 0
    with zipfile.ZipFile(out, "w") as dst:
        for info in src.infolist():
            if SIG.match(info.filename):
                dropped.append(info.filename)
                continue
            data = open(patched_dex, "rb").read() if info.filename == "classes.dex" else src.read(info)
            zi = zipfile.ZipInfo(info.filename, date_time=info.date_time)
            zi.compress_type = info.compress_type
            zi.external_attr = info.external_attr
            dst.writestr(zi, data)
            copied += 1
        zi = zipfile.ZipInfo("classes3.dex", date_time=(2009, 1, 1, 0, 0, 0))
        zi.compress_type = zipfile.ZIP_STORED
        dst.writestr(zi, open(hook_dex, "rb").read())
    print(f"entries copied {copied} (classes.dex replaced), classes3.dex added, signature files dropped: {dropped}")


if __name__ == "__main__":
    main(*sys.argv[1:5])
