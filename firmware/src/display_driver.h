#pragma once
#include <Arduino.h>

#include "device_state.h"
#include "framebuffer.h"

// SSD1306 driver wrapper (U8g2). Rendering is done by edith::Renderer into a Framebuffer;
// this class only probes the panel, applies mirroring/brightness and pushes pixels.
class DisplayDriver {
 public:
  bool begin();                  // returns false if no OLED answered on I2C
  bool present() const { return present_; }
  uint8_t address() const { return addr_; }
  void apply(const edith::DisplayConfig& c);
  void push(const edith::Framebuffer& fb);  // only sends when content changed
  void power(bool on);
  void forceNextPush() { lastCrc_ = 0; }

 private:
  bool present_ = false, on_ = true;
  uint8_t addr_ = 0;
  bool flipH_ = false, flipV_ = false;
  uint32_t lastCrc_ = 0;
  edith::Framebuffer out_;
};

// Scans the I2C bus; writes found 7-bit addresses into out, returns count.
int i2cScan(uint8_t* out, int cap);
