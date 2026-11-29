package com.infinitywebapps.edith.device

import com.infinitywebapps.edith.oled.AiModel
import com.infinitywebapps.edith.oled.DashboardModel
import com.infinitywebapps.edith.oled.DeviceState
import com.infinitywebapps.edith.oled.DiagModel
import com.infinitywebapps.edith.oled.FollowupItem
import com.infinitywebapps.edith.oled.FollowupsModel
import com.infinitywebapps.edith.oled.Framebuffer
import com.infinitywebapps.edith.oled.MeetingModel
import com.infinitywebapps.edith.oled.NotificationModel
import com.infinitywebapps.edith.oled.OledFont
import com.infinitywebapps.edith.oled.ReminderModel
import com.infinitywebapps.edith.oled.Screen
import com.infinitywebapps.edith.oled.TextModel
import com.infinitywebapps.edith.oled.Tile
import com.infinitywebapps.edith.oled.TpAction
import com.infinitywebapps.edith.oled.VoiceState
import com.infinitywebapps.edith.protocol.ErrorCodes
import com.infinitywebapps.edith.protocol.FrameCodec
import com.infinitywebapps.edith.protocol.FrameTransport
import com.infinitywebapps.edith.protocol.Message
import com.infinitywebapps.edith.protocol.MsgIdGen
import com.infinitywebapps.edith.protocol.MsgType
import com.infinitywebapps.edith.protocol.Proto
import com.infinitywebapps.edith.protocol.Reassembler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale
import kotlin.random.Random

/**
 * Hardware-free EDITH device. Runs the Kotlin port of the firmware state machine and renderer, speaks the
 * real wire protocol through [FrameTransport], and reports `"sim": true` so the app labels everything
 * it shows as SIMULATED. Also used (with [standalone] = true) as a phone-side preview of the glasses.
 */
class VirtualDevice(
    private val scope: CoroutineScope,
    private val standalone: Boolean = false,
    private val clock: () -> Long = System::currentTimeMillis,
) : FrameTransport {
    val id = "EDITH-SIM1"
    val state = DeviceState()
    private val _fb = MutableStateFlow(Framebuffer())
    /** What the panel shows (after mirroring). */
    val framebuffer: StateFlow<Framebuffer> = _fb
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    /** Frames from device to phone. */
    var toPhone: ((ByteArray) -> Unit)? = null
    var dropRate = 0.0
    var latencyMs = 25L
    var micMuted = true
    private val rx = Reassembler(clock)
    private val ids = MsgIdGen()
    private var loop: Job? = null
    private val bootAt = clock()
    private var epochAtSync = 0L
    private var millisAtSync = 0L
    private var tzMin = 0
    private var clockValid = false
    private var displayOff = false
    private var lastNeed = -2

    override val maxFrame: Int = 244

    fun start() {
        state.begin(clock())
        loop?.cancel()
        loop = scope.launch {
            var lastHb = 0L
            var lastSec = 0L
            while (isActive) {
                val now = clock()
                state.tick(now)
                if (now - lastSec >= 1000) { lastSec = now; updateClock(now); updateDiag(now) }
                if (_connected.value && !standalone) {
                    if (state.tp.takeDirty() || state.tp.need() != lastNeed) {
                        lastNeed = state.tp.need()
                        if (state.tp.active) sendTpStatus()
                    }
                    if (now - lastHb >= 5000) { lastHb = now; send(MsgType.HW_STATUS, hwStatus(now)) }
                }
                render(now)
                delay(50)
            }
        }
    }

    fun stop() { loop?.cancel() }

    fun connect() { _connected.value = true; state.onConnected(clock()) }

    fun disconnect() { _connected.value = false; rx.reset(); state.onDisconnected(clock()) }

    private fun render(now: Long) {
        val fb = Framebuffer()
        if (!state.asleep && !displayOff) state.render(fb, now)
        val c = state.config
        val rot = c.rotation == 180
        _fb.value = fb.transformed(c.flipH != rot, c.flipV != rot)
    }

    override suspend fun write(frame: ByteArray): Boolean {
        if (!_connected.value) return false
        if (dropRate > 0 && Random.nextDouble() < dropRate) return true // lost in the air
        scope.launch {
            delay(latencyMs)
            val m = rx.push(frame) ?: return@launch
            handle(m)
        }
        return true
    }

    // ------------------------------------------------------------ device -> phone

    private fun send(type: MsgType, payload: JsonObject) {
        if (standalone) return
        val frames = FrameCodec.fragment(type.code, ids.next(), payload.toString().toByteArray(), maxFrame, false)
        scope.launch {
            delay(latencyMs)
            if (!_connected.value) return@launch
            frames.forEach { f -> if (dropRate <= 0 || Random.nextDouble() >= dropRate) toPhone?.invoke(f) }
        }
    }

    private fun ack(m: Message, ok: Boolean, code: Int) {
        if (!m.ackRequested) return
        send(MsgType.ACK, buildJsonObject { put("ref", m.msgId); put("ok", ok); put("code", code) })
    }

    fun deviceInfo() = buildJsonObject {
        put("proto", Proto.VERSION); put("fw", "1.0.0-sim"); put("board", "virtual"); put("id", id)
        put("caps", buildJsonArray { listOf("oled128x64", "mute_switch", "ble").forEach { add(JsonPrimitive(it)) } })
        put("sim", true)
    }

    private fun hwStatus(now: Long) = buildJsonObject {
        put("heap", 182000 + Random.nextInt(-2000, 2000)); put("minHeap", 150000); put("up", (now - bootAt) / 1000)
        put("rssi", -58 + Random.nextInt(-3, 3)); put("wifi", "not_configured")
        put("i2c", buildJsonArray { add(JsonPrimitive("0x3C")) }); put("oled", true); put("mic", false)
        put("bat", kotlinx.serialization.json.JsonNull); put("errors", rx.errors); put("sim", true)
    }

    private fun sendTpStatus() = send(MsgType.TP_STATUS, buildJsonObject {
        put("id", state.tp.id); put("line", state.tp.line); put("playing", state.tp.playing)
        val n = state.tp.need(); if (n >= 0) put("need", n)
    })

    fun pressMute(muted: Boolean) {
        micMuted = muted
        state.status.muted = muted
        send(MsgType.INPUT_EVENT, buildJsonObject { put("event", if (muted) "mute_on" else "mute_off") })
        send(MsgType.MIC_STATE, buildJsonObject { put("muted", muted); put("streaming", false); put("peak", -90); put("clip", false) })
    }

    fun pushToTalk(down: Boolean) = send(MsgType.INPUT_EVENT, buildJsonObject { put("event", if (down) "ptt_down" else "ptt_up") })

    // ------------------------------------------------------------ clock & diag

    private fun updateClock(now: Long) {
        if (!clockValid) { state.status.time = "--:--"; state.status.date = ""; return }
        val t = Instant.ofEpochSecond(epochAtSync + (now - millisAtSync) / 1000).atOffset(ZoneOffset.ofTotalSeconds(tzMin * 60))
        state.status.time = String.format(Locale.ROOT, "%02d:%02d", t.hour, t.minute)
        state.status.date = "${t.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).uppercase()} ${t.dayOfMonth} " +
            t.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).uppercase()
    }

    private fun updateDiag(now: Long) {
        state.diag = DiagModel(true, 0x3C, false, -90, _connected.value, -58, 182000, 327680, (now - bootAt) / 1000)
        if (state.base == Screen.PAIRING && state.pairing.secondsLeft > 0) state.pairing.secondsLeft--
    }

    // ------------------------------------------------------------ command handler (port of command_handler.cpp)

    /** Applies a message directly (used by the phone-side preview). */
    fun apply(type: MsgType, payload: JsonObject) = handle(Message(type.code, 0, 0, payload.toString().toByteArray()))

    private fun JsonObject.str(k: String, d: String = "") = this[k]?.jsonPrimitive?.contentOrNull ?: d
    private fun JsonObject.int(k: String, d: Int = 0) = this[k]?.jsonPrimitive?.intOrNull ?: d
    private fun JsonObject.long(k: String, d: Long = 0) = this[k]?.jsonPrimitive?.longOrNull ?: d
    private fun JsonObject.bool(k: String, d: Boolean = false) = this[k]?.jsonPrimitive?.booleanOrNull ?: d
    private fun JsonObject.lines(k: String) = (this[k] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()

    private fun handle(m: Message) {
        val now = clock()
        if (m.duplicate) { ack(m, true, 0); return }
        val type = m.msgType ?: run {
            send(MsgType.ERROR, buildJsonObject { put("code", ErrorCodes.E_UNKNOWN_TYPE); put("msg", "unknown type"); put("ref", m.msgId) })
            ack(m, false, ErrorCodes.E_UNKNOWN_TYPE); return
        }
        val d = if (m.payload.isEmpty()) JsonObject(emptyMap()) else runCatching { Json.parseToJsonElement(m.text()).jsonObject }.getOrElse {
            send(MsgType.ERROR, buildJsonObject { put("code", ErrorCodes.E_BAD_PAYLOAD); put("msg", "bad json"); put("ref", m.msgId) })
            ack(m, false, ErrorCodes.E_BAD_PAYLOAD); return
        }
        val s = state
        var code = 0
        when (type) {
            MsgType.HELLO -> { syncClock(d, now); ack(m, true, 0); send(MsgType.DEVICE_INFO, deviceInfo()); return }
            MsgType.CAPS_QUERY -> { send(MsgType.DEVICE_INFO, deviceInfo()); return }
            MsgType.ACK, MsgType.ERROR -> return
            MsgType.HEARTBEAT -> { syncClock(d, now); return }
            MsgType.SHOW_SCREEN -> Screen.of(d.str("screen"))?.let { s.showBase(it, now) } ?: run { code = ErrorCodes.E_BAD_PAYLOAD }
            MsgType.TEXT -> { s.text = TextModel(d.str("title", "EDITH"), d.lines("lines")); s.showBase(Screen.TEXT, now) }
            MsgType.DASHBOARD -> {
                val tiles = (d["tiles"] as? JsonArray)?.map { val t = it.jsonObject; Tile(t.str("icon"), t.str("value"), t.str("label")) } ?: emptyList()
                s.dashboard = DashboardModel(tiles, d.str("footer"))
                d["alerts"]?.jsonPrimitive?.intOrNull?.let { s.status.alerts = it }
                s.status.nextMeeting = d.str("next").take(5)
                if (d.bool("show", true)) s.showBase(Screen.DASHBOARD, now)
            }
            MsgType.NOTIFICATION -> s.showNotification(NotificationModel(d.str("app"), d.str("title"), d.lines("lines"), d.long("dur"), d.int("pri", 1)), now)
            MsgType.REMINDER -> s.showReminder(ReminderModel(d.str("id"), d.str("title"), d.str("time"), d.lines("lines"), d.int("pri", 2), d.long("dur")), now)
            MsgType.MEETING -> { s.meeting = MeetingModel(d.str("time"), d.str("in"), d.str("title"), d.str("sub"), d.int("progress")); s.showBase(Screen.MEETING, now) }
            MsgType.FOLLOWUPS -> {
                s.followups = FollowupsModel((d["items"] as? JsonArray)?.map { val o = it.jsonObject; FollowupItem(o.str("text"), o.bool("done"), o.bool("urgent")) } ?: emptyList())
                s.showBase(Screen.FOLLOWUPS, now)
            }
            MsgType.AI_RESPONSE -> {
                s.ai = AiModel((d["pages"] as? JsonArray)?.map { p -> p.jsonArray.map { it.jsonPrimitive.content } } ?: emptyList(), d.int("page"))
                s.showBase(Screen.AI, now)
            }
            MsgType.VOICE_STATE -> {
                val vs = when (d.str("state")) { "listening" -> VoiceState.LISTENING; "processing" -> VoiceState.PROCESSING; else -> VoiceState.IDLE }
                s.setVoice(vs, d.str("text"), now)
            }
            MsgType.TP_INIT -> {
                s.tp.init(d.str("id"), d.int("total"), OledFont.of(d.str("font", "small")) ?: OledFont.SMALL, d.long("interval", 2200), now)
                s.showBase(Screen.TELEPROMPTER, now); lastNeed = -2
            }
            MsgType.TP_CHUNK -> s.tp.chunk(d.str("id"), d.int("start"), d.lines("lines").take(16))
            MsgType.TP_CONTROL -> TpAction.of(d.str("action"))?.let { s.tpControl(it, d.long("interval"), now) } ?: run { code = ErrorCodes.E_BAD_PAYLOAD }
            MsgType.MIC_CONFIG -> send(MsgType.MIC_STATE, buildJsonObject { put("muted", micMuted); put("streaming", false); put("peak", -90); put("clip", false) })
            MsgType.CONFIG_SET -> {
                val c = s.config
                d["brightness"]?.jsonPrimitive?.intOrNull?.let { c.brightness = it }
                d["contrast"]?.jsonPrimitive?.intOrNull?.let { c.contrast = it }
                d["flipH"]?.jsonPrimitive?.booleanOrNull?.let { c.flipH = it }
                d["flipV"]?.jsonPrimitive?.booleanOrNull?.let { c.flipV = it }
                d["rotation"]?.jsonPrimitive?.intOrNull?.let { if (it == 0 || it == 180) c.rotation = it else code = ErrorCodes.E_NOT_ALLOWED }
                d["notifDur"]?.jsonPrimitive?.longOrNull?.let { c.notifDurMs = it }
                d["timeout"]?.jsonPrimitive?.intOrNull?.let { c.timeoutS = it }
            }
            MsgType.WIFI_CONFIG -> {} // virtual device has no radio; accepted and ignored
            MsgType.SYSTEM -> when (d.str("action")) {
                "sleep" -> s.sleep(now)
                "wake" -> s.wake(now)
                "display_off" -> displayOff = true
                "display_on" -> displayOff = false
                "dismiss" -> s.dismissOverlay(now)
                "reboot" -> { ack(m, true, 0); s.begin(now); return }
                "factory_reset" -> if (d.str("confirm") != id) code = ErrorCodes.E_NOT_ALLOWED else { ack(m, true, 0); s.begin(now); return }
                else -> code = ErrorCodes.E_BAD_PAYLOAD
            }
            MsgType.DIAG_RUN -> {
                val test = d.str("test", "all")
                ack(m, true, 0)
                val ok = test != "mic_level"
                send(MsgType.DIAG_RESULT, buildJsonObject {
                    put("test", test); put("ok", ok); put("sim", true)
                    put("detail", if (ok) "simulated pass (virtual device)" else "virtual device has no microphone")
                })
                if (test in setOf("pixels", "font", "mirror")) {
                    s.text = TextModel("TEST", when (test) {
                        "font" -> listOf("ABCDEFGHIJKLMNOPQRSTU", "abcdefghijklmnopqrstu", "0123456789 !?.,:;-+/", "EDITH 21 CHARS/LINE")
                        "mirror" -> listOf("<- LEFT    RIGHT ->", "TOP OF SCREEN")
                        else -> listOf("PIXEL TEST: SEE BORDER")
                    })
                    s.showBase(Screen.TEXT, now)
                }
                return
            }
            else -> code = ErrorCodes.E_NOT_ALLOWED
        }
        ack(m, code == 0, code)
    }

    private fun syncClock(d: JsonObject, now: Long) {
        val t = d["t"]?.jsonPrimitive?.longOrNull ?: return
        epochAtSync = t; millisAtSync = now; clockValid = true
        d["tz"]?.jsonPrimitive?.intOrNull?.let { tzMin = it }
        updateClock(now)
    }
}
