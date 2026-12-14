// Byte as a "Hey Nexus" satellite (needs NEXUS_HOST, NEXUS_PORT and NEXUS_KEY in secrets.h; the
// Nexus installer prints them). His microphone streams to Nexus on the PC, which listens for the
// wake word, writes down what you said, asks the AI and sends the answer back; Byte says it in his
// own Kokoro voice. Nothing is streamed while Byte is making a sound himself.
// Protocol: see nexus/nexus/satellite.py.

#ifdef NEXUS_HOST
#ifndef NEXUS_PORT
  #define NEXUS_PORT 8790
#endif

struct NexusEvent { char kind; char text[400]; };
QueueHandle_t nexusQ;
volatile bool nexusUp = false, nexusAskNow = false, nexusDone = false, micMeter = false;

void nexusPush(char kind, const char* text) {
  NexusEvent e = { kind, {0} };
  strncpy(e.text, text, sizeof(e.text) - 1);
  xQueueSend(nexusQ, &e, 0);
}

void nexusTask(void*) {
  WiFiClient c;
  static int16_t st[480 * 2];         // 20 ms of 24 kHz stereo from the codec
  static int16_t mono[1280];          // 80 ms of 16 kHz mono = one packet
  static char line[420];
  int filled = 0, len = 0, peak = 0;
  uint32_t phase = 0;
  int16_t prev = 0;
  bool authed = false, tried = false;
  unsigned long retryAt = 0, meterAt = 0;
  for (;;) {
    // keep the connection up
    if (!c.connected()) {
      if (authed) { authed = false; nexusUp = false; nexusPush('D', ""); }
      else if (tried) nexusPush('K', "");          // hung up before "OK": wrong key
      tried = false;
      len = 0;
      if (WiFi.status() == WL_CONNECTED && millis() > retryAt) {
        c.stop();
        if (c.connect(NEXUS_HOST, NEXUS_PORT, 3000)) {
          c.setNoDelay(true);
          c.print("NEXUS1 " NEXUS_KEY "\n");
          tried = true;
        }
        retryAt = millis() + 15000;
      }
    }

    // microphone: left slot of the codec (ES8311 reg 0x44), 24 kHz -> 16 kHz (keep 2 of every 3)
    size_t got = i2s.readBytes((char*)st, sizeof(st));   // also paces this loop
    for (size_t i = 0; i < got / 4; i++) {
      int16_t s = st[2 * i];
      int16_t smooth = (int16_t)(((int32_t)prev + s) / 2);  // a little low-pass before dropping samples
      prev = s;
      if (abs(s) > peak) peak = abs(s);
      if (phase++ % 3 == 2) continue;
      mono[filled++] = smooth;
      if (filled == 1280) {
        filled = 0;
        if (authed && !soundOn) { c.write('A'); c.write((uint8_t*)mono, sizeof(mono)); }
      }
    }
    if (micMeter && millis() - meterAt > 500) {             // Serial 'm': is the mic working?
      meterAt = millis();
      Serial.printf("mic peak %5d %s\n", peak, authed ? "(streaming to Nexus)" : "");
      peak = 0;
    }

    // signals to Nexus
    if (nexusAskNow) { nexusAskNow = false; if (authed) c.write('L'); }
    if (nexusDone)   { nexusDone = false;   if (authed) c.write('S'); }

    // lines from Nexus
    while (c.available()) {
      char ch = c.read();
      if (ch == '\r') continue;
      if (ch != '\n') { if (len < (int)sizeof(line) - 1) line[len++] = ch; continue; }
      line[len] = 0;
      if (!authed && strcmp(line, "OK") == 0) { authed = true; nexusUp = true; nexusPush('C', ""); }
      else if (authed && len >= 1) nexusPush(line[0], len > 2 ? line + 2 : "");
      len = 0;
    }
  }
}

void nexusBegin() {
  nexusQ = xQueueCreate(4, sizeof(NexusEvent));
  xTaskCreatePinnedToCore(nexusTask, "nexus", 8192, nullptr, 1, nullptr, 0);
}
bool nexusConnected() { return nexusUp; }
void nexusAsk()       { nexusAskNow = true; setStatus("Listening..."); }
void nexusSpoke()     { nexusDone = true; }
void nexusMeter()     { micMeter = !micMeter; Serial.println(micMeter ? "mic meter ON" : "mic meter OFF"); }

void nexusLoop(unsigned long now) {                  // main loop: show and say what Nexus sent
  NexusEvent e;
  while (xQueueReceive(nexusQ, &e, 0) == pdTRUE) {
    switch (e.kind) {
      case 'C': setStatus("Nexus connected"); break;
      case 'D': setStatus("Nexus disconnected"); break;
      case 'K': setStatus("Nexus said no: check NEXUS_KEY"); break;
      case 'W':                                     // "Hey Nexus": ears up, a little chirp
        lastInteract = now;
        if (mood == SLEEP || mood == YAWN) startle();
        else { if (mood == DANCE) stopDance(); setMood(IDLE); }
        beCurious(now);
        sound(SND_MEOW, 1.5f, 0.12f);
        setStatus("Listening...");
        break;
      case 'H': setStatus("\"%s\"", e.text); break;
      case 'A': case 'Y': {
        lastInteract = now;
        if (mood != SLEEP) setMood(IDLE);
        SoundCmd c = { (uint8_t)(e.kind == 'Y' ? SND_NEXUS_Q : SND_NEXUS), 1.0f, 0.4f, {0} };
        strncpy(c.text, e.text, sizeof(c.text) - 1);
        if (xQueueSend(soundQ, &c, pdMS_TO_TICKS(300)) != pdTRUE) nexusSpoke();   // never leave Nexus waiting
        break;
      }
      case 'E': setStatus("%s", e.text); break;
    }
  }
}

#else   // no Nexus in secrets.h: Byte works as before
void nexusBegin() {}
bool nexusConnected() { return false; }
void nexusAsk() {}
void nexusSpoke() {}
void nexusMeter() { Serial.println("No NEXUS_HOST in secrets.h"); }
void nexusLoop(unsigned long) {}
#endif
