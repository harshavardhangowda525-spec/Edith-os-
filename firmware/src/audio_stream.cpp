#include "audio_stream.h"

#include <ArduinoJson.h>
#include <WebSocketsClient.h>
#include <WiFi.h>

#include "sha256.h"

static WebSocketsClient ws;
static AudioStream* self = nullptr;
static uint8_t tokenBytes[32];
static bool tokenOk = false;
static volatile bool gAuthed = false;
static char gId[16];

static void onWsEvent(WStype_t type, uint8_t* payload, size_t length) {
  switch (type) {
    case WStype_DISCONNECTED: gAuthed = false; break;
    case WStype_TEXT: {
      JsonDocument doc;
      if (deserializeJson(doc, payload, length)) break;
      const char* challenge = doc["challenge"];
      if (challenge && tokenOk) {
        uint8_t mac[32];
        edith::hmacSha256(tokenBytes, 32, (const uint8_t*)challenge, strlen(challenge), mac);
        char hex[65];
        edith::toHex(mac, 32, hex);
        JsonDocument r;
        r["auth"] = hex;
        r["id"] = gId;
        char out[160];
        size_t n = serializeJson(r, out, sizeof(out));
        ws.sendTXT(out, n);
      } else if (doc["ok"] | false) {
        gAuthed = true;
      }
      break;
    }
    default: break;
  }
}

void AudioStream::begin(const WifiConfig& cfg, const char* deviceId) {
  self = this;
  edith::copyStr(id_, deviceId, sizeof(id_));
  edith::copyStr(gId, deviceId, sizeof(gId));
  reconfigure(cfg);
}

void AudioStream::reconfigure(const WifiConfig& cfg) {
  cfg_ = cfg;
  authed_ = gAuthed = false;
  if (wsStarted_) {
    ws.disconnect();
    wsStarted_ = false;
  }
  tokenOk = cfg_.token.length() == 64 && edith::fromHex(cfg_.token.c_str(), tokenBytes, 32) == 32;
  if (!cfg_.valid()) {
    if (started_) WiFi.disconnect(true);
    started_ = false;
    return;
  }
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(true);  // modem sleep: required for BLE + Wi-Fi coexistence
  WiFi.begin(cfg_.ssid.c_str(), cfg_.pass.c_str());
  started_ = true;
  lastWifiTry_ = millis();
}

void AudioStream::connectWs() {
  ws.begin(cfg_.host.c_str(), cfg_.port, "/audio");
  ws.onEvent(onWsEvent);
  ws.setReconnectInterval(3000);
  wsStarted_ = true;
}

bool AudioStream::wifiConnected() const { return started_ && WiFi.status() == WL_CONNECTED; }

const char* AudioStream::wifiState() const {
  if (!started_) return "not_configured";
  if (WiFi.status() != WL_CONNECTED) return "connecting";
  return gAuthed ? "streaming_ready" : "connected";
}

void AudioStream::loop(Mic& mic) {
  if (!started_) {
    Mic::Frame f;
    while (mic.pop(f)) {}  // nowhere to send: discard, never store
    return;
  }
  if (WiFi.status() != WL_CONNECTED) {
    if (millis() - lastWifiTry_ > 15000) {
      WiFi.reconnect();
      lastWifiTry_ = millis();
    }
    Mic::Frame f;
    while (mic.pop(f)) {}
    return;
  }
  if (!wsStarted_) connectWs();
  ws.loop();
  authed_ = gAuthed;
  static Mic::Frame f;
  static uint8_t buf[12 + Mic::FRAME_SAMPLES * 2];
  while (mic.pop(f)) {
    if (!authed_ || mic.muted()) continue;  // drop: never transmit while muted or unauthenticated
    buf[0] = 0xEA;
    buf[1] = 1;
    buf[2] = f.clipped ? 1 : 0;
    buf[3] = 0;
    memcpy(buf + 4, &f.seq, 4);
    uint16_t n = Mic::FRAME_SAMPLES;
    memcpy(buf + 8, &n, 2);
    memcpy(buf + 10, &f.peak, 2);
    memcpy(buf + 12, f.samples, sizeof(f.samples));
    if (ws.sendBIN(buf, sizeof(buf))) sent_++;
  }
}
