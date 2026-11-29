package com.infinitywebapps.edith.oled

/**
 * Line-by-line port of firmware/lib/edith_core/renderer.cpp so the virtual OLED is pixel-identical to
 * the glasses. Parity is enforced by RenderParityTest against protocol/render-vectors.json.
 */
object OledMetrics {
    const val TP_TEXT_X = 6
    const val TP_TEXT_W = 122
    const val TP_TOP = 12

    fun textWidth(s: String?, f: OledFont): Int {
        val n = s?.length ?: 0
        return if (n == 0) 0 else n * f.advance - (f.advance - f.glyphW)
    }

    fun charsPerLine(f: OledFont, widthPx: Int): Int = maxOf(0, (widthPx + (f.advance - f.glyphW)) / f.advance)

    fun fitChars(s: String?, f: OledFont, maxW: Int): Int = minOf(s?.length ?: 0, charsPerLine(f, maxW))

    fun tpVisibleRows(font: OledFont): Int {
        val f = if (font == OledFont.DOT) OledFont.LARGE else font
        return minOf(5, (Framebuffer.H - TP_TOP) / f.lineH)
    }
}

object Icons {
    const val SIGNAL = 0; const val MIC = 1; const val BELL = 2; const val CAL = 3; const val CHECK = 4
    const val PLAY = 5; const val SPARK = 6; const val LINK = 7; const val WARN = 8; const val DOT = 9
    fun of(name: String): Int = DisplayAssets.ICON_NAMES.indexOf(name)
}

class OledRenderer(private val fb: Framebuffer) {
    private val w = Framebuffer.W

    private fun glyph(x: Int, y: Int, c: Char, f: OledFont, on: Boolean) {
        var code = c.code
        if (code < 0x20 || code > 0x7E) code = '?'.code
        val idx = (code - 0x20) * 5
        for (col in 0 until 5) {
            val bits = DisplayAssets.FONT5X7[idx + col]
            for (row in 0 until 7) {
                if ((bits shr row) and 1 == 0) continue
                when (f) {
                    OledFont.SMALL -> fb.setPixel(x + col, y + row, on)
                    OledFont.BOLD -> { fb.setPixel(x + col, y + row, on); fb.setPixel(x + col + 1, y + row, on) }
                    OledFont.LARGE -> fb.fillRect(x + col * 2, y + row * 2, 2, 2, on)
                    OledFont.DOT -> fb.fillRect(x + col * 3, y + row * 3, 2, 2, on)
                }
            }
        }
    }

    fun text(x: Int, y: Int, s: String?, f: OledFont, on: Boolean = true, maxW: Int = 0): Int {
        if (s == null) return 0
        var n = s.length
        if (maxW > 0) n = OledMetrics.fitChars(s, f, maxW)
        for (i in 0 until n) glyph(x + i * f.advance, y, s[i], f, on)
        return if (n == 0) 0 else n * f.advance - (f.advance - f.glyphW)
    }

    fun textCentered(y: Int, s: String?, f: OledFont, on: Boolean = true) {
        val n = OledMetrics.fitChars(s, f, w)
        val buf = (s ?: "").take(minOf(n, 31))
        text((w - OledMetrics.textWidth(buf, f)) / 2, y, buf, f, on)
    }

    fun textRight(rightX: Int, y: Int, s: String?, f: OledFont, on: Boolean = true) {
        text(rightX + 1 - OledMetrics.textWidth(s, f), y, s, f, on)
    }

    fun icon(x: Int, y: Int, ic: Int, on: Boolean = true, scale: Int = 1) {
        if (ic < 0 || ic >= DisplayAssets.ICONS7.size) return
        val cols = DisplayAssets.ICONS7[ic]
        for (col in 0 until 7) for (row in 0 until 7)
            if ((cols[col] shr row) and 1 == 1) fb.fillRect(x + col * scale, y + row * scale, scale, scale, on)
    }

    fun statusBar(iconIdx: Int, label: String?, right: String?) {
        var x = 0
        if (iconIdx >= 0) { icon(0, 0, iconIdx); x = 9 }
        else if (iconIdx == -2) { fb.fillRect(0, 0, 2, 7); fb.fillRect(4, 0, 2, 7); x = 9 }
        val rightW = if (right != null) OledMetrics.textWidth(right, OledFont.SMALL) else 0
        text(x, 0, label, OledFont.SMALL, true, w - x - (if (rightW != 0) rightW + 4 else 0))
        if (right != null) textRight(w - 1, 0, right, OledFont.SMALL)
        fb.dottedHline(0, 9, w)
    }

    fun blocks(x: Int, y: Int, count: Int, filled: Int, bw: Int = 8, bh: Int = 3, gap: Int = 2) {
        for (i in 0 until count) {
            val bx = x + i * (bw + gap)
            if (i < filled) fb.fillRect(bx, y, bw, bh) else fb.rect(bx, y, bw, bh)
        }
    }

    // ------------------------------------------------------------ screens

    fun boot(st: StatusInfo) {
        textCentered(6, "EDITH", OledFont.DOT)
        blocks(15, 34, 10, st.bootProgress / 10)
        textCentered(46, "OS ${st.fw}", OledFont.SMALL)
    }

    fun pairing(m: PairingModel) {
        statusBar(Icons.SIGNAL, "PAIR", "${m.secondsLeft}S")
        textCentered(14, "ENTER CODE IN APP", OledFont.SMALL)
        val code = cap(m.code, 8)
        val shown = if (code.length == 6) "${code.substring(0, 3)} ${code.substring(3)}" else code
        textCentered(26, shown, OledFont.LARGE)
        textCentered(48, m.id, OledFont.SMALL)
    }

    fun standby(st: StatusInfo) {
        textCentered(0, st.date, OledFont.SMALL)
        textCentered(14, st.time, OledFont.DOT)
        icon(24, 50, Icons.BELL)
        text(33, 50, st.alerts.toString(), OledFont.SMALL)
        if (st.nextMeeting.isNotEmpty()) { icon(64, 50, Icons.CAL); text(73, 50, st.nextMeeting, OledFont.SMALL) }
        if (st.muted) icon(120, 50, Icons.MIC)
    }

    fun dashboard(m: DashboardModel, st: StatusInfo) {
        statusBar(Icons.SIGNAL, "HOME", st.time)
        if (m.tiles.isEmpty()) {
            textCentered(28, "NO DATA", OledFont.BOLD)
        } else {
            val n = minOf(3, m.tiles.size)
            val tileW = (w - (n - 1) * 3) / n
            for (i in 0 until n) {
                val t = m.tiles[i]
                val tx = i * (tileW + 3)
                val inner = tileW - 6
                fb.rect(tx, 12, tileW, 40)
                val ic = Icons.of(t.icon)
                if (ic >= 0) icon(tx + 3, 15, ic)
                if (OledMetrics.textWidth(t.value, OledFont.LARGE) <= inner) text(tx + 3, 25, t.value, OledFont.LARGE)
                else text(tx + 3, 28, t.value, OledFont.BOLD, true, inner)
                text(tx + 3, 43, t.label, OledFont.SMALL, true, inner)
            }
        }
        text(0, 55, m.footer, OledFont.SMALL, true, w)
    }

    fun listening(v: VoiceModel) {
        fb.circle(17, 31, 15)
        fb.circle(17, 31, 11)
        icon(10, 24, Icons.MIC, true, 2)
        text(38, 12, "LISTENING", OledFont.BOLD)
        text(38, 26, v.text, OledFont.SMALL, true, 90)
        for (i in 0 until 9) {
            var h = minOf(12, v.levels[i])
            if (h < 1) h = 1
            fb.fillRect(38 + i * 4, 52 - h, 3, h)
        }
    }

    fun processing(v: VoiceModel, nowMs: Long) {
        statusBar(Icons.SPARK, "THINK", null)
        val n = OledMetrics.fitChars(v.text, OledFont.SMALL, w)
        text(0, 14, v.text.take(minOf(n, LINE_CAP - 1)), OledFont.SMALL)
        val rest = v.text.substring(n).trimStart(' ')
        text(0, 24, rest, OledFont.SMALL, true, w)
        val k = ((nowMs / 300) % 4).toInt()
        blocks(0, 40, 4, k + 1, 8, 5, 2)
        text(46, 39, "PROCESSING", OledFont.SMALL)
    }

    fun teleprompter(tp: TpView) {
        val right = if (tp.total > 0) "${tp.line + 1}/${tp.total}" else ""
        statusBar(if (tp.playing) Icons.PLAY else -2, tp.label, right)
        val railH = Framebuffer.H - OledMetrics.TP_TOP
        fb.dottedVline(0, OledMetrics.TP_TOP, railH)
        if (tp.total > 0) fb.vline(0, OledMetrics.TP_TOP, ((tp.line + 1).toLong() * railH / tp.total).toInt())
        val f = if (tp.font == OledFont.DOT) OledFont.LARGE else tp.font
        for (r in tp.rows.indices) {
            val y = OledMetrics.TP_TOP + r * f.lineH
            val row = tp.rows[r]
            if (row != null) text(OledMetrics.TP_TEXT_X, y, row, f, true, OledMetrics.TP_TEXT_W)
            else if (r == tp.focusRow) text(OledMetrics.TP_TEXT_X, y, "...", OledFont.SMALL)
            if (r == tp.focusRow) {
                val my = y + f.glyphH / 2 - 2
                fb.vline(2, my, 5); fb.vline(3, my + 1, 3); fb.setPixel(4, my + 2)
            }
        }
    }

    fun notification(m: NotificationModel, remainingMs: Long) {
        fb.rect(0, 4, w, 56)
        val chipW = OledMetrics.textWidth(m.app, OledFont.SMALL) + 4
        fb.fillRect(3, 7, chipW, 9)
        text(5, 8, m.app, OledFont.SMALL, false)
        val tx = 3 + chipW + 4
        text(tx, 8, m.title, OledFont.SMALL, true, w - tx - 3)
        for (i in 0 until minOf(3, m.lines.size)) text(4, 20 + i * 9, m.lines[i], OledFont.SMALL, true, 120)
        fb.dottedHline(4, 54, 120)
        if (m.durMs > 0) {
            val rem = minOf(remainingMs, m.durMs)
            fb.hline(4, 54, (rem * 120 / m.durMs).toInt())
        }
    }

    fun reminder(m: ReminderModel, tpHeld: Boolean, tpLine: Int) {
        fb.fillRect(0, 0, w, 11)
        icon(2, 2, Icons.BELL, false)
        text(12, 2, "REMINDER", OledFont.SMALL, false)
        textRight(125, 2, m.time, OledFont.SMALL, false)
        val y0: Int
        if (OledMetrics.textWidth(m.title, OledFont.LARGE) <= w) { text(0, 15, m.title, OledFont.LARGE); y0 = 32 }
        else { text(0, 16, m.title, OledFont.BOLD, true, w); y0 = 28 }
        for (i in 0 until minOf(2, m.lines.size)) text(0, y0 + i * 9, m.lines[i], OledFont.SMALL, true, w)
        val foot = if (tpHeld) cap("HELD @${tpLine + 1} > CONTINUE", LINE_CAP) else "SAY DISMISS"
        text(0, 56, foot, OledFont.SMALL, true, w)
    }

    fun meeting(m: MeetingModel) {
        statusBar(Icons.CAL, "NEXT", m.inText)
        text(0, 13, m.time, OledFont.DOT, true, w)
        text(0, 37, m.title, OledFont.SMALL, true, w)
        text(0, 46, m.sub, OledFont.SMALL, true, w)
        fb.dottedHline(0, 58, w)
        val p = minOf(100, m.progress)
        val px = p * 124 / 100
        fb.hline(0, 58, px)
        fb.fillRect(px, 56, 3, 5)
    }

    fun followups(m: FollowupsModel) {
        statusBar(Icons.CHECK, "CLIENTS", null)
        val due = m.items.count { !it.done }
        val chip = "$due DUE"
        val cw = OledMetrics.textWidth(chip, OledFont.SMALL) + 4
        fb.fillRect(w - cw, 0, cw, 9)
        text(w - cw + 2, 1, chip, OledFont.SMALL, false)
        if (m.items.isEmpty()) { textCentered(28, "ALL CLEAR", OledFont.BOLD); return }
        m.items.forEachIndexed { i, it ->
            val y = 13 + i * 11
            if (it.done) fb.fillRect(0, y, 7, 7) else fb.rect(0, y, 7, 7)
            val tw = text(10, y, it.text, OledFont.SMALL, true, if (it.urgent) 108 else 118)
            if (it.done) fb.hline(10, y + 3, tw)
            if (it.urgent) text(122, y, "!", OledFont.SMALL)
        }
    }

    fun ai(m: AiModel) {
        val right = if (m.pages.isNotEmpty()) "${m.page + 1}/${m.pages.size}" else ""
        statusBar(Icons.SPARK, "EDITH AI", right)
        if (m.pages.isEmpty()) return
        val p = if (m.page < m.pages.size) m.page else 0
        for (i in 0 until 3) text(0, 13 + i * 10, m.pages[p].getOrNull(i) ?: "", OledFont.SMALL, true, w)
        var x = 0
        for (i in m.pages.indices) {
            val bw = if (i == p) 6 else 2
            fb.fillRect(x, 50, bw, 3)
            x += bw + 2
        }
    }

    fun diagnostics(d: DiagModel) {
        statusBar(-1, "DIAG", if (d.oledOk) String.format(java.util.Locale.ROOT, "0X%02X OK", d.i2cAddr) else "OLED ?")
        text(0, 12, "MIC", OledFont.SMALL)
        blocks(28, 13, 8, if (d.micOk) (d.micPeakDb + 60).coerceIn(0, 60) * 8 / 60 else 0, 6, 5, 1)
        textRight(127, 12, if (d.micOk) d.micPeakDb.toString() else "N/A", OledFont.SMALL)
        text(0, 22, "RSSI", OledFont.SMALL)
        val hasRssi = d.bleConnected && d.rssi != 0
        blocks(28, 23, 8, if (hasRssi) (d.rssi + 100).coerceIn(0, 70) * 8 / 70 else 0, 6, 5, 1)
        textRight(127, 22, if (hasRssi) d.rssi.toString() else "--", OledFont.SMALL)
        text(0, 32, "HEAP", OledFont.SMALL)
        blocks(28, 33, 8, if (d.totalHeap > 0) (d.freeHeap * 8 / d.totalHeap).toInt() else 0, 6, 5, 1)
        textRight(127, 32, "${d.freeHeap / 1024}K", OledFont.SMALL)
        text(0, 44, "UP", OledFont.SMALL)
        textRight(127, 44, String.format(java.util.Locale.ROOT, "%02d:%02d", d.uptimeS / 3600, (d.uptimeS / 60) % 60), OledFont.SMALL)
        text(0, 55, if (d.micOk) "MIC OK" else "MIC NOT FOUND", OledFont.SMALL)
    }

    fun disconnected(nowMs: Long) {
        icon(57, 4, Icons.LINK, true, 2)
        textCentered(22, "LINK LOST", OledFont.LARGE)
        blocks(40, 42, 5, ((nowMs / 400) % 6).toInt())
        textCentered(50, "WAITING FOR PHONE", OledFont.SMALL)
    }

    fun sleep() = fb.setPixel(126, 62)

    fun error(e: ErrorModel) {
        fb.fillRect(0, 0, w, 11)
        icon(2, 2, Icons.WARN, false)
        text(12, 2, cap(String.format(java.util.Locale.ROOT, "E%02d %s", e.code, e.title), LINE_CAP), OledFont.SMALL, false, 112)
        for (i in 0 until minOf(3, e.lines.size)) text(0, 15 + i * 9, e.lines[i], OledFont.SMALL, true, w)
        text(0, 55, "SAY \"DIAGNOSE\"", OledFont.SMALL)
    }

    fun textCard(t: TextModel, st: StatusInfo) {
        statusBar(-1, t.title, st.time)
        for (i in 0 until minOf(5, t.lines.size)) text(0, 13 + i * 10, t.lines[i], OledFont.SMALL, true, w)
    }
}
