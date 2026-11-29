#include "framebuffer.h"

#include "crc.h"

namespace edith {

void Framebuffer::setPixel(int x, int y, bool on) {
  if (x < 0 || y < 0 || x >= W || y >= H) return;
  uint8_t& b = buf_[(y >> 3) * W + x];
  uint8_t m = (uint8_t)(1u << (y & 7));
  if (on) b |= m; else b &= (uint8_t)~m;
}

bool Framebuffer::getPixel(int x, int y) const {
  if (x < 0 || y < 0 || x >= W || y >= H) return false;
  return (buf_[(y >> 3) * W + x] >> (y & 7)) & 1;
}

void Framebuffer::fillRect(int x, int y, int w, int h, bool on) {
  for (int j = y; j < y + h; ++j)
    for (int i = x; i < x + w; ++i) setPixel(i, j, on);
}

void Framebuffer::rect(int x, int y, int w, int h, bool on) {
  if (w <= 0 || h <= 0) return;
  hline(x, y, w, on);
  hline(x, y + h - 1, w, on);
  vline(x, y, h, on);
  vline(x + w - 1, y, h, on);
}

void Framebuffer::invertRect(int x, int y, int w, int h) {
  for (int j = y; j < y + h; ++j)
    for (int i = x; i < x + w; ++i) setPixel(i, j, !getPixel(i, j));
}

void Framebuffer::dottedHline(int x, int y, int w, bool on) {
  for (int i = x; i < x + w; ++i)
    if ((i & 1) == 0) setPixel(i, y, on);
}

void Framebuffer::dottedVline(int x, int y, int h, bool on) {
  for (int j = y; j < y + h; ++j)
    if ((j & 1) == 0) setPixel(x, j, on);
}

void Framebuffer::circle(int cx, int cy, int r, bool on) {
  int x = r, y = 0, err = 1 - r;
  while (x >= y) {
    setPixel(cx + x, cy + y, on); setPixel(cx + y, cy + x, on);
    setPixel(cx - y, cy + x, on); setPixel(cx - x, cy + y, on);
    setPixel(cx - x, cy - y, on); setPixel(cx - y, cy - x, on);
    setPixel(cx + y, cy - x, on); setPixel(cx + x, cy - y, on);
    y++;
    if (err < 0) {
      err += 2 * y + 1;
    } else {
      x--;
      err += 2 * (y - x) + 1;
    }
  }
}

void Framebuffer::transformed(Framebuffer& dst, bool flipH, bool flipV) const {
  dst.clear();
  for (int y = 0; y < H; ++y)
    for (int x = 0; x < W; ++x)
      if (getPixel(x, y)) dst.setPixel(flipH ? W - 1 - x : x, flipV ? H - 1 - y : y, true);
}

uint32_t Framebuffer::checksum() const { return crc32(buf_, BYTES); }

}  // namespace edith
