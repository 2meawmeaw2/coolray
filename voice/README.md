# voice — the steering-wheel voice assistant in Darija, French and English (W5)

The car's voice button currently runs a **third-party Russian assistant** that someone
installed before (package `com.baidu.iov.sal`, "VoiceApp3", 250 MB, pulled from the car on
2026-09-25). Everything in it is Russian: Vosk Russian speech model, a Russian BERT command
classifier, Russian regex parsers, Russian Piper voice. It is not Baidu's stock assistant;
Settings' stock one is `com.baidu.che.codriver`.

This directory rebuilds it for **Algiers Darija, French and English**. It keeps the same
package name, so the steering-wheel button keeps working, and the language follows the system
language that the Settings → Display switch sets (`ar` → Darija).

**Status: offline work only. Nothing is installed on the car.**

| Part | Where | State |
|---|---|---|
| Speech-model bake-off on the owner's voice | `bakeoff/` | ready, waiting for recordings |
| Command parser + word tables (ar-DZ, fr, en) | `nlu/` | done; `cases.json` 112/112 in Python **and** in the Java port |
| Android app (Java, platform-signed, same package, versionCode 100 > 76) | `app/` | builds (`app/build.sh` → `app/out/voice.apk`, 13 MB): voice key, Vosk, parser, car commands, overlay, typed-command test screen |
| Media relay into ECARX MediaCenterService | `app/.../media/`, `app/.../ecarx/` | ported (untested on the car) |
| Voice media commands: open Spotify / YouTube / YouTube Music / Anghami / Deezer, play · pause · next · previous | `nlu/`, `app/.../car/Media.java` | done (untested on the car) |

## What the Russian app does, and what the rebuild keeps

Read from the decompiled APK (jadx 1.5.6; apktool 3.0.3 for resources and smali).

| Russian app | Rebuild |
|---|---|
| Voice key: broadcast `ecarx.intent.action.ECARX_KEY_RVOICEASSIST_EVENT`, priority 999, toggles listening | same |
| Vosk streaming recognizer, 7.5 s timeout, 5 s after last partial | same; Darija model chosen by the bake-off |
| rubert-tiny2 classifier (7 labels) + Russian keyword fallback (15 intents) | one keyword engine per language (`nlu/`) — no classifier |
| Handlers write VHAL properties through `CarPropertyManager` (IDs in §Car properties) | same IDs, same safety checks (trunk/lights blocked ≥ 5 km/h) |
| Third-party media sessions relayed into ECARX `MediaCenterService` (song info + controls on the car's media card) | **kept**. Fixed on the way: the car's "what's playing" query got a blank Yandex-labelled placeholder, and its media keys went out as generic key events instead of to the relayed app |
| "кошка" / obscenity → sound clips; "скажи X" → Russian TTS | dropped for v1 |
| Opens Yandex Music / Yandex Navigator, engineer mode (sets `persist.switch.usbmode`) | opens Spotify, YouTube, YouTube Music, Anghami, Deezer by name (music apps start playing, as the Russian app did for Yandex Music); Waze / Google Maps / Geely map; settings; no engineer mode |
| Drive mode via property 557871372 with hybrid values | **not on this car**: drive mode is read-only here (docs/DRIVE-MODE.md); the command answers "not available" |
| Fuel/charge (555774850), for hybrids | not on this car (petrol) |

## Speech-model bake-off

Darija is the hard language: there is no small, good, offline Algerian model. Candidates:

| key | model | size | notes |
|---|---|---|---|
| `vosk-tn` | Vosk LinTO **Tunisian** small, Apache-2.0 | 158 MB | Same engine the app already uses; 290 k words incl. 33 k French/English; most Algiers car words are in it |
| `vosk-tn-g` | same, restricted to the command words (grammar) | same | ~3× faster; usually more accurate on commands |
| `omni` | Meta Omnilingual 300M CTC int8 (sherpa-onnx) | 348 MB | Covers `arq` (Algerian) but with 5.9 h of training audio |
| `hadra` | whisper-small + `algerian-nlp/Hadra-ASR-whisper-small` LoRA | ~250 MB after int8 export | Trained on Algerian podcasts/stories; writes French words in Arabic letters; ~1.5× real time on the laptop, slower in the car |
| `whisper` | plain whisper-small, `language=ar` | — | control only: it translates Darija into MSA |

Dropped: `MohammedNasri/whisper-algerian-dialect` (trained for 3 steps, eval WER 122 %).

### Recording list (owner, twice each: `01a`, `01b`, … any format)

1 turn on the A/C · 2 turn off the A/C · 3 set the temperature to 22 · 4 warmer / colder ·
5 fan speed up · 6 blow the air on the windscreen · 7 open the driver's window ·
8 close all the windows · 9 open the window a little / halfway · 10 open the sunroof ·
11 heat the driver's seat · 12 turn on seat massage · 13 open the trunk ·
14 turn on the headlights · 15 make the screen brighter · 16 sport / eco mode ·
17 open the navigation / the music · 18 two at once ("A/C on and close the windows") ·
19 open Spotify (or YouTube) · 20 next song

Say them the way you would in the car. Mixing French in is expected.

### Run

```bash
cd voice
py -m venv .venv && .venv/Scripts/python.exe -m pip install vosk sherpa-onnx soundfile numpy imageio-ffmpeg torch transformers peft
# models/ is gitignored; see the table above for sources
.venv/Scripts/python.exe -X utf8 bakeoff/transcribe.py bakeoff/recordings          # -> out/transcripts.csv
.venv/Scripts/python.exe -X utf8 bakeoff/score.py [--refs refs.csv]                # -> out/score.md
.venv/Scripts/python.exe -X utf8 nlu/test_nlu.py                                    # parser tests
.venv/Scripts/python.exe -X utf8 nlu/nlu.py ar-DZ "شعل الكليم و سكر الطاقات"          # try a phrase
```

`score.py` counts a recording as right only if the parsed command is what the car should do
(intent and details), not whether the words were perfect.

## On the car (`app/car-voice.sh`)

```bash
cd voice/app
./build.sh                     # -> out/voice.apk (3 MB, arm64, platform-signed)
./car-voice.sh check           # read-only
./car-voice.sh install         # backs up the Russian APK to backup/, asks, installs, pushes models (~400 MB)
./car-voice.sh run "شعل الكليم" # a command as if heard; prints what the car did (adb-only hook, DUMP-protected)
./car-voice.sh record on       # every listening session -> files/recordings/<time>.wav + .txt
./car-voice.sh pull            # -> bakeoff/recordings/car-<time>/, then transcribe.py + score.py
./car-voice.sh rollback        # the Russian assistant back
```

The assistant's language follows the system language: Settings → Display → Language
(settings-patch/). العربية = Darija model and lexicon.

## Command parser (`nlu/`)

`nlu.py` is the reference; the app runs a Java port over the same `lexicon/*.json`.
Text is folded (hamza/alef forms, ة→ه, ڨ→ق, accents dropped), number words become digits
(`زوج و عشرين` → 22, `vingt et un degrés et demi` → 21.5), then the first matching intent in
`intent_order` wins and entities are read as in the Russian app (`action`, `value`, `unit`,
`direction`, `position`, …). Darija includes French, because that's how people talk:
`dir la clim vingt-deux` works. Term syntax is in the header of `nlu.py`.

Darija choices worth knowing: `ضو` alone means the **headlights** (the interior light needs
`ضو تاع الداخل`); `طلع`/`هبط` on a window mean close/open; `زيد الكليم` means more air (fan);
`تاعي` = driver side, `جنبي` = passenger side, `لور`/`التالي` = rear, `قاع` = all.

## Car properties used (from the Russian app, Coolray branch)

| Function | Property | Area | Values |
|---|---|---|---|
| A/C on | 354419973 (`HVAC_AC_ON`) | 117 | bool; turned on together with `HVAC_AUTO_ON` 354419978 (area 1) and `HVAC_POWER_ON` 354419984 (area 5) |
| Temperature | 358614275 (`0x15600503`) | 1 | float 15.5–28.5, 0.5 steps — area 1 confirmed in docs/PROPERTY-MAP.md |
| Fan speed | 356517120 (`0x15400500`) | 5 | 1–8 on Coolray |
| Fan direction | 356517121 | 1 | face 1, feet 2, windscreen 4, sum for combos, all 7 |
| Window heat | 354419988 | 2 | bool |
| Windows / sunroof / shade | **591405227** | FL 16, FR 64, RL 256, RR 1024, roof 65536, shade 131072 | 0–100 in steps of 4, usable 12–88 (shade min 16) |
| Trunk | **554768640** | 0 | 1 open, 0 close; blocked ≥ 5 km/h |
| Screen brightness | **687997952** | 2 | 0–150; auto 555775150 |
| Headlights / parking | 557871126 | 0 | 3 / 1, off 0; off blocked ≥ 5 km/h |
| Fog lights | 289410578 | 0 | 1 / 0 |
| Interior light | **356519684** | 1, 2, 4, 16, 64 | 1 / 0 |
| Seat heat / ventilation | 356517131 / 356517139 | driver 1, passenger 4 | 0–3 |
| Fuel door | 287310600 | 0 | bool |
| Speed (guards) | 291504647 | 0 | float km/h |

Bold = the Russian app's Coolray-specific value. None of these have been re-verified on this
car by us yet; docs/PROPERTY-MAP.md confirms temperature (area 1) and the fan property.
