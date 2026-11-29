package com.infinitywebapps.edith.audio

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class AudioFrame(val seq: Long, val peak: Int, val clipped: Boolean, val samples: ShortArray)

object AudioCodec {
    const val MAGIC = 0xEA
    const val HEADER = 12

    fun decode(b: ByteBuffer): AudioFrame? {
        if (b.remaining() < HEADER) return null
        val d = ByteArray(b.remaining()).also { b.get(it) }
        if ((d[0].toInt() and 0xFF) != MAGIC || d[1].toInt() != 1) return null
        val n = (d[8].toInt() and 0xFF) or ((d[9].toInt() and 0xFF) shl 8)
        if (d.size != HEADER + 2 * n) return null
        val seq = (d[4].toLong() and 0xFF) or ((d[5].toLong() and 0xFF) shl 8) or ((d[6].toLong() and 0xFF) shl 16) or ((d[7].toLong() and 0xFF) shl 24)
        val peak = (d[10].toInt() and 0xFF) or ((d[11].toInt() and 0xFF) shl 8)
        val s = ShortArray(n) { i -> ((d[HEADER + 2 * i].toInt() and 0xFF) or (d[HEADER + 2 * i + 1].toInt() shl 8)).toShort() }
        return AudioFrame(seq, peak, d[2].toInt() and 1 == 1, s)
    }

    fun hmacHex(tokenHex: String, nonce: String): String {
        val key = ByteArray(tokenHex.length / 2) { tokenHex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        return mac.doFinal(nonce.toByteArray(Charsets.US_ASCII)).joinToString("") { "%02x".format(it) }
    }

    fun newToken(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
}

data class AudioServerState(val running: Boolean = false, val port: Int = 0, val clientId: String? = null, val frames: Long = 0, val dropped: Long = 0, val error: String? = null)

/**
 * Local-network WebSocket server receiving glasses microphone audio (protocol/PROTOCOL.md §5).
 * HMAC challenge-response, a single client, frames kept only in memory (no recording).
 */
class AudioServer(private val tokenProvider: () -> String?) {
    private var server: WebSocketServer? = null
    private val _state = MutableStateFlow(AudioServerState())
    val state: StateFlow<AudioServerState> = _state
    private val _frames = MutableSharedFlow<AudioFrame>(extraBufferCapacity = 64)
    val frames: SharedFlow<AudioFrame> = _frames
    private val nonces = HashMap<WebSocket, String>()
    private val authed = HashSet<WebSocket>()
    private var lastSeq = -1L

    @Synchronized fun start(port: Int) {
        if (server != null) return
        val s = object : WebSocketServer(InetSocketAddress(port)) {
            override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
                if (handshake.resourceDescriptor != "/audio" || authed.isNotEmpty()) { conn.close(4403, "busy or bad path"); return }
                val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
                synchronized(nonces) { nonces[conn] = nonce }
                conn.send("""{"challenge":"$nonce"}""")
            }

            override fun onMessage(conn: WebSocket, message: String) {
                val token = tokenProvider() ?: run { conn.close(4401, "no token"); return }
                val nonce = synchronized(nonces) { nonces.remove(conn) } ?: return
                val o = runCatching { Json.parseToJsonElement(message).jsonObject }.getOrNull() ?: run { conn.close(4401, "bad auth"); return }
                val got = o["auth"]?.jsonPrimitive?.content ?: ""
                val want = AudioCodec.hmacHex(token, nonce)
                if (!MessageDigest.isEqual(got.toByteArray(), want.toByteArray())) { conn.close(4401, "auth failed"); return }
                authed.add(conn)
                conn.send("""{"ok":true}""")
                _state.value = _state.value.copy(clientId = o["id"]?.jsonPrimitive?.content ?: "glasses", error = null)
            }

            override fun onMessage(conn: WebSocket, message: ByteBuffer) {
                if (conn !in authed) return
                val f = AudioCodec.decode(message) ?: return
                val dropped = if (lastSeq >= 0 && f.seq > lastSeq + 1) f.seq - lastSeq - 1 else 0
                lastSeq = f.seq
                _state.value = _state.value.copy(frames = _state.value.frames + 1, dropped = _state.value.dropped + dropped)
                _frames.tryEmit(f)
            }

            override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
                authed.remove(conn); synchronized(nonces) { nonces.remove(conn) }
                if (authed.isEmpty()) _state.value = _state.value.copy(clientId = null)
            }

            override fun onError(conn: WebSocket?, ex: Exception) { _state.value = _state.value.copy(error = ex.message) }
            override fun onStart() { _state.value = AudioServerState(true, port) }
        }
        s.isReuseAddr = true
        server = s
        runCatching { s.start() }.onFailure { _state.value = AudioServerState(error = it.message); server = null }
    }

    @Synchronized fun stop() {
        runCatching { server?.stop(500) }
        server = null; authed.clear(); lastSeq = -1
        _state.value = AudioServerState()
    }
}
