// Byte v2 (BytePet v6 + sound) - animated pixel cat with touch, 4 scenes, 8 fur colours,
// 6 accessories, dance mode and expressive ears. Your scene / accessory / colour choices
// are saved. He meows and purrs through the built-in speaker, and talks with a Kokoro
// voice from the mini PC when Wi-Fi details are in secrets.h.
// Made for the LCDWIKI ES3C28P (ESP32-S3, 2.8" 320x240 ILI9341V, FT6336G touch).
//
// Library: TFT_eSPI, configured for the ES3C28P (use the pre-configured copy from
// the board's data pack). Touch uses the built-in Wire library, nothing to install.
//
// Everything is drawn on one 3-px pixel grid so the art stays crisp. The scene is
// drawn once; each frame only the area around Byte is redrawn in one push (~30 fps).
//
// TOUCH
//   tap Byte .............. happy hops (wakes it with a start if asleep)
//   double-tap Byte ....... he says something (Kokoro voice, or a meow without Wi-Fi)
//   stroke / hold Byte .... purrs with content eyes
//   tap anywhere else ..... Byte looks that way, ears perk up
//   long-press background . start / stop dancing
//   menu button (top-left) opens a drop-down menu: Feed, Talk, Dance, Sleep, Scene,
//   Wear (accessory), Fur colour and Voice. Tap outside it (or the button again) to close.
//
// BOOT button: short press = happy (next move while dancing), long press = dance on/off
// Serial 115200: q ask Nexus, m mic meter, v talk, g switch voice, x next trick (extra animation), h happy, s sleep, i idle, c curious, d dance, n next move, +/- tempo,
//                b next scene, a next accessory, k next fur colour, f feed, p purr, w startle,
//                t touch debug on/off
// From your own code: startDance(bpm), stopDance(), poke(), feed(), nextScene(), setAccessory(n),
//                      setFurColor(n)

#include <TFT_eSPI.h>
#include <Wire.h>
#include <Preferences.h>
#include <math.h>
#include <WiFi.h>
#include <HTTPClient.h>
#include <ESP_I2S.h>
#include "pet_sprites.h"

#if __has_include("secrets.h")
  #include "secrets.h"            // Wi-Fi + mini PC address (not in git)
#endif
// Byte has two voices; Serial 'g' switches between them (saved). Pitch: Byte plays the voice
// higher by this much (1.0 = normal, 1.122 = +2 semitones, 1.155 = +2.5, 1.189 = +3). That also
// speeds it up by the same amount, so the Kokoro speed is set lower to make up for it.
#ifndef VOICE1
  #define VOICE1 "af_bella+jf_alpha+af_sky+am_puck+am_eric"   // your mix
#endif
#ifndef VOICE1_PITCH
  #define VOICE1_PITCH 1.155      // +2.5 semitones
#endif
#ifndef VOICE1_SPEED
  #define VOICE1_SPEED 1.3        // 1.3 x 1.155 = the 1.5 you picked on the web page
#endif
#ifndef VOICE2
  #define VOICE2 "af_heart"
#endif
#ifndef VOICE2_PITCH
  #define VOICE2_PITCH 1.0
#endif
#ifndef VOICE2_SPEED
  #define VOICE2_SPEED 1.0
#endif
#ifndef BYTE_VOICE
  #define BYTE_VOICE 1            // which voice he starts with
#endif

// Extra animations made with tools/png2anim.py (optional)
struct ExtraAnim { const char* name; const uint8_t* const* frames; uint8_t n, w, h; uint16_t frameMs; };
#if __has_include("extra_anims.h")
  #include "extra_anims.h"
#else
  static const ExtraAnim EXTRA_ANIMS[1] = { { "", nullptr, 0, 0, 0, 0 } };
  #define EXTRA_ANIM_COUNT 0
#endif

TFT_eSPI tft;
Preferences prefs;
static uint16_t pal[PET_PALETTE_N];   // working palette (fur colours get swapped in here)

// ---------- touch (FT6336G) ----------
const int TP_SDA = 16, TP_SCL = 15, TP_RST = 18;
const uint8_t TP_ADDR = 0x38;
// The touch panel reports portrait coordinates. These settings map them onto the
// landscape screen (setRotation(1)). If taps land in the wrong place, type 't' in
// the Serial Monitor to print touch coordinates and flip these until they match.
#define TOUCH_SWAP_XY   1
#define TOUCH_INVERT_X  0
#define TOUCH_INVERT_Y  1
bool touchDebug = false;

// ---------- layout (all multiples of 3 so pixel grids line up) ----------
const int SCALE = 3;
const int AX = 57, AY = 21;                   // redraw area position on screen
const int AW = 204, AH = 195;                 // redraw area size
const int PET_X0 = 30, PET_Y0 = 45;           // pet position inside the area
static uint16_t buf[AW * AH];                 // ~80 KB

// menu button (top-left, screen pixels) and the drop-down under it
const int MBTN_X = 6, MBTN_Y = 3, MBTN_S = 27;
const int MENU_ITEMS = 8, ITEM_H = 22;
const int MX = 6, MY = 33, MW = 132, MH = MENU_ITEMS * ITEM_H + 6;
bool menuOpen = false;
unsigned long menuUsed = 0;         // closes itself after 20 s untouched

const int BOOT_BTN = 0;
const uint16_t SHADOWS[SCENE_COUNT] = { 0x28C6, 0x3BC8, 0xBC6C, 0x422B };
uint8_t scene = SCENE_ROOM;
uint8_t accessory = 0;            // 0 = none, see PET_ACC in pet_sprites.h
uint8_t furColor = 0;             // see THEME_NAMES in pet_sprites.h

// ---------- timing ----------
const unsigned long FRAME_MS    = 33;        // ~30 fps
const unsigned long HAPPY_MS    = 3000;
const unsigned long SLEEP_AFTER = 60000;

enum Mood { IDLE, HAPPY, SLEEP, DANCE, PURR, FEED, YAWN, STARTLED, TRICK };
Mood mood = IDLE;
unsigned long moodStart = 0, lastInteract = 0, lastFrame = 0;
unsigned long blinkStart = 0, nextBlink = 0;
unsigned long lookUntil = 0, nextLook = 0;
int lookDir = 0;
unsigned long twitchStart = 0, nextTwitch = 0;
int twitchSide = 0;
unsigned long purrUntil = 0;
int trick = 0;                      // which extra animation TRICK plays
unsigned long nextTrick = 0;
unsigned long lastPetTap = 0;       // for double-tap = talk

// ---------- sound: ES8311 codec -> FM8002E amp -> speaker ----------
// Sounds play on their own task (core 0) so the animation never stutters.
const int I2S_MCLK = 4, I2S_BCLK = 5, I2S_LRCK = 7, I2S_DOUT = 8;
#ifdef NEXUS_HOST
const int I2S_DIN = 6;              // microphone, only used to talk to Nexus (nexus.ino)
#else
const int I2S_DIN = -1;
#endif
const int PA_EN = 1;                // amp enable, LOW = on
const uint8_t ES8311_ADDR = 0x18;
const int SAMPLE_RATE = 24000;      // Kokoro's PCM rate
I2SClass i2s;
bool audioOk = false;

enum SoundKind : uint8_t { SND_MEOW, SND_PURR, SND_CHOMP, SND_SAY, SND_NEXUS, SND_NEXUS_Q };
struct SoundCmd { uint8_t kind; float pitch, secs; char text[400]; };
QueueHandle_t soundQ;
volatile bool speaking = false;     // mouth moves while true
volatile bool soundOn = false;      // any sound playing (the mic isn't sent to Nexus then)
volatile bool purring = false;
volatile unsigned long purrSoundUntil = 0;

void es8311Write(uint8_t reg, uint8_t val) {
  Wire.beginTransmission(ES8311_ADDR);
  Wire.write(reg);
  Wire.write(val);
  Wire.endTransmission();
}

bool es8311Init() {                 // known-good DAC playback setup, MCLK = 256 x fs
  Wire.beginTransmission(ES8311_ADDR);
  if (Wire.endTransmission() != 0) return false;
  static const uint8_t init[][2] = {
    {0x00,0x80},{0x01,0x3F},{0x02,0x00},{0x03,0x10},{0x04,0x10},
    {0x05,0x00},{0x06,0x03},{0x07,0x00},{0x08,0xFF},{0x09,0x0C},
    {0x0A,0x4C},{0x0B,0x00},{0x0C,0x00},{0x0D,0x01},{0x0E,0x02},
    {0x0F,0x00},{0x10,0x1F},{0x11,0x7F},{0x12,0x00},{0x13,0x10},
    {0x14,0x1A},{0x15,0x40},{0x16,0x24},{0x17,0xBF},{0x18,0x00},
    {0x19,0x00},{0x1A,0x00},{0x1B,0x0A},{0x1C,0x6A},
    {0x32,0xBF},{0x37,0x08},{0x44,0x50},
  };
  for (auto& r : init) { es8311Write(r[0], r[1]); delay(1); }
#ifdef NEXUS_HOST
  es8311Write(0x0A, 0x0C);          // un-mute the microphone's output to the ESP32 (16-bit I2S)
#endif
  return true;
}

void playMono(const int16_t* s, size_t n) {       // same sample to both channels
  int16_t st[256];
  while (n) {
    size_t k = n > 128 ? 128 : n;
    for (size_t i = 0; i < k; i++) st[2 * i] = st[2 * i + 1] = s[i];
    i2s.write((uint8_t*)st, k * 4);
    s += k; n -= k;
  }
}
void ampOn()  { digitalWrite(PA_EN, LOW); delay(20); }
void ampOff() { delay(60); digitalWrite(PA_EN, HIGH); }

void synthMeow(float pitch, float secs) {         // pitch rises then falls, with harmonics
  const int total = SAMPLE_RATE * secs;
  int16_t b[128];
  float phase = 0;
  for (int i = 0; i < total;) {
    int k = 0;
    for (; k < 128 && i < total; k++, i++) {
      float t = (float)i / total;
      float f = pitch * (650 + 550 * sinf(PI * t) - 200 * t);
      phase += 2 * PI * f / SAMPLE_RATE;
      float env = sinf(PI * min(1.0f, t * 1.15f));
      float v = sinf(phase) + 0.45f * sinf(2 * phase) + 0.2f * sinf(3 * phase);
      b[k] = (int16_t)(v * env * 7000);
    }
    playMono(b, k);
  }
}

void synthPurr() {                                // rumble that pulses ~25x a second, until told to stop
  int16_t b[128];
  unsigned long i = 0, fadeOut = 0;
  while (fadeOut < 2400) {
    if (millis() > purrSoundUntil) fadeOut += 128;
    for (int k = 0; k < 128; k++, i++) {
      float t = (float)i / SAMPLE_RATE;
      float pulse = 0.5f + 0.5f * sinf(2 * PI * 25 * t);
      float noise = (float)random(-1000, 1000) / 1000.0f;
      float env = min(1.0f, t * 4) * (1.0f - fadeOut / 2400.0f);
      b[k] = (int16_t)(noise * pulse * env * 3500);
    }
    playMono(b, 128);
  }
}

void synthChomp() {                               // short crunchy click
  int16_t b[1200];
  for (int i = 0; i < 1200; i++) {
    float env = 1.0f - i / 1200.0f;
    b[i] = (int16_t)((float)random(-1000, 1000) / 1000.0f * env * env * 6000);
  }
  playMono(b, 1200);
}

// Raise the pitch by playing the speech faster (linear interpolation). Keeps its place
// between chunks so there are no clicks.
float pitchPos = 0;
int16_t pitchPrev = 0;
volatile bool voice2 = (BYTE_VOICE == 2);
void playPitched(const int16_t* s, size_t n) {
  int16_t out[128];
  int k = 0;
  while (pitchPos < n) {                          // samples: pitchPrev, s[0] .. s[n-1]
    int i = (int)pitchPos;
    float f = pitchPos - i;
    int16_t a = i == 0 ? pitchPrev : s[i - 1];
    out[k++] = (int16_t)(a + (s[i] - a) * f);
    if (k == 128) { playMono(out, k); k = 0; }
    pitchPos += voice2 ? VOICE2_PITCH : VOICE1_PITCH;
  }
  if (k) playMono(out, k);
  pitchPos -= n;
  if (n) pitchPrev = s[n - 1];
}

// On-screen status line (bottom middle), so problems show without a PC. The sound task
// sets it; the main loop draws it (the screen is only touched from one task).
char statusText[48] = "";
volatile uint8_t statusSeq = 0;
void setStatus(const char* fmt, ...) {
  va_list ap;
  va_start(ap, fmt);
  vsnprintf(statusText, sizeof(statusText), fmt, ap);
  va_end(ap);
  statusSeq++;
}

bool kokoroSay(const char* text) {                // stream Kokoro speech to the speaker
#ifdef KOKORO_HOST
  if (WiFi.status() != WL_CONNECTED) { setStatus("No Wi-Fi (2.4 GHz only)"); return false; }
  HTTPClient http;
  http.useHTTP10(true);                           // plain byte stream, no chunking
  http.setTimeout(15000);
  http.setConnectTimeout(4000);
  if (!http.begin(String("http://") + KOKORO_HOST + ":8880/v1/audio/speech")) { setStatus("Bad KOKORO_HOST"); return false; }
  http.addHeader("Content-Type", "application/json");
  String body = String("{\"model\":\"kokoro\",\"voice\":\"") + (voice2 ? VOICE2 : VOICE1) +
                "\",\"response_format\":\"pcm\",\"stream\":false,\"speed\":" + String(voice2 ? VOICE2_SPEED : VOICE1_SPEED) + ",\"input\":\"" + text + "\"}";
  setStatus("Asking Kokoro...");
  unsigned long asked = millis();
  int code = http.POST(body);
  if (code != 200) {
    if (code < 0) setStatus("Can't reach %s (%d)", KOKORO_HOST, code);
    else          setStatus("Kokoro error %d", code);
    http.end();
    return false;
  }
  setStatus("Talking (%lu ms, %d KB)", millis() - asked, http.getSize() / 1024);
  int played = 0;
  WiFiClient* s = http.getStreamPtr();
  int left = http.getSize();                      // -1 = unknown, read until closed
  static uint8_t raw[1024 + 1];
  size_t carry = 0;
  unsigned long lastData = millis();
  pitchPos = 0; pitchPrev = 0;
  speaking = true;
  while ((left > 0 || left == -1) && millis() - lastData < 3000) {
    int avail = s->available();
    if (avail <= 0) { if (!s->connected()) break; delay(2); continue; }
    int want = min(avail, 1024);
    if (left > 0) want = min(want, left);
    int got = s->readBytes(raw + carry, want);
    if (got <= 0) continue;
    lastData = millis();
    if (left > 0) left -= got;
    played += got;
    size_t have = carry + got;
    playPitched((int16_t*)raw, have / 2);
    carry = have & 1;
    if (carry) raw[0] = raw[have - 1];
  }
  speaking = false;
  http.end();
  if (played == 0) setStatus("Kokoro sent no audio");
  else setStatus("");
  return true;
#else
  setStatus("No KOKORO_HOST in secrets.h");
  return false;
#endif
}

void soundTask(void*) {
  SoundCmd c;
  for (;;) {
    if (xQueueReceive(soundQ, &c, portMAX_DELAY) != pdTRUE) continue;
    soundOn = true;
    ampOn();
    switch (c.kind) {
      case SND_MEOW:  synthMeow(c.pitch, c.secs); break;
      case SND_PURR:  synthPurr(); purring = false; break;
      case SND_CHOMP: synthChomp(); break;
      case SND_SAY:
        synthMeow(1.45f, 0.16f);                  // "mrrp!" before he talks
        setStatus("Thinking...");
        if (!kokoroSay(c.text)) { speaking = true; synthMeow(1.0f, 0.55f); speaking = false; }
        break;
      case SND_NEXUS: case SND_NEXUS_Q:             // Nexus's answer, in Byte's voice
        if (!kokoroSay(c.text)) { speaking = true; synthMeow(1.0f, 0.55f); speaking = false; }
        ampOff();
        delay(250);                                 // let the room go quiet before listening again
        if (c.kind == SND_NEXUS_Q) setStatus("Say yes or no");
        nexusSpoke();
        break;
    }
    if (uxQueueMessagesWaiting(soundQ) == 0) { ampOff(); soundOn = false; }
  }
}

void sound(uint8_t kind, float pitch = 1.0f, float secs = 0.4f, const char* text = "") {
  if (!audioOk) return;
  SoundCmd c = { kind, pitch, secs, {0} };
  strncpy(c.text, text, sizeof(c.text) - 1);
  xQueueSend(soundQ, &c, 0);                      // queue full: skip this sound
}

const char* const LINES[] = {
  "Hiya! Byte's on it!", "You're my favourite human, you know that?",
  "Snacks? Did somebody say snacks?", "Leave it to me! I'm a professional cat!",
  "Let's dance! Come on, come on!", "Meow! That means I like you.",
  "I'm not sleepy. Okay, maybe a little sleepy.", "Fish is the best food. That's a fact!",
  "Whoa, you're back! I missed you!", "Byte's on it! Wait, what are we doing?",
};
void talk() {
  sound(SND_SAY, 1.0f, 0.4f, LINES[random(sizeof(LINES) / sizeof(LINES[0]))]);
}

// dance state
int bpm = 116;
int moveOffset = 0;
long lastBeat = -1;
const int DANCE_MOVES = 5;

// ---------- floating effects ----------
enum FxKind : uint8_t { FX_HEART, FX_Z, FX_NOTE, FX_NOTE2, FX_Q, FX_BANG_K, FX_PURR_K, FX_CRUMB_K };
struct Fx { bool on; uint8_t kind; float x0, y0; unsigned long born; };
const int MAX_FX = 10;
Fx fx[MAX_FX];
unsigned long nextFx = 0;

void spawnFx(uint8_t kind, float x, float y, unsigned long now) {
  for (int i = 0; i < MAX_FX; i++)
    if (!fx[i].on) { fx[i] = { true, kind, x, y, now }; return; }
}

inline int snap(float v) { return (int)floorf(v / SCALE) * SCALE; }

// ---------- drawing ----------
inline void fillBlock(int x, int y, int w, int h, uint16_t c) {
  int x0 = x < 0 ? 0 : x, y0 = y < 0 ? 0 : y;
  int x1 = x + w > AW ? AW : x + w, y1 = y + h > AH ? AH : y + h;
  for (int yy = y0; yy < y1; yy++) {
    uint16_t* row = &buf[yy * AW];
    for (int xx = x0; xx < x1; xx++) row[xx] = c;
  }
}

// draw an indexed sprite into the buffer; maxCols < w crops it from the right
void drawSprite(const uint8_t* src, int w, int h, int x, int y, int maxCols = 999) {
  for (int j = 0; j < h; j++)
    for (int i = 0; i < w && i < maxCols; i++) {
      uint8_t p = src[j * w + i];
      if (p) fillBlock(x + i * SCALE, y + j * SCALE, SCALE, SCALE, pal[p]);
    }
}

void drawSceneIntoBuffer() {
  const uint8_t* bg = PET_BGS[scene];
  const int ax0 = AX / SCALE, ay0 = AY / SCALE;
  for (int j = 0; j < AH / SCALE; j++)
    for (int i = 0; i < AW / SCALE; i++)
      fillBlock(i * SCALE, j * SCALE, SCALE, SCALE, pal[bg[(ay0 + j) * BG_W + (ax0 + i)]]);
}

void drawIconTFT(const uint8_t* src, int w, int h, int ax, int ay) {
  for (int j = 0; j < h; j++)
    for (int i = 0; i < w; i++) {
      uint8_t p = src[j * w + i];
      if (p) tft.fillRect((ax + i) * SCALE, (ay + j) * SCALE, SCALE, SCALE, pal[p]);
    }
}

// status line: art rows 73-79, between the fish and bow buttons
const int STATUS_Y0 = 73, STATUS_X0 = 12, STATUS_X1 = 95;
void clearStatus() {                          // put the scene back under the status line
  const uint8_t* bg = PET_BGS[scene];
  for (int y = STATUS_Y0; y < BG_H; y++)
    for (int x = STATUS_X0; x < STATUS_X1; x++)
      tft.fillRect(x * SCALE, y * SCALE, SCALE, SCALE, pal[bg[y * BG_W + x]]);
}
void drawStatus(const char* text) {
  clearStatus();
  if (!text[0]) return;
  int w = strlen(text) * 6 + 8;
  int x = 160 - w / 2;
  tft.fillRoundRect(x, 222, w, 14, 4, 0x18E3);
  tft.setTextColor(0xFFFF);
  tft.setTextSize(1);
  tft.setCursor(x + 4, 225);
  tft.print(text);
}

// ---------- menu ----------
const uint16_t MENU_BG = 0x18E3, MENU_LINE = 0x39E7, MENU_TEXT = 0xFFFF, MENU_DIM = 0xBDF7;
const char* const SCENE_NAMES[SCENE_COUNT] = { "room", "park", "beach", "space" };
const char* const ACC_NAMES[ACC_COUNT] = { "none", "bow", "party hat", "crown", "sunglasses", "headphones", "scarf" };

void drawMenuButton() {
  tft.fillRoundRect(MBTN_X, MBTN_Y, MBTN_S, MBTN_S, 5, menuOpen ? MENU_LINE : MENU_BG);
  for (int i = 0; i < 3; i++) tft.fillRect(MBTN_X + 6, MBTN_Y + 7 + i * 6, MBTN_S - 12, 3, MENU_TEXT);
}
void menuLabel(int i, char* out, size_t n) {
  switch (i) {
    case 0: snprintf(out, n, "Feed"); break;
    case 1: snprintf(out, n, nexusConnected() ? "Ask Nexus" : "Talk"); break;
    case 2: snprintf(out, n, mood == DANCE ? "Stop dancing" : "Dance"); break;
    case 3: snprintf(out, n, (mood == SLEEP || mood == YAWN) ? "Wake up" : "Sleep"); break;
    case 4: snprintf(out, n, "Scene: %s", SCENE_NAMES[scene]); break;
    case 5: snprintf(out, n, "Wear: %s", ACC_NAMES[accessory]); break;
    case 6: snprintf(out, n, "Fur: %s", THEME_NAMES[furColor]); break;
    default: snprintf(out, n, "Voice: %d", voice2 ? 2 : 1); break;
  }
}
void drawMenu() {
  drawMenuButton();
  tft.fillRoundRect(MX, MY, MW, MH, 6, MENU_BG);
  tft.setTextFont(2);
  tft.setTextSize(1);
  char label[32];
  for (int i = 0; i < MENU_ITEMS; i++) {
    int y = MY + 3 + i * ITEM_H;
    if (i == 4) tft.drawFastHLine(MX + 6, y - 1, MW - 12, MENU_LINE);   // actions above, settings below
    menuLabel(i, label, sizeof(label));
    tft.setTextColor(i < 4 ? MENU_TEXT : MENU_DIM, MENU_BG);
    tft.drawString(label, MX + 10, y + 3);
  }
  tft.setTextFont(1);
}
void restoreBg(int px, int py, int pw, int ph) {   // put the scene back over a screen rectangle
  const uint8_t* bg = PET_BGS[scene];
  for (int y = py / SCALE; y <= (py + ph - 1) / SCALE && y < BG_H; y++)
    for (int x = px / SCALE; x <= (px + pw - 1) / SCALE && x < BG_W; x++)
      tft.fillRect(x * SCALE, y * SCALE, SCALE, SCALE, pal[bg[y * BG_W + x]]);
}
int lightPhase = -99;
void openMenu()  { menuOpen = true; menuUsed = millis(); drawMenu(); }
void closeMenu() {
  if (!menuOpen) return;
  menuOpen = false;
  restoreBg(MX, MY, MW, MH);
  drawMenuButton();
  lightPhase = -99;                           // fairy lights may have been under it
}

void drawSceneFull() {                        // whole screen, drawn column by column (a wipe)
  const uint8_t* bg = PET_BGS[scene];
  for (int x = 0; x < BG_W; x++)
    for (int y = 0; y < BG_H; y++)
      tft.fillRect(x * SCALE, y * SCALE, SCALE, SCALE, pal[bg[y * BG_W + x]]);
  if (menuOpen) drawMenu(); else drawMenuButton();
  lightPhase = -99;                           // force the fairy lights to redraw
}

void drawShadow(float lift, int ox) {
  int rx = (int)(19 - lift * 8);
  int cxp = PET_W / 2, cyp = PET_H - 2;
  for (int dy = -1; dy <= 1; dy++)
    for (int dx = -rx; dx < rx; dx++) {
      float e = (float)(dx * dx) / (rx * rx) + (float)(dy * dy) / 2.0f;
      if (e <= 1.0f)
        fillBlock(PET_X0 + ox + (cxp + dx) * SCALE, PET_Y0 + (cyp + dy + 1) * SCALE, SCALE, SCALE, SHADOWS[scene]);
    }
}

// ---------- twinkles + fairy lights (outside the redraw area) ----------
unsigned long nextTwinkle = 0;

bool underIcon(int ax, int ay) {             // art-pixel coords: under the menu button or open menu?
  int x = ax * SCALE, y = ay * SCALE;
  return (x + SCALE > MBTN_X && x < MBTN_X + MBTN_S && y + SCALE > MBTN_Y && y < MBTN_Y + MBTN_S) ||
         (menuOpen && x + SCALE > MX && x < MX + MW && y + SCALE > MY && y < MY + MH);
}

void updateDecor(unsigned long t, long beat) {
  if (t >= nextTwinkle && TW_SCENE_N[scene]) {
    nextTwinkle = t + 120 + random(200);
    const uint8_t* p = TW_SCENE[scene][random(TW_SCENE_N[scene])];
    if (underIcon(p[0], p[1])) return;
    uint8_t c = random(3) ? p[3] : p[2];
    tft.fillRect(p[0] * SCALE, p[1] * SCALE, SCALE, SCALE, pal[c]);
  }
  if (scene != SCENE_ROOM) return;
  int phase;
  if (mood == SLEEP)      phase = -2;
  else if (mood == DANCE) phase = (int)(beat % 4);
  else                    phase = (int)((t / 900) % 4);
  if (phase == lightPhase) return;
  lightPhase = phase;
  for (int i = 0; i < TW_LIGHTS; i++) {
    uint8_t c = (phase < 0) ? TW_LIGHT_OFF : TW_LIGHT_COLS[(i + phase) % 4];
    if (underIcon(TW_LIGHT_XY[i][0], TW_LIGHT_XY[i][1])) continue;
    tft.fillRect(TW_LIGHT_XY[i][0] * SCALE, TW_LIGHT_XY[i][1] * SCALE, SCALE, SCALE, pal[c]);
  }
}

// ---------- mood control ----------
void setMood(Mood m) {
  if (m != mood) {
    if (m == HAPPY && mood != FEED) sound(SND_MEOW, 1.25f, 0.28f);   // happy chirp
    if (m == YAWN)     sound(SND_MEOW, 0.7f, 0.9f);                  // yawn
    if (m == STARTLED) sound(SND_MEOW, 1.5f, 0.18f);                 // eep!
    if (m == FEED)     sound(SND_MEOW, 1.1f, 0.3f);                  // ooh, a treat
  }
  mood = m;
  moodStart = millis();
  nextFx = moodStart;
  lastBeat = -1;
}
void poke()        { lastInteract = millis(); if (mood == HAPPY) sound(SND_MEOW, 1.25f, 0.28f); setMood(HAPPY); }
void startDance(int newBpm = 116) { bpm = constrain(newBpm, 60, 200); moveOffset = 0; lastInteract = millis(); setMood(DANCE); }
void stopDance()   { lastInteract = millis(); setMood(IDLE); }
void nextMove()    { moveOffset = (moveOffset + 1) % DANCE_MOVES; }
void feed()        { lastInteract = millis(); setMood(FEED); }
void startle() {
  lastInteract = millis();
  for (int i = 0; i < MAX_FX; i++) if (fx[i].kind == FX_Z) fx[i].on = false;   // pop the Zs
  setMood(STARTLED);
  spawnFx(FX_BANG_K, PET_X0 + 108, PET_Y0 + 6, millis());
}
void purr(unsigned long ms) {
  lastInteract = millis();
  if (mood != PURR) setMood(PURR);
  purrUntil = millis() + ms;
  purrSoundUntil = purrUntil;
  if (!purring && audioOk) { purring = true; sound(SND_PURR); }
}
void saveSettings() {
  prefs.putUChar("scene", scene);
  prefs.putUChar("acc", accessory);
  prefs.putUChar("fur", furColor);
}
void setFurColor(int n) {
  furColor = (uint8_t)(((n % THEME_COUNT) + THEME_COUNT) % THEME_COUNT);
  for (int i = 0; i < 6; i++) pal[PET_RAMP_IDX[i]] = THEMES[furColor][i];
}
void nextScene()     { scene = (scene + 1) % SCENE_COUNT; drawSceneFull(); saveSettings(); }
void setAccessory(int n) { accessory = (uint8_t)(((n % ACC_COUNT) + ACC_COUNT) % ACC_COUNT); }
void nextAccessory() { setAccessory(accessory + 1); saveSettings(); if (mood != SLEEP && mood != DANCE) poke(); }  // show it off
void nextFurColor()  {
  setFurColor(furColor + 1); saveSettings();
  Serial.print("fur colour: "); Serial.println(THEME_NAMES[furColor]);
  if (mood != SLEEP && mood != DANCE) poke();
}
void playTrick(int n) {
  if (EXTRA_ANIM_COUNT == 0) return;
  const int count = EXTRA_ANIM_COUNT > 0 ? EXTRA_ANIM_COUNT : 1;   // (avoids a divide-by-zero warning)
  trick = ((n % count) + count) % count;
  lastInteract = millis();
  setMood(TRICK);
}
void beCurious(unsigned long t, int dir = 0) {    // ears perk up and Byte looks around
  lookDir = dir ? dir : (random(2) ? -1 : 1);
  lookUntil = t + 1100 + random(700);
  nextLook = t + 6000 + random(7000);
  if (!dir && random(2)) spawnFx(FX_Q, PET_X0 + (lookDir < 0 ? 15 : 114), PET_Y0 + 6, t);
}

// ---------- touch ----------
bool readTouch(int& x, int& y) {
  Wire.beginTransmission(TP_ADDR);
  Wire.write(0x02);
  if (Wire.endTransmission(false) != 0) return false;
  if (Wire.requestFrom((int)TP_ADDR, 5) != 5) return false;
  uint8_t n = Wire.read() & 0x0F;
  uint8_t xh = Wire.read(), xl = Wire.read(), yh = Wire.read(), yl = Wire.read();
  if (n == 0 || n > 2) return false;
  int rx = ((xh & 0x0F) << 8) | xl;           // portrait 0..239
  int ry = ((yh & 0x0F) << 8) | yl;           // portrait 0..319
#if TOUCH_SWAP_XY
  x = ry; y = rx;
#else
  x = rx; y = ry;
#endif
#if TOUCH_INVERT_X
  x = 319 - x;
#endif
#if TOUCH_INVERT_Y
  y = 239 - y;
#endif
  return true;
}

inline bool inBox(int x, int y, int bx, int by, int bw, int bh) {
  return x >= bx && x < bx + bw && y >= by && y < by + bh;
}
inline bool onPet(int x, int y)   { return inBox(x, y, AX + PET_X0 + 6, AY + PET_Y0 + 12, 132, 126); }
inline bool onMenuBtn(int x, int y) { return inBox(x, y, 0, 0, MBTN_X + MBTN_S + 6, MBTN_Y + MBTN_S + 6); }

void menuTap(int x, int y) {
  if (onMenuBtn(x, y)) { if (menuOpen) closeMenu(); else openMenu(); return; }
  if (!inBox(x, y, MX, MY, MW, MH)) { closeMenu(); return; }   // tap outside closes it
  menuUsed = millis();
  int i = constrain((y - MY - 3) / ITEM_H, 0, MENU_ITEMS - 1);
  switch (i) {
    case 0: closeMenu(); if (mood != FEED) feed(); break;
    case 1: closeMenu(); lastInteract = millis(); setMood(IDLE); if (nexusConnected()) nexusAsk(); else talk(); break;
    case 2: closeMenu(); if (mood == DANCE) stopDance(); else startDance(bpm); break;
    case 3: closeMenu(); if (mood == SLEEP || mood == YAWN) startle(); else { lastInteract = millis(); setMood(YAWN); } break;
    case 4: nextScene(); break;                         // redraws the screen and the menu
    case 5: nextAccessory(); drawMenu(); break;
    case 6: nextFurColor(); drawMenu(); break;
    default:
      voice2 = !voice2;
      prefs.putBool("voice2", voice2);
      drawMenu();
      lastInteract = millis(); setMood(IDLE); talk();   // so you hear the new voice
  }
}

struct TouchState { bool down; int x0, y0, x, y; unsigned long t0; float travel; bool stroked, longFired, menu; } ts = {};

void handleTouch(unsigned long now) {
  int x, y;
  bool down = readTouch(x, y);
  if (down && touchDebug) { Serial.print("touch "); Serial.print(x); Serial.print(", "); Serial.println(y); }

  if (down && !ts.down) {                                   // finger down
    ts = { true, x, y, x, y, now, 0, false, false, menuOpen || onMenuBtn(x, y) };
    return;
  }
  if (down && ts.down) {                                    // finger held / moving
    ts.travel += fabsf((float)(x - ts.x)) + fabsf((float)(y - ts.y));
    ts.x = x; ts.y = y;
    if (ts.menu) return;                                    // the menu only takes taps
    if (onPet(ts.x0, ts.y0) && mood != SLEEP && mood != DANCE && mood != FEED &&
        (ts.travel > 24 || now - ts.t0 > 450)) {
      ts.stroked = true;
      purr(1500);                                           // keeps purring while you pet
    }
    if (!onPet(ts.x0, ts.y0) && !ts.longFired && ts.travel < 20 && now - ts.t0 > 800) {
      ts.longFired = true;                                  // long-press background
      if (mood == DANCE) stopDance(); else startDance(bpm);
    }
    return;
  }
  if (!down && ts.down) {                                   // finger up
    ts.down = false;
    if (ts.menu) { if (ts.travel <= 20 && now - ts.t0 < 800) menuTap(ts.x0, ts.y0); return; }
    if (ts.stroked || ts.longFired || ts.travel > 20 || now - ts.t0 > 600) return;
    int tx = ts.x0, ty = ts.y0;
    if (onPet(tx, ty)) {
      bool dbl = now - lastPetTap < 550;
      lastPetTap = now;
      if (dbl && mood != SLEEP && mood != YAWN && mood != DANCE) { lastInteract = now; setMood(IDLE); talk(); return; }
      if (mood == SLEEP || mood == YAWN) startle();
      else if (mood == DANCE) nextMove();
      else poke();
      return;
    }
    if (mood == IDLE || mood == HAPPY || mood == PURR) {    // tap the background: look there
      lastInteract = now;
      if (mood != IDLE) setMood(IDLE);
      beCurious(now, tx < AX + PET_X0 + 72 ? -1 : 1);
    }
  }
}

// ---------- one animation frame ----------
void renderFrame(unsigned long t) {
  int level = 0, ox = 0, oy = 0;
  float lift = 0;
  float tailPeriod = 1800;
  long beat = 0;
  const uint8_t* bodySprite = nullptr;
  EarPose ear = EARS_NORMAL;
  bool earLayer = true;            // dance frames have ears baked in
  unsigned long dt = t - moodStart;
  // breathing shared by the calm moods
  float period = (mood == SLEEP) ? 4200.0f : (mood == PURR ? 3200.0f : 2600.0f);
  float b = (1.0f - cosf(2.0f * PI * fmodf((float)t, period) / period)) * 0.5f;
  int breath = (int)roundf(b * (PET_LEVELS - 1));
  // treat being eaten (FEED)
  int fishCols = 0; int fishX = 0, fishY = 0;
  int danceLean = 0, danceSq = 0;   // so accessories can follow the dance poses
  const uint8_t* trickFrame = nullptr;

  switch (mood) {
  case DANCE: {
    lastInteract = t;
    float beatMs = 60000.0f / bpm;
    beat = (long)(dt / beatMs);
    float bp = fmodf((float)dt, beatMs) / beatMs;
    int move = (int)((beat / 8 + moveOffset) % DANCE_MOVES);
    int lean = 0, arms = ARMS_NONE, sq = (bp < 0.15f) ? 1 : 0;
    int df = DFACE_VIBE;
    float hop = 0, sx = 0;
    switch (move) {
      case 0: hop = (bp > 0.15f) ? sinf((bp - 0.15f) / 0.85f * PI) * 2.0f : 0; break;
      case 1: { float s = sinf(2.0f * PI * dt / (2.0f * beatMs)); lean = (int)roundf(s * 2.0f); hop = fabsf(s); break; }
      case 2: arms = ARMS_BOTH; df = DFACE_SING; hop = sinf(bp * PI) * 7.0f; sq = (bp < 0.10f || bp > 0.92f) ? 1 : 0; break;
      case 3: arms = (beat % 2) ? ARMS_LEFT : ARMS_RIGHT; lean = (beat % 2) ? 1 : -1;
              df = (beat % 4 < 2) ? DFACE_SING : DFACE_VIBE; hop = sinf(bp * PI) * 2.0f; break;
      default: { float ph = 2.0f * PI * dt / (4.0f * beatMs); sx = sinf(ph) * 7.0f;
                 lean = (int)roundf(cosf(ph) * 2.0f); hop = sinf(bp * PI) * 3.0f; break; }
    }
    ox = snap(sx * SCALE);
    oy = -snap(hop * SCALE);
    lift = hop / 8.0f;
    bodySprite = PET_DANCE[df][lean + 2][arms][sq];
    earLayer = false;
    danceLean = lean; danceSq = sq;
    tailPeriod = beatMs;
    if (beat != lastBeat) {
      lastBeat = beat;
      bool left = beat % 2;
      spawnFx(left ? FX_NOTE : FX_NOTE2, PET_X0 + ox + (left ? 6 : 114) + random(12), PET_Y0 + 30, t);
    }
    break; }

  case HAPPY: {
    float ph = (dt % 520) / 520.0f;
    lift = sinf(ph * PI);
    oy = -snap(lift * 8 * SCALE);
    level = (ph < 0.10f || ph > 0.90f) ? 3 : (ph < 0.18f || ph > 0.82f) ? 1 : 0;
    tailPeriod = 600;
    bodySprite = PET_BODY[FACE_HAPPY][level];
    static const EarPose wiggle[4] = { EARS_PERK, EARS_FLICK_L, EARS_PERK, EARS_FLICK_R };
    ear = wiggle[(dt / 110) % 4];
    if (t >= nextFx) { spawnFx(FX_HEART, PET_X0 + 45 + random(54), PET_Y0 + 12 + oy, t); nextFx = t + 420; }
    break; }

  case PURR: {
    level = breath;
    tailPeriod = 3000;
    bodySprite = PET_BODY[FACE_CONTENT][level];
    ear = ((dt / 1400) % 3 == 2 && (dt % 1400) < 160) ? EARS_FLICK_R : EARS_NORMAL;
    if (t >= nextFx) {                                     // purr lines by the cheeks, the odd heart
      bool left = (dt / 500) % 2;
      spawnFx(FX_PURR_K, PET_X0 + (left ? 0 : 129), PET_Y0 + 81, t);
      if ((dt / 500) % 3 == 0) spawnFx(FX_HEART, PET_X0 + 57 + random(30), PET_Y0 + 24, t);
      nextFx = t + 500;
    }
    if (t > purrUntil) setMood(IDLE);
    break; }

  case FEED: {
    // 0-800 ms: treat drops from above; 800-2600 ms: three chomps; then happy
    const int MOUTH_X = PET_X0 + 72 - 13, MOUTH_Y = PET_Y0 + 93 - 6;
    level = 0;
    if (dt < 800) {
      float u = dt / 800.0f;
      fishX = MOUTH_X; fishY = snap(-20 + (MOUTH_Y + 20) * u * u);
      fishCols = FX_FISH_W;
      bodySprite = PET_BODY[FACE_SURPRISED][0];
      ear = EARS_PERK;
    } else if (dt < 2600) {
      int bite = (dt - 800) / 600;                          // 0,1,2
      bool open = ((dt - 800) % 600) < 300;
      bodySprite = PET_BODY[open ? FACE_HAPPY : FACE_CONTENT][open ? 0 : 1];
      level = open ? 0 : 1;
      fishX = MOUTH_X; fishY = MOUTH_Y + 3;
      fishCols = FX_FISH_W - bite * 3 - (open ? 0 : 3);
      static int lastChomp = -1;
      if (!open && bite != lastChomp) { lastChomp = bite; sound(SND_CHOMP); }
      if (dt < 900) lastChomp = -1;
      if (!open && t >= nextFx) {
        spawnFx(FX_CRUMB_K, MOUTH_X + 6 + random(12), MOUTH_Y + 12, t);
        spawnFx(FX_CRUMB_K, MOUTH_X + 12 + random(12), MOUTH_Y + 9, t);
        nextFx = t + 300;
      }
    } else {
      setMood(HAPPY);
      bodySprite = PET_BODY[FACE_HAPPY][0];
    }
    tailPeriod = 900;
    break; }

  case YAWN: {
    // big stretch + yawn, ears sink, then fall asleep
    level = (dt < 900) ? 0 : (dt < 1300 ? 1 : 2);
    bodySprite = PET_BODY[dt < 1400 ? FACE_YAWN : FACE_DROWSY][level];
    ear = (dt < 1000) ? EARS_NORMAL : EARS_DROOP;
    tailPeriod = 3000;
    if (dt > 1900) setMood(SLEEP);
    break; }

  case STARTLED: {
    // little jump, wide eyes, then happy to see you
    float u = dt < 360 ? dt / 360.0f : 1.0f;
    lift = sinf(u * PI) * 0.6f;
    oy = -snap(lift * 8 * SCALE);
    level = (dt < 60 || (dt > 330 && dt < 420)) ? 3 : 0;
    bodySprite = PET_BODY[FACE_SURPRISED][level];
    ear = EARS_PERK;
    tailPeriod = 400;
    if (dt > 950) setMood(HAPPY);
    break; }

  case SLEEP: {
    level = breath;
    tailPeriod = 5200;
    bodySprite = PET_BODY[dt < 900 ? FACE_DROWSY : FACE_SLEEP][level];
    ear = EARS_DROOP;
    if (dt > 900 && t >= nextFx) { spawnFx(FX_Z, PET_X0 + 105, PET_Y0 + 24, t); nextFx = t + 1300; }
    break; }

  case TRICK: {                     // an extra animation from extra_anims.h, played twice
    const ExtraAnim& a = EXTRA_ANIMS[trick];
    int f = a.frameMs ? (int)(dt / a.frameMs) : 9999;
    if (EXTRA_ANIM_COUNT == 0 || f >= a.n * 2) { setMood(IDLE); bodySprite = PET_BODY[FACE_OPEN][0]; break; }
    bodySprite = nullptr;
    trickFrame = a.frames[f % a.n];
    earLayer = false;
    tailPeriod = 900;
    break; }

  default: {  // IDLE
    level = breath;
    PetFace face = FACE_OPEN;
    if (t >= nextLook) beCurious(t);
    if (t < lookUntil) {
      face = (lookDir < 0) ? FACE_LOOK_L : FACE_LOOK_R;
      ear = EARS_PERK;
    } else {
      if (t >= nextTwitch) { twitchStart = t; twitchSide = random(2); nextTwitch = t + 3500 + random(4500); }
      unsigned long te = t - twitchStart;
      if (te < 110 || (te > 220 && te < 300)) ear = twitchSide ? EARS_FLICK_R : EARS_FLICK_L;
    }
    if (t >= nextBlink) { blinkStart = t; nextBlink = t + 2500 + random(3500); }
    unsigned long e = t - blinkStart;
    if (e < 50)       face = FACE_HALF;
    else if (e < 130) face = FACE_CLOSED;
    else if (e < 180) face = FACE_HALF;
    if (speaking) face = ((t / 140) % 2) ? FACE_HAPPY : FACE_CONTENT;   // mouth moves while talking
    else if (t >= nextTrick && EXTRA_ANIM_COUNT > 0) { nextTrick = t + 25000 + random(20000); playTrick(random(EXTRA_ANIM_COUNT)); }
    bodySprite = PET_BODY[face][level];
    break; }
  }

  float sw = sinf(2.0f * PI * fmodf((float)t, tailPeriod) / tailPeriod);
  int tailIdx = (int)roundf((sw + 1.0f) * 0.5f * (PET_TAILS - 1));

  // --- compose: scene, shadow, tail, body, ears, treat, effects ---
  drawSceneIntoBuffer();
  drawShadow(lift, ox);
  drawSprite(PET_TAIL[tailIdx], PET_W, PET_H, PET_X0 + ox, PET_Y0 + oy);
  if (trickFrame) {                  // extra frames sit bottom-centre on Byte's spot
    const ExtraAnim& a = EXTRA_ANIMS[trick];
    drawSprite(trickFrame, a.w, a.h, PET_X0 + ox + (PET_W - a.w) / 2 * SCALE, PET_Y0 + oy + (PET_H - a.h) * SCALE);
  } else {
    drawSprite(bodySprite, PET_W, PET_H, PET_X0 + ox, PET_Y0 + oy);
  }
  if (earLayer) drawSprite(PET_EARS[ear][level], PET_W, EAR_H, PET_X0 + ox, PET_Y0 + oy);
  if (accessory && !trickFrame) {    // accessory rides on the head (or the eyes, for sunglasses)
    const PetAccessory& a = PET_ACC[accessory];
    // anchor 0 = head top, 1 = eyes, 2 = body (scarf); offsets follow breathing / dance poses
    static const float LEAN_SHIFT[3] = { 1.72f, 1.0f, 0.45f };
    int dx = 0, dy;
    if (mood == DANCE) {
      dx = (int)roundf(danceLean * LEAN_SHIFT[a.anchor]);
      dy = (a.anchor == 0) ? danceSq * 2 : danceSq;
    } else if (a.anchor == 0) {
      dy = level;
    } else if (a.anchor == 1) {
      dy = (level >= 1) ? 1 : 0;
    } else {
      dy = (level >= 3) ? 2 : (level >= 1 ? 1 : 0);
    }
    drawSprite(a.px, a.w, a.h, PET_X0 + ox + (a.x + dx) * SCALE, PET_Y0 + oy + (a.y + dy) * SCALE);
  }
  if (fishCols > 0) drawSprite(fx_fish, FX_FISH_W, FX_FISH_H, fishX, fishY, fishCols);

  for (int i = 0; i < MAX_FX; i++) {
    if (!fx[i].on) continue;
    float age = (float)(t - fx[i].born);
    switch (fx[i].kind) {
      case FX_HEART:
        if (age > 1200) { fx[i].on = false; break; }
        drawSprite(fx_heart, FX_HEART_W, FX_HEART_H, snap(fx[i].x0 + sinf(age / 150.0f) * 6), snap(fx[i].y0 - age * 0.07f));
        break;
      case FX_Z:
        if (age > 2400) { fx[i].on = false; break; }
        drawSprite(fx_z, FX_Z_W, FX_Z_H, snap(fx[i].x0 + age * 0.02f + sinf(age / 300.0f) * 4), snap(fx[i].y0 - age * 0.045f));
        break;
      case FX_Q:
        if (age > 1000) { fx[i].on = false; break; }
        drawSprite(fx_q, FX_Q_W, FX_Q_H, snap(fx[i].x0), snap(fx[i].y0 - min(age, 250.0f) * 0.04f));
        break;
      case FX_BANG_K:
        if (age > 900) { fx[i].on = false; break; }
        drawSprite(fx_bang, FX_BANG_W, FX_BANG_H, snap(fx[i].x0), snap(fx[i].y0 - min(age, 150.0f) * 0.08f));
        break;
      case FX_PURR_K:
        if (age > 700) { fx[i].on = false; break; }
        drawSprite(fx_purr, FX_PURR_W, FX_PURR_H, snap(fx[i].x0 + (fx[i].x0 < PET_X0 + 60 ? -age : age) * 0.02f), snap(fx[i].y0 - age * 0.01f));
        break;
      case FX_CRUMB_K:
        if (age > 450) { fx[i].on = false; break; }
        drawSprite(fx_crumb, FX_CRUMB_W, FX_CRUMB_H, snap(fx[i].x0 + age * 0.02f), snap(fx[i].y0 + age * age * 0.0003f));
        break;
      default:
        if (age > 1500) { fx[i].on = false; break; }
        drawSprite(fx[i].kind == FX_NOTE ? fx_note : fx_note2, FX_NOTE_W, FX_NOTE_H,
                   snap(fx[i].x0 + sinf(age / 120.0f) * 5), snap(fx[i].y0 - age * 0.08f));
    }
  }

  if (!menuOpen) {
    tft.pushImage(AX, AY, AW, AH, buf);
  } else {                                     // leave the part under the menu alone
    const int cut = MX + MW - AX, top = MY - AY, bottom = MY + MH - AY;
    for (int r = 0; r < AH; r++) {
      if (r < top || r >= bottom) tft.pushImage(AX, AY + r, AW, 1, &buf[r * AW]);
      else tft.pushImage(AX + cut, AY + r, AW - cut, 1, &buf[r * AW + cut]);
    }
  }
  updateDecor(t, beat);
}

void setup() {
  Serial.begin(115200);
  pinMode(BOOT_BTN, INPUT_PULLUP);
  pinMode(45, OUTPUT);      // ES3C28P backlight is on IO45 (HIGH = on)
  digitalWrite(45, HIGH);
  pinMode(TP_RST, OUTPUT);  // reset the touch controller
  digitalWrite(TP_RST, LOW);
  delay(10);
  digitalWrite(TP_RST, HIGH);
  delay(300);
  Wire.begin(TP_SDA, TP_SCL);

  // sound: amp off, start I2S (so MCLK runs), then set up the codec
  pinMode(PA_EN, OUTPUT);
  digitalWrite(PA_EN, HIGH);
  i2s.setPins(I2S_BCLK, I2S_LRCK, I2S_DOUT, I2S_DIN, I2S_MCLK);
  if (i2s.begin(I2S_MODE_STD, SAMPLE_RATE, I2S_DATA_BIT_WIDTH_16BIT, I2S_SLOT_MODE_STEREO) && es8311Init()) {
    soundQ = xQueueCreate(3, sizeof(SoundCmd));
    xTaskCreatePinnedToCore(soundTask, "sound", 12288, nullptr, 1, nullptr, 0);
    audioOk = true;
    nexusBegin();
  } else {
    Serial.println("Sound not working: I2S or ES8311 failed");
  }
#ifdef WIFI_SSID
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, WIFI_PASS);   // connects in the background
#endif
  for (int i = 0; i < PET_PALETTE_N; i++) pal[i] = PET_PALETTE[i];
  prefs.begin("bytepet", false);                 // load saved choices
  scene = prefs.getUChar("scene", SCENE_ROOM) % SCENE_COUNT;
  setAccessory(prefs.getUChar("acc", 0));
  setFurColor(prefs.getUChar("fur", 0));
  voice2 = prefs.getBool("voice2", BYTE_VOICE == 2);
  tft.init();
  tft.setRotation(1);       // landscape 320x240; try 3 if upside down (then flip the touch settings too)
  tft.setSwapBytes(true);   // buffer holds plain RGB565
  randomSeed(esp_random());
  drawSceneFull();
  unsigned long now = millis();
  lastInteract = now;
  nextBlink = now + 2000;
  nextLook = now + 4000;
  nextTwitch = now + 2500;
  nextTrick = now + 20000;
  setMood(IDLE);
  sound(SND_MEOW, 1.0f, 0.5f);                    // hello
}

void loop() {
  unsigned long now = millis();

  // --- BOOT button: short press = happy / next move, long press = dance on/off ---
  static bool wasDown = false;
  static unsigned long downAt = 0;
  static bool longFired = false;
  bool down = digitalRead(BOOT_BTN) == LOW;
  if (down && !wasDown) { downAt = now; longFired = false; }
  if (down && !longFired && now - downAt > 600) {
    longFired = true;
    if (mood == DANCE) stopDance(); else startDance(bpm);
  }
  if (!down && wasDown && !longFired && now - downAt > 30) {
    if (mood == DANCE) nextMove(); else if (mood == SLEEP) startle(); else poke();
  }
  wasDown = down;

  while (Serial.available()) {
    char c = Serial.read();
    if (c == 'h') poke();
    if (c == 'v') talk();
    if (c == 'g') {                                 // switch voice 1 / 2 (saved)
      voice2 = !voice2;
      prefs.putBool("voice2", voice2);
      Serial.println(voice2 ? "voice 2: " VOICE2 : "voice 1: " VOICE1);
      talk();
    }
    if (c == 'x') playTrick(trick + 1);
    if (c == 's') setMood(YAWN);
    if (c == 'i') stopDance();
    if (c == 'd') startDance(bpm);
    if (c == 'n') nextMove();
    if (c == '+') bpm = min(bpm + 8, 200);
    if (c == '-') bpm = max(bpm - 8, 60);
    if (c == 'c' && mood == IDLE) beCurious(now);
    if (c == 'b') nextScene();
    if (c == 'a') nextAccessory();
    if (c == 'k') nextFurColor();
    if (c == 'f') feed();
    if (c == 'p') purr(2500);
    if (c == 'w') startle();
    if (c == 'q') nexusAsk();
    if (c == 'm') nexusMeter();
    if (c == 't') { touchDebug = !touchDebug; Serial.println(touchDebug ? "touch debug ON" : "touch debug OFF"); }
  }

  if (mood == HAPPY && now - moodStart > HAPPY_MS) setMood(IDLE);
  if (mood == IDLE && now - lastInteract > SLEEP_AFTER && !menuOpen) setMood(YAWN);
  if (menuOpen && now - menuUsed > 20000) closeMenu();
  static Mood menuMood = IDLE;                    // keep "Dance" / "Sleep" labels up to date
  if (menuOpen && (mood == DANCE) != (menuMood == DANCE)) drawMenu();
  if (menuOpen && (mood == SLEEP || mood == YAWN) != (menuMood == SLEEP || menuMood == YAWN)) drawMenu();
  menuMood = mood;

  static int wifiShown = 0;                       // show Wi-Fi status once after start-up
  if (!wifiShown && WiFi.status() == WL_CONNECTED) {
    wifiShown = 1;
    setStatus("Wi-Fi OK: %s", WiFi.localIP().toString().c_str());
  } else if (!wifiShown && now > 20000) {
    wifiShown = 2;
#ifdef WIFI_SSID
    setStatus("No Wi-Fi: check secrets.h (2.4 GHz)");
#else
    setStatus("No secrets.h: meows only");
#endif
  }
  static uint8_t shownSeq = 0;                    // draw the status line when it changes
  static unsigned long statusUntil = 0;
  if (statusSeq != shownSeq) {
    shownSeq = statusSeq;
    drawStatus(statusText);
    statusUntil = statusText[0] ? now + 6000 : 0;
  }
  if (statusUntil && now > statusUntil) { statusUntil = 0; clearStatus(); }

  if (audioOk) nexusLoop(now);

  if (now - lastFrame < FRAME_MS) return;
  lastFrame = now;
  handleTouch(now);
  renderFrame(now);
}
