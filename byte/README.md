# Byte

A Tamagotchi-style assistant cat on the ES3C28P (ESP32-S3, 2.8" touch screen, built-in speaker).
He talks with a Kokoro voice from the mini PC, and meows when the mini PC can't be reached.

**What he does (v1)**
- His face changes with his mood: happy, loved, hungry, tired, bored, asleep. He blinks.
- Food, energy and fun bars slowly go down. Asleep, he recharges and wakes up on his own when full.
- Buttons: **FEED**, **PLAY**, **SLEEP/WAKE**, **TALK**. Tap his face to pet him and he purrs.
- His stats are saved, so unplugging him doesn't reset them.

## 1. Kokoro voice server (mini PC)

Copy `kokoro/docker-compose.yml` to `~/apps/kokoro/` on the mini PC, then run this on the mini PC:

```sh
cd ~/apps/kokoro && docker compose up -d
```

The first start downloads about 2 GB and takes a few minutes. Check that it works:

```sh
curl -s -o /tmp/hi.mp3 -X POST http://localhost:8880/v1/audio/speech -H 'Content-Type: application/json' -d '{"model":"kokoro","voice":"af_heart","input":"Hi, I am Byte"}' && ls -l /tmp/hi.mp3
```

A file of a few KB means it works. To hear the voices and pick one, open `http://<mini-pc-ip>:8880/web` from the PC.
You can also mix voices, e.g. `af_heart+af_sky`.

Port 8880 is reachable only on the home network: the router has no port forward to it. Keep it that way.

## 2. Arduino IDE (PC)

1. **File → Preferences → Additional boards manager URLs:**
   `https://espressif.github.io/arduino-esp32/package_esp32_index.json`
2. **Boards Manager:** install **esp32 by Espressif Systems** (3.x).
3. **Library Manager:** install **Adafruit ILI9341**, and say yes to its dependencies (Adafruit GFX, BusIO).
4. **Tools menu:**

   | Setting | Value |
   |---|---|
   | Board | ESP32S3 Dev Module |
   | USB CDC On Boot | Enabled |
   | Flash Size | 16MB (128Mb) |
   | PSRAM | OPI PSRAM |
   | Partition Scheme | 16M Flash (3MB APP/9.9MB FATFS) |
   | Port | /dev/ttyACM0 (or whatever appears when the board is plugged in) |

5. Copy `byte/secrets.h.example` to `byte/secrets.h`, then fill in the Wi-Fi details and the mini PC's IP.
6. Open `byte/byte.ino` and click **Upload**.

If no port shows up on CachyOS, run `sudo usermod -aG uucp $USER` in the PC's terminal, then log out and back in.
If the upload still won't start, hold **BOOT**, tap **RESET**, release **BOOT**, then upload again.

## Troubleshooting

- **No sound:** open Serial Monitor at 115200. `ES8311 not found` means the codec isn't answering on I2C.
- **He only meows:** he can't reach Kokoro. Check `KOKORO_HOST` in `secrets.h` and that `docker ps` on the mini PC shows `kokoro`.
- **Touch is mirrored:** flip the x or y line in `readTouch()` (e.g. `*x = W - 1 - *x;`).

## Ideas for later

- A microphone to Whisper, so he can hear you (the board has a mic on I2S DIN, GPIO 6).
- Ask Hermes or the brain questions through him.
- Real recorded meows in flash, instead of synthesized ones.
- Dim the screen at night.
