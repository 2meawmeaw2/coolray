# Setting up a car

This puts the Coolray cockpit on the car's home screen:

- **Top right, in place of the weather tile:** speed, engine speed, gear, drive mode,
  outside temperature, fuel and range, engine temperature and battery. It appears by
  itself.
- **Bottom row, cards the customer picks:** gear and drive mode, speed and RPM, fuel
  and range, coolant and battery, trip A, trip B, tyre pressures, vehicle (odometer,
  service, temperatures), status (parking brake, doors, seat belts).
- **A Cockpit app:** a full-screen instrument panel. Tapping the top widget opens it.
- **The voice assistant:** press the voice button on the steering wheel, or say
  **"Geely"**, then a command in Algerian Darija, French or English ("شعل لاكليم",
  "دير لاكليم على اثنين و عشرين", "حل التاقة تاعي"...). It replaces the Russian
  assistant some cars have; a copy of that one stays on the car.

Everything updates by itself, day and night, after every restart, in English, French
and Arabic.

![The top widget](cockpit/res/drawable-nodpi/card_top_preview.png)

Made for the **Geely Coolray, head unit IHU624G**.

---

## The one file to run: `CoolraySetup.cmd`

Any Windows 10 or 11 laptop, nothing else to install. The file is big (about 700 MB:
the voice assistant's speech models are inside it). The first time on a new laptop
it offers to download Google's `adb` tool (about 7 MB, internet needed once).

### Every car, three steps

**1. Car.** Ignition on, gear in **P**. Plug the laptop into the car's USB port.
If the car screen asks *"Allow USB debugging?"*, tap **Allow** (tick *Always
allow* if it is offered).

**2. Laptop.** Double-click **`CoolraySetup.cmd`**. It checks the car, shows what it
will do and asks:

```
Make these changes on the car? [y/N]
```

Type **`y`** and press Enter. It takes a few minutes the first time (copying the
speech models, about 520 MB), less than a minute after that. The car's home screen
restarts twice on the way; that is normal. It ends with **Finished**, and the voice
assistant's screen opens on the car with the phrases it knows.

**3. Car screen.** The top widget is already there. For the cards: long-press any
card on the home screen for half a second → the card panel opens → tap each card the
customer wants → **Submit**.

> Step 3 is by hand because the car only lets the driver place cards.

Running `CoolraySetup.cmd` again is safe. On a car that is set up it says *Nothing to
change*. With a newer `CoolraySetup.cmd` it updates what changed, and the cards stay
where they are.

---

## If it stops with a message

| Message | Do this |
|---|---|
| `No car found` | Check the USB cable, press Enter to look again. If the car never asked *Allow USB debugging?*, turn on **USB debugging** in the car's developer options |
| `Allow USB debugging` | Tap **Allow** on the car screen, press Enter |
| `the car is not in P` | Put the car in **P**, run again: it carries on where it stopped |
| `model ...` | Not a Coolray IHU624G. Answer **n** unless you know the car |
| `this home screen version is not the known one` | Other home-screen software on this car. Everything else is installed; the extra cards cannot be offered yet. Send the log |
| `this car's weather app is signed with another key` | The top widget cannot replace the weather tile on this car. Everything else is installed. Send the log |
| `the car has ... MB free on /sdcard` | The car's storage is too full for the speech models. Free some space (old videos, downloads), run again |
| `this file is damaged` | The copy of `CoolraySetup.cmd` is incomplete. Copy it again |
| Voice: says the speech model is missing | Run `CoolraySetup.cmd` again: it copies only what is missing |
| Car home screen stays blank | Press the **Home** button on the car |
| A card or the top widget shows `—` | Wait a few seconds with the ignition on. If it stays, run `CoolraySetup.cmd status` and send the log |

Every run writes a log in the folder `CoolraySetup-logs`, next to `CoolraySetup.cmd`.
Send that file with any problem.

---

## Check and undo

Open a Command Prompt in the folder of `CoolraySetup.cmd` (type `cmd` in the File
Explorer address bar), then:

| Command | What it does |
|---|---|
| `CoolraySetup.cmd status` | Shows what is installed, the live gear, and which cards are placed. Changes nothing |
| `CoolraySetup.cmd rollback` | Removes everything. The stock weather tile comes back, and so does the car's previous voice assistant |
| `CoolraySetup.cmd -n` | Dry run: all the checks, shows what it would do, changes nothing |

---

## Where the file comes from

`installer/out/CoolraySetup.cmd`, built on the development laptop with
`bash installer/build.sh` ([installer/README.md](installer/README.md)). Its version
is printed at the top of every run and in every log. `setup-car.cmd` and `./car.sh`
are the older developer tools; they do not install the top widget.
