package com.infinitywebapps.edith.protocol

/** EDITH Link Protocol v1 framing. Spec: protocol/PROTOCOL.md. Mirrors firmware/lib/edith_core/protocol.cpp. */
object Proto {
    const val MAGIC = 0xED
    const val VERSION = 1
    const val HEADER_SIZE = 10
    const val OVERHEAD = 12
    const val MAX_PAYLOAD = 8192
    const val FLAG_ACK_REQUESTED = 0x01
    const val FLAG_FRAGMENTED = 0x02
    const val REASSEMBLY_TIMEOUT_MS = 3000L
    const val DUP_WINDOW = 32
    const val MAX_CONCURRENT = 4
}

enum class MsgType(val code: Int, val ackByDefault: Boolean) {
    HELLO(0x01, true), DEVICE_INFO(0x02, false), CAPS_QUERY(0x03, false), ACK(0x04, false), ERROR(0x05, false),
    HEARTBEAT(0x06, false), SHOW_SCREEN(0x10, true), TEXT(0x11, true), DASHBOARD(0x12, true),
    NOTIFICATION(0x13, true), REMINDER(0x14, true), MEETING(0x15, true), FOLLOWUPS(0x16, true),
    AI_RESPONSE(0x17, true), VOICE_STATE(0x18, true), TP_INIT(0x20, true), TP_CHUNK(0x21, true),
    TP_CONTROL(0x22, true), TP_STATUS(0x23, false), MIC_CONFIG(0x30, true), MIC_STATE(0x31, false),
    INPUT_EVENT(0x32, false), HW_STATUS(0x40, false), DIAG_RUN(0x41, true), DIAG_RESULT(0x42, false),
    LOG(0x43, false), CONFIG_SET(0x50, true), WIFI_CONFIG(0x51, true), SYSTEM(0x52, true);

    companion object {
        private val byCode = entries.associateBy { it.code }
        fun of(code: Int): MsgType? = byCode[code]
    }
}

object ErrorCodes {
    const val E_CRC = 1; const val E_VERSION = 2; const val E_BAD_PAYLOAD = 3; const val E_UNKNOWN_TYPE = 4
    const val E_TOO_LARGE = 5; const val E_BUSY = 6; const val E_NOT_ALLOWED = 7
    const val E_OLED_NOT_FOUND = 10; const val E_I2S_INIT = 11; const val E_MIC_NO_SIGNAL = 12; const val E_WIFI_FAILED = 13

    fun describe(code: Int): String = when (code) {
        0 -> "OK"; E_CRC -> "Checksum error"; E_VERSION -> "Protocol version not supported"
        E_BAD_PAYLOAD -> "Invalid message content"; E_UNKNOWN_TYPE -> "Unknown message type"
        E_TOO_LARGE -> "Message too large"; E_BUSY -> "Device busy"; E_NOT_ALLOWED -> "Not allowed"
        E_OLED_NOT_FOUND -> "OLED not detected"; E_I2S_INIT -> "Microphone driver failed"
        E_MIC_NO_SIGNAL -> "No microphone signal"; E_WIFI_FAILED -> "Wi-Fi connection failed"
        else -> "Error $code"
    }
}

class FrameException(val reason: String) : Exception(reason)

data class Frame(
    val type: Int,
    val flags: Int,
    val msgId: Int,
    val fragIndex: Int,
    val fragCount: Int,
    val payload: ByteArray,
    val version: Int = Proto.VERSION,
)

object Crc16 {
    /** CRC-16/CCITT-FALSE. check("123456789") == 0x29B1 */
    fun compute(data: ByteArray, len: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in 0 until len) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            repeat(8) { crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF }
        }
        return crc
    }
}

object FrameCodec {
    fun encode(f: Frame): ByteArray {
        val len = f.payload.size
        if (len > 0xFFFF) throw FrameException("payload too large")
        val out = ByteArray(Proto.OVERHEAD + len)
        out[0] = Proto.MAGIC.toByte(); out[1] = f.version.toByte(); out[2] = f.type.toByte(); out[3] = f.flags.toByte()
        out[4] = (f.msgId and 0xFF).toByte(); out[5] = ((f.msgId shr 8) and 0xFF).toByte()
        out[6] = f.fragIndex.toByte(); out[7] = f.fragCount.toByte()
        out[8] = (len and 0xFF).toByte(); out[9] = ((len shr 8) and 0xFF).toByte()
        f.payload.copyInto(out, Proto.HEADER_SIZE)
        val crc = Crc16.compute(out, Proto.HEADER_SIZE + len)
        out[Proto.HEADER_SIZE + len] = (crc and 0xFF).toByte()
        out[Proto.HEADER_SIZE + len + 1] = ((crc shr 8) and 0xFF).toByte()
        return out
    }

    fun decode(d: ByteArray): Frame {
        if (d.size < Proto.OVERHEAD) throw FrameException("short")
        if ((d[0].toInt() and 0xFF) != Proto.MAGIC) throw FrameException("magic")
        val len = (d[8].toInt() and 0xFF) or ((d[9].toInt() and 0xFF) shl 8)
        if (Proto.HEADER_SIZE + len + 2 != d.size) throw FrameException("length")
        val crc = (d[d.size - 2].toInt() and 0xFF) or ((d[d.size - 1].toInt() and 0xFF) shl 8)
        if (Crc16.compute(d, d.size - 2) != crc) throw FrameException("crc")
        val version = d[1].toInt() and 0xFF
        if (version > Proto.VERSION) throw FrameException("version")
        val idx = d[6].toInt() and 0xFF
        val cnt = d[7].toInt() and 0xFF
        val flags = d[3].toInt() and 0xFF
        if (cnt == 0 || idx >= cnt) throw FrameException("fragment")
        if (((flags and Proto.FLAG_FRAGMENTED) != 0) != (cnt > 1)) throw FrameException("fragment")
        return Frame(
            type = d[2].toInt() and 0xFF, flags = flags,
            msgId = (d[4].toInt() and 0xFF) or ((d[5].toInt() and 0xFF) shl 8),
            fragIndex = idx, fragCount = cnt,
            payload = d.copyOfRange(Proto.HEADER_SIZE, Proto.HEADER_SIZE + len), version = version,
        )
    }

    /** Splits [payload] into frames no larger than [maxFrame] bytes. */
    fun fragment(type: Int, msgId: Int, payload: ByteArray, maxFrame: Int, ack: Boolean): List<ByteArray> {
        if (payload.size > Proto.MAX_PAYLOAD) throw FrameException("too_large")
        val chunk = maxFrame - Proto.OVERHEAD
        if (chunk <= 0) throw FrameException("mtu")
        val parts = if (payload.isEmpty()) listOf(ByteArray(0))
        else (payload.indices step chunk).map { payload.copyOfRange(it, minOf(it + chunk, payload.size)) }
        if (parts.size > 255) throw FrameException("too_large")
        val flags = (if (ack) Proto.FLAG_ACK_REQUESTED else 0) or (if (parts.size > 1) Proto.FLAG_FRAGMENTED else 0)
        return parts.mapIndexed { i, p -> encode(Frame(type, flags, msgId, i, parts.size, p)) }
    }
}

class Message(val type: Int, val msgId: Int, val flags: Int, val payload: ByteArray, val duplicate: Boolean = false) {
    val ackRequested get() = flags and Proto.FLAG_ACK_REQUESTED != 0
    val msgType get() = MsgType.of(type)
    fun text(): String = payload.toString(Charsets.UTF_8)
}

/** Reassembles fragments, detects duplicates, drops partial messages after a timeout. Not thread-safe. */
class Reassembler(private val clock: () -> Long = System::currentTimeMillis) {
    private class Pending(val type: Int, val flags: Int, val count: Int, val started: Long) {
        val parts = HashMap<Int, ByteArray>()
    }

    private val pending = LinkedHashMap<Int, Pending>()
    private val done = ArrayDeque<Int>()
    var errors = 0; private set
    var lastError: String? = null; private set

    fun reset() { pending.clear(); done.clear() }

    fun push(bytes: ByteArray): Message? {
        val f = try { FrameCodec.decode(bytes) } catch (e: FrameException) {
            errors++; lastError = e.reason; return null
        }
        val now = clock()
        pending.entries.removeAll { now - it.value.started > Proto.REASSEMBLY_TIMEOUT_MS }
        if (f.msgId in done) {
            return if (f.fragIndex == f.fragCount - 1) Message(f.type, f.msgId, f.flags, ByteArray(0), duplicate = true) else null
        }
        if (f.fragCount == 1) return complete(Message(f.type, f.msgId, f.flags, f.payload))
        var p = pending[f.msgId]
        if (p == null) {
            if (pending.size >= Proto.MAX_CONCURRENT) pending.remove(pending.keys.first())
            p = Pending(f.type, f.flags, f.fragCount, now).also { pending[f.msgId] = it }
        }
        if (p.count != f.fragCount || p.type != f.type) {
            errors++; lastError = "fragment"; pending.remove(f.msgId); return null
        }
        p.parts.putIfAbsent(f.fragIndex, f.payload)
        if (p.parts.size < p.count) return null
        pending.remove(f.msgId)
        val total = p.parts.values.sumOf { it.size }
        if (total > Proto.MAX_PAYLOAD) { errors++; lastError = "too_large"; return null }
        val data = ByteArray(total)
        var pos = 0
        for (i in 0 until p.count) { val part = p.parts.getValue(i); part.copyInto(data, pos); pos += part.size }
        return complete(Message(p.type, f.msgId, p.flags, data))
    }

    private fun complete(m: Message): Message {
        done.addLast(m.msgId)
        if (done.size > Proto.DUP_WINDOW) done.removeFirst()
        return m
    }
}

class MsgIdGen(start: Int = 1) {
    private var next = if (start == 0) 1 else start
    @Synchronized fun next(): Int { val v = next; next = if (next >= 0xFFFF) 1 else next + 1; return v }
}
