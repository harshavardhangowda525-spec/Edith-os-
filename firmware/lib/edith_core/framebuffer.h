#pragma once
#include <stdint.h>
#include <string.h>

namespace edith {

// 128x64 monochrome framebuffer in SSD1306 / U8g2 full-buffer layout:
// 8 pages of 128 bytes, each byte = 8 vertical pixels, bit0 = top pixel of the page.
class Framebuffer {
 public:
  static const int W = 128;
  static const int H = 64;
  static const int BYTES = W * H / 8;

  Framebuffer() { clear(); }
  void clear() { memset(buf_, 0, BYTES); }
  void setPixel(int x, int y, bool on = true);
  bool getPixel(int x, int y) const;
  void fillRect(int x, int y, int w, int h, bool on = true);
  void rect(int x, int y, int w, int h, bool on = true);
  void invertRect(int x, int y, int w, int h);
  void hline(int x, int y, int w, bool on = true) { fillRect(x, y, w, 1, on); }
  void vline(int x, int y, int h, bool on = true) { fillRect(x, y, 1, h, on); }
  void dottedHline(int x, int y, int w, bool on = true);  // lit pixels on even x
  void dottedVline(int x, int y, int h, bool on = true);  // lit pixels on even y
  void circle(int cx, int cy, int r, bool on = true);
  const uint8_t* data() const { return buf_; }
  uint8_t* data() { return buf_; }
  // Writes a mirrored copy into dst (hardware-independent mirroring for prism optics).
  void transformed(Framebuffer& dst, bool flipH, bool flipV) const;
  uint32_t checksum() const;

 private:
  uint8_t buf_[BYTES];
};

}  // namespace edith
