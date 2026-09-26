# Setting up a car: gear + drive mode card

This puts a card on the car's home screen, next to the stock cards, showing the
**current gear** and the **drive mode** (Eco, Comfort, Sport, Adaptive). It stays
there and updates by itself, day and night, after every restart.

![The card, day and night](drive-card/res/drawable-nodpi/card_preview.png)
![](drive-card/res/drawable-night-nodpi/card_preview.png)

Made for the **Geely Coolray, head unit IHU624G**.

---

## The one file to run: `setup-car.cmd`

It is in the `coolray` folder. Double-click it. It does everything on the car.

### Every car, three steps

**1. Car.** Ignition on, gear in **P**. Plug the laptop into the car's USB port.
If the car screen asks *"Allow USB debugging?"*, tap **Allow** (tick *Always
allow* if it is offered).

**2. Laptop.** Double-click **`setup-car.cmd`**. It checks the car, shows what it
will do and asks:

```
Make these changes on the car? [y/N]
```

Type **`y`** and press Enter. Wait until it prints **Next**. That is about a
minute; the car's home screen restarts twice on the way, which is normal.

**3. Car screen.** Long-press any card on the home screen for half a second →
the card panel opens → tap the **Gear / Drive mode** tile → **Submit**.

Done. The card shows the gear and drive mode right away.

> Step 3 is the only thing done by hand: the car only lets the driver place
> cards. The stock **tyre pressure** card is in the same panel if the customer
> wants it too.

Running `setup-car.cmd` again on a car that is already set up is safe: it
reports *Nothing to change*.

---

## If it stops with a message

| Message | Do this |
|---|---|
| `no car connected` | Check the USB cable. If the car never asked *Allow USB debugging?*, turn on **USB debugging** in the car's developer options, then run again |
| `accept the "Allow USB debugging" prompt` | Tap **Allow** on the car screen, run again |
| `the car is not in P` | Put the car in **P**, run again |
| `model ...` warning | Not a Coolray IHU624G. It asks before going on; answer **n** unless you know the car |
| `this launcher's stock card list differs` | This car has a different home-screen software version. The app is installed but the card cannot be added yet. Keep the whole message and send it to the developer |
| Car home screen stays blank | Press the **Home** button on the car |
| The card shows `—` | Wait a few seconds with the ignition on. If it stays, run `./car.sh status` (below) and send the output |

---

## Optional: check, watch, undo

These run in **Git Bash** opened in the `coolray` folder (right-click in the
folder → *Open Git Bash here*):

| Command | What it does |
|---|---|
| `./car.sh status` | Shows the car, whether the card is installed and placed, and the live gear and drive mode. Changes nothing |
| `./car.sh watch` | Shows gear and drive mode live while you move the lever or press the drive-mode button. Ctrl+C to stop |
| `./car.sh rollback` | Removes everything `setup-car.cmd` added. The card and the tyre card disappear from the home screen |
| `./car.sh wireless` | Switches the connected car to Wi-Fi adb so the USB cable can come out (car and laptop on the same Wi-Fi or phone hotspot) |

`setup-car.cmd` is the same as `./car.sh install`. Add `-n` to any command to see
what it would do without changing anything.

---

## One-time laptop setup

Already done on this laptop. Only needed on a new laptop:

- **Git for Windows** (gives Git Bash): https://git-scm.com/download/win
- **Android SDK** (Android Studio installs it) with *platform-tools*,
  *build-tools* and *Android 9 (API 28)*
- **JDK 17**
- The `drive_assist` folder next to `coolray` on the Desktop. It holds the signing
  key, used only if the launcher overlay has to be rebuilt.

Developer details: [drive-card/README.md](drive-card/README.md) and the header of
`car.sh`.
