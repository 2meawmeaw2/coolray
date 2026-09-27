"""Phrase -> expected commands. Run: .venv/Scripts/python.exe -X utf8 nlu/test_nlu.py

Cases live in cases.json so the app's Java port (NluTest) checks the very same list.
Each case lists the expected commands in order; only the entities named are checked.
Darija cases are spelled the way the recognizers write them.
Also checks examples.json, the command list on the app's screen: every phrase shown there
must parse to what it says (intent, and action where given).
"""
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from nlu import parse  # noqa: E402

CASES = json.loads((HERE / "cases.json").read_text(encoding="utf-8"))
EXAMPLES = json.loads((HERE / "examples.json").read_text(encoding="utf-8"))


def check_examples():
    """[phrase, 'intent:action+intent'] -> how many phrases do not parse that way."""
    bad = n = 0
    for lang in ("ar-DZ", "fr", "en"):
        for group in EXAMPLES["groups"]:
            for text, want in EXAMPLES[lang][group]:
                n += 1
                got = [c for c in parse(text, lang) if c.intent]
                wants = [w.split(":") for w in want.split("+")]
                ok = len(got) == len(wants) and all(
                    c.intent == w[0] and (len(w) == 1 or c.entities.get("action") == w[1])
                    for c, w in zip(got, wants))
                if not ok:
                    bad += 1
                    print(f"EXAMPLE [{lang}] {text}")
                    print(f"     want {want}")
                    print(f"     got  {[(c.intent, c.entities) for c in got]}")
    print(f"{n - bad}/{n} examples parse as listed")
    return bad


def main():
    bad = 0
    for case in CASES:
        got = parse(case["text"], case["lang"])
        want = case["expect"]
        ok = len(got) == len(want) and all(
            c.intent == w["intent"] and all(c.entities.get(k) == v for k, v in w["entities"].items())
            for c, w in zip(got, want))
        if not ok:
            bad += 1
            print(f"FAIL [{case['lang']}] {case['text']}")
            print(f"     want {want}")
            for c in got:
                print(f"     got  {c.intent} {c.entities}")
    print(f"\n{len(CASES) - bad}/{len(CASES)} passed")
    bad += check_examples()
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
