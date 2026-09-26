"""Score transcripts.csv: did each recognizer's text lead to the right car command?

    .venv/Scripts/python.exe -X utf8 bakeoff/score.py [--refs refs.csv] [--lang ar-DZ]

Which command a recording holds comes from refs.csv (columns: file,cmd) or, if
absent, from the leading number of the file name ("03b.m4a" -> command 3).
Command numbers are the owner's recording list (voice/README.md).
Writes bakeoff/out/score.md.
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
    17: [("open_app", {"app": ("nav", "music")})],
    18: [("ac_control", {"action": "set"}), ("window_control", {"action": "unset"})],
    19: [("open_app", {"app": ("spotify", "youtube", "youtube_music")})],
    20: [("media_control", {"next": True})],
}


def entity_ok(ents, key, want):
    if key == "_one_of":
        return any(all(entity_ok(ents, k, v) for k, v in alt.items()) for alt in want)
    got = ents.get(key)
    if isinstance(want, tuple):
        return got in want
    return got == want


def judge(cmds, expected):
    """'full' = right intents and details; 'intent' = right intents only."""
    intents_ok = [c.intent for c in cmds] == [e[0] for e in expected]
    full = intents_ok and all(all(entity_ok(c.entities, k, v) for k, v in e[1].items())
                              for c, e in zip(cmds, expected))
    return full, intents_ok


def cmd_number(file, refs):
    if file in refs:
        return int(refs[file])
    m = re.match(r"\D*(\d+)", Path(file).name)
    return int(m.group(1)) if m else None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--transcripts", type=Path, default=OUT / "transcripts.csv")
    ap.add_argument("--refs", type=Path)
    ap.add_argument("--lang", default="ar-DZ")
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
        if n not in EXPECTED:
            continue
        cmds = parse(r["text"], a.lang)
        full, intent = judge(cmds, EXPECTED[n])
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
    OUT.mkdir(exist_ok=True)
    (OUT / "score.md").write_text("\n".join(summary + [""] + lines) + "\n", encoding="utf-8")
    print("\n".join(summary))
    print(f"\ndetails: {OUT / 'score.md'}")


if __name__ == "__main__":
    main()
