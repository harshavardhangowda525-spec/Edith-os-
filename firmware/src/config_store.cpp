#include "config_store.h"

#include <Preferences.h>

static Preferences prefs;

void ConfigStore::begin() { prefs.begin("edith", false); }

void ConfigStore::loadDisplay(edith::DisplayConfig& c) {
  c.brightness = prefs.getUChar("bright", c.brightness);
  c.contrast = prefs.getUChar("contr", c.contrast);
  c.flipH = prefs.getBool("flipH", c.flipH);
  c.flipV = prefs.getBool("flipV", c.flipV);
  c.rotation = prefs.getUShort("rot", c.rotation);
  c.notifDurMs = prefs.getULong("ndur", c.notifDurMs);
  c.timeoutS = prefs.getUShort("tmo", c.timeoutS);
}

void ConfigStore::saveDisplay(const edith::DisplayConfig& c) {
  prefs.putUChar("bright", c.brightness);
  prefs.putUChar("contr", c.contrast);
  prefs.putBool("flipH", c.flipH);
  prefs.putBool("flipV", c.flipV);
  prefs.putUShort("rot", c.rotation);
  prefs.putULong("ndur", c.notifDurMs);
  prefs.putUShort("tmo", c.timeoutS);
}

WifiConfig ConfigStore::loadWifi() {
  WifiConfig w;
  w.ssid = prefs.getString("wssid", "");
  w.pass = prefs.getString("wpass", "");
  w.host = prefs.getString("whost", "");
  w.port = prefs.getUShort("wport", 8787);
  w.token = prefs.getString("wtok", "");
  return w;
}

void ConfigStore::saveWifi(const WifiConfig& w) {
  prefs.putString("wssid", w.ssid);
  prefs.putString("wpass", w.pass);
  prefs.putString("whost", w.host);
  prefs.putUShort("wport", w.port);
  prefs.putString("wtok", w.token);
}

void ConfigStore::factoryReset() { prefs.clear(); }
