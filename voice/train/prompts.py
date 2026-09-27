"""Sentences the owner reads aloud for fine-tuning; what is read is the transcript.

    .venv/Scripts/python.exe -X utf8 train/prompts.py      # checks every line, writes train/prompts.tsv

Spelling rules (the model learns to write exactly this, so keep to them when adding lines):
Arabic letters only, French words included (الكليم, الطوا); numbers in Algerian Arabic,
never French (ثلاثة و عشرين, not فان تروا: the owner); the owner's Algiers
spelling where it differs (التاقة, not الطاقة; اغلق, not سكر; لاكليم, not الكليم: lines 1-113
were recorded before the owner said so and keep the old words, by the owner's choice); numbers as words
(اثنين و عشرين: in a number Algiers says اثنين, not زوج); the article written ال even when "la" is said; no diacritics.
No music commands: the product does not play music (Quran and adhkar come later).
The owner's words (2026-09-27), for every new line: اغلق (not سكر), لاكليم, التاقة / التاقات,
الطوا (sunroof), لامال (trunk, also الكوفر), الغطا تاع ليصانص (the fuel flap; the car cannot
open البوشون), الفار (headlights), الفيوزة (position lights), شغل الضو تاع الضباب (fog lights),
حل يوتوب, دير الفونتيلاتور على ثلاثة (fan level), و between two commands (not من بعد),
no fillers like ياخو.
About a fifth are ordinary sentences, not commands, so the model keeps writing what it hears
instead of learning to hear commands everywhere. Every command line must parse to its
expected intent (and action) and every chat line to nothing, or this script says which.
"""
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "nlu"))
from nlu import parse  # noqa: E402

TEMPS = {16: "سطاش", 17: "سبعطاش", 18: "ثمنطاش", 19: "تسعطاش", 20: "عشرين", 21: "واحد و عشرين",
         22: "اثنين و عشرين", 23: "ثلاثة و عشرين", 24: "ربعة و عشرين", 25: "خمسة و عشرين",
         26: "ستة و عشرين", 27: "سبعة و عشرين", 28: "ثمنية و عشرين"}

COMMANDS = [
    # A/C
    ("شعل الكليم", "ac_control:set"), ("طفي الكليم", "ac_control:unset"),
    ("شعلي الكليم", "ac_control:set"), ("طفيلي الكليم", "ac_control:unset"),
    ("حل الكليم", "ac_control:set"), ("سكر الكليم", "ac_control:unset"),
    ("شعل الكليماتيزور", "ac_control:set"), ("طفي الكليماتيزور", "ac_control:unset"),
    ("شعل الكليم خويا", "ac_control:set"), ("طفي الكليم من فضلك", "ac_control:unset"),
    ("نحي الكليم", "ac_control:unset"), ("الكليم شعلها", "ac_control:set"),
    # temperature
    *[(f"دير الكليم على {w}", "change_ac_temp:set") for w in TEMPS.values()],
    ("دير الكليم على واحد و عشرين و نص", "change_ac_temp:set"),
    ("دير الكليم على اثنين و عشرين درجة", "change_ac_temp:set"),
    ("حط الكليم على ثمنطاش", "change_ac_temp:set"),
    ("دير الحرارة على عشرين و نص", "change_ac_temp:set"),
    ("حط الكليم على اثنين و عشرين", "change_ac_temp:set"),
    ("حط الكليم على ثلاثة و عشرين", "change_ac_temp:set"),
    ("سخن شوية", "change_ac_temp:increase"), ("برد شوية", "change_ac_temp:decrease"),
    ("زيد درجة", "change_ac_temp:increase"), ("نقص درجة", "change_ac_temp:decrease"),
    ("زيد في الحرارة", "change_ac_temp:increase"), ("نقص الحرارة", "change_ac_temp:decrease"),
    ("راني بردان", "change_ac_temp:increase"), ("زيد زوج درجات", "change_ac_temp:increase"),
    # fan and air direction
    ("زيد الريح", "change_fan_speed:increase"), ("نقص الريح", "change_fan_speed:decrease"),
    ("زيد الفونتيلاتور", "change_fan_speed:increase"), ("نقص الفونتيلاتور", "change_fan_speed:decrease"),
    ("نقص الريح شوية", "change_fan_speed:decrease"), ("دير الفونتيلاتور على ثلاثة", "change_fan_speed"),
    ("دير الريح على الباربريز", "change_fan_speed"), ("دير الهوا على الرجلين", "change_fan_speed"),
    ("دير الهوا على الوجه", "change_fan_speed"), ("دير الريح لفوق", "change_fan_speed"),
    ("دير الريح لتحت", "change_fan_speed"), ("زيد الكليم", "change_fan_speed:increase"),
    # windows, sunroof, shade
    ("حل التاقة تاعي", "window_control:set"), ("سكر التاقة تاعي", "window_control:unset"),
    ("حل التاقة تاع جنبي", "window_control:set"), ("سكر التاقة تاع جنبي", "window_control:unset"),
    ("حل التاقة شوية", "window_control:set"), ("حل التاقة للنص", "window_control:set"),
    ("حل التاقات قاع", "window_control:set"), ("سكر التاقات قاع", "window_control:unset"),
    ("حل التاقة اللور اليمين", "window_control:set"), ("حل التاقة اللور اليسار", "window_control:set"),
    ("سكر التاقات اللور", "window_control:unset"), ("طلع التاقة", "window_control:unset"),
    ("هبط التاقة", "window_control:set"), ("هبط التاقة تاعي شوية", "window_control:set"),
    ("حل الطوا", "window_control:set"), ("سكر الطوا", "window_control:unset"),
    ("حل الطوا للنص", "window_control:set"), ("حل الريدو", "window_control:set"),
    ("سكر الريدو", "window_control:unset"),
    # seats, glass heating, massage
    ("سخن الكرسي تاعي", "seat_heat:set"), ("سخن الكرسي تاع جنبي", "seat_heat:set"),
    ("طفي الشوفاج تاع الكرسي", "seat_heat:unset"), ("سخن الكراسي قاع", "seat_heat:set"),
    ("برد الكرسي تاعي", "seat_ventilation:set"), ("شعل الفونتيلاسيون تاع الكرسي", "seat_ventilation:set"),
    ("سخن الزاج اللور", "seat_heat:set"), ("سخن الباربريز", "seat_heat:set"),
    ("سخن المرايات", "seat_heat:set"), ("شعل الماساج", "seat_massage:set"),
    # body
    ("حل الكوفر", "trunk_control:set"), ("سكر الكوفر", "trunk_control:unset"),
    ("حل لامال", "trunk_control:set"), ("حل الغطا تاع ليصانص", "fuel_door_open"),
    ("حل الريزيرفوار", "fuel_door_open"),
    # lights and screen
    ("شعل الضو", "exterior_light_control:set"), ("طفي الضو", "exterior_light_control:unset"),
    ("شعل الفار", "exterior_light_control:set"), ("طفي الفار", "exterior_light_control:unset"),
    ("شعل الكود", "exterior_light_control:set"), ("شغل الضو تاع الضباب", "exterior_light_control:set"),
    ("طفي الضو تاع الضباب", "exterior_light_control:unset"), ("شعل الفيوزة", "exterior_light_control:set"),
    ("شعل الضو تاع الداخل", "light_control:set"), ("طفي الضو تاع الداخل", "light_control:unset"),
    ("شعل البلافوني", "light_control:set"),
    ("ضوي الشاشة", "screen_brightness:increase"), ("ظلم الشاشة", "screen_brightness:decrease"),
    ("نقص الضو تاع الاكران", "screen_brightness:decrease"), ("زيد الضو تاع الاكران", "screen_brightness:increase"),
    ("دير الشاشة اوتوماتيك", "screen_brightness"),
    # drive mode (read-only on this car, but the words should still be heard)
    ("دير مود سبور", "drive_mode"), ("دير مود ايكو", "drive_mode"),
    ("دير مود كونفور", "drive_mode"), ("دير مود نورمال", "drive_mode"),
    # apps
    ("حل الخريطة", "open_app"), ("حل ويز", "open_app"), ("حل قوقل ماب", "open_app"),
    ("حل يوتوب", "open_app"), ("حل الباراميتر", "open_app"), ("حل الريقلاج", "open_app"),
    # two at once
    ("شعل لاكليم واغلق التاقات", "ac_control:set+window_control:unset"),
    ("طفي الكليم و حل التاقة تاعي", "ac_control:unset+window_control:set"),
    ("اغلق التاقات قاع و شعل لاكليم", "window_control:unset+ac_control:set"),
    ("شعل الضو و ضوي الشاشة", "exterior_light_control:set+screen_brightness:increase"),
    ("حل الكوفر و شعل الضو تاع الداخل", "trunk_control:set+light_control:set"),
]

CHAT = [
    "واش راك خويا لاباس", "راني رايح للخدمة", "وين راك دوك", "عيطلي كي توصل",
    "ما عنديش الوقت اليوم", "نروحو نتغداو برا", "الماتش تاع البارح كان مليح", "راني عيان بزاف",
    "ماما قاتلي نشري الخبز", "نتلاقاو في القهوة", "الجو مليح اليوم", "ما فهمتش واش قلت",
    "صحا خويا يعطيك الصحة", "غدوة نروحو للبحر", "كاش ما خبر", "والله ما نعرف",
    "الدراري راهم في المدرسة", "شحال الساعة", "نسيت التيليفون في الدار", "استنى نخمم",
    "هذا الشي ما يعجبنيش", "نشالله نلحقو قبل الظهر", "اليوم الخميس ولا الجمعة",
    "قولها لبابا كي نروحو", "راني نستنى فيك قدام الباب", "خلصت الكرا تاع الدار",
    "الطوموبيل راهي نقية اليوم", "جيبلي قارورة الما", "ما تنساش المفاتيح", "يا خو رانا معطلين",
    "مبروك عليك الخدمة الجديدة", "روح تشري الحليب", "كاين زحمة كبيرة في لوطوروت",
    "بصح هذي فكرة مليحة", "راني جيعان بزاف", "الله يسهل عليك", "نحب نسمع الاخبار",
    "واش كليتو البارح", "ما كاين حتى مشكل", "نتعشاو عند جدتي",
]

# Lines added once recording had started go here, at the end, so the numbers of lines already
# recorded never move (read.py finds a line's takes by its number). (sentence, expected)
ADDED = [
    ("اغلق لامال", "trunk_control:unset"),
]


def expected_ok(text, expect):
    cmds = [c for c in parse(text, "ar-DZ") if c.intent]
    if expect is None:
        return not cmds, cmds
    want = expect.split("+")
    if len(cmds) != len(want):
        return False, cmds
    for c, w in zip(cmds, want):
        intent, _, action = w.partition(":")
        if c.intent != intent or (action and c.entities.get("action") != action):
            return False, cmds
    return True, cmds


def main():
    rows = [(t, e) for t, e in COMMANDS] + [(t, None) for t in CHAT] + list(ADDED)
    bad = 0
    for t, e in rows:
        ok, cmds = expected_ok(t, e)
        if not ok:
            bad += 1
            print(f"✗ {t}   want {e}   got {[(c.intent, c.entities) for c in cmds]}")
    out = HERE / "prompts.tsv"
    with open(out, "w", encoding="utf-8", newline="\n") as fh:
        for i, (t, e) in enumerate(rows, 1):
            fh.write(f"{i:03d}\t{t}\t{e or '-'}\n")
    print(f"{len(rows)} lines ({len(COMMANDS)} commands, {len(CHAT)} chat, {len(ADDED)} added), {bad} wrong -> {out}")
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
