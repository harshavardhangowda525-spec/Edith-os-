#pragma once
#include <Arduino.h>

#include "config_store.h"
#include "mic.h"

// Wi-Fi + authenticated WebSocket client that streams microphone frames to the phone.
// Only active when Wi-Fi is configured AND the phone enabled streaming AND not muted.
class AudioStream {
 public:
  void begin(const WifiConfig& cfg, const char* deviceId);
  void reconfigure(const WifiConfig& cfg);
  void loop(Mic& mic);
  bool wifiConnected() const;
  bool authenticated() const { return authed_; }
  const char* wifiState() const;
  uint32_t framesSent() const { return sent_; }

 private:
  void connectWs();
  WifiConfig cfg_;
  char id_[16] = {0};
  bool started_ = false, wsStarted_ = false, authed_ = false;
  uint32_t sent_ = 0, lastWifiTry_ = 0;
};
