#pragma once
#include <Arduino.h>

// INMP441 capture on I2S0 in a dedicated FreeRTOS task + physical mute switch.
// When muted (switch open) or streaming disabled, the I2S driver is STOPPED: no samples are
// read, buffered or transmitted.
class Mic {
 public:
  static const int FRAME_SAMPLES = 512;  // 32 ms at 16 kHz
  struct Frame {
    uint32_t seq;
    uint16_t peak;
    bool clipped;
    int16_t samples[FRAME_SAMPLES];
  };

  bool begin();                       // installs I2S driver; false on failure (E_I2S_INIT)
  void pollSwitch(uint32_t nowMs);    // debounced mute switch handling, call from loop()
  bool muted() const { return muted_; }
  bool switchChanged() { bool c = changed_; changed_ = false; return c; }
  void setStreaming(bool on);         // phone-controlled (MIC_CONFIG.stream)
  bool capturing() const { return capturing_; }
  bool ok() const { return ok_; }
  // Pops a captured frame; returns false if none.
  bool pop(Frame& out);
  // Latest frame peak in dBFS (-90..0) and whether a non-zero signal was ever observed.
  int peakDb() const { return peakDb_; }
  bool signalSeen() const { return signalSeen_; }
  uint8_t level12() const;            // 0..12 for the listening bars
  uint32_t dropped() const { return dropped_; }

  // Diagnostics: capture ~250 ms even if not streaming (only when NOT muted). Returns peak dBFS.
  int measure(uint32_t ms = 250);

 private:
  static void taskEntry(void* self);
  void taskLoop();
  void updateCapture();
  bool ok_ = false, muted_ = true, changed_ = false, streaming_ = false, capturing_ = false;
  bool diag_ = false, signalSeen_ = false;
  int lastRaw_ = -1;
  uint32_t rawSince_ = 0;
  volatile int peakDb_ = -90;
  volatile uint32_t dropped_ = 0;
  uint32_t seq_ = 0;
  void* queue_ = nullptr;
};
