# Byte

An animated pixel-art cat on the ES3C28P (ESP32-S3, 2.8" touch screen, built-in speaker).
v2 is BytePet v6 plus sound: he meows, purrs and crunches his food through the speaker. When the
mini PC's Kokoro voice server can be reached, he talks too.

## What he does

| Do this | Byte does |
|---|---|
| Tap him | Happy hops and a chirp (wakes him with a start if he's asleep) |
| Double-tap him | Says something in his Kokoro voice (or meows without Wi-Fi) |
| Stroke or hold him | Purrs with content eyes |
| Tap the background | Looks that way, ears up |
| Long-press the background | Dance on/off (tap him while dancing for the next move) |
| Menu button (☰, top-left) | Opens a drop-down menu: Feed, Talk, Dance, Sleep, then Scene, Wear, Fur and Voice (tap these to cycle through the choices). Tap outside the menu to close it |
| Say "Hey Nexus" (with Nexus set up) | Ears up, then he answers your question in his voice |
| Leave him alone for a minute | Yawns and falls asleep |

Your scene, accessory and fur colour are saved. Serial Monitor (115200) commands include `v` to talk,
`x` for the next extra animation, `d` to dance and `f` to feed; the top of `byte/byte.ino` lists them all.

## Folder

| Path | What it is |
|---|---|
| `byte/byte.ino` | The sketch |
| `byte/pet_sprites.h` | All the built-in sprites (made from `art/`) |
| `byte/secrets.h.example` | Copy to `secrets.h` for Wi-Fi + voice |
| `art/` | Original PNG sprites |
| `art/anims/` | Put **new animations** here |
| `tools/png2anim.py` | Turns `art/anims/` into `byte/extra_anims.h` |
| `tft_setup/User_Setup.h` | Screen settings for TFT_eSPI, if you need them |
| `kokoro/docker-compose.yml` | The voice server for the mini PC |

## 1. Arduino IDE (PC)

1. **File → Preferences → Additional boards manager URLs:**
   `https://espressif.github.io/arduino-esp32/package_esp32_index.json`
2. **Boards Manager:** install **esp32 by Espressif Systems** (3.x).
3. **TFT_eSPI:** use the pre-configured copy from the board's LCDWiki data pack, if you already set that up
   for BytePet. If not, install **TFT_eSPI** in Library Manager, then copy `tft_setup/User_Setup.h` over
   `~/Arduino/libraries/TFT_eSPI/User_Setup.h`.
4. **Tools menu:**

   | Setting | Value |
   |---|---|
   | Board | ESP32S3 Dev Module |
   | USB CDC On Boot | Enabled |
   | Flash Size | 16MB (128Mb) |
   | PSRAM | OPI PSRAM |
   | Partition Scheme | 16M Flash (3MB APP/9.9MB FATFS) |

5. For the voice: copy `byte/secrets.h.example` to `byte/secrets.h` and fill it in. Without it he still
   works, he just meows instead of talking.
6. Open `byte/byte.ino` and click **Upload**.

If no port shows up on CachyOS, run `sudo usermod -aG uucp $USER`, then log out and back in.
If the upload won't start, hold **BOOT**, tap **RESET**, release **BOOT**, and upload again.

## 2. Kokoro voice server (mini PC)

Copy `kokoro/docker-compose.yml` to `~/apps/kokoro/` on the mini PC, then run this on the mini PC:

```sh
cd ~/apps/kokoro && docker compose up -d
```

The first start downloads about 2 GB.

**His voice:** a mix of five Kokoro voices (`af_bella+jf_alpha+af_sky+am_puck+am_eric`) at speed 1.5, raised
2.5 semitones so he sounds like a small creature but stays clear. His second voice is `af_heart`, unchanged.
Switch with **Voice** in the menu, or `g` in the Serial Monitor (it's saved). To change them, see the voice lines in `secrets.h.example`.
Try mixes at `http://<mini-pc-ip>:8880/web`.

## 3. "Hey Nexus": ask your PC through Byte

With **Nexus** (the PC assistant, in `nexus/`) installed with voice on, Byte can be its ears and voice:
say "Hey Nexus" (or "Hey Jarvis" until you've trained "Hey Nexus", see `nexus/README.md`), and he perks
his ears up, shows what you said, and answers in his own voice. You can also open the menu and tap
**Ask Nexus** (it replaces "Talk" while he's connected), or type `q` in the Serial Monitor.

1. On the PC, re-run the Nexus installer and answer **yes** to "Let Byte talk to Nexus". At the end it
   prints 3 lines (`NEXUS_HOST`, `NEXUS_PORT`, `NEXUS_KEY`).
2. Paste them at the bottom of `byte/secrets.h` and upload the sketch again.
3. Byte's status line says **Nexus connected**.

How it works: Byte streams his microphone to Nexus on your home network (never while he's making a sound
himself). Nexus listens for the wake word, writes down what you said, asks your local AI and sends back
the answer, which Byte says with Kokoro. Only your home network can connect, only with the key, and only
sound goes in: Byte can't send Nexus commands. If Nexus wants to change something on your PC it asks
"yes or no?" and Byte listens for your answer.

## 4. Adding your own animations

1. Draw the frames at **48x48** with a transparent background, in Piskel, Aseprite or LibreSprite.
   Using Byte's own colours from the PNGs in `art/` keeps the fur-colour button working; other colours get
   matched to the nearest one he has.
2. Save them in `art/anims/` as `wave_0.png`, `wave_1.png` ... or as one `wave.gif`.
3. On the PC (fish), from this folder:

   ```
   pip install --user pillow; and python3 tools/png2anim.py
   ```

   It makes `byte/extra_anims.h`. Use `--fps 12` for faster animations (the default is 8; GIFs use their
   own timing).
4. Upload the sketch again. While idle, Byte plays one of your animations every 20 to 45 seconds;
   type `x` in the Serial Monitor to see them now.

## Troubleshooting

- **No sound:** open Serial Monitor. `Sound not working` means the codec didn't answer on I2C.
- **He only meows when you double-tap:** he can't reach Kokoro. Check `KOKORO_HOST` in `secrets.h` and
  that `docker ps` on the mini PC shows `kokoro`.
- **Colours look wrong** (negative-looking): in TFT_eSPI's `User_Setup.h`, turn `TFT_INVERSION_ON` on or off.
- **Nexus doesn't hear you:** type `m` in the Serial Monitor. The mic peak should jump well above the
  quiet level (a few hundred) when you talk. If it stays near 0, the mic isn't working.
- **"Nexus said no: check NEXUS_KEY":** copy the 3 lines from the Nexus installer again (re-run it to see them).
- **"Nexus disconnected"** or it never connects: is the PC on and Nexus running (`systemctl --user status nexus`)?
  Is `NEXUS_HOST` the PC's home IP?
- **Taps land in the wrong place:** type `t` in the Serial Monitor to print touch coordinates, then change
  `TOUCH_SWAP_XY` / `TOUCH_INVERT_X` / `TOUCH_INVERT_Y` at the top of the sketch.

## Ideas for later

- A sound or animation for each scene.
