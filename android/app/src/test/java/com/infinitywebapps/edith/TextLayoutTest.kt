package com.infinitywebapps.edith

import com.infinitywebapps.edith.oled.OledFont
import com.infinitywebapps.edith.oled.OledMetrics
import com.infinitywebapps.edith.oled.TextLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextLayoutTest {
    @Test fun charsPerLineMatchesPixelWidth() {
        assertEquals(21, TextLayout.charsPerLine(OledFont.SMALL, 128))
        assertEquals(20, TextLayout.charsPerLine(OledFont.SMALL, OledMetrics.TP_TEXT_W))
        assertEquals(17, TextLayout.charsPerLine(OledFont.BOLD, OledMetrics.TP_TEXT_W))
        assertEquals(10, TextLayout.charsPerLine(OledFont.LARGE, OledMetrics.TP_TEXT_W))
    }

    @Test fun everyLineFitsAndNoWordIsLost() {
        val text = "Hello, I'm calling from Infinity Web & Apps about the website proposal we discussed. " +
            "Supercalifragilisticexpialidocious words get split safely.\n\nNew paragraph here."
        for (font in listOf(OledFont.SMALL, OledFont.BOLD, OledFont.LARGE)) {
            val lines = TextLayout.wrapTeleprompter(text, font)
            val cpl = TextLayout.charsPerLine(font, OledMetrics.TP_TEXT_W)
            assertTrue(lines.all { it.length <= cpl })
            assertTrue(lines.all { OledMetrics.textWidth(it, font) <= OledMetrics.TP_TEXT_W })
            assertEquals(text.replace(Regex("\\s"), ""), lines.joinToString("").replace(" ", ""))
        }
    }

    @Test fun paragraphBreakKeptAsSingleBlankLine() {
        val lines = TextLayout.wrap("one\n\n\n\ntwo", OledFont.SMALL, 128)
        assertEquals(listOf("one", "", "two"), lines)
    }

    @Test fun sanitizeMapsTypography() {
        assertEquals("\"Hi\" - it's ... Rs500?", TextLayout.sanitize("“Hi” — it’s … ₹500é"))
    }

    @Test fun clampMarksTruncation() {
        val lines = TextLayout.clamp("a ".repeat(200), 2)
        assertEquals(2, lines.size)
        assertTrue(lines[1].endsWith("..."))
    }
}
