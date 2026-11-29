package com.infinitywebapps.edith.command

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Parses spoken/typed times like "six pm", "6:30 pm", "18:00", "noon", "in 10 minutes", "tomorrow at 9 am". */
object TimeParser {
    private val units = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
        "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14,
        "fifteen" to 15, "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19, "a" to 1, "an" to 1,
        "o" to 0, "oh" to 0,
    )
    private val tens = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50)

    /** Converts number words to digits: "six thirty" -> "6 30", "twenty five" -> "25". */
    fun normalizeNumbers(s: String): String {
        val words = s.lowercase().replace("-", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        var i = 0
        while (i < words.size) {
            val w = words[i]
            val t = tens[w]
            if (t != null) {
                val next = words.getOrNull(i + 1)?.let { units[it] }
                if (next != null && next in 1..9) { out.add((t + next).toString()); i += 2; continue }
                out.add(t.toString()); i++; continue
            }
            val u = units[w]
            if (u != null && !(w == "a" || w == "an") ) { out.add(u.toString()); i++; continue }
            if ((w == "a" || w == "an") && words.getOrNull(i + 1) in setOf("minute", "hour", "day")) { out.add("1"); i++; continue }
            out.add(w); i++
        }
        return out.joinToString(" ")
    }

    data class Parsed(val at: LocalDateTime, val matched: String)

    fun parse(input: String, now: LocalDateTime): Parsed? {
        val s = normalizeNumbers(input).replace("p.m.", "pm").replace("a.m.", "am").replace(Regex("\\bo'?clock\\b"), "")

        Regex("\\bin (\\d+) (minute|minutes|min|mins|hour|hours|day|days)\\b").find(s)?.let { m ->
            val n = m.groupValues[1].toLong()
            val at = when { m.groupValues[2].startsWith("min") -> now.plusMinutes(n); m.groupValues[2].startsWith("hour") -> now.plusHours(n); else -> now.plusDays(n) }
            return Parsed(at.withSecond(0).withNano(0), m.value)
        }
        Regex("\\bin (half an hour|30 minutes)\\b").find(s)?.let { return Parsed(now.plusMinutes(30).withSecond(0).withNano(0), it.value) }

        val dayOffset = when {
            Regex("\\btomorrow\\b").containsMatchIn(s) -> 1L
            Regex("\\btoday\\b|\\btonight\\b").containsMatchIn(s) -> 0L
            else -> -1L
        }
        val time = parseClock(s) ?: if (Regex("\\bnoon\\b").containsMatchIn(s)) LocalTime.NOON to "noon"
        else if (Regex("\\bmidnight\\b").containsMatchIn(s)) LocalTime.MIDNIGHT to "midnight" else null
        if (time == null) {
            if (dayOffset == 1L && Regex("\\bmorning\\b").containsMatchIn(s)) return Parsed(LocalDateTime.of(now.toLocalDate().plusDays(1), LocalTime.of(9, 0)), "tomorrow morning")
            return null
        }
        var (t, matched) = time
        if (Regex("\\btonight\\b|\\bevening\\b").containsMatchIn(s) && t.hour in 1..11 && !matched.contains("am")) t = t.plusHours(12)
        val date: LocalDate = when (dayOffset) {
            1L -> now.toLocalDate().plusDays(1)
            0L -> now.toLocalDate()
            else -> if (t.isAfter(now.toLocalTime())) now.toLocalDate() else now.toLocalDate().plusDays(1)
        }
        return Parsed(LocalDateTime.of(date, t), matched)
    }

    private fun parseClock(s: String): Pair<LocalTime, String>? {
        Regex("\\b(\\d{1,2})(?::|\\s)?(\\d{2})?\\s*(am|pm)\\b").find(s)?.let { m ->
            var h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            if (h !in 1..12 || min !in 0..59) return null
            val pm = m.groupValues[3] == "pm"
            if (h == 12) h = 0
            if (pm) h += 12
            return LocalTime.of(h, min) to m.value
        }
        Regex("\\b(\\d{1,2}):(\\d{2})\\b").find(s)?.let { m ->
            val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
            if (h in 0..23 && min in 0..59) return LocalTime.of(h, min) to m.value
        }
        Regex("\\bat (\\d{1,2})(?: (\\d{2}))?\\b").find(s)?.let { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            if (h in 0..23 && min in 0..59) return LocalTime.of(h, min) to m.value
        }
        return null
    }
}
