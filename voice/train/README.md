# train — the Darija speech model, fine-tuned on the owner's voice

Omnilingual v2 (the car's Darija model) learns the owner's voice, the car's mic and the car
words (الكليم, not كلام), then goes back to the car as the same kind of file: same size, same
speed, no app change. Everything runs on the laptop (RTX 3060, 6 GB).

| Step | Command | Time |
|---|---|---|
| 0. Once: the base model in training format | `train/omni_to_hf.py` | 2 min (done 2026-09-27 → `models/omni2-hf/`) |
| 1. Record the sentences (laptop) | `train/read.py` | ~45 min, any number of sittings |
| 2. Optional: label car takes | `train/label.py <folder>` | ~10 s a take |
| 3. Train | `train/finetune.py` | 5–30 min |
| 4. Make the car's file | `train/export_onnx.py omni2-dz` | 3 min |
| 5. Compare with today's model | `bakeoff/bench.py … --models omni2,omni2-dz-onnx` | 5 min |
| 6. Put it in the car | `OMNI_MODEL=omni2-dz-onnx app/push-models.sh omni` | adb |

All commands from `voice/`, with `.venv/Scripts/python.exe -X utf8` in front of the scripts.

## 1. Record (`read.py`)

```bash
.venv/Scripts/python.exe -X utf8 train/read.py              # all 167 lines, 2 takes each
.venv/Scripts/python.exe -X utf8 train/read.py --only 1-40  # a part; run again later for the rest
```

It opens a window with one sentence of `prompts.tsv` in large Arabic (a Windows terminal
draws Arabic unjoined and back to front). **SPACE** starts recording, **SPACE** again stops and
saves (with a quarter second more, so the last syllable is kept); **R** records the last take
again, **S** skips a line, **Q** or closing the window stops. A bar shows the mic level while
recording; the window warns when a take is too quiet or clipped.

What is written is the transcript, not a script to act: say it the way you talk ("la clim",
"el klim", both are fine for الكليم). Lines with their takes, in any `laptop-*` folder from
any day, are skipped next time. Sit about as far from the laptop as you are from the car's
mic; a quiet room is fine for the first round.

The 167 lines (`prompts.py`) are 127 commands in several phrasings plus 40 everyday sentences.
The everyday ones matter: without them the model learns to hear commands in everything
(boosting command words did exactly that: 46 of 332 sentences of Algerian TV talk became car
commands, bakeoff §Results).

**Spelling rules**: Arabic letters only, French words included (الكليم, الطوا);
the owner's Algiers spelling (التاقة, not الطاقة); numbers in Algerian Arabic, never French
(ثلاثة و عشرين, not فان تروا);
numbers as words (اثنين و عشرين; زوج only on its own, زوج درجات); the article written ال; no diacritics. The model learns to
write exactly this, so new lines in `prompts.py` must follow them; `prompts.py` checks that
every command line parses to its command and every everyday line to nothing.

**Changing the list once recording has started**: change a line's text in place, or add new lines
to `ADDED` at the end of `prompts.py`; never insert or delete in the middle, because `read.py`
finds a line's takes by its number. Takes of a line whose text changed go to `train/rejected/`
(they no longer match what the line says), and the reader asks for that line again. Restart
`read.py` after any change: it reads the list when it opens.

## 2. Car takes (`label.py`), later

The car's mic and engine noise are what the model has to cope with. In the car:
`app/car-voice.sh record on`, talk, then `app/car-voice.sh pull`. Then

```bash
.venv/Scripts/python.exe -X utf8 train/label.py bakeoff/recordings/car-<time>
```

plays each take and shows what the model heard: Enter if right, type the correct text if not,
s to skip. Keep test takes out: the 41 takes of `car-20260926-1616` are the test set, never label
them.

## 3. Train (`finetune.py`)

```bash
.venv/Scripts/python.exe -X utf8 train/finetune.py                      # Omnilingual v2 -> models/omni2-dz/
.venv/Scripts/python.exe -X utf8 train/finetune.py --base khier12__xlsr53-algerian --out xlsr-dz-owner
```

A tenth of the sentences (both takes) are held out. After each epoch it prints the held-out
character error and how many held-out lines still parse to the right command, and keeps the
best epoch. If no epoch beats the base model, nothing is saved.

Defaults, from the smoke test on the laptop (2026-09-27): learning rate 1e-5 (Meta's recipe
for further CTC training; 5e-5 drifted), no dropout, light SpecAugment, the feature encoder and
lower 12 of 24 layers frozen (171M of 326M parameters train), bf16, gradient checkpointing;
4 min of audio × 3 epochs took under a minute. With ~400 takes, 20 epochs is a starting
point; `--epochs`, `--lr`, `--freeze-layers` to tune.

The second line trains the Algerian XLSR model on the same data: it hears conversational
Darija better (Casablanca CER 15.8 % against 42 %) but lost on the car takes (25/41 against
30/41). Trained on the owner's voice, either could win; the bench decides.

## 4–6. Export, compare, ship

```bash
.venv/Scripts/python.exe -X utf8 train/export_onnx.py omni2-dz
.venv/Scripts/python.exe -X utf8 bakeoff/bench.py bakeoff/recordings/car-20260926-1616 --models omni2,omni2-dz-onnx
.venv/Scripts/python.exe -X utf8 bakeoff/casablanca_eval.py --models omni2,omni2-dz-onnx
```

Ship only if it beats `omni2` on the car takes (31/41 today) **and** on a laptop test set
recorded with `bakeoff/record.py` (never trained on), and Casablanca's "clips parsed to a
command" does not go up. Then, with the car on adb:

```bash
cd app && OMNI_MODEL=omni2-dz-onnx ./push-models.sh omni
```

Rollback: `./push-models.sh omni` pushes stock v2 again.

The export matches the car's own file: input `x` (normalized 16 kHz samples), output `logits`,
the same metadata, int8 on MatMul only. Checked 2026-09-27 by exporting the untrained base:
30/41 against stock 31/41, same speed. Quantizing the convolutions too cost 4 takes and ran
3× slower.

## Results

### Round 1 (2026-09-27)

314 takes (157 lines × 2, 11.4 min, laptop mic, the owner only). Defaults, 20 epochs, 3 min on
the RTX 3060; best epoch 18.

| test | stock `omni2` | `omni2-dz` |
|---|---|---|
| car takes (car mic, recorded the day before, never trained on) | 31/41 | **39/41** |
| held-out laptop takes (15 sentences never heard in training), the car's int8 file | 8/30 | 20/30 (22/30 before int8) |
| Casablanca character error (TV series, many speakers) | 42.2 % | 34.7 % |
| Casablanca clips parsed to a command | 5/400 | 7/400 |

- The 2 car takes it still misses were parser gaps, fixed the same day in `nlu/`: اشعل (the
  verb written with alef) and تيناميك ("dynamique").
- The "clips parsed to a command" rule of §4–6 was broken by 2 clips. The same 400 clips with
  their human transcripts parse to a command 9 times (نورمال, فوت, قولي, لافار in ordinary talk),
  so the parser's keyword matching sets that floor, not the model. One new one is the model's:
  طوب heard as the newly learned طوا. Accepted, because the mic only listens after the button.
- Weak spot: temperatures. Each number is in one sentence only, so a held-out number was never
  heard (سطاش → سطاشة, خمسة و عشرين → خمسة عشر). Round 2: every number in several frames.
- Still to do from the ship rule: a separate laptop test set (`bakeoff/record.py`). The car
  test set is narrow (A/C on/off, 21/22 degrees, headlights).

## Setup (done on this laptop)

- CUDA PyTorch in `.venv`: `pip install --force-reinstall --no-deps "torch==2.14.0+cu126" --index-url https://download.pytorch.org/whl/cu126`
  (pip keeps the CPU build otherwise: same version number).
- `models/bezzam__omniasr-ctc-300m-v2/` (Hugging Face, 1.3 GB): Meta's v2 weights in safetensors;
  `omni_to_hf.py` renames them into `Wav2Vec2ForCTC` (Omnilingual CTC is wav2vec2 large,
  pre-layer-norm) and checks greedy output against the car's model.
- `train/data/` is gitignored: recordings of the owner's voice stay on the laptop.
