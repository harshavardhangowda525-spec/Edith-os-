package com.infinitywebapps.edith.device

import android.content.Context
import com.infinitywebapps.edith.data.DeviceMode
import com.infinitywebapps.edith.data.SettingsStore
import com.infinitywebapps.edith.oled.Framebuffer
import com.infinitywebapps.edith.protocol.DeliveryResult
import com.infinitywebapps.edith.protocol.ErrorCodes
import com.infinitywebapps.edith.protocol.FrameTransport
import com.infinitywebapps.edith.protocol.LinkChannel
import com.infinitywebapps.edith.protocol.Message
import com.infinitywebapps.edith.protocol.MsgType
import com.infinitywebapps.edith.protocol.Proto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.TimeZone

enum class LinkPhase { OFFLINE, SCANNING, CONNECTING, HANDSHAKE, CONNECTED, INCOMPATIBLE, ERROR }

data class DeviceInfo(val id: String, val fw: String, val proto: Int, val board: String, val caps: List<String>, val simulated: Boolean)

data class HwStatus(
    val heap: Long?, val minHeap: Long?, val uptimeS: Long?, val rssi: Int?, val wifi: String?, val i2c: List<String>,
    val oled: Boolean?, val mic: Boolean?, val battery: Int?, val errors: Int?, val simulated: Boolean, val receivedAt: Long,
)

data class MicState(val muted: Boolean, val streaming: Boolean, val peakDb: Int, val clipped: Boolean)
data class TpStatus(val id: String, val line: Int, val playing: Boolean, val need: Int?)
data class DiagResult(val test: String, val ok: Boolean, val detail: String, val value: Int?, val simulated: Boolean, val at: Long)
data class DeviceLog(val level: String, val code: Int, val message: String, val at: Long)

data class LinkStatus(
    val mode: DeviceMode,
    val phase: LinkPhase = LinkPhase.OFFLINE,
    val info: DeviceInfo? = null,
    val lastLatencyMs: Long? = null,
    val lastError: String? = null,
    val disconnects: Int = 0,
    val connectedSince: Long? = null,
    val failedSends: Int = 0,
) {
    val connected get() = phase == LinkPhase.CONNECTED
    val simulated get() = mode == DeviceMode.SIMULATION
}

sealed interface DeviceEvent {
    data class Input(val event: String) : DeviceEvent
    data class Tp(val status: TpStatus) : DeviceEvent
}

/**
 * Owns the link to the glasses (virtual or BLE), the reliable [LinkChannel], handshake, heartbeat and
 * telemetry. Every value it exposes is tagged with whether it came from the simulator.
 */
class DeviceManager(context: Context, private val scope: CoroutineScope, private val settings: SettingsStore) {
    val virtual = VirtualDevice(scope)
    /** Phone-side preview of what the glasses should be showing (used when real hardware is connected). */
    val shadow = VirtualDevice(scope, standalone = true)
    val ble = BleTransport(context, scope)

    private val _status = MutableStateFlow(LinkStatus(settings.value.mode))
    val status: StateFlow<LinkStatus> = _status.asStateFlow()
    private val _hw = MutableStateFlow<HwStatus?>(null)
    val hw: StateFlow<HwStatus?> = _hw
    private val _mic = MutableStateFlow<MicState?>(null)
    val mic: StateFlow<MicState?> = _mic
    private val _tp = MutableStateFlow<TpStatus?>(null)
    val tp: StateFlow<TpStatus?> = _tp
    private val _diag = MutableStateFlow<List<DiagResult>>(emptyList())
    val diag: StateFlow<List<DiagResult>> = _diag
    private val _logs = MutableStateFlow<List<DeviceLog>>(emptyList())
    val logs: StateFlow<List<DeviceLog>> = _logs
    private val _events = MutableSharedFlow<DeviceEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<DeviceEvent> = _events

    private var channel: LinkChannel? = null
    private var collector: Job? = null
    private var heartbeat: Job? = null
    private var lastRx = 0L

    /** Display preview: the virtual device in simulation, the phone-side shadow with real hardware. */
    val preview: StateFlow<Framebuffer> get() = if (_status.value.simulated) virtual.framebuffer else shadow.framebuffer

    fun start() {
        virtual.start()
        shadow.start()
        shadow.connect()
        virtual.toPhone = { f -> channel?.onFrame(f); lastRx = System.currentTimeMillis() }
        ble.onFrame = { f -> channel?.onFrame(f); lastRx = System.currentTimeMillis() }
        ble.onConnected = { scope.launch { onTransportUp(ble) } }
        ble.onDisconnected = { onTransportDown("Bluetooth link lost") }
        scope.launch {
            ble.state.collect { s ->
                if (_status.value.mode != DeviceMode.HARDWARE) return@collect
                when (s) {
                    BleState.SCANNING -> setPhase(LinkPhase.SCANNING)
                    BleState.CONNECTING, BleState.DISCOVERING -> setPhase(LinkPhase.CONNECTING)
                    BleState.ERROR -> _status.value = _status.value.copy(phase = LinkPhase.ERROR, lastError = ble.lastError)
                    else -> {}
                }
            }
        }
        applyMode(settings.value.mode)
    }

    fun applyMode(mode: DeviceMode) {
        disconnect(user = true)
        settings.update { it.copy(mode = mode) }
        _status.value = LinkStatus(mode)
        _hw.value = null; _mic.value = null; _tp.value = null; _diag.value = emptyList()
        if (mode == DeviceMode.SIMULATION) connectVirtual()
        else if (settings.value.autoReconnect && settings.value.bondedAddress.isNotEmpty()) connectHardware(settings.value.bondedAddress, settings.value.bondedName)
    }

    fun connectVirtual() {
        if (_status.value.mode != DeviceMode.SIMULATION) return
        setPhase(LinkPhase.CONNECTING)
        virtual.dropRate = if (settings.value.simulateLinkFailures) 0.15 else 0.0
        virtual.connect()
        scope.launch { onTransportUp(virtual) }
    }

    fun connectHardware(address: String, name: String) {
        settings.update { it.copy(bondedAddress = address, bondedName = name) }
        setPhase(LinkPhase.CONNECTING)
        ble.connect(address)
    }

    fun disconnect(user: Boolean) {
        if (_status.value.simulated) virtual.disconnect() else if (user) ble.disconnect()
        onTransportDown(if (user) null else "Disconnected")
    }

    /** Simulates an unexpected link drop (simulation only). */
    fun simulateDrop() {
        if (!_status.value.simulated) return
        virtual.disconnect()
        onTransportDown("Simulated link failure")
        scope.launch { delay(3000); connectVirtual() }
    }

    private fun setPhase(p: LinkPhase) { _status.value = _status.value.copy(phase = p) }

    private suspend fun onTransportUp(t: FrameTransport) {
        channel?.reset()
        val ch = LinkChannel(scope, t)
        channel = ch
        collector?.cancel()
        collector = scope.launch { ch.incoming.collect { handle(it) } }
        setPhase(LinkPhase.HANDSHAKE)
        lastRx = System.currentTimeMillis()
        val r = send(MsgType.HELLO, helloPayload())
        if (r !is DeliveryResult.Delivered) {
            _status.value = _status.value.copy(phase = LinkPhase.ERROR, lastError = "Handshake failed: ${describe(r)}")
            return
        }
        heartbeat?.cancel()
        heartbeat = scope.launch {
            while (isActive) {
                delay(5000)
                send(MsgType.HEARTBEAT, buildJsonObject { put("t", System.currentTimeMillis() / 1000) })
                if (!_status.value.simulated) ble.readRssi()
                if (System.currentTimeMillis() - lastRx > 15000 && _status.value.connected) {
                    _status.value = _status.value.copy(lastError = "No data from glasses for 15 s")
                }
            }
        }
    }

    private fun onTransportDown(reason: String?) {
        heartbeat?.cancel()
        collector?.cancel()
        channel?.reset()
        channel = null
        val s = _status.value
        _status.value = s.copy(
            phase = LinkPhase.OFFLINE, lastError = reason ?: s.lastError,
            disconnects = if (s.connected && reason != null) s.disconnects + 1 else s.disconnects, connectedSince = null,
        )
    }

    private fun helloPayload() = buildJsonObject {
        put("proto", Proto.VERSION); put("min", 1); put("app", "1.0.0")
        put("t", System.currentTimeMillis() / 1000)
        put("tz", TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000)
    }

    fun describe(r: DeliveryResult): String = when (r) {
        DeliveryResult.Delivered -> "delivered"
        is DeliveryResult.Rejected -> "rejected: ${ErrorCodes.describe(r.code)}"
        DeliveryResult.Timeout -> "no acknowledgement from glasses"
        DeliveryResult.NotConnected -> "glasses not connected"
        is DeliveryResult.Failed -> "failed: ${r.reason}"
    }

    /**
     * Sends a message to the connected device and mirrors display-affecting messages to the phone-side
     * preview. Returns the real delivery result; never pretends success.
     */
    suspend fun send(type: MsgType, payload: JsonObject = JsonObject(emptyMap())): DeliveryResult {
        if (!_status.value.simulated && type != MsgType.HELLO && type != MsgType.HEARTBEAT) shadow.apply(type, payload)
        val ch = channel ?: return DeliveryResult.NotConnected
        val t0 = System.currentTimeMillis()
        val r = ch.send(type, payload)
        if (type.ackByDefault) {
            _status.value = if (r is DeliveryResult.Delivered) _status.value.copy(lastLatencyMs = System.currentTimeMillis() - t0)
            else _status.value.copy(failedSends = _status.value.failedSends + 1, lastError = "${type.name}: ${describe(r)}")
        }
        return r
    }

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.i(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull
    private fun JsonObject.l(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull
    private fun JsonObject.b(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull

    private fun handle(m: Message) {
        val o = runCatching { Json.parseToJsonElement(m.text()).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
        val now = System.currentTimeMillis()
        val sim = _status.value.simulated
        when (m.msgType) {
            MsgType.DEVICE_INFO -> {
                val info = DeviceInfo(
                    o.s("id") ?: "?", o.s("fw") ?: "?", o.i("proto") ?: 0, o.s("board") ?: "?",
                    (o["caps"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList(), o.b("sim") ?: false,
                )
                val compatible = info.proto >= 1 && info.proto <= Proto.VERSION
                _status.value = _status.value.copy(
                    info = info, phase = if (compatible) LinkPhase.CONNECTED else LinkPhase.INCOMPATIBLE,
                    connectedSince = now, lastError = if (compatible) null else "Firmware protocol ${info.proto} not supported",
                )
                if (compatible) scope.launch { pushConfig() }
            }
            MsgType.HW_STATUS -> _hw.value = HwStatus(
                o.l("heap"), o.l("minHeap"), o.l("up"), o.i("rssi"), o.s("wifi"),
                (o["i2c"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList(), o.b("oled"), o.b("mic"),
                if (o["bat"] is JsonNull) null else o.i("bat"), o.i("errors"), sim || (o.b("sim") ?: false), now,
            )
            MsgType.MIC_STATE -> _mic.value = MicState(o.b("muted") ?: true, o.b("streaming") ?: false, o.i("peak") ?: -90, o.b("clip") ?: false)
            MsgType.TP_STATUS -> TpStatus(o.s("id") ?: "", o.i("line") ?: 0, o.b("playing") ?: false, o.i("need")).let {
                _tp.value = it; _events.tryEmit(DeviceEvent.Tp(it))
            }
            MsgType.INPUT_EVENT -> _events.tryEmit(DeviceEvent.Input(o.s("event") ?: ""))
            MsgType.DIAG_RESULT -> _diag.value = (listOf(
                DiagResult(o.s("test") ?: "?", o.b("ok") ?: false, o.s("detail") ?: "", o.i("value"), sim || (o.b("sim") ?: false), now)
            ) + _diag.value).take(30)
            MsgType.LOG -> _logs.value = (listOf(DeviceLog(o.s("lvl") ?: "I", o.i("code") ?: 0, o.s("msg") ?: "", now)) + _logs.value).take(100)
            MsgType.ERROR -> _logs.value = (listOf(DeviceLog("E", o.i("code") ?: 0, "Device reported: ${o.s("msg") ?: ErrorCodes.describe(o.i("code") ?: 0)}", now)) + _logs.value).take(100)
            else -> {}
        }
    }

    /** Pushes persisted display/optics settings to the device after every connection. */
    suspend fun pushConfig(): DeliveryResult {
        val s = settings.value
        return send(MsgType.CONFIG_SET, buildJsonObject {
            put("brightness", s.brightness); put("contrast", s.contrast); put("flipH", s.flipH); put("flipV", s.flipV)
            put("rotation", s.rotation); put("notifDur", s.notifDurMs); put("timeout", s.screenTimeoutS)
        })
    }
}
