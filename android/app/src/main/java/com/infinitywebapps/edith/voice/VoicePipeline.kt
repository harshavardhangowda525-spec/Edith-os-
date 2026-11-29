package com.infinitywebapps.edith.voice

import com.infinitywebapps.edith.audio.AudioServer
import com.infinitywebapps.edith.command.CommandEngine
import com.infinitywebapps.edith.data.SettingsStore
import com.infinitywebapps.edith.device.DeviceEvent
import com.infinitywebapps.edith.device.DeviceManager
import com.infinitywebapps.edith.oled.TextLayout
import com.infinitywebapps.edith.protocol.DeliveryResult
import com.infinitywebapps.edith.protocol.MsgType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.vosk.Recognizer

enum class VoicePhase { OFF, WAITING_FOR_WAKE_WORD, LISTENING, PROCESSING }
enum class AudioSourceKind(val label: String) { GLASSES("Glasses mic (INMP441)"), PHONE_DEV("Phone mic - development only"), NONE("No audio source") }

data class VoiceStatus(
    val phase: VoicePhase = VoicePhase.OFF,
    val source: AudioSourceKind = AudioSourceKind.NONE,
    val partial: String = "",
    val lastTranscript: String = "",
    val level: Int = 0,
    val message: String? = null,
)

/**
 * Audio -> (wake word) -> command capture -> transcription -> [CommandEngine]. Audio samples are consumed as
 * they arrive and never stored. Push-to-talk works without the wake word.
 */
class VoicePipeline(
    private val scope: CoroutineScope,
    private val engine: VoiceEngine,
    private val audio: AudioServer,
    private val device: DeviceManager,
    private val commands: CommandEngine,
    private val settings: SettingsStore,
) {
    private val _status = MutableStateFlow(VoiceStatus())
    val status: StateFlow<VoiceStatus> = _status
    private val phoneMic = PhoneMicSource(scope)
    private val lock = Mutex()
    private var wakeRec: Recognizer? = null
    private var cmdRec: Recognizer? = null
    private var listenStarted = 0L
    private var lastPartialSent = 0L

    init {
        scope.launch { audio.frames.collect { f -> feed(f.samples, AudioSourceKind.GLASSES) } }
        scope.launch {
            device.events.collect { e ->
                if (e is DeviceEvent.Input) when (e.event) {
                    "ptt_down" -> startListening(AudioSourceKind.GLASSES)
                    "ptt_up" -> stopListening()
                    "mute_on" -> { stopListening(); _status.value = _status.value.copy(message = "Muted by switch on glasses") }
                    "mute_off" -> _status.value = _status.value.copy(message = null)
                }
            }
        }
    }

    /** Asks the glasses to stream their microphone over Wi-Fi to this phone. */
    suspend fun enableGlassesAudio(port: Int): DeliveryResult {
        audio.start(port)
        return device.send(MsgType.MIC_CONFIG, buildJsonObject { put("stream", true); put("rate", 16000); put("gain", 0) })
    }

    suspend fun disableGlassesAudio(): DeliveryResult {
        val r = device.send(MsgType.MIC_CONFIG, buildJsonObject { put("stream", false) })
        audio.stop()
        return r
    }

    suspend fun armWakeWord(): Boolean {
        if (!engine.load()) { _status.value = _status.value.copy(message = "Speech model not installed"); return false }
        lock.withLock { wakeRec?.close(); wakeRec = engine.wakeRecognizer() }
        _status.value = _status.value.copy(phase = VoicePhase.WAITING_FOR_WAKE_WORD, source = AudioSourceKind.GLASSES, message = null)
        return true
    }

    fun disarm() { _status.value = _status.value.copy(phase = VoicePhase.OFF) }

    suspend fun startListening(source: AudioSourceKind) {
        if (!engine.load()) { _status.value = _status.value.copy(message = "Speech model not installed - type the command instead"); return }
        lock.withLock { cmdRec?.close(); cmdRec = engine.commandRecognizer() }
        listenStarted = System.currentTimeMillis()
        _status.value = _status.value.copy(phase = VoicePhase.LISTENING, source = source, partial = "", message = null)
        device.send(MsgType.VOICE_STATE, buildJsonObject { put("state", "listening"); put("text", "") })
    }

    /** Development-only: hold-to-talk using the phone microphone. */
    suspend fun startPhoneMic() {
        startListening(AudioSourceKind.PHONE_DEV)
        phoneMic.start { s -> scope.launch { feed(s, AudioSourceKind.PHONE_DEV) } }
    }

    suspend fun stopListening() {
        phoneMic.stop()
        if (_status.value.phase != VoicePhase.LISTENING) return
        val text = lock.withLock { cmdRec?.let { engine.text(it.finalResult) } ?: "" }
        finish(text)
    }

    private suspend fun feed(samples: ShortArray, source: AudioSourceKind) {
        var peak = 0
        for (s in samples) { val a = kotlin.math.abs(s.toInt()); if (a > peak) peak = a }
        _status.value = _status.value.copy(level = peak)
        val phase = _status.value.phase
        if (phase == VoicePhase.WAITING_FOR_WAKE_WORD && source == AudioSourceKind.GLASSES && settings.value.wakeWordEnabled) {
            val heard = lock.withLock {
                val r = wakeRec ?: return
                if (r.acceptWaveForm(samples, samples.size)) engine.text(r.result) else engine.text(r.partialResult, "partial")
            }
            if (heard.contains("edith")) { lock.withLock { wakeRec?.reset() }; startListening(source) }
            return
        }
        if (phase != VoicePhase.LISTENING || source != _status.value.source) return
        var final: String? = null
        lock.withLock {
            val r = cmdRec ?: return
            if (r.acceptWaveForm(samples, samples.size)) final = engine.text(r.result)
            else {
                val p = engine.text(r.partialResult, "partial")
                _status.value = _status.value.copy(partial = p)
                val now = System.currentTimeMillis()
                if (p.isNotEmpty() && now - lastPartialSent > 600) {
                    lastPartialSent = now
                    scope.launch { device.send(MsgType.VOICE_STATE, buildJsonObject { put("state", "listening"); put("text", TextLayout.sanitize(p).takeLast(43)) }) }
                }
            }
        }
        val f = final
        if (f != null && f.isNotBlank()) finish(f)
        else if (System.currentTimeMillis() - listenStarted > 8000) finish(_status.value.partial)
    }

    private suspend fun finish(text: String) {
        phoneMic.stop()
        val src = _status.value.source
        _status.value = _status.value.copy(phase = VoicePhase.PROCESSING, lastTranscript = text, partial = "")
        if (text.isBlank()) {
            device.send(MsgType.VOICE_STATE, buildJsonObject { put("state", "idle") })
            _status.value = _status.value.copy(phase = nextIdle(), message = "Didn't catch that")
            return
        }
        device.send(MsgType.VOICE_STATE, buildJsonObject { put("state", "processing"); put("text", TextLayout.sanitize(text).take(43)) })
        val out = commands.execute(text, if (src == AudioSourceKind.PHONE_DEV) "phone_mic_dev" else "glasses_mic")
        device.send(MsgType.VOICE_STATE, buildJsonObject { put("state", "idle") })
        _status.value = _status.value.copy(phase = nextIdle(), message = out.message)
    }

    private fun nextIdle() = if (settings.value.wakeWordEnabled && wakeRec != null) VoicePhase.WAITING_FOR_WAKE_WORD else VoicePhase.OFF
}
