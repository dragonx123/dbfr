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
| Fish button (bottom-left) | Eats a treat: crunch, crunch, crunch |
| Scene button (top-right) | Room, park, beach, space |
| Bow button (bottom-right) | Accessories: bow, party hat, crown, sunglasses, headphones, scarf |
| Paint button (top-left) | 8 fur colours |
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

**His voice:** Byte plays Kokoro's voice higher than normal (`PET_PITCH`) and asks Kokoro to talk a bit
slower (`KOKORO_SPEED`), so he sounds like a small cartoon mascot but stays easy to understand. There's a
boy voice (`am_puck`) and a girl voice (`af_sky`): type `g` in the Serial Monitor to switch (it's saved), or set
`BYTE_GIRL 1` in `secrets.h`. To try other voices, open `http://<mini-pc-ip>:8880/web` from the PC.
Port 8880 must stay home-only: no port forward on the router.

## 3. Adding your own animations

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
- **Taps land in the wrong place:** type `t` in the Serial Monitor to print touch coordinates, then change
  `TOUCH_SWAP_XY` / `TOUCH_INVERT_X` / `TOUCH_INVERT_Y` at the top of the sketch.

## Ideas for later

- The microphone to Whisper, so he can hear you (mic is on I2S DIN, GPIO 6).
- Ask Hermes or the brain questions through him.
- A sound or animation for each scene.
