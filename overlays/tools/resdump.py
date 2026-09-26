"""Parse `aapt dump --values resources` (aapt v1) output.

aapt v1 is used on purpose: `aapt2 dump` refuses the stock launcher
("failed to find resource name for overlayable resource").

    table = parse(path)                 # or parse_apk(apk, aapt)
    table[("string", "guide_next")]     # -> {"(default)": "下一步", ...}
    table[("array", "all_aicy_widget_whitelist")]["(default)"]  # -> [..]

String values are un-escaped the way aapt v1 escaped them
(ResTable::normalizeForOutput: backslash, newline, double quote).
A bag (array/plurals/style) becomes a list of its item values, in order.
Non-string values are kept as the raw text after the type tag.
"""
import os
import re
import subprocess
from collections import defaultdict

_CFG = re.compile(r"^\s+config (.+):\s*$")
_RES = re.compile(r"^\s+resource (0x[0-9a-f]+) ([^:]+):([^/]+)/(\S+?): (.*)$")
_VAL = re.compile(r'^\s+\((string8|string16)\) "(.*)"\s*$')
_OTHER = re.compile(r"^\s+\(([a-z0-9]+)\) (.*)$")
_ITEM = re.compile(r'^\s+#\d+ \(Key=(0x[0-9a-f]+)\): (?:\((string8|string16)\) "(.*)"|\(([a-z0-9]+)\) (.*))\s*$')
_PARENT = re.compile(r"^\s+Parent=")
_PKG = re.compile(r"^\s+Package \d+ id=(0x[0-9a-f]+) name=(\S+)")


def unescape(s):
    out, i = [], 0
    while i < len(s):
        c = s[i]
        if c == "\\" and i + 1 < len(s):
            n = s[i + 1]
            out.append({"n": "\n", "\\": "\\", '"': '"'}.get(n, "\\" + n))
            i += 2
            continue
        out.append(c)
        i += 1
    return "".join(out)


class Table(dict):
    """(type, name) -> {config: value}; also .ids[(type, name)] and .package."""

    def __init__(self):
        super().__init__()
        self.ids = {}
        self.package = None


def parse(path):
    table = Table()
    cfg = None
    cur = None        # (type, name) awaiting a single value
    bag = None        # (type, name) whose items follow
    with open(path, encoding="utf-8", errors="replace") as f:
        for line in f:
            m = _PKG.match(line)
            if m and table.package is None:
                table.package = m.group(2)
                continue
            m = _CFG.match(line)
            if m:
                cfg, cur, bag = m.group(1).strip(), None, None
                continue
            m = _RES.match(line)
            if m:
                rid, _pkg, rtype, name, rest = m.groups()
                key = (rtype, name)
                table.ids[key] = rid
                table.setdefault(key, {})
                if rest.startswith("<bag>"):
                    bag, cur = key, None
                    table[key][cfg] = []
                else:
                    cur, bag = key, None
                continue
            if cur is not None:
                m = _VAL.match(line)
                if m:
                    table[cur][cfg] = unescape(m.group(2))
                else:
                    m = _OTHER.match(line)
                    if m:
                        table[cur][cfg] = ("(%s)" % m.group(1), m.group(2))
                cur = None
                continue
            if bag is not None:
                if _PARENT.match(line):
                    continue
                m = _ITEM.match(line)
                if m:
                    if m.group(3) is not None:
                        table[bag][cfg].append(unescape(m.group(3)))
                    else:
                        table[bag][cfg].append(("(%s)" % m.group(4), m.group(5)))
                    continue
                bag = None
    return table


def parse_apk(apk, aapt, cache_dir=None):
    """Dump an APK with aapt v1 (cached next to it or in cache_dir) and parse."""
    base = os.path.splitext(os.path.basename(apk))[0]
    cache_dir = cache_dir or os.path.dirname(apk)
    txt = os.path.join(cache_dir, base + ".res.txt")
    if not os.path.exists(txt) or os.path.getmtime(txt) < os.path.getmtime(apk):
        with open(txt, "wb") as out:
            subprocess.run([aapt, "dump", "--values", "resources", apk],
                           stdout=out, check=True)
    return parse(txt)


# en-GB lookup order used on the car (Android 7+ locale fallback:
# en-GB -> en-001 -> en -> no locale). Only configs that carry no other
# qualifier are considered: these dumps have no string overrides by
# density/orientation that matter for this.
EN_GB_ORDER = ["en-rGB", "b+en+001", "en", "(default)"]


def resolve_en_gb(cfgs):
    for c in EN_GB_ORDER:
        if c in cfgs:
            return c, cfgs[c]
    return None, None
