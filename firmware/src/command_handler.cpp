// Dispatches validated protocol messages to the device state, display, mic and config.
#include <ArduinoJson.h>
#include <WiFi.h>
#include <time.h>

#include "app.h"
#include "ble_link.h"
#include "board_config.h"
#include "renderer.h"

using namespace edith;

static char out[1024];

void sendJson(uint8_t type, const char* json) { ble.send(type, json, strlen(json), false); }

static void sendDoc(uint8_t type, JsonDocument& d) {
  size_t n = serializeJson(d, out, sizeof(out));
  ble.send(type, out, n, false);
}

static void ack(const Message& m, bool ok, uint8_t code) {
  if (!m.ackRequested()) return;
  JsonDocument d;
  d["ref"] = m.msgId;
  d["ok"] = ok;
  d["code"] = code;
  sendDoc(MSG_ACK, d);
}

static void sendError(uint8_t code, const char* msg, uint16_t ref) {
  JsonDocument d;
  d["code"] = code;
  d["msg"] = msg;
  d["ref"] = ref;
  sendDoc(MSG_ERROR, d);
}

void sendLog(char lvl, uint8_t code, const char* msg) {
  JsonDocument d;
  char l[2] = {lvl, 0};
  d["lvl"] = l;
  d["code"] = code;
  d["msg"] = msg;
  sendDoc(MSG_LOG, d);
  Serial.printf("[%c] E%u %s\n", lvl, code, msg);
}

void sendDeviceInfo() {
  JsonDocument d;
  d["proto"] = PROTO_VERSION;
  d["fw"] = EDITH_FW_VERSION;
  d["board"] = "esp32-wroom-32";
  d["id"] = app.deviceId;
  JsonArray caps = d["caps"].to<JsonArray>();
  if (app.display.present()) caps.add("oled128x64");
  if (app.mic.ok()) caps.add("mic_i2s");
  caps.add("mute_switch");
  caps.add("wifi_audio");
  caps.add("ble");
  d["sim"] = false;
  sendDoc(MSG_DEVICE_INFO, d);
}

void sendHwStatus() {
  JsonDocument d;
  d["heap"] = ESP.getFreeHeap();
  d["minHeap"] = ESP.getMinFreeHeap();
  d["up"] = millis() / 1000;
  d["rssi"] = ble.rssi();
  d["wifi"] = app.audio.wifiState();
  JsonArray i2c = d["i2c"].to<JsonArray>();
  uint8_t found[8];
  int n = i2cScan(found, 8);
  char a[6];
  for (int i = 0; i < n; ++i) {
    snprintf(a, sizeof(a), "0x%02X", found[i]);
    i2c.add(a);
  }
  d["oled"] = app.display.present();
  d["mic"] = app.mic.ok();
  if (board::BATTERY_ADC < 0) d["bat"] = nullptr;  // no measurement hardware fitted
  d["errors"] = app.errors + app.rx.errors();
  d["dropped"] = app.mic.dropped();
  sendDoc(MSG_HW_STATUS, d);
}

void sendMicState() {
  JsonDocument d;
  d["muted"] = app.mic.muted();
  d["streaming"] = app.mic.capturing() && app.audio.authenticated();
  d["peak"] = app.mic.peakDb();
  d["clip"] = false;
  sendDoc(MSG_MIC_STATE, d);
}

void sendTpStatus() {
  JsonDocument d;
  d["id"] = app.state.tp.id();
  d["line"] = app.state.tp.line();
  d["playing"] = app.state.tp.playing();
  int need = app.state.tp.need();
  if (need >= 0) d["need"] = need;
  sendDoc(MSG_TP_STATUS, d);
}

void updateClock(uint32_t now) {
  StatusInfo& st = app.state.status;
  if (!app.clockValid) {
    copyStr(st.time, "--:--", sizeof(st.time));
    st.date[0] = 0;
    return;
  }
  time_t t = (time_t)app.epochAtSync + (time_t)((now - app.millisAtSync) / 1000) + (time_t)app.tzMin * 60;
  struct tm tmv;
  gmtime_r(&t, &tmv);
  snprintf(st.time, sizeof(st.time), "%02d:%02d", tmv.tm_hour, tmv.tm_min);
  static const char* D[] = {"SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"};
  static const char* M[] = {"JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"};
  snprintf(st.date, sizeof(st.date), "%s %d %s", D[tmv.tm_wday], tmv.tm_mday, M[tmv.tm_mon]);
}

static void syncClock(JsonDocument& d, uint32_t now) {
  if (!d["t"].is<uint32_t>()) return;
  app.epochAtSync = d["t"];
  app.millisAtSync = now;
  if (d["tz"].is<int>()) app.tzMin = d["tz"];
  app.clockValid = true;
  updateClock(now);
}

static void copyLines(JsonArrayConst arr, char (*lines)[LINE_CAP], uint8_t cap, uint8_t& count) {
  count = 0;
  for (JsonVariantConst v : arr) {
    if (count >= cap) break;
    copyStr(lines[count++], v.as<const char*>(), LINE_CAP);
  }
}

static uint8_t runDiag(const char* test, JsonDocument& res) {
  res["test"] = test;
  bool all = !strcmp(test, "all");
  if (all || !strcmp(test, "i2c_scan")) {
    uint8_t found[8];
    int n = i2cScan(found, 8);
    char detail[48] = {0};
    for (int i = 0; i < n; ++i) snprintf(detail + strlen(detail), sizeof(detail) - strlen(detail), "%s0x%02X", i ? "," : "", found[i]);
    res["ok"] = app.display.present();
    res["detail"] = n ? detail : "no I2C devices (check SDA=21, SCL=22, 3V3, GND)";
    if (!all) return 0;
  }
  if (all || !strcmp(test, "mic_level")) {
    if (app.mic.muted()) {
      res["ok"] = false;
      res["detail"] = "muted by switch";
    } else if (!app.mic.ok()) {
      res["ok"] = false;
      res["detail"] = "I2S init failed";
    } else {
      int db = app.mic.measure(300);
      res["value"] = db;
      res["ok"] = app.mic.signalSeen() && db > -90;
      res["detail"] = app.mic.signalSeen() ? "signal" : "no signal (check SCK=26 WS=25 SD=33, L/R=GND)";
    }
    if (!all) return 0;
  }
  if (!strcmp(test, "pixels") || !strcmp(test, "font") || !strcmp(test, "mirror")) {
    TextModel& t = app.state.text;
    memset(&t, 0, sizeof(t));
    copyStr(t.title, "TEST", sizeof(t.title));
    if (!strcmp(test, "font")) {
      t.lineCount = 4;
      copyStr(t.lines[0], "ABCDEFGHIJKLMNOPQRSTU", LINE_CAP);
      copyStr(t.lines[1], "abcdefghijklmnopqrstu", LINE_CAP);
      copyStr(t.lines[2], "0123456789 !?.,:;-+/", LINE_CAP);
      copyStr(t.lines[3], "EDITH 21 CHARS/LINE", LINE_CAP);
    } else if (!strcmp(test, "mirror")) {
      t.lineCount = 2;
      copyStr(t.lines[0], "<- LEFT    RIGHT ->", LINE_CAP);
      copyStr(t.lines[1], "TOP OF SCREEN", LINE_CAP);
    } else {
      t.lineCount = 1;
      copyStr(t.lines[0], "PIXEL TEST: SEE BORDER", LINE_CAP);
    }
    app.state.showBase(Screen::TEXT, millis());
    res["ok"] = app.display.present();
    res["detail"] = app.display.present() ? "shown on OLED" : "OLED not detected";
    return 0;
  }
  if (!all && !res["ok"].is<bool>()) {
    res["ok"] = false;
    res["detail"] = "unknown test";
    return E_BAD_PAYLOAD;
  }
  return 0;
}

void handleMessage(const Message& m, uint32_t now) {
  app.lastHeardMs = now;
  if (m.duplicate) {  // already processed: re-ACK only
    ack(m, true, 0);
    return;
  }
  if (!isKnownType(m.type)) {
    sendError(E_UNKNOWN_TYPE, "unknown type", m.msgId);
    ack(m, false, E_UNKNOWN_TYPE);
    return;
  }
  JsonDocument d;
  if (m.length && deserializeJson(d, (const char*)m.payload, m.length)) {
    sendError(E_BAD_PAYLOAD, "bad json", m.msgId);
    ack(m, false, E_BAD_PAYLOAD);
    return;
  }
  DeviceState& s = app.state;
  uint8_t code = 0;
  switch (m.type) {
    case MSG_HELLO:
      syncClock(d, now);
      ack(m, true, 0);
      sendDeviceInfo();
      return;
    case MSG_CAPS_QUERY: sendDeviceInfo(); return;
    case MSG_ACK: case MSG_ERROR: return;
    case MSG_HEARTBEAT: syncClock(d, now); return;
    case MSG_SHOW_SCREEN: {
      Screen sc;
      if (screenFromName(d["screen"] | "", sc)) s.showBase(sc, now);
      else code = E_BAD_PAYLOAD;
      break;
    }
    case MSG_TEXT:
      memset(&s.text, 0, sizeof(s.text));
      copyStr(s.text.title, d["title"] | "EDITH", LINE_CAP);
      copyLines(d["lines"], s.text.lines, 5, s.text.lineCount);
      s.showBase(Screen::TEXT, now);
      break;
    case MSG_DASHBOARD: {
      memset(&s.dashboard, 0, sizeof(s.dashboard));
      for (JsonObjectConst t : d["tiles"].as<JsonArrayConst>()) {
        if (s.dashboard.tileCount >= 3) break;
        Tile& tl = s.dashboard.tiles[s.dashboard.tileCount++];
        copyStr(tl.icon, t["icon"] | "", sizeof(tl.icon));
        copyStr(tl.value, t["value"] | "", sizeof(tl.value));
        copyStr(tl.label, t["label"] | "", sizeof(tl.label));
      }
      copyStr(s.dashboard.footer, d["footer"] | "", LINE_CAP);
      if (d["alerts"].is<int>()) s.status.alerts = d["alerts"];
      copyStr(s.status.nextMeeting, d["next"] | "", sizeof(s.status.nextMeeting));
      if (d["show"] | true) s.showBase(Screen::DASHBOARD, now);
      break;
    }
    case MSG_NOTIFICATION: {
      NotificationModel n;
      memset(&n, 0, sizeof(n));
      copyStr(n.app, d["app"] | "", sizeof(n.app));
      copyStr(n.title, d["title"] | "", LINE_CAP);
      copyLines(d["lines"], n.lines, 3, n.lineCount);
      n.durMs = d["dur"] | 0;
      n.pri = d["pri"] | 1;
      s.showNotification(n, now);
      break;
    }
    case MSG_REMINDER: {
      ReminderModel r;
      memset(&r, 0, sizeof(r));
      copyStr(r.id, d["id"] | "", sizeof(r.id));
      copyStr(r.title, d["title"] | "", LINE_CAP);
      copyStr(r.time, d["time"] | "", sizeof(r.time));
      copyLines(d["lines"], r.lines, 2, r.lineCount);
      r.pri = d["pri"] | 2;
      r.durMs = d["dur"] | 0;
      s.showReminder(r, now);
      break;
    }
    case MSG_MEETING:
      memset(&s.meeting, 0, sizeof(s.meeting));
      copyStr(s.meeting.time, d["time"] | "", sizeof(s.meeting.time));
      copyStr(s.meeting.in, d["in"] | "", sizeof(s.meeting.in));
      copyStr(s.meeting.title, d["title"] | "", LINE_CAP);
      copyStr(s.meeting.sub, d["sub"] | "", LINE_CAP);
      s.meeting.progress = d["progress"] | 0;
      s.showBase(Screen::MEETING, now);
      break;
    case MSG_FOLLOWUPS:
      memset(&s.followups, 0, sizeof(s.followups));
      for (JsonObjectConst it : d["items"].as<JsonArrayConst>()) {
        if (s.followups.count >= 3) break;
        FollowupItem& f = s.followups.items[s.followups.count++];
        copyStr(f.text, it["text"] | "", LINE_CAP);
        f.done = it["done"] | false;
        f.urgent = it["urgent"] | false;
      }
      s.showBase(Screen::FOLLOWUPS, now);
      break;
    case MSG_AI_RESPONSE:
      memset(&s.ai, 0, sizeof(s.ai));
      for (JsonArrayConst page : d["pages"].as<JsonArrayConst>()) {
        if (s.ai.pageCount >= 8) break;
        uint8_t c;
        copyLines(page, s.ai.pages[s.ai.pageCount++], 3, c);
      }
      s.ai.page = d["page"] | 0;
      s.showBase(Screen::AI, now);
      break;
    case MSG_VOICE_STATE: {
      const char* st = d["state"] | "idle";
      VoiceState vs = !strcmp(st, "listening") ? VoiceState::LISTENING
                    : !strcmp(st, "processing") ? VoiceState::PROCESSING : VoiceState::IDLE;
      s.setVoice(vs, d["text"] | "", now);
      break;
    }
    case MSG_TP_INIT: {
      Font f = Font::SMALL;
      fontFromName(d["font"] | "small", f);
      s.tp.init(d["id"] | "", d["total"] | 0, f, d["interval"] | 2200, now);
      s.showBase(Screen::TELEPROMPTER, now);
      app.lastNeed = -2;
      break;
    }
    case MSG_TP_CHUNK: {
      const char* ptrs[16];
      uint8_t n = 0;
      for (JsonVariantConst v : d["lines"].as<JsonArrayConst>()) {
        if (n >= 16) break;
        ptrs[n++] = v.as<const char*>();
      }
      s.tp.chunk(d["id"] | "", d["start"] | 0, ptrs, n);
      break;
    }
    case MSG_TP_CONTROL: {
      TpAction a;
      if (tpActionFromName(d["action"] | "", a)) s.tpControl(a, d["interval"] | 0, now);
      else code = E_BAD_PAYLOAD;
      break;
    }
    case MSG_MIC_CONFIG:
      app.micStreamWanted = d["stream"] | false;
      app.mic.setStreaming(app.micStreamWanted);
      sendMicState();
      break;
    case MSG_CONFIG_SET: {
      DisplayConfig& c = s.config;
      if (d["brightness"].is<int>()) c.brightness = d["brightness"];
      if (d["contrast"].is<int>()) c.contrast = d["contrast"];
      if (d["flipH"].is<bool>()) c.flipH = d["flipH"];
      if (d["flipV"].is<bool>()) c.flipV = d["flipV"];
      if (d["rotation"].is<int>()) {
        int r = d["rotation"];
        if (r == 0 || r == 180) c.rotation = (uint16_t)r;
        else code = E_NOT_ALLOWED;  // 90/270 not supported on 128x64 in V1
      }
      if (d["notifDur"].is<uint32_t>()) c.notifDurMs = d["notifDur"];
      if (d["timeout"].is<int>()) c.timeoutS = d["timeout"];
      app.config.saveDisplay(c);
      app.display.apply(c);
      break;
    }
    case MSG_WIFI_CONFIG: {
      WifiConfig w;
      w.ssid = (const char*)(d["ssid"] | "");
      w.pass = (const char*)(d["pass"] | "");
      w.host = (const char*)(d["host"] | "");
      w.port = d["port"] | 8787;
      w.token = (const char*)(d["token"] | "");
      if (w.ssid.length() && !w.valid()) {
        code = E_BAD_PAYLOAD;
        break;
      }
      app.config.saveWifi(w);
      app.audio.reconfigure(w);
      break;
    }
    case MSG_SYSTEM: {
      const char* a = d["action"] | "";
      if (!strcmp(a, "sleep")) { s.sleep(now); app.display.power(false); }
      else if (!strcmp(a, "wake")) { s.wake(now); app.display.power(!app.displayOff); }
      else if (!strcmp(a, "display_off")) { app.displayOff = true; app.display.power(false); }
      else if (!strcmp(a, "display_on")) { app.displayOff = false; app.display.power(!s.asleep()); }
      else if (!strcmp(a, "dismiss")) s.dismissOverlay(now);
      else if (!strcmp(a, "reboot")) { ack(m, true, 0); delay(200); ESP.restart(); }
      else if (!strcmp(a, "factory_reset")) {
        if (strcmp(d["confirm"] | "", app.deviceId) != 0) {
          code = E_NOT_ALLOWED;
          break;
        }
        ack(m, true, 0);
        app.config.factoryReset();
        ble.deleteBonds();
        delay(300);
        ESP.restart();
      } else code = E_BAD_PAYLOAD;
      break;
    }
    case MSG_DIAG_RUN: {
      JsonDocument res;
      code = runDiag(d["test"] | "all", res);
      ack(m, code == 0, code);
      sendDoc(MSG_DIAG_RESULT, res);
      return;
    }
    default:
      code = E_NOT_ALLOWED;  // device-to-phone types sent to device
  }
  ack(m, code == 0, code);
}
