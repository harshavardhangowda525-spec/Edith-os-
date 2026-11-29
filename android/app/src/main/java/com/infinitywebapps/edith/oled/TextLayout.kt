package com.infinitywebapps.edith.oled

/**
 * Pixel-accurate text layout for the 128x64 OLED. All wrapping happens on the phone; the glasses only
 * render already-wrapped lines, so this is the single source of truth for line breaks.
 */
object TextLayout {
    private val map = mapOf(
        '‘' to "'", '’' to "'", '“' to "\"", '”' to "\"", '–' to "-", '—' to "-",
        '·' to "-", '…' to "...", ' ' to " ", '₹' to "Rs", '\t' to " ", '•' to "-",
    )

    /** Maps text into the font's printable ASCII range (same rules as simulator/edith_sim/font.py). */
    fun sanitize(s: String): String = buildString(s.length) {
        for (c in s) {
            val m = map[c]
            when {
                m != null -> append(m)
                c == '\n' -> append('\n')
                c in ' '..'~' -> append(c)
                c == '\r' -> {}
                else -> append('?')
            }
        }
    }

    fun charsPerLine(font: OledFont, widthPx: Int) = OledMetrics.charsPerLine(font, widthPx)

    /**
     * Greedy word wrap. Paragraph breaks are kept as empty lines; words longer than a line are split.
     * Never drops text: the concatenation of all returned lines contains every non-space character.
     */
    fun wrap(text: String, font: OledFont, widthPx: Int): List<String> {
        val cpl = charsPerLine(font, widthPx)
        require(cpl > 0) { "width too small" }
        val out = ArrayList<String>()
        val paragraphs = sanitize(text).split('\n')
        var lastBlank = true
        for (p in paragraphs) {
            val words = p.split(' ').filter { it.isNotEmpty() }
            if (words.isEmpty()) {
                if (!lastBlank) out.add("")
                lastBlank = true
                continue
            }
            val line = StringBuilder()
            for (word0 in words) {
                var word = word0
                while (word.length > cpl) {
                    if (line.isNotEmpty()) { out.add(line.toString()); line.clear() }
                    out.add(word.substring(0, cpl))
                    word = word.substring(cpl)
                }
                if (line.isEmpty()) line.append(word)
                else if (line.length + 1 + word.length <= cpl) line.append(' ').append(word)
                else { out.add(line.toString()); line.clear(); line.append(word) }
            }
            if (line.isNotEmpty()) out.add(line.toString())
            lastBlank = false
        }
        while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.size - 1)
        return out
    }

    fun wrapTeleprompter(text: String, font: OledFont) = wrap(text, font, OledMetrics.TP_TEXT_W)

    /** Wraps to at most [maxLines] lines of the full screen width; marks truncation with "...". */
    fun clamp(text: String, maxLines: Int, font: OledFont = OledFont.SMALL, widthPx: Int = Framebuffer.W): List<String> {
        val lines = wrap(text, font, widthPx).filter { it.isNotEmpty() }
        if (lines.size <= maxLines) return lines
        val cpl = charsPerLine(font, widthPx)
        val last = lines[maxLines - 1]
        val cut = if (last.length + 3 <= cpl) "$last..." else last.take(cpl - 3) + "..."
        return lines.take(maxLines - 1) + cut
    }

    /** Splits a long answer into pages of [linesPerPage] lines for the AI screen. */
    fun pages(text: String, linesPerPage: Int = 3, maxPages: Int = 8): List<List<String>> =
        wrap(text, OledFont.SMALL, Framebuffer.W).filter { it.isNotEmpty() }.chunked(linesPerPage).take(maxPages)

    /** Single line fitted to [widthPx]; adds "..." if cut. */
    fun fit(text: String, font: OledFont = OledFont.SMALL, widthPx: Int = Framebuffer.W): String {
        val s = sanitize(text).replace('\n', ' ')
        val cpl = charsPerLine(font, widthPx)
        return if (s.length <= cpl) s else s.take(maxOf(0, cpl - 3)) + "..."
    }
}
