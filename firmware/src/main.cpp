// EDITH OS firmware entry point. Non-blocking cooperative loop; microphone capture runs in its
// own FreeRTOS task (core 0). Watchdog: 10 s task WDT on the loop task.
#include <Arduino.h>
#include <esp_task_wdt.h>

#include "app.h"
#include "ble_link.h"
#include "board_config.h"
#include "framebuffer.h"

using namespace edith;

App app;
static Framebuffer fb;
static uint32_t tRender = 0, tSecond = 0, tHeartbeat = 0, tHw = 0, tMicState = 0, tLevel = 0;
static bool lastMuted = true;

static void buildDeviceId() {
  uint64_t mac = ESP.getEfuseMac();
  snprintf(app.deviceId, sizeof(app.deviceId), "EDITH-%02X%02X", (uint8_t)(mac >> 32), (uint8_t)(mac >> 40));
}

static void reportBootErrors() {
  if (!app.display.present()) {
    Serial.println("[E] E10 OLED not found on I2C (SDA=21 SCL=22, addr 0x3C/0x3D). Continuing headless.");
    app.errors++;
  }
  if (!app.mic.ok()) {
    Serial.println("[E] E11 I2S driver init failed");
    app.errors++;
    ErrorModel& e = app.state.error;
    e.code = E_I2S_INIT;
    copyStr(e.title, "MIC", sizeof(e.title));
    e.lineCount = 2;
    copyStr(e.lines[0], "I2S init failed", LINE_CAP);
    copyStr(e.lines[1], "SCK26 WS25 SD33", LINE_CAP);
  }
}

void setup() {
  Serial.begin(115200);
  delay(50);
  Serial.printf("\nEDITH OS firmware %s\n", EDITH_FW_VERSION);
  buildDeviceId();
  app.config.begin();
  app.config.loadDisplay(app.state.config);
  app.display.begin();
  app.display.apply(app.state.config);
  app.mic.begin();
  lastMuted = app.mic.muted();
  app.state.status.muted = lastMuted;
  copyStr(app.state.status.fw, EDITH_FW_VERSION, sizeof(app.state.status.fw));
  reportBootErrors();
  ble.begin(app.deviceId);
  app.audio.begin(app.config.loadWifi(), app.deviceId);
  app.state.begin(millis());
  esp_task_wdt_init(10, true);
  esp_task_wdt_add(nullptr);
  Serial.printf("id=%s oled=%s(0x%02X) mic=%s muted=%d\n", app.deviceId, app.display.present() ? "ok" : "missing",
                app.display.address(), app.mic.ok() ? "ok" : "fail", (int)lastMuted);
}

static void handleSerial() {
  // Tiny serial console for bench testing without the phone: help | status | test <name> | screen <name>
  static char line[64];
  static uint8_t n = 0;
  while (Serial.available()) {
    char c = (char)Serial.read();
    if (c == '\r') continue;
    if (c != '\n' && n < sizeof(line) - 1) {
      line[n++] = c;
      continue;
    }
    line[n] = 0;
    n = 0;
    if (!strcmp(line, "help")) {
      Serial.println("commands: status | i2c | mic | screen <name> | flip | reboot");
    } else if (!strcmp(line, "status")) {
      Serial.printf("fw=%s id=%s heap=%u min=%u up=%lus ble=%d rssi=%d wifi=%s muted=%d capturing=%d peak=%ddB screen=%s\n",
                    EDITH_FW_VERSION, app.deviceId, ESP.getFreeHeap(), ESP.getMinFreeHeap(), millis() / 1000,
                    (int)ble.connected(), ble.rssi(), app.audio.wifiState(), (int)app.mic.muted(),
                    (int)app.mic.capturing(), app.mic.peakDb(), screenName(app.state.visible()));
    } else if (!strcmp(line, "i2c")) {
      uint8_t f[8];
      int k = i2cScan(f, 8);
      Serial.printf("i2c devices: %d\n", k);
      for (int i = 0; i < k; ++i) Serial.printf("  0x%02X\n", f[i]);
    } else if (!strcmp(line, "mic")) {
      Serial.printf("mic peak: %d dBFS (muted=%d)\n", app.mic.measure(500), (int)app.mic.muted());
    } else if (!strncmp(line, "screen ", 7)) {
      Screen s;
      if (screenFromName(line + 7, s)) app.state.showBase(s, millis());
      else Serial.println("unknown screen");
    } else if (!strcmp(line, "flip")) {
      app.state.config.flipH = !app.state.config.flipH;
      app.display.apply(app.state.config);
      app.config.saveDisplay(app.state.config);
      Serial.printf("flipH=%d (saved)\n", (int)app.state.config.flipH);
    } else if (!strcmp(line, "reboot")) {
      ESP.restart();
    } else if (line[0]) {
      Serial.println("unknown command, type help");
    }
  }
}

void loop() {
  uint32_t now = millis();
  esp_task_wdt_reset();
  handleSerial();

  // physical mute switch
  app.mic.pollSwitch(now);
  if (app.mic.switchChanged()) {
    bool m = app.mic.muted();
    app.state.status.muted = m;
    char ev[40];
    snprintf(ev, sizeof(ev), "{\"event\":\"%s\"}", m ? "mute_on" : "mute_off");
    sendJson(MSG_INPUT_EVENT, ev);
    sendMicState();
  }

  // BLE events
  uint32_t passkey;
  if (ble.pairingRequested(passkey)) {
    char code[8];
    snprintf(code, sizeof(code), "%06lu", (unsigned long)passkey);
    app.state.onPairing(code, app.deviceId, 60);
    Serial.printf("pairing passkey %s\n", code);
  }
  bool isConnect;
  if (ble.takeConnectEvent(isConnect)) {
    if (isConnect) {
      app.state.onConnected(now);
    } else {
      app.state.onDisconnected(now);
      app.rx.reset();
      app.micStreamWanted = false;
      app.mic.setStreaming(false);  // never stream without a connected, controlling phone
    }
  }

  // incoming frames
  BleLink::RxFrame f;
  Message msg;
  while (ble.popFrame(f)) {
    if (app.rx.push(f.data, f.len, now, msg)) handleMessage(msg, now);
    else if (app.rx.lastStatus() == DecodeStatus::VERSION) sendJson(MSG_ERROR, "{\"code\":2,\"msg\":\"protocol version\"}");
  }

  app.state.tick(now);
  app.audio.loop(app.mic);

  if (ble.connected()) {
    if (app.state.tp.takeDirty() || app.state.tp.need() != app.lastNeed) {
      app.lastNeed = app.state.tp.need();
      if (app.state.tp.active()) sendTpStatus();
    }
    if (now - tHeartbeat >= 5000) {
      tHeartbeat = now;
      char hb[32];
      snprintf(hb, sizeof(hb), "{\"up\":%lu}", (unsigned long)(now / 1000));
      sendJson(MSG_HEARTBEAT, hb);
    }
    if (now - tHw >= 5000) {
      tHw = now;
      sendHwStatus();
    }
    if (app.mic.capturing() && now - tMicState >= 1000) {
      tMicState = now;
      sendMicState();
    }
  }

  if (now - tLevel >= 100) {
    tLevel = now;
    app.state.pushMicLevel(app.mic.capturing() ? app.mic.level12() : 0);
  }

  if (now - tSecond >= 1000) {
    tSecond = now;
    updateClock(now);
    DiagModel& dg = app.state.diag;
    dg.oledOk = app.display.present();
    dg.i2cAddr = app.display.address();
    dg.micOk = app.mic.ok() && app.mic.signalSeen();
    dg.micPeakDb = (int16_t)app.mic.peakDb();
    dg.bleConnected = ble.connected();
    dg.rssi = (int16_t)ble.rssi();
    dg.freeHeap = ESP.getFreeHeap();
    dg.totalHeap = ESP.getHeapSize();
    dg.uptimeS = now / 1000;
    if (app.state.base() == Screen::PAIRING && app.state.pairing.secondsLeft > 0) app.state.pairing.secondsLeft--;
  }

  if (now - tRender >= 50) {
    tRender = now;
    bool panelOn = !app.state.asleep() && !app.displayOff;
    app.display.power(panelOn);
    if (panelOn) {
      app.state.render(fb, now);
      app.display.push(fb);
    }
  }
  delay(1);
}
