#pragma once
// Shared firmware context (single instance, owned by main.cpp).
#include <Arduino.h>

#include "audio_stream.h"
#include "config_store.h"
#include "device_state.h"
#include "display_driver.h"
#include "mic.h"
#include "protocol.h"

struct App {
  edith::DeviceState state;
  edith::Reassembler rx;
  DisplayDriver display;
  Mic mic;
  ConfigStore config;
  AudioStream audio;
  char deviceId[16] = {0};
  bool displayOff = false;    // SYSTEM display_off (panel power save, state untouched)
  bool micStreamWanted = false;
  uint32_t errors = 0;
  uint32_t lastHeardMs = 0;
  // clock
  bool clockValid = false;
  uint32_t epochAtSync = 0, millisAtSync = 0;
  int16_t tzMin = 0;
  int lastNeed = -2;
};

extern App app;

// command_handler.cpp
void handleMessage(const edith::Message& m, uint32_t now);
void sendJson(uint8_t type, const char* json);
void sendDeviceInfo();
void sendHwStatus();
void sendMicState();
void sendTpStatus();
void sendLog(char lvl, uint8_t code, const char* msg);
void updateClock(uint32_t now);
