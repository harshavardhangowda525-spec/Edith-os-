package com.infinitywebapps.edith.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.infinitywebapps.edith.AppGraph
import com.infinitywebapps.edith.data.SecretStore
import com.infinitywebapps.edith.ui.components.GlassCard
import com.infinitywebapps.edith.ui.components.Grow
import com.infinitywebapps.edith.ui.components.IconAction
import com.infinitywebapps.edith.ui.components.PrimaryButton
import com.infinitywebapps.edith.ui.components.ScreenHeader
import com.infinitywebapps.edith.ui.components.SecondaryButton
import com.infinitywebapps.edith.ui.components.SectionLabel
import com.infinitywebapps.edith.ui.components.SettingSwitch
import com.infinitywebapps.edith.ui.theme.Edith
import com.infinitywebapps.edith.ui.theme.Type
import com.infinitywebapps.edith.voice.AudioSourceKind
import com.infinitywebapps.edith.voice.ModelState
import com.infinitywebapps.edith.voice.VoiceEngine
import com.infinitywebapps.edith.voice.VoicePhase
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VoiceScreen(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val voice by graph.voice.status.collectAsState()
    val model by graph.voiceEngine.state.collectAsState()
    val progress by graph.voiceEngine.progress.collectAsState()
    val pending by graph.commands.pending.collectAsState()
    val last by graph.commands.last.collectAsState()
    val history by graph.db.commands().recent().collectAsState(initial = emptyList())
    val settings by graph.settings.flow.collectAsState()
    val mic by graph.device.mic.collectAsState()
    val audio by graph.audio.state.collectAsState()
    val link by graph.device.status.collectAsState()
    var typed by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<String?>(null) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) info = "Microphone permission denied" }
    val hasMicPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val listening = voice.phase == VoicePhase.LISTENING

    ScreenColumn {
        ScreenHeader("Voice", "Assistant")

        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(168.dp).clip(CircleShape).border(1.dp, Edith.Cyan.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                Box(Modifier.size(128.dp).clip(CircleShape).border(1.dp, Edith.Cyan.copy(alpha = if (listening) 0.6f else 0.3f), CircleShape), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(88.dp).clip(CircleShape)
                            .background(Brush.radialGradient(if (listening) listOf(Edith.CyanSoft, Color(0xFF1C8FA3)) else listOf(Color(0xFF2A3540), Color(0xFF151A1F))))
                            .pointerInput(model, settings.devPhoneMic, hasMicPerm) {
                                detectTapGestures(onPress = {
                                    if (settings.devPhoneMic) {
                                        if (!hasMicPerm) { micPermission.launch(Manifest.permission.RECORD_AUDIO); return@detectTapGestures }
                                        scope.launch { graph.voice.startPhoneMic() }
                                        tryAwaitRelease()
                                        scope.launch { graph.voice.stopListening() }
                                    } else {
                                        scope.launch { graph.voice.startListening(AudioSourceKind.GLASSES) }
                                        tryAwaitRelease()
                                        scope.launch { graph.voice.stopListening() }
                                    }
                                })
                            }
                            .semantics { contentDescription = "Hold to talk" },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Outlined.Mic, null, tint = if (listening) Edith.OnCyan else Edith.Text, modifier = Modifier.size(30.dp)) }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(when (voice.phase) {
                VoicePhase.LISTENING -> "Listening..."
                VoicePhase.PROCESSING -> "Processing..."
                VoicePhase.WAITING_FOR_WAKE_WORD -> "Say \"EDITH\""
                VoicePhase.OFF -> "Hold to talk"
            }, style = Type.section)
            Text(
                if (settings.devPhoneMic) AudioSourceKind.PHONE_DEV.label
                else "${AudioSourceKind.GLASSES.label}${if (audio.clientId != null) " - streaming" else " - not streaming"}",
                style = Type.small.copy(color = if (settings.devPhoneMic) Edith.Amber else Edith.Muted),
            )
            if (mic?.muted == true) Text("Muted by the switch on the glasses", style = Type.small.copy(color = Edith.Amber))
            if (voice.partial.isNotBlank()) Text("\"${voice.partial}\"", style = Type.body)
            voice.message?.let { Text(it, style = Type.small) }
        }

        if (model != ModelState.READY) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text("Offline speech model", style = Type.bodyStrong)
                Text(
                    when (model) {
                        ModelState.NOT_INSTALLED -> "Speech recognition needs the free Vosk model (${VoiceEngine.MODEL_SIZE_MB} MB, Indian English). Until then, type commands below."
                        ModelState.DOWNLOADING -> "Downloading... $progress%"
                        ModelState.LOADING -> "Loading model..."
                        ModelState.ERROR -> "Model error: ${graph.voiceEngine.error}"
                        ModelState.READY -> ""
                    }, style = Type.small,
                )
                if (model == ModelState.DOWNLOADING) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = Edith.CyanSoft)
                if (model == ModelState.NOT_INSTALLED || model == ModelState.ERROR) {
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton("Download model", { scope.launch { graph.voiceEngine.download() } })
                }
            }
        }

        pending?.let { p ->
            GlassCard(Modifier.fillMaxWidth()) {
                Text(p.description, style = Type.body)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Cancel", { scope.launch { graph.commands.execute("no", "typed") } }, Modifier.weight(1f))
                    PrimaryButton("Confirm", { scope.launch { graph.commands.confirm() } }, Modifier.weight(1f))
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(typed, { typed = it }, Modifier.weight(1f), placeholder = { Text("Type a command, e.g. show my next meeting", style = Type.small) }, singleLine = true)
            IconAction(Icons.AutoMirrored.Outlined.Send, "Run command", {
                val t = typed; typed = ""
                if (t.isNotBlank()) scope.launch { graph.commands.execute(t, if (link.simulated) "typed_simulation" else "typed") }
            }, highlighted = true)
        }
        last?.let { Text("${if (it.success) "Done" else "Not done"}: ${it.message}", style = Type.small.copy(color = if (it.success) Edith.CyanSoft else Edith.Amber)) }

        GlassCard(Modifier.fillMaxWidth()) {
            SectionLabel("Audio & wake word")
            SettingSwitch("Stream glasses microphone", if (audio.running) "Server on port ${audio.port}${audio.clientId?.let { " - $it connected" } ?: " - waiting for glasses"}" else "Glasses send audio to this phone over Wi-Fi",
                audio.running, { on -> scope.launch { info = graph.device.describe(if (on) graph.voice.enableGlassesAudio(settings.audioPort) else graph.voice.disableGlassesAudio()) } },
                enabled = graph.secrets.has(SecretStore.AUDIO_TOKEN) || audio.running)
            if (!graph.secrets.has(SecretStore.AUDIO_TOKEN)) Text("Set up Wi-Fi audio in Device first.", style = Type.small)
            SettingSwitch("Wake word \"EDITH\"", "Keyword spotting with the offline model on this phone (not a custom-trained model)", settings.wakeWordEnabled, { on ->
                graph.settings.update { it.copy(wakeWordEnabled = on) }
                scope.launch { if (on) graph.voice.armWakeWord() else graph.voice.disarm() }
            }, enabled = model == ModelState.READY)
            SettingSwitch("Use phone microphone (development only)", "For testing before the glasses arrive. Production audio comes from the INMP441 on the glasses.", settings.devPhoneMic, { on -> graph.settings.update { it.copy(devPhoneMic = on) } })
            ResultLine(info)
        }

        GlassCard(Modifier.fillMaxWidth()) {
            SectionLabel("History")
            if (history.isEmpty()) Text("No commands yet.", style = Type.small)
            val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
            history.take(12).forEach { h ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(h.transcript, style = Type.body)
                        Text("${fmt.format(Date(h.at))} - ${h.intent} - ${h.source}", style = Type.small)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(if (h.success) "${h.durationMs} ms" else "failed", style = Type.mono.copy(color = if (h.success) Edith.CyanSoft else Edith.Amber))
                }
            }
        }
    }
}
