#pragma once
#include <Arduino.h>

#include "device_state.h"

struct WifiConfig {
  String ssid, pass, host, token;
  uint16_t port = 8787;
  bool valid() const { return ssid.length() > 0 && host.length() > 0 && token.length() == 64; }
};

// Persistent configuration in NVS (survives normal firmware uploads; erased only by a full
// flash erase or a confirmed factory reset).
class ConfigStore {
 public:
  void begin();
  void loadDisplay(edith::DisplayConfig& c);
  void saveDisplay(const edith::DisplayConfig& c);
  WifiConfig loadWifi();
  void saveWifi(const WifiConfig& w);
  void factoryReset();
};
