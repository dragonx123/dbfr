/*
 * Byte - a Tamagotchi-style assistant cat for the ES3C28P board.
 *
 * Board : ES3C28P (ESP32-S3-WROOM-1 N16R8, 2.8" ILI9341 240x320, FT6336G touch,
 *         ES8311 codec + FM8002E amp + built-in speaker)
 * Voice : Kokoro TTS on the mini PC (http://<mini-pc>:8880). If it can't be
 *         reached, Byte just meows.
 *
 * Libraries: "Adafruit ILI9341" (pulls in Adafruit GFX + BusIO). Everything else
 * (WiFi, HTTPClient, ESP_I2S, Preferences, Wire, SPI) comes with the ESP32 core.
 *
 * Controls (bottom row): FEED, PLAY, SLEEP, TALK. Tap his face to pet him.
 */

#include <WiFi.h>
#include <HTTPClient.h>
#include <Wire.h>
#include <SPI.h>
#include <Preferences.h>
#include <ESP_I2S.h>
#include <Adafruit_GFX.h>
#include <Adafruit_ILI9341.h>

#if __has_include("secrets.h")
  #include "secrets.h"            // your Wi-Fi + mini PC address (not in git)
#else
  #error "Copy secrets.h.example to secrets.h and fill it in"
#endif
#ifndef KOKORO_VOICE
  #define KOKORO_VOICE "af_heart"
#endif

// ---------------------------------------------------------------- pins
#define TFT_SCLK 12
#define TFT_MOSI 11
#define TFT_MISO 13
#define TFT_CS   10
#define TFT_DC   46
#define TFT_RST  -1
#define TFT_BL   45               // backlight, HIGH = on

#define I2C_SDA  16               // shared: touch 0x38 + codec 0x18
#define I2C_SCL  15
#define TOUCH_RST 18
#define FT6336_ADDR 0x38
#define ES8311_ADDR 0x18

#define I2S_MCLK 4
#define I2S_BCLK 5
#define I2S_LRCK 7
#define I2S_DOUT 8
#define PA_EN    1                // FM8002E amp: LOW = on
#define PA_ON    LOW
#define PA_OFF   HIGH

#define SAMPLE_RATE 24000         // Kokoro's PCM output rate
#define W 240
#define H 320

Adafruit_ILI9341 tft(TFT_CS, TFT_DC, TFT_RST);
I2SClass i2s;
Preferences prefs;

void drawCaption();

// ---------------------------------------------------------------- colours
#define RGB(r, g, b) (uint16_t)((((r) & 0xF8) << 8) | (((g) & 0xFC) << 3) | ((b) >> 3))
const uint16_t C_BG     = RGB(0x1B, 0x1F, 0x2A);
const uint16_t C_PANEL  = RGB(0x2A, 0x30, 0x40);
const uint16_t C_FUR    = RGB(0xF2, 0x9B, 0x38);
const uint16_t C_FUR_DK = RGB(0xC8, 0x72, 0x1E);
const uint16_t C_EAR_IN = RGB(0xF7, 0xB7, 0xC0);
const uint16_t C_EYE    = RGB(0x20, 0x20, 0x20);
const uint16_t C_TEXT   = RGB(0xEE, 0xEE, 0xEE);
const uint16_t C_HEART  = RGB(0xFF, 0x4D, 0x6D);
const uint16_t C_FOOD   = RGB(0xF2, 0x9B, 0x38);
const uint16_t C_ENERGY = RGB(0x4D, 0xB8, 0xFF);
const uint16_t C_FUN    = RGB(0x7C, 0xD9, 0x6B);

// ---------------------------------------------------------------- state
enum Mood { HAPPY, LOVE, HUNGRY, TIRED, BORED, SLEEPING };
const char *MOOD_NAME[] = {"happy", "loved", "hungry", "tired", "bored", "asleep"};

int food = 80, energy = 80, fun = 80;     // 0..100
bool asleep = false;
Mood shownMood = HAPPY;
uint32_t loveUntil = 0;                   // "loved" face after petting
uint32_t lastTick = 0, lastSave = 0, nextBlink = 0;
bool touchWasDown = false;
String caption = "";
uint32_t captionUntil = 0;              // captions fade after a few seconds

// ---------------------------------------------------------------- helpers
int clampi(int v) { return v < 0 ? 0 : (v > 100 ? 100 : v); }

Mood currentMood() {
  if (asleep) return SLEEPING;
  if (millis() < loveUntil) return LOVE;
  if (food < 30) return HUNGRY;
  if (energy < 25) return TIRED;
  if (fun < 30) return BORED;
  return HAPPY;
}

void saveStats() {
  prefs.putInt("food", food);
  prefs.putInt("energy", energy);
  prefs.putInt("fun", fun);
  prefs.putBool("asleep", asleep);
}

// ---------------------------------------------------------------- touch
bool readTouch(uint16_t *x, uint16_t *y) {
  uint8_t b[5];
  Wire.beginTransmission(FT6336_ADDR);
  Wire.write(0x02);
  if (Wire.endTransmission(false) != 0) return false;
  if (Wire.requestFrom((int)FT6336_ADDR, 5) != 5) return false;
  for (int i = 0; i < 5; i++) b[i] = Wire.read();
  if ((b[0] & 0x0F) == 0) return false;
  *x = min((int)(((b[1] & 0x0F) << 8) | b[2]), W - 1);
  *y = min((int)(((b[3] & 0x0F) << 8) | b[4]), H - 1);
  return true;
}

// ---------------------------------------------------------------- audio
void es8311Write(uint8_t reg, uint8_t val) {
  Wire.beginTransmission(ES8311_ADDR);
  Wire.write(reg);
  Wire.write(val);
  Wire.endTransmission();
}

bool es8311Init() {
  Wire.beginTransmission(ES8311_ADDR);
  if (Wire.endTransmission() != 0) return false;
  // Known-good DAC playback setup for MCLK = 256 x sample rate.
  static const uint8_t init[][2] = {
    {0x00,0x80},{0x01,0x3F},{0x02,0x00},{0x03,0x10},{0x04,0x10},
    {0x05,0x00},{0x06,0x03},{0x07,0x00},{0x08,0xFF},{0x09,0x0C},
    {0x0A,0x4C},{0x0B,0x00},{0x0C,0x00},{0x0D,0x01},{0x0E,0x02},
    {0x0F,0x00},{0x10,0x1F},{0x11,0x7F},{0x12,0x00},{0x13,0x10},
    {0x14,0x1A},{0x15,0x40},{0x16,0x24},{0x17,0xBF},{0x18,0x00},
    {0x19,0x00},{0x1A,0x00},{0x1B,0x0A},{0x1C,0x6A},
    {0x32,0xBF},{0x37,0x08},{0x44,0x50},
  };
  for (auto &r : init) { es8311Write(r[0], r[1]); delay(1); }
  return true;
}

// Write mono samples to both speaker channels.
void playMono(const int16_t *s, size_t n) {
  int16_t st[256];
  while (n) {
    size_t k = n > 128 ? 128 : n;
    for (size_t i = 0; i < k; i++) st[2 * i] = st[2 * i + 1] = s[i];
    i2s.write((uint8_t *)st, k * 4);
    s += k;
    n -= k;
  }
}

void ampOn()  { digitalWrite(PA_EN, PA_ON); delay(20); }
void ampOff() { delay(60); digitalWrite(PA_EN, PA_OFF); }

// A synthesized meow: pitch rises then falls, with a few harmonics.
void meow(float pitch, float seconds) {
  ampOn();
  const int total = SAMPLE_RATE * seconds;
  int16_t buf[128];
  float phase = 0;
  for (int i = 0; i < total;) {
    int k = 0;
    for (; k < 128 && i < total; k++, i++) {
      float t = (float)i / total;                         // 0..1
      float f = pitch * (650 + 550 * sinf(PI * t) - 200 * t);
      phase += 2 * PI * f / SAMPLE_RATE;
      float env = sinf(PI * min(1.0f, t * 1.15f));        // fade in/out
      float v = sinf(phase) + 0.45f * sinf(2 * phase) + 0.2f * sinf(3 * phase);
      buf[k] = (int16_t)(v * env * 7000);
    }
    playMono(buf, k);
  }
  ampOff();
}

// A purr: low rumble that pulses about 25 times a second.
void purr(float seconds) {
  ampOn();
  const int total = SAMPLE_RATE * seconds;
  int16_t buf[128];
  for (int i = 0; i < total;) {
    int k = 0;
    for (; k < 128 && i < total; k++, i++) {
      float t = (float)i / SAMPLE_RATE;
      float pulse = 0.5f + 0.5f * sinf(2 * PI * 25 * t);
      float noise = (float)random(-1000, 1000) / 1000.0f;
      float env = min(1.0f, min(t * 4, (seconds - t) * 4));
      buf[k] = (int16_t)(noise * pulse * env * 3500);
    }
    playMono(buf, k);
  }
  ampOff();
}

// Ask Kokoro for speech and play it as it downloads. Returns false on failure.
bool say(const String &text) {
  if (WiFi.status() != WL_CONNECTED) return false;
  HTTPClient http;
  http.useHTTP10(true);                 // no chunked encoding: plain byte stream
  http.setTimeout(15000);
  if (!http.begin(String("http://") + KOKORO_HOST + ":8880/v1/audio/speech")) return false;
  http.addHeader("Content-Type", "application/json");
  String body = String("{\"model\":\"kokoro\",\"voice\":\"") + KOKORO_VOICE +
                "\",\"response_format\":\"pcm\",\"stream\":false,\"speed\":1.05,\"input\":\"" +
                text + "\"}";
  int code = http.POST(body);
  if (code != 200) {
    Serial.printf("Kokoro error %d\n", code);
    http.end();
    return false;
  }
  WiFiClient *s = http.getStreamPtr();
  int left = http.getSize();            // -1 if unknown: read until closed
  uint8_t raw[1024 + 1];
  size_t carry = 0;                     // an odd byte left from the last read
  ampOn();
  uint32_t lastData = millis();
  while ((left > 0 || left == -1) && millis() - lastData < 3000) {
    size_t avail = s->available();
    if (!avail) {
      if (!s->connected()) break;
      delay(2);
      continue;
    }
    size_t want = min(avail, (size_t)1024);
    if (left > 0) want = min(want, (size_t)left);
    int got = s->readBytes(raw + carry, want);
    if (got <= 0) continue;
    lastData = millis();
    if (left > 0) left -= got;
    size_t have = carry + got;
    playMono((int16_t *)raw, have / 2);
    carry = have & 1;
    if (carry) raw[0] = raw[have - 1];
  }
  ampOff();
  http.end();
  return true;
}

// Speak a line, or meow if Kokoro isn't there.
void speak(const String &text) {
  caption = text;
  drawCaption();
  if (!say(text)) meow(1.0f, 0.55f);
}

// ---------------------------------------------------------------- drawing
void drawBar(int x, const char *label, int value, uint16_t colour) {
  tft.fillRect(x, 6, 74, 22, C_BG);
  tft.setTextSize(1);
  tft.setTextColor(C_TEXT);
  tft.setCursor(x, 6);
  tft.print(label);
  tft.drawRect(x, 17, 74, 10, C_PANEL);
  tft.fillRect(x + 1, 18, 72 * value / 100, 8, colour);
}

void drawStats() {
  drawBar(6, "FOOD", food, C_FOOD);
  drawBar(83, "ENERGY", energy, C_ENERGY);
  drawBar(160, "FUN", fun, C_FUN);
}

void drawHeart(int cx, int cy, int r, uint16_t c) {
  tft.fillCircle(cx - r / 2, cy - r / 3, r / 2 + 1, c);
  tft.fillCircle(cx + r / 2, cy - r / 3, r / 2 + 1, c);
  tft.fillTriangle(cx - r, cy - r / 4, cx + r, cy - r / 4, cx, cy + r, c);
}

// Face area: y 34..228. Head centre (120, 140).
const int HX = 120, HY = 140, HR = 78;
const int EYE_Y = 130, EYE_L = 92, EYE_R = 148;

void drawEyes(Mood m, bool closed) {
  // Clear the eye band, then draw the eyes for this mood.
  tft.fillRect(EYE_L - 22, EYE_Y - 22, (EYE_R - EYE_L) + 44, 44, C_FUR);
  for (int ex : {EYE_L, EYE_R}) {
    if (closed || m == SLEEPING) {
      tft.drawFastHLine(ex - 12, EYE_Y, 24, C_EYE);           // shut
      tft.drawFastHLine(ex - 12, EYE_Y + 1, 24, C_EYE);
    } else if (m == LOVE) {
      drawHeart(ex, EYE_Y, 12, C_HEART);
    } else if (m == HAPPY) {                                   // ^ ^
      tft.drawLine(ex - 12, EYE_Y + 6, ex, EYE_Y - 6, C_EYE);
      tft.drawLine(ex, EYE_Y - 6, ex + 12, EYE_Y + 6, C_EYE);
      tft.drawLine(ex - 12, EYE_Y + 7, ex, EYE_Y - 5, C_EYE);
      tft.drawLine(ex, EYE_Y - 5, ex + 12, EYE_Y + 7, C_EYE);
    } else if (m == TIRED) {                                   // half open
      tft.fillCircle(ex, EYE_Y + 2, 10, C_EYE);
      tft.fillRect(ex - 11, EYE_Y - 10, 23, 11, C_FUR_DK);
    } else {                                                   // big round
      tft.fillCircle(ex, EYE_Y, 12, C_EYE);
      tft.fillCircle(ex + 4, EYE_Y - 4, 4, ILI9341_WHITE);
    }
  }
}

void drawMouth(Mood m) {
  tft.fillRect(HX - 30, 152, 60, 34, C_FUR);
  tft.fillTriangle(HX - 6, 152, HX + 6, 152, HX, 159, C_EAR_IN);  // nose
  if (m == HUNGRY || m == BORED) {
    tft.fillCircle(HX, 172, 6, C_EYE);                             // "o"
  } else if (m == SLEEPING) {
    tft.drawFastHLine(HX - 6, 166, 12, C_EYE);
  } else {                                                         // "w"
    tft.drawCircle(HX - 7, 163, 7, C_EYE);
    tft.drawCircle(HX + 7, 163, 7, C_EYE);
    tft.fillRect(HX - 15, 152, 30, 11, C_FUR);
    tft.fillTriangle(HX - 6, 152, HX + 6, 152, HX, 159, C_EAR_IN);
  }
}

void drawFace(Mood m) {
  tft.fillRect(0, 34, W, 196, C_BG);
  // ears
  tft.fillTriangle(HX - 72, 104, HX - 58, 44, HX - 18, 74, C_FUR);
  tft.fillTriangle(HX + 72, 104, HX + 58, 44, HX + 18, 74, C_FUR);
  tft.fillTriangle(HX - 62, 94, HX - 56, 58, HX - 32, 76, C_EAR_IN);
  tft.fillTriangle(HX + 62, 94, HX + 56, 58, HX + 32, 76, C_EAR_IN);
  // head
  tft.fillCircle(HX, HY, HR, C_FUR);
  tft.fillTriangle(HX - 8, 64, HX + 8, 64, HX, 88, C_FUR_DK);   // forehead stripe
  // whiskers
  for (int i = -1; i <= 1; i++) {
    tft.drawLine(HX - 34, 162 + i * 7, HX - 74, 156 + i * 12, C_FUR_DK);
    tft.drawLine(HX + 34, 162 + i * 7, HX + 74, 156 + i * 12, C_FUR_DK);
  }
  drawEyes(m, false);
  drawMouth(m);
  if (m == SLEEPING) {
    tft.setTextColor(C_ENERGY);
    tft.setTextSize(2); tft.setCursor(196, 58); tft.print("z");
    tft.setTextSize(3); tft.setCursor(210, 38); tft.print("Z");
  }
  if (m == LOVE) drawHeart(200, 60, 12, C_HEART);
}

void drawCaption() {
  if (caption.length()) captionUntil = millis() + 5000;
  tft.fillRect(0, 230, W, 26, C_BG);
  tft.setTextSize(1);
  tft.setTextColor(C_TEXT);
  String t = caption.length() ? caption : String("Byte is ") + MOOD_NAME[currentMood()];
  if (t.length() > 38) t = t.substring(0, 37) + "~";
  tft.setCursor((W - t.length() * 6) / 2, 240);
  tft.print(t);
}

const char *BTN[] = {"FEED", "PLAY", "SLEEP", "TALK"};
void drawButtons() {
  for (int i = 0; i < 4; i++) {
    int x = i * 60;
    tft.fillRoundRect(x + 3, 262, 54, 52, 8, C_PANEL);
    tft.setTextSize(1);
    tft.setTextColor(C_TEXT);
    const char *label = (i == 2 && asleep) ? "WAKE" : BTN[i];
    tft.setCursor(x + 30 - strlen(label) * 3, 284);
    tft.print(label);
  }
}

void redrawAll() {
  tft.fillScreen(C_BG);
  shownMood = currentMood();
  drawStats();
  drawFace(shownMood);
  drawCaption();
  drawButtons();
}

// ---------------------------------------------------------------- lines
const char *LINES_HAPPY[]  = {"Hi! I'm Byte.", "Everything is purr-fect.", "You're my favourite human.",
                              "I'm watching the internet for you.", "Got any snacks? Just asking."};
const char *LINES_HUNGRY[] = {"My tummy is rumbling. Feed me?", "Is it dinner time? It feels like dinner time."};
const char *LINES_TIRED[]  = {"I'm so sleepy.", "Can I have a nap now?"};
const char *LINES_BORED[]  = {"I'm bored. Play with me!", "Let's do something fun."};
#define PICK(a) a[random(sizeof(a) / sizeof(a[0]))]

String lineFor(Mood m) {
  switch (m) {
    case HUNGRY: return PICK(LINES_HUNGRY);
    case TIRED:  return PICK(LINES_TIRED);
    case BORED:  return PICK(LINES_BORED);
    default:     return PICK(LINES_HAPPY);
  }
}

// ---------------------------------------------------------------- actions
void onTap(uint16_t x, uint16_t y) {
  if (y >= 258) {                         // buttons
    int b = x / 60;
    if (asleep && b != 2) return;         // only WAKE works while asleep
    if (b == 0) {
      food = clampi(food + 25);
      caption = "Nom nom nom!";
      drawStats(); drawCaption();
      meow(1.15f, 0.35f);
    } else if (b == 1) {
      fun = clampi(fun + 20);
      energy = clampi(energy - 8);
      caption = "Wheee!";
      drawStats(); drawCaption();
      meow(1.3f, 0.3f); meow(1.4f, 0.25f);
    } else if (b == 2) {
      asleep = !asleep;
      caption = asleep ? "Goodnight..." : "I'm awake!";
      redrawAll();
      if (!asleep) meow(0.9f, 0.7f);
    } else {
      speak(lineFor(currentMood()));
    }
    saveStats();
  } else if (y > 40 && y < 228 && !asleep) {   // petting his face
    fun = clampi(fun + 5);
    loveUntil = millis() + 4000;
    caption = "Purrrr...";
    drawStats(); drawCaption();
    purr(1.2f);
  }
}

// Every minute: stats drift. Asleep he recharges.
void tick() {
  food = clampi(food - 2);
  if (asleep) {
    energy = clampi(energy + 6);
    if (energy == 100) { asleep = false; caption = "Good morning!"; redrawAll(); meow(0.9f, 0.7f); }
  } else {
    energy = clampi(energy - 1);
    fun = clampi(fun - 2);
  }
  drawStats();
}

// ---------------------------------------------------------------- setup / loop
void setup() {
  Serial.begin(115200);
  pinMode(PA_EN, OUTPUT);
  digitalWrite(PA_EN, PA_OFF);             // amp off until the codec is ready
  pinMode(TFT_BL, OUTPUT);
  digitalWrite(TFT_BL, HIGH);

  SPI.begin(TFT_SCLK, TFT_MISO, TFT_MOSI, TFT_CS);
  tft.begin();
  tft.setRotation(0);
  tft.fillScreen(C_BG);

  Wire.begin(I2C_SDA, I2C_SCL);
  pinMode(TOUCH_RST, OUTPUT);
  digitalWrite(TOUCH_RST, LOW);  delay(10);
  digitalWrite(TOUCH_RST, HIGH); delay(300);

  // I2S first so MCLK is running while the codec is set up.
  i2s.setPins(I2S_BCLK, I2S_LRCK, I2S_DOUT, -1, I2S_MCLK);
  if (!i2s.begin(I2S_MODE_STD, SAMPLE_RATE, I2S_DATA_BIT_WIDTH_16BIT, I2S_SLOT_MODE_STEREO))
    Serial.println("I2S failed");
  if (!es8311Init()) Serial.println("ES8311 not found");

  prefs.begin("byte", false);
  food = prefs.getInt("food", 80);
  energy = prefs.getInt("energy", 80);
  fun = prefs.getInt("fun", 80);
  asleep = prefs.getBool("asleep", false);
  randomSeed(esp_random());

  caption = "Connecting to Wi-Fi...";
  redrawAll();
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, WIFI_PASS);
  for (int i = 0; i < 40 && WiFi.status() != WL_CONNECTED; i++) delay(250);
  caption = WiFi.status() == WL_CONNECTED ? "" : "No Wi-Fi: I can only meow";
  drawCaption();

  lastTick = lastSave = millis();
  nextBlink = millis() + 3000;
  if (!asleep) speak("Hi! I'm Byte.");
  caption = "";
  drawCaption();
}

void loop() {
  uint32_t now = millis();

  uint16_t x, y;
  bool down = readTouch(&x, &y);
  if (down && !touchWasDown) onTap(x, y);
  touchWasDown = down;

  if (now - lastTick >= 60000) { lastTick = now; tick(); }
  if (now - lastSave >= 300000) { lastSave = now; saveStats(); }

  Mood m = currentMood();
  if (m != shownMood) {
    shownMood = m;
    drawFace(m);
    if (caption.length() && m != LOVE) caption = "";
    drawCaption();
  }

  if (caption.length() && now > captionUntil) { caption = ""; drawCaption(); }

  if (now >= nextBlink && m != SLEEPING) {   // blink now and then
    drawEyes(m, true);
    delay(120);
    drawEyes(m, false);
    nextBlink = now + random(2500, 6000);
  }
  delay(20);
}
