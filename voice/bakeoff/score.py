"""Score transcripts.csv: did each recognizer's text lead to the right car command?

    .venv/Scripts/python.exe -X utf8 bakeoff/score.py [--refs refs.csv] [--lang ar-DZ]

Which command a recording holds comes from refs.csv (columns: file,cmd), which
make_refs.py builds for car takes (they are named by time), or, with no refs.csv,
from the leading number of the file name ("03b.m4a" -> command 3).
Command numbers are the owner's recording list (voice/README.md); a refs.csv cmd of "3=21"
means command 3 said with 21 instead of its listed number.
Writes bakeoff/out/score.md (--out to change).
"""
import argparse
import csv
import re
import sys
from collections import defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "nlu"))
from nlu import parse  # noqa: E402

OUT = Path(__file__).resolve().parent / "out"
ANY = object()

# command number -> expected commands; a tuple lists acceptable values, None = may be absent
EXPECTED = {
    1: [("ac_control", {"action": "set"})],
    2: [("ac_control", {"action": "unset"})],
    3: [("change_ac_temp", {"value": 22})],
    4: [("change_ac_temp", {"action": ("increase", "decrease")})],
    5: [("change_fan_speed", {"action": "increase"})],
    6: [("change_fan_speed", {"dir_windscreen": True})],
    7: [("window_control", {"action": "set", "direction": ("left", None), "position": ("front", None)})],
    8: [("window_control", {"action": "unset"})],
    9: [("window_control", {"action": "set", "_one_of": [{"abit": True}, {"value": 50}]})],
    10: [("window_control", {"action": "set", "sunroof": True})],
    11: [("seat_heat", {"action": "set", "direction": ("left", None)})],
    12: [("seat_massage", {"action": ("set", None)})],
    13: [("trunk_control", {"action": "set"})],
    14: [("exterior_light_control", {"action": "set"})],
    15: [("screen_brightness", {"action": "increase"})],
    16: [("drive_mode", {"_one_of": [{"sport": True}, {"eco": True}]})],
    17: [("open_app", {"app": "nav"})],
    18: [("ac_control", {"action": "set"}), ("window_control", {"action": "unset"})],
    19: [("open_app", {"app": "youtube"})],
    # 20 (next song) dropped 2026-09-27: the product plays no music
    21: [("change_ac_temp", {"value": 18})],
    22: [("change_ac_temp", {"value": 25})],
    23: [("change_fan_speed", {"value": 3})],
    24: [("exterior_light_control", {"action": "set", "fog": True})],
    25: [("fuel_door_open", {})],
    26: [("trunk_control", {"action": "unset"})],
    27: [("exterior_light_control", {"action": "unset"})],
}


def entity_ok(ents, key, want):
    if key == "_one_of":
        return any(all(entity_ok(ents, k, v) for k, v in alt.items()) for alt in want)
    got = ents.get(key)
    if isinstance(want, tuple):
        return got in want
    return got == want


def judge(cmds, expected):
    """'full' = right intents and details; 'intent' = right intents only.
    What the car would do counts: a command said twice in one take ("X و X") runs once, and
    parts that parse to nothing do nothing."""
    kept = []
    for c in cmds:
        if c.intent and not (kept and (kept[-1].intent, kept[-1].entities) == (c.intent, c.entities)):
            kept.append(c)
    cmds = kept
    intents_ok = [c.intent for c in cmds] == [e[0] for e in expected]
    full = intents_ok and all(all(entity_ok(c.entities, k, v) for k, v in e[1].items())
                              for c, e in zip(cmds, expected))
    return full, intents_ok


def cmd_number(file, refs):
    if refs:   # car takes are named by time: only refs.csv knows their command
        return refs.get(file)
    m = re.match(r"\D*(\d+)", Path(file).name)
    return m.group(1) if m else None


def expected_for(ref):
    """'3' -> EXPECTED[3]; '3=21' -> command 3 with the value 21."""
    if not ref:
        return None
    n, _, value = str(ref).partition("=")
    exp = EXPECTED.get(int(n))
    if exp and value:
        v = float(value)
        exp = [(i, {**e, "value": int(v) if v == int(v) else v}) for i, e in exp]
    return exp


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--transcripts", type=Path, default=OUT / "transcripts.csv")
    ap.add_argument("--refs", type=Path)
    ap.add_argument("--lang", default="ar-DZ")
    ap.add_argument("--out", type=Path, default=OUT / "score.md")
    a = ap.parse_args()

    refs = {}
    if a.refs:
        with open(a.refs, encoding="utf-8-sig") as fh:
            refs = {r["file"]: r["cmd"] for r in csv.DictReader(fh)}
    with open(a.transcripts, encoding="utf-8-sig") as fh:
        rows = list(csv.DictReader(fh))

    per_model = defaultdict(lambda: {"n": 0, "full": 0, "intent": 0, "secs": 0.0, "audio": 0.0})
    lines = ["| file | cmd | model | transcript | parsed | ok |", "|---|---|---|---|---|---|"]
    for r in rows:
        n = cmd_number(r["file"], refs)
        expected = expected_for(n)
        if not expected:
            continue
        cmds = parse(r["text"], a.lang)
        full, intent = judge(cmds, expected)
        s = per_model[r["model"]]
        s["n"] += 1
        s["full"] += full
        s["intent"] += intent
        s["secs"] += float(r["seconds"])
        s["audio"] += float(r["audio_seconds"])
        parsed = "; ".join(f"{c.intent} {c.entities}" for c in cmds) or "—"
        mark = "✅" if full else ("🟡" if intent else "❌")
        lines.append(f"| {r['file']} | {n} | {r['model']} | {r['text']} | {parsed} | {mark} |")

    summary = ["| model | commands right | intent right | laptop time / audio time |", "|---|---|---|---|"]
    for m, s in sorted(per_model.items(), key=lambda kv: -kv[1]["full"]):
        summary.append(f"| {m} | {s['full']}/{s['n']} | {s['intent']}/{s['n']} | {s['secs'] / max(s['audio'], 1e-9):.2f} |")
    a.out.parent.mkdir(parents=True, exist_ok=True)
    a.out.write_text("\n".join(summary + [""] + lines) + "\n", encoding="utf-8")
    print("\n".join(summary))
    print(f"\ndetails: {a.out}")


if __name__ == "__main__":
    main()
