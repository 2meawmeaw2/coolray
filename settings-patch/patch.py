"""Apply the LanguageHook call site to Flyme Settings' DisplayFragment.smali.

One line, right after the stock super.onViewCreated(view, bundle) call:
    invoke-static {p1}, Lcom/coolray/settings/LanguageHook;->attach(Landroid/view/View;)V
p1 is still the page's root view there; the method only reuses the register afterwards.

Refuses to run unless the anchor matches exactly once, inside onViewCreated, with p1 untouched
before it, so a different Settings build fails loudly instead of being patched blindly.
A file that already carries the hook is rejected.
"""
import re
import sys

HOOK = "Lcom/coolray/settings/LanguageHook;"
METHOD = ".method public onViewCreated(Landroid/view/View;Landroid/os/Bundle;)V"

ANCHOR = (
    "    invoke-super {p0, p1, p2}, Lcom/flyme/auto/settings/base/BaseFragment;"
    "->onViewCreated(Landroid/view/View;Landroid/os/Bundle;)V\n"
)
PATCH = ANCHOR + (
    "\n"
    f"    invoke-static {{p1}}, {HOOK}->attach(Landroid/view/View;)V\n"
)


def main(path):
    text = open(path, encoding="utf-8").read()
    if not text.startswith(".class public Lcom/flyme/auto/settings/fragment/display/DisplayFragment;"):
        sys.exit("ABORT: not DisplayFragment.smali")
    if HOOK in text:
        sys.exit("ABORT: already patched")

    n = text.count(ANCHOR)
    if n != 1:
        sys.exit(f"ABORT: super.onViewCreated anchor found {n} times, expected 1")
    at = text.index(ANCHOR)
    starts = list(re.finditer(r"^\.method .*$", text[:at], re.M))
    if not starts or starts[-1].group(0) != METHOD:
        sys.exit(f"ABORT: anchor is in {starts[-1].group(0) if starts else None!r}, expected onViewCreated")
    before = text[starts[-1].end():at]
    if "p1" in before or "invoke-" in before:
        sys.exit("ABORT: onViewCreated does something before the super call; p1 may not be the view")

    text = text.replace(ANCHOR, PATCH)
    open(path, "w", encoding="utf-8", newline="\n").write(text)
    print("patched: DisplayFragment.onViewCreated -> LanguageHook.attach(view)")


if __name__ == "__main__":
    main(sys.argv[1])
