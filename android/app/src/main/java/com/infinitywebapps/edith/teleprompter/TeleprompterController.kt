package com.infinitywebapps.edith.teleprompter

import com.infinitywebapps.edith.data.ScriptDao
import com.infinitywebapps.edith.data.ScriptEntity
import com.infinitywebapps.edith.device.DeviceEvent
import com.infinitywebapps.edith.device.DeviceManager
import com.infinitywebapps.edith.oled.OledFont
import com.infinitywebapps.edith.oled.TextLayout
import com.infinitywebapps.edith.oled.TpAction
import com.infinitywebapps.edith.protocol.DeliveryResult
import com.infinitywebapps.edith.protocol.MsgType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class PrompterSession(
    val scriptId: Long,
    val title: String,
    val lines: List<String>,
    val font: OledFont,
    val wpm: Int,
    val intervalMs: Long,
    val line: Int = 0,
    val playing: Boolean = false,
) {
    val sessionId get() = "s$scriptId"
}

/**
 * Phone side of the teleprompter: wraps scripts with the exact OLED metrics, streams them to the glasses in
 * 16-line chunks on demand (the device asks via TP_STATUS.need) and maps controls/speed.
 */
class TeleprompterController(private val scope: CoroutineScope, private val device: DeviceManager, private val scripts: ScriptDao) {
    private val _session = MutableStateFlow<PrompterSession?>(null)
    val session: StateFlow<PrompterSession?> = _session
    private val _lastResult = MutableStateFlow<String?>(null)
    val lastResult: StateFlow<String?> = _lastResult

    init {
        scope.launch {
            device.events.collect { e ->
                if (e !is DeviceEvent.Tp) return@collect
                val s = _session.value ?: return@collect
                if (e.status.id != s.sessionId) return@collect
                _session.value = s.copy(line = e.status.line, playing = e.status.playing)
                e.status.need?.let { sendChunk(s, it) }
                if (e.status.line % 5 == 0) scripts.saveLine(s.scriptId, e.status.line)
            }
        }
    }

    companion object {
        const val CHUNK = 16
        fun fontOf(name: String) = OledFont.of(name) ?: OledFont.SMALL

        /** Milliseconds per wrapped line for a reading speed in words per minute. */
        fun intervalFor(lines: List<String>, wpm: Int): Long {
            val nonEmpty = lines.filter { it.isNotBlank() }
            if (nonEmpty.isEmpty()) return 2000
            val words = nonEmpty.sumOf { it.split(' ').count { w -> w.isNotEmpty() } }.toDouble()
            val perLine = words / nonEmpty.size
            return (perLine * 60000.0 / wpm.coerceIn(40, 400)).toLong().coerceIn(600, 10000)
        }
    }

    fun prepare(script: ScriptEntity, font: OledFont = fontOf(script.font), wpm: Int = script.wpm): PrompterSession {
        val lines = TextLayout.wrapTeleprompter(script.body, font).ifEmpty { listOf("(empty script)") }
        return PrompterSession(script.id, script.title, lines, font, wpm, intervalFor(lines, wpm), line = script.lastLine.coerceIn(0, lines.size - 1))
    }

    /** Loads a script onto the glasses. Returns the real delivery result. */
    suspend fun load(script: ScriptEntity, font: OledFont = fontOf(script.font), wpm: Int = script.wpm): DeliveryResult {
        val s = prepare(script, font, wpm).copy(line = 0)
        _session.value = s
        val r = device.send(MsgType.TP_INIT, buildJsonObject {
            put("id", s.sessionId); put("total", s.lines.size)
            put("font", when (font) { OledFont.BOLD -> "medium"; OledFont.LARGE -> "large"; else -> "small" })
            put("interval", s.intervalMs)
        })
        if (r is DeliveryResult.Delivered) sendChunk(s, 0)
        _lastResult.value = device.describe(r)
        return r
    }

    private suspend fun sendChunk(s: PrompterSession, start: Int) {
        if (start !in s.lines.indices) return
        val part = s.lines.subList(start, minOf(s.lines.size, start + CHUNK))
        device.send(MsgType.TP_CHUNK, buildJsonObject {
            put("id", s.sessionId); put("start", start)
            put("lines", buildJsonArray { part.forEach { add(JsonPrimitive(it)) } })
        })
    }

    suspend fun control(action: TpAction): DeliveryResult {
        val s = _session.value ?: return DeliveryResult.Failed("no script loaded")
        val r = device.send(MsgType.TP_CONTROL, buildJsonObject { put("action", action.id); if (action == TpAction.SPEED) put("interval", s.intervalMs) })
        if (r is DeliveryResult.Delivered) {
            _session.value = when (action) {
                TpAction.PLAY -> s.copy(playing = true)
                TpAction.PAUSE, TpAction.STOP -> s.copy(playing = false)
                TpAction.NEXT -> s.copy(line = minOf(s.lines.size - 1, s.line + 1))
                TpAction.PREV -> s.copy(line = maxOf(0, s.line - 1))
                TpAction.RESTART -> s.copy(line = 0)
                TpAction.SPEED -> s
            }
        }
        _lastResult.value = device.describe(r)
        return r
    }

    suspend fun setWpm(wpm: Int): DeliveryResult {
        val s = _session.value ?: return DeliveryResult.Failed("no script loaded")
        val w = wpm.coerceIn(40, 400)
        _session.value = s.copy(wpm = w, intervalMs = intervalFor(s.lines, w))
        return control(TpAction.SPEED)
    }

    suspend fun faster() = setWpm((_session.value?.wpm ?: 140) + 20)
    suspend fun slower() = setWpm((_session.value?.wpm ?: 140) - 20)
}
