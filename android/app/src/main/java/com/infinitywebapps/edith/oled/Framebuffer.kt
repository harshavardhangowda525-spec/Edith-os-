package com.infinitywebapps.edith.oled

import java.util.zip.CRC32

/** 128x64 1-bit framebuffer, SSD1306 page layout. Port of firmware/lib/edith_core/framebuffer.cpp. */
class Framebuffer {
    val buf = ByteArray(BYTES)

    fun clear() = buf.fill(0)

    fun setPixel(x: Int, y: Int, on: Boolean = true) {
        if (x < 0 || y < 0 || x >= W || y >= H) return
        val i = (y shr 3) * W + x
        val m = 1 shl (y and 7)
        buf[i] = if (on) (buf[i].toInt() or m).toByte() else (buf[i].toInt() and m.inv()).toByte()
    }

    fun getPixel(x: Int, y: Int): Boolean {
        if (x < 0 || y < 0 || x >= W || y >= H) return false
        return (buf[(y shr 3) * W + x].toInt() shr (y and 7)) and 1 == 1
    }

    fun fillRect(x: Int, y: Int, w: Int, h: Int, on: Boolean = true) {
        for (j in y until y + h) for (i in x until x + w) setPixel(i, j, on)
    }

    fun rect(x: Int, y: Int, w: Int, h: Int, on: Boolean = true) {
        if (w <= 0 || h <= 0) return
        hline(x, y, w, on); hline(x, y + h - 1, w, on); vline(x, y, h, on); vline(x + w - 1, y, h, on)
    }

    fun hline(x: Int, y: Int, w: Int, on: Boolean = true) = fillRect(x, y, w, 1, on)
    fun vline(x: Int, y: Int, h: Int, on: Boolean = true) = fillRect(x, y, 1, h, on)
    fun dottedHline(x: Int, y: Int, w: Int, on: Boolean = true) { for (i in x until x + w) if (i and 1 == 0) setPixel(i, y, on) }
    fun dottedVline(x: Int, y: Int, h: Int, on: Boolean = true) { for (j in y until y + h) if (j and 1 == 0) setPixel(x, j, on) }

    fun circle(cx: Int, cy: Int, r: Int, on: Boolean = true) {
        var x = r; var y = 0; var err = 1 - r
        while (x >= y) {
            setPixel(cx + x, cy + y, on); setPixel(cx + y, cy + x, on); setPixel(cx - y, cy + x, on); setPixel(cx - x, cy + y, on)
            setPixel(cx - x, cy - y, on); setPixel(cx - y, cy - x, on); setPixel(cx + y, cy - x, on); setPixel(cx + x, cy - y, on)
            y++
            if (err < 0) err += 2 * y + 1 else { x--; err += 2 * (y - x) + 1 }
        }
    }

    fun transformed(flipH: Boolean, flipV: Boolean): Framebuffer {
        val dst = Framebuffer()
        for (y in 0 until H) for (x in 0 until W) if (getPixel(x, y)) dst.setPixel(if (flipH) W - 1 - x else x, if (flipV) H - 1 - y else y)
        return dst
    }

    fun checksum(): Long = CRC32().apply { update(buf) }.value

    fun copy(): Framebuffer = Framebuffer().also { buf.copyInto(it.buf) }

    companion object {
        const val W = 128
        const val H = 64
        const val BYTES = W * H / 8
    }
}
