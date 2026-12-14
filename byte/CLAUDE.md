# Notes for Claude

Byte: a Tamagotchi-style assistant cat on an ES3C28P board. The user builds with the **Arduino IDE** on a
CachyOS PC that uses the **fish** shell (`set -x`, `; and`, `(cmd)`, no heredocs). The mini PC (Ubuntu, bash)
runs Kokoro TTS in Docker on port 8880. This repo is public: never commit Wi-Fi passwords or IPs: they live in `byte/secrets.h` (gitignored).

## Board: ES3C28P
ESP32-S3-WROOM-1 N16R8 (16 MB flash, 8 MB OPI PSRAM), 2.8" ILI9341V 240x320 IPS, FT6336G touch, ES8311 codec,
FM8002E amp, built-in speaker and mic.

| Function | Pins |
|---|---|
| Display SPI | SCLK 12, MOSI 11, MISO 13, CS 10, DC 46, RST tied to EN (-1), backlight 45 (HIGH = on) |
| I2C (shared) | SDA 16, SCL 15. Touch FT6336 at 0x38 (INT 17, RST 18), codec ES8311 at 0x18 |
| I2S | MCLK 4, BCLK 5, LRCK 7, DOUT 8 (to speaker), DIN 6 (from mic) |
| Amp enable | GPIO 1, **LOW = on** |
| Free header | GPIO 2, 3, 14, 21 |

- Start I2S before setting up the ES8311, so MCLK (256 x sample rate) is running.
- DAC volume is ES8311 register 0x32 (0x00 mute to 0xFF, 0.5 dB steps).
- Arduino board settings: ESP32S3 Dev Module, USB CDC On Boot Enabled, 16MB flash, OPI PSRAM,
  partition "16M Flash (3MB APP/9.9MB FATFS)".
- The display is an IPS panel: it needs colour inversion on (`TFT_INVERSION_ON` / `invertDisplay(true)`).
- Libraries: TFT_eSPI (settings in `tft_setup/User_Setup.h`, or the LCDWiki data-pack copy). ESP_I2S,
  HTTPClient, Preferences, WiFi come with the ESP32 core 3.x.

## Sketch (v2 = the user's BytePet v6 + sound)
- Landscape 320x240 (`setRotation(1)`), everything on a 3-px grid; sprites are 8-bit palette indexes
  (`pet_sprites.h`, index 0 = transparent), drawn into an 80 KB buffer around Byte and pushed each frame.
- `art/*.png` are the sources of `pet_sprites.h` (they match it pixel for pixel; the generator isn't in the repo).
- New animations: `art/anims/` → `tools/png2anim.py` → `byte/extra_anims.h` (optional; the sketch builds
  without it). They play as the TRICK mood.
- Sound runs on its own FreeRTOS task (core 0) fed by a queue, so the animation never blocks: `sound()`.
- `byte/nexus.ino` (only with `NEXUS_HOST` in secrets.h): Byte is a Nexus satellite. Its task (core 0) reads the
  mic (I2S DIN 6, left slot; ES8311 reg 0x0A = 0x0C un-mutes the ADC output), turns 24 kHz into 16 kHz, streams
  it to Nexus over TCP (protocol in `nexus/nexus/satellite.py`) except while `soundOn`, and queues Nexus's
  replies for the main loop (`nexusLoop`). Answers play as `SND_NEXUS`, then `nexusSpoke()` tells Nexus.
- CI compiles the sketch with and without the Nexus lines (`.github/workflows/byte.yml`); there's no
  toolchain in the cloud sandbox.

## Kokoro
`POST http://<mini-pc>:8880/v1/audio/speech` with JSON `{"model":"kokoro","voice":"af_heart","input":"...",
"response_format":"pcm","stream":false}` returns raw 24 kHz, 16-bit, mono, little-endian PCM.
Image pinned in `kokoro/docker-compose.yml`; check the newest tag before bumping it.
