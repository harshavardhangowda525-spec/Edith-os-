package com.infinitywebapps.edith.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

enum class ModelState { NOT_INSTALLED, DOWNLOADING, LOADING, READY, ERROR }

/**
 * Offline speech recognition with Vosk. The wake word "EDITH" is detected by a grammar-restricted Vosk
 * recognizer (keyword spotting) — this is NOT a custom-trained wake-word model. Accuracy depends on the
 * speaker, mic placement and noise; see docs/voice.md.
 */
class VoiceEngine(private val context: Context) {
    companion object {
        const val MODEL_NAME = "vosk-model-small-en-in-0.4"
        const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"
        const val MODEL_SIZE_MB = 36
        const val SAMPLE_RATE = 16000f
    }

    private val modelDir = File(context.filesDir, "models/$MODEL_NAME")
    private val _state = MutableStateFlow(if (modelDir.exists()) ModelState.LOADING else ModelState.NOT_INSTALLED)
    val state: StateFlow<ModelState> = _state
    private val _progress = MutableStateFlow(0)
    val progress: StateFlow<Int> = _progress
    var error: String? = null; private set
    private var model: Model? = null

    suspend fun load(): Boolean = withContext(Dispatchers.IO) {
        if (model != null) return@withContext true
        if (!modelDir.exists()) { _state.value = ModelState.NOT_INSTALLED; return@withContext false }
        _state.value = ModelState.LOADING
        runCatching { model = Model(modelDir.absolutePath) }
            .onSuccess { _state.value = ModelState.READY }
            .onFailure { error = it.message; _state.value = ModelState.ERROR }
        model != null
    }

    /** User-initiated download of the free Vosk model (~36 MB) into app-private storage. */
    suspend fun download(): Boolean = withContext(Dispatchers.IO) {
        _state.value = ModelState.DOWNLOADING
        try {
            val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
            val total = conn.contentLengthLong.coerceAtLeast(1)
            val root = File(context.filesDir, "models").apply { mkdirs() }
            var read = 0L
            ZipInputStream(conn.inputStream.buffered()).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    val out = File(root, e.name).canonicalFile
                    require(out.path.startsWith(root.canonicalPath)) { "bad zip entry" }
                    if (e.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { o -> val buf = ByteArray(65536); while (true) { val n = zip.read(buf); if (n < 0) break; o.write(buf, 0, n); read += n; _progress.value = (read * 100 / (total * 2)).toInt().coerceAtMost(99) } }
                    }
                    e = zip.nextEntry
                }
            }
            _progress.value = 100
            load()
        } catch (e: Exception) {
            error = e.message; _state.value = ModelState.ERROR; false
        }
    }

    fun deleteModel() { model?.close(); model = null; modelDir.deleteRecursively(); _state.value = ModelState.NOT_INSTALLED }

    fun wakeRecognizer(): Recognizer? = model?.let { Recognizer(it, SAMPLE_RATE, "[\"edith\", \"hey edith\", \"[unk]\"]") }
    fun commandRecognizer(): Recognizer? = model?.let { Recognizer(it, SAMPLE_RATE) }

    fun text(json: String, key: String = "text"): String =
        runCatching { Json.parseToJsonElement(json).jsonObject[key]?.jsonPrimitive?.content ?: "" }.getOrDefault("")
}

/**
 * Development-only audio source: the phone's own microphone. Production audio must come from the
 * glasses-mounted INMP441. Only runs while the user holds the button in the Voice screen.
 */
class PhoneMicSource(private val scope: CoroutineScope) {
    private var job: Job? = null
    val active get() = job?.isActive == true

    @SuppressLint("MissingPermission") // caller checks RECORD_AUDIO
    fun start(onSamples: (ShortArray) -> Unit) {
        if (active) return
        job = scope.launch(Dispatchers.IO) {
            val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4096))
            val buf = ShortArray(512)
            try {
                rec.startRecording()
                while (isActive) { val n = rec.read(buf, 0, buf.size); if (n > 0) onSamples(buf.copyOf(n)) }
            } finally { rec.stop(); rec.release() }
        }
    }

    fun stop() { job?.cancel(); job = null }
}
