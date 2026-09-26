#!/usr/bin/env python3
"""Independent check of a generated set (stdlib only: own PNG decoder, no Pillow).

    py src/verify.py <lang> [camera-l10n dir]

Fails (exit 1) unless, for out/<lang>/:
  * every stock file of avm_ss11_a2/ and avm_ss11_a2_bk/ is present, and nothing else;
  * files without text changes are byte-identical to the stock files;
  * changed files keep the stock width/height, 8-bit RGBA (colour type 6), no interlace
    (evsapp's loader only accepts colour types 2 and 6 at 8 bits; anything else is a NULL
    texture and a crash of the reverse-camera daemon);
  * changed pixels lie only inside the rectangles listed in regions.txt.
Writes out/<lang>/orig.md5 (what the set was built from - deploy.sh checks the car against it)
and out/<lang>/files.md5 (what deploy.sh pushes).
"""
import hashlib, os, struct, sys, zlib

DIRS = ["avm_ss11_a2", "avm_ss11_a2_bk"]


def md5(p):
    return hashlib.md5(open(p, "rb").read()).hexdigest()


def decode(path):
    d = open(path, "rb").read()
    if d[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not a PNG")
    i, idat, ihdr = 8, b"", None
    while i < len(d):
        n = struct.unpack(">I", d[i:i + 4])[0]
        t = d[i + 4:i + 8]
        body = d[i + 8:i + 8 + n]
        if zlib.crc32(t + body) & 0xffffffff != struct.unpack(">I", d[i + 8 + n:i + 12 + n])[0]:
            raise ValueError("bad CRC in " + t.decode("latin1"))
        if t == b"IHDR":
            ihdr = struct.unpack(">IIBBBBB", body)
        elif t == b"IDAT":
            idat += body
        i += 12 + n
    w, h, bd, ct, _, _, il = ihdr
    if bd != 8 or ct not in (2, 6) or il != 0:
        return ihdr, None
    bpp = 4 if ct == 6 else 3
    raw = zlib.decompress(idat)
    stride = w * bpp
    out = bytearray(h * stride)
    prev = bytearray(stride)
    p = 0
    for y in range(h):
        f = raw[p]; p += 1
        line = bytearray(raw[p:p + stride]); p += stride
        for x in range(stride):
            a = line[x - bpp] if x >= bpp else 0
            b = prev[x]
            c = prev[x - bpp] if x >= bpp else 0
            if f == 1: line[x] = (line[x] + a) & 255
            elif f == 2: line[x] = (line[x] + b) & 255
            elif f == 3: line[x] = (line[x] + ((a + b) >> 1)) & 255
            elif f == 4:
                pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
                pr = a if pa <= pb and pa <= pc else (b if pb <= pc else c)
                line[x] = (line[x] + pr) & 255
            elif f != 0:
                raise ValueError("bad filter")
        out[y * stride:(y + 1) * stride] = line
        prev = line
    if ct == 2:  # expand to RGBA for comparison
        rgba = bytearray(w * h * 4)
        for k in range(w * h):
            rgba[4 * k:4 * k + 3] = out[3 * k:3 * k + 3]; rgba[4 * k + 3] = 255
        out = rgba
    return ihdr, bytes(out)


def main():
    lang = sys.argv[1]
    root = os.path.abspath(sys.argv[2] if len(sys.argv) > 2 else ".")
    out = os.path.join(root, "out", lang)
    regions = {}
    for line in open(os.path.join(out, "regions.txt"), encoding="utf-8"):
        if line.startswith("#") or not line.strip():
            continue
        f, *r = line.split()
        regions.setdefault(f, []).append(tuple(map(int, r)))
    errors, changed, same = [], 0, 0
    orig_lines, out_lines = [], []
    for d in DIRS:
        o_names = sorted(os.listdir(os.path.join(root, "orig", d)))
        n_names = sorted(n for n in os.listdir(os.path.join(out, d)))
        if o_names != n_names:
            errors.append(f"{d}: file list differs (missing {set(o_names) - set(n_names)}, extra {set(n_names) - set(o_names)})")
        for n in o_names:
            rel = f"{d}/{n}"
            op, np_ = os.path.join(root, "orig", d, n), os.path.join(out, d, n)
            orig_lines.append(f"{md5(op)}  {rel}")
            if not os.path.exists(np_):
                continue
            out_lines.append(f"{md5(np_)}  {rel}")
            if rel not in regions:
                if md5(op) != md5(np_):
                    errors.append(f"{rel}: changed but has no text region")
                same += 1
                continue
            (oh, opx), (nh, npx) = decode(op), decode(np_)
            if nh[0:2] != oh[0:2]:
                errors.append(f"{rel}: size {nh[0]}x{nh[1]} != stock {oh[0]}x{oh[1]}")
            if nh[2] != 8 or nh[3] != 6 or nh[6] != 0:
                errors.append(f"{rel}: format depth={nh[2]} colour={nh[3]} interlace={nh[6]} (need 8/6/0)")
            if opx is None or npx is None:
                errors.append(f"{rel}: could not decode"); continue
            w, h = oh[0], oh[1]
            rects = regions[rel]
            bad = diff = 0
            for y in range(h):
                row = y * w * 4
                if opx[row:row + w * 4] == npx[row:row + w * 4]:
                    continue
                for x in range(w):
                    k = row + 4 * x
                    if opx[k:k + 4] != npx[k:k + 4]:
                        diff += 1
                        if not any(x0 <= x < x1 and y0 <= y < y1 for x0, y0, x1, y1 in rects):
                            bad += 1
            if bad:
                errors.append(f"{rel}: {bad} changed pixels outside the text regions")
            changed += 1
            print(f"  ok  {rel:52s} {w}x{h} RGBA8  {diff} px changed, all inside text regions")
    open(os.path.join(out, "orig.md5"), "w", newline="\n").write("\n".join(orig_lines) + "\n")
    open(os.path.join(out, "files.md5"), "w", newline="\n").write("\n".join(out_lines) + "\n")
    print(f"{lang}: {changed} translated images, {same} files byte-identical to stock")
    if errors:
        print("ERRORS:\n  " + "\n  ".join(errors)); sys.exit(1)
    print("verify OK")


if __name__ == "__main__":
    main()
