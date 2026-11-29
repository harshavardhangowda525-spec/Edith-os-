#include "display_driver.h"

#include <U8g2lib.h>
#include <Wire.h>

#include "board_config.h"

static U8G2_SSD1306_128X64_NONAME_F_HW_I2C u8g2(U8G2_R0, U8X8_PIN_NONE, board::OLED_SCL, board::OLED_SDA);

int i2cScan(uint8_t* out, int cap) {
  int n = 0;
  for (uint8_t a = 0x08; a < 0x78 && n < cap; ++a) {
    Wire.beginTransmission(a);
    if (Wire.endTransmission() == 0) out[n++] = a;
  }
  return n;
}

bool DisplayDriver::begin() {
  Wire.begin(board::OLED_SDA, board::OLED_SCL, board::I2C_HZ);
  const uint8_t candidates[2] = {board::OLED_ADDR_PRIMARY, board::OLED_ADDR_SECONDARY};
  for (uint8_t a : candidates) {
    Wire.beginTransmission(a);
    if (Wire.endTransmission() == 0) {
      addr_ = a;
      break;
    }
  }
  if (!addr_) {
    present_ = false;
    return false;
  }
  u8g2.setI2CAddress(addr_ * 2);
  u8g2.setBusClock(board::I2C_HZ);
  present_ = u8g2.begin();
  return present_;
}

void DisplayDriver::apply(const edith::DisplayConfig& c) {
  bool rot = c.rotation == 180;
  flipH_ = c.flipH != rot;
  flipV_ = c.flipV != rot;
  if (!present_) return;
  u8g2.setContrast(c.brightness);
  // VCOMH deselect level: approximate "contrast" control on SSD1306
  static const uint8_t vcomh[3] = {0x00, 0x20, 0x30};
  uint8_t level = vcomh[c.contrast > 2 ? 2 : c.contrast];
  u8x8_cad_StartTransfer(u8g2.getU8x8());
  u8x8_cad_SendCmd(u8g2.getU8x8(), 0xDB);
  u8x8_cad_SendArg(u8g2.getU8x8(), level);
  u8x8_cad_EndTransfer(u8g2.getU8x8());
  forceNextPush();
}

void DisplayDriver::push(const edith::Framebuffer& fb) {
  if (!present_ || !on_) return;
  const edith::Framebuffer* src = &fb;
  if (flipH_ || flipV_) {
    fb.transformed(out_, flipH_, flipV_);
    src = &out_;
  }
  uint32_t crc = src->checksum();
  if (crc == lastCrc_) return;
  lastCrc_ = crc;
  memcpy(u8g2.getBufferPtr(), src->data(), edith::Framebuffer::BYTES);
  u8g2.sendBuffer();
}

void DisplayDriver::power(bool on) {
  on_ = on;
  if (present_) u8g2.setPowerSave(on ? 0 : 1);
  if (on) forceNextPush();
}
