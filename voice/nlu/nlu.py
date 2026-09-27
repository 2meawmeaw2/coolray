"""Reference command parser: text from the recognizer -> intents + entities.

The Android app runs a Kotlin port of this file over the same lexicon JSON, so
anything tested here behaves the same in the car. Keep the two in step.

Replaces the Russian app's ActionModel + RussianEntityExtractor + RussianNumberParser
with one language-neutral engine; everything language-specific is in lexicon/*.json.

Term syntax (lexicon strings are regexes over *normalized* text):
  plain      matches at the start of a word; Arabic-script terms also accept the
             proclitics و ف ب ل ك and the article ال / ل in front, or French la written
             onto a loanword (لاكليم = la clim, as Omnilingual spells it; الاكليم)
  leading *  matches inside a word too: the recognizer glues words (طفيلكليم, لعكليم)
  trailing _ the word must end there            (حل_ does not match حلو)
  leading ^  must be the first word of the utterance
  leading =  no proclitics accepted
"""
import json
import re
import unicodedata
from dataclasses import dataclass, field
from pathlib import Path

LEXICON_DIR = Path(__file__).resolve().parent / "lexicon"

_AR_FOLD = str.maketrans({
    # ظ -> ض: the same sound in Darija, and Omnilingual writes either (الظوء for الضوء)
    "ة": "ه", "ى": "ي", "ڨ": "ق", "ظ": "ض", "گ": "ك", "ک": "ك", "پ": "ب", "ڤ": "ف", "چ": "ج", "ژ": "ز",
    "ی": "ي", "ـ": None, "ء": None,
    **{chr(0x0660 + i): str(i) for i in range(10)},   # Arabic-Indic digits
    **{chr(0x06F0 + i): str(i) for i in range(10)},   # Persian digits
})
_ARABIC = re.compile(r"[؀-ۿ]")


def fold(s: str) -> str:
    """Character folding shared by text and lexicon terms."""
    s = unicodedata.normalize("NFD", s.lower())
    s = "".join(c for c in s if unicodedata.category(c) != "Mn")  # accents, harakat, hamza marks
    return s.translate(_AR_FOLD)


def normalize(text: str) -> str:
    s = fold(text)
    s = re.sub(r"(?<=\d)[.,](?=\d)", "\x00", s)          # keep 20.5 / 20,5
    s = re.sub(r"[^\w%\x00]+", " ", s).replace("\x00", ".")
    s = s.replace("_", " ")
    return re.sub(r"\s+", " ", s).strip()


def compile_term(term: str) -> str:
    anchored = term.startswith("^")
    term = term.lstrip("^")
    bare = term.startswith("=")
    term = term.lstrip("=")
    infix = term.startswith("*")
    term = term.lstrip("*")
    word_end = term.endswith("_")
    if word_end:
        term = term[:-1]
    term = fold(term)
    pre = "^" if anchored else "" if infix else "(?:^| )"
    if _ARABIC.search(term) and not bare and not infix:
        pre += "(?:[وفبلك])?(?:الا|ال|لا|ل)?"
    return pre + "(?:" + term + ")" + ("(?= |$)" if word_end else "")


class Terms:
    """Any-of list of terms, compiled to one regex."""

    def __init__(self, terms):
        self.terms = list(terms or [])
        self.rx = re.compile("|".join(compile_term(t) for t in self.terms)) if self.terms else None

    def __call__(self, text: str) -> bool:
        return bool(self.rx and self.rx.search(text))

    def __bool__(self):
        return bool(self.terms)


class Rule:
    """Intent trigger: `any` terms, or every group of one `all` combo."""

    def __init__(self, spec):
        self.any = Terms(spec.get("any"))
        self.all = [[Terms(g) for g in combo] for combo in spec.get("all", [])]

    def __call__(self, text):
        return self.any(text) or any(all(g(text) for g in combo) for combo in self.all)


def _merge(base: dict, extra: dict) -> dict:
    """Deep merge for lexicon includes: lists concatenate, dicts merge, scalars keep base."""
    out = dict(base)
    for k, v in extra.items():
        if k not in out:
            out[k] = v
        elif isinstance(out[k], list) and isinstance(v, list):
            out[k] = out[k] + [x for x in v if x not in out[k]]
        elif isinstance(out[k], dict) and isinstance(v, dict):
            out[k] = _merge(out[k], v)
    return out


def load_raw(lang: str) -> dict:
    raw = json.loads((LEXICON_DIR / f"{lang}.json").read_text(encoding="utf-8"))
    for inc in raw.get("include", []):
        inc_raw = load_raw(inc)
        inc_raw.pop("intent_order", None)      # the including language decides priority
        raw = _merge(raw, inc_raw)
    return raw


@dataclass
class Command:
    text: str
    intent: str | None
    entities: dict = field(default_factory=dict)

    def __str__(self):
        return f"{self.intent} {self.entities}  <- {self.text!r}"


class Lexicon:
    def __init__(self, lang: str):
        raw = load_raw(lang)
        self.lang = lang
        self.raw = raw
        n = raw["numbers"]
        self.num_words = {fold(k): v for k, v in n["words"].items()}
        self.num_mult = {fold(k): v for k, v in n.get("multipliers", {}).items()}
        self.num_joiners = {fold(j) for j in n.get("joiners", [])}
        self.joiner_prefixes = [fold(p) for p in n.get("joiner_prefixes", [])]
        self.num_weak = {fold(w) for w in n.get("weak", [])}
        self.half = Terms(n.get("half_after_number", []))
        self.strong_sep = [fold(s) for s in raw.get("separators", {}).get("strong", [])]
        self.weak_sep = [fold(s) for s in raw.get("separators", {}).get("weak", [])]
        self.order = raw["intent_order"]
        self.intents = {k: Rule(v) for k, v in raw["intents"].items()}
        self.actions = {k: Terms(v) for k, v in raw["actions"].items()}
        self.intent_actions = {i: {a: Terms(t) for a, t in acts.items()}
                               for i, acts in raw.get("intent_actions", {}).items()}
        e = raw["entities"]
        self.ent = {k: Terms(v) for k, v in e.items()}
        self.slots = {i: {k: Terms(v) for k, v in s.items()} for i, s in raw.get("slots", {}).items()}
        self.apps = {k: Terms(v) for k, v in raw.get("apps", {}).items()}
        self.speech_prefix = [fold(p) for p in raw.get("speech_prefixes", [])]
        self.promote = raw.get("promote", {})

    # ---- numbers -------------------------------------------------------------
    def words_to_digits(self, text: str) -> str:
        """'واحد و عشرين' -> '21', 'vingt deux' -> '22', 'twenty two and a half' -> '22.5'."""
        toks = text.split()
        out, i = [], 0
        while i < len(toks):
            val, j = self._read_number(toks, i)
            if j == i:
                out.append(toks[i])
                i += 1
                continue
            # '20 و نص', and '20 درجة و نص' / 'vingt et un degrés et demi' with the unit in between
            unit = []
            if j < len(toks) and (self.ent["degree"](toks[j]) or self.ent["percent"](toks[j])):
                unit = [toks[j]]
            rest = " ".join(toks[j + len(unit):j + len(unit) + 4])
            m = self.half.rx.match(rest) if self.half else None
            if m:
                val += 0.5
                j += len(unit) + len(m.group(0).split())
            else:
                unit = []
            out.append(str(int(val)) if val == int(val) else str(val))
            out.extend(unit)
            i = j
        return " ".join(out)

    def _num_token(self, t):
        if re.fullmatch(r"\d+(?:\.\d+)?", t):
            return float(t)
        return self.num_words.get(t)

    def _joined_num(self, t):
        """A number word, also with a joiner glued on ('وعشرين')."""
        v = self._num_token(t)
        for p in self.joiner_prefixes:
            if v is None and t.startswith(p):
                v = self._num_token(t[len(p):])
        return v

    def _read_number(self, toks, i):
        """Longest number phrase starting at toks[i]. Parts are summed (units + tens in
        either order), 'quatre vingt' multiplies, joiners ('و', 'et', 'and') and a
        joiner glued to the next word ('وعشرين') are skipped. A phrase made only of
        weak words ('un' in 'un peu') is not a number."""
        cur, j, used = 0.0, i, []
        while j < len(toks):
            t = toks[j]
            # 'واحد دو عشرين': Omnilingual writes the و of 'wahed u 3ashrin' as دو (deux);
            # between a unit and a tens word it is the joiner ('فان دو' stays 22)
            if used and t in self.num_joiners and cur < 10 and j + 1 < len(toks)                     and (self._joined_num(toks[j + 1]) or 0) >= 10:
                j += 1
                continue
            if used and t in self.num_mult and 1 < cur < 10:
                cur *= self.num_mult[t]
                used.append(t)
                j += 1
                continue
            v = self._num_token(t)
            if v is None and used:
                for p in self.joiner_prefixes:
                    if t.startswith(p) and self._num_token(t[len(p):]) is not None:
                        v = self._num_token(t[len(p):])
                        break
            if v is not None:
                cur += v
                used.append(t)
                j += 1
                continue
            if used and t in self.num_joiners and j + 1 < len(toks) and self._num_token(toks[j + 1]) is not None:
                j += 1
                continue
            break
        if not used or all(u in self.num_weak for u in used):
            return 0, i
        return cur, j

    # ---- parsing -------------------------------------------------------------
    def intent_of(self, text):
        for name in self.order:
            if self.intents[name](text):
                return name
        return None

    def action_of(self, text, intent):
        for act, terms in self.intent_actions.get(intent, {}).items():
            if terms(text):
                return act
        for act in ("increase", "decrease", "set", "unset"):
            if self.actions[act](text):
                return act
        return None

    def _unglue(self, text):
        """'وسكر الطاقات' -> 'و سكر الطاقات' when what follows the و is a command word."""
        glue = [s for s in self.weak_sep if len(s) == 1]
        toks = text.split()
        for k in range(1, len(toks)):
            t = toks[k]
            for g in glue:
                rest = t[len(g):]
                if t.startswith(g) and len(rest) > 1 and (self.action_of(rest, None) or self.intent_of(rest)):
                    toks[k] = g + " " + rest
                    break
        return " ".join(toks)

    def split(self, text):
        parts = [self._unglue(text)]
        for sep in self.strong_sep:
            parts = [p for part in parts for p in re.split(rf"(?:^| ){re.escape(sep)}(?= |$)", part)]
        pieces = []
        for part in parts:
            chunks = [part]
            for sep in self.weak_sep:
                chunks = [c for ch in chunks for c in re.split(rf" {re.escape(sep)} ", ch)]
            # a weak split only stands if the right side can act on its own
            merged = []
            for ch in chunks:
                ch = ch.strip()
                if merged and not (self.intent_of(ch) or self.action_of(ch, None)):
                    merged[-1] += " " + ch
                else:
                    merged.append(ch)
            pieces.extend(merged)
        return [p.strip() for p in pieces if p.strip()]

    def entities(self, text, intent):
        e = {}
        m = re.search(r"\d+(?:\.\d+)?", text)
        if m:
            v = float(m.group(0))
            e["value"], e["unit"] = (int(v) if v == int(v) else v), "number"
        if self.ent["degree"](text):
            e["unit"] = "degree"
        elif self.ent["percent"](text):
            e["unit"] = "percent"
        act = self.action_of(text, intent)
        if act:
            e["action"] = act
        for key, val in (("max", 100), ("min", 1), ("mid", 50)):
            if self.ent[key](text):
                e["value"], e["unit"] = val, "percent"
                break
        pos = direction = None
        if self.ent["front"](text):
            pos = "front"
        elif self.ent["rear"](text):
            pos = "rear"
        if self.ent["right"](text):
            direction = "right"
        elif self.ent["left"](text):
            direction = "left"
        if self.ent["all"](text):
            pos = pos or "both"
            direction = direction or "both"
        if pos:
            e["position"] = pos
        if direction:
            e["direction"] = direction
        if self.ent["abit"](text) and "value" not in e:
            e["abit"] = True
        for name, terms in self.slots.get(intent, {}).items():
            if terms(text):
                e[name] = True
        if intent == "open_app":
            for app, terms in self.apps.items():
                if terms(text):
                    e["app"] = app
                    break
        return e

    def parse(self, raw_text: str) -> list[Command]:
        text = self.words_to_digits(normalize(raw_text))
        cmds, prev = [], None
        for part in self.split(text):
            intent = self.intent_of(part) or prev
            ent = self.entities(part, intent)
            if "action" not in ent and cmds and "action" in cmds[-1].entities:
                ent["action"] = cmds[-1].entities["action"]      # 'طفي الريح والكليم'
            intent = self._promote(intent, ent)
            if intent == "play_text":
                ent["speech"] = self._strip_prefix(raw_text)
            cmds.append(Command(part, intent, ent))
            prev = intent
        return cmds

    def _promote(self, intent, ent):
        """'turn the A/C to 22' names no temperature word, but 22 can only be a setpoint."""
        # 'زيد الكليم' / 'more A/C' asks for more air, not for the A/C switch
        if intent == "ac_control" and ent.get("action") in ("increase", "decrease") and "value" not in ent:
            return "change_fan_speed"
        rule = self.promote.get(intent)
        if rule and "value" in ent and rule["min"] <= ent["value"] <= rule["max"] and ent.get("unit") in ("number", "degree"):
            ent["unit"] = "degree"
            ent.setdefault("action", "set")
            if ent["action"] not in ("set", "increase", "decrease"):
                ent["action"] = "set"
            return rule["to"]
        return intent

    def _strip_prefix(self, raw):
        t = raw.strip()
        low = fold(t)
        for p in self.speech_prefix:
            if low.startswith(p):
                return t[len(p):].strip(" ,:")
        return t


_CACHE = {}


def parse(text: str, lang: str) -> list[Command]:
    if lang not in _CACHE:
        _CACHE[lang] = Lexicon(lang)
    return _CACHE[lang].parse(text)


if __name__ == "__main__":
    import sys
    lang = sys.argv[1]
    for line in (sys.argv[2:] or sys.stdin):
        for c in parse(line, lang):
            print(c)
