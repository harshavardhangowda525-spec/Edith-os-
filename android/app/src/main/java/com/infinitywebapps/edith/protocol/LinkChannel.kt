package com.infinitywebapps.edith.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap

/** Byte-level transport (BLE GATT, in-process virtual device, test loopback). */
interface FrameTransport {
    /** Largest frame the transport can carry in one write (MTU - 3 for BLE). */
    val maxFrame: Int
    suspend fun write(frame: ByteArray): Boolean
}

sealed interface DeliveryResult {
    data object Delivered : DeliveryResult
    data class Rejected(val code: Int) : DeliveryResult
    data object Timeout : DeliveryResult
    data object NotConnected : DeliveryResult
    data class Failed(val reason: String) : DeliveryResult
}

/**
 * Reliable message layer over a [FrameTransport]: fragmentation, ACK tracking with timeout + retries,
 * duplicate suppression and validation. Incoming frames must be fed to [onFrame].
 */
class LinkChannel(
    private val scope: CoroutineScope,
    private val transport: FrameTransport,
    private val ackTimeoutMs: Long = 1500,
    private val attempts: Int = 3,
    clock: () -> Long = System::currentTimeMillis,
) {
    private val ids = MsgIdGen()
    private val reassembler = Reassembler(clock)
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<DeliveryResult>>()
    private val writeLock = Mutex()
    private val _incoming = MutableSharedFlow<Message>(extraBufferCapacity = 64)
    val incoming: SharedFlow<Message> = _incoming
    val rxErrors get() = reassembler.errors

    suspend fun send(type: MsgType, payload: JsonObject = JsonObject(emptyMap()), ack: Boolean = type.ackByDefault): DeliveryResult =
        sendRaw(type.code, payload.toString().toByteArray(Charsets.UTF_8), ack)

    suspend fun sendRaw(type: Int, payload: ByteArray, ack: Boolean): DeliveryResult {
        val id = ids.next()
        val frames = try { FrameCodec.fragment(type, id, payload, transport.maxFrame, ack) }
        catch (e: FrameException) { return DeliveryResult.Failed(e.reason) }
        if (!ack) return if (writeAll(frames)) DeliveryResult.Delivered else DeliveryResult.NotConnected
        val deferred = CompletableDeferred<DeliveryResult>()
        waiting[id] = deferred
        try {
            repeat(attempts) {
                if (!writeAll(frames)) return DeliveryResult.NotConnected
                val r = withTimeoutOrNull(ackTimeoutMs) { deferred.await() }
                if (r != null) return r
            }
            return DeliveryResult.Timeout
        } finally {
            waiting.remove(id)
        }
    }

    private suspend fun writeAll(frames: List<ByteArray>): Boolean = writeLock.withLock {
        frames.all { transport.write(it) }
    }

    /** Feed a received frame. ACKs are resolved here; complete messages are emitted on [incoming]. */
    fun onFrame(bytes: ByteArray) {
        val m = reassembler.push(bytes) ?: return
        if (m.type == MsgType.ACK.code) {
            val o = runCatching { Json.parseToJsonElement(m.text()) as JsonObject }.getOrNull() ?: return
            val ref = o["ref"]?.jsonPrimitive?.intOrNull ?: return
            val ok = o["ok"]?.jsonPrimitive?.booleanOrNull ?: true
            val code = o["code"]?.jsonPrimitive?.intOrNull ?: 0
            waiting[ref]?.complete(if (ok) DeliveryResult.Delivered else DeliveryResult.Rejected(code))
            return
        }
        if (m.duplicate) {
            if (m.ackRequested) scope.launch { sendAck(m.msgId, true, 0) }
            return
        }
        _incoming.tryEmit(m)
    }

    suspend fun sendAck(ref: Int, ok: Boolean, code: Int) {
        sendRaw(MsgType.ACK.code, """{"ref":$ref,"ok":$ok,"code":$code}""".toByteArray(), ack = false)
    }

    /** Fails all in-flight messages (call on disconnect). */
    fun reset() {
        waiting.values.forEach { it.complete(DeliveryResult.NotConnected) }
        waiting.clear()
        reassembler.reset()
    }
}
