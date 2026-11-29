package com.infinitywebapps.edith.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.infinitywebapps.edith.AppGraph
import com.infinitywebapps.edith.audio.AudioCodec
import com.infinitywebapps.edith.data.DeviceMode
import com.infinitywebapps.edith.data.SecretStore
import com.infinitywebapps.edith.device.BleState
import com.infinitywebapps.edith.device.LinkPhase
import com.infinitywebapps.edith.protocol.MsgType
import com.infinitywebapps.edith.service.EdithService
import com.infinitywebapps.edith.ui.components.GlassCard
import com.infinitywebapps.edith.ui.components.Grow
import com.infinitywebapps.edith.ui.components.KeyValue
import com.infinitywebapps.edith.ui.components.OledBezel
import com.infinitywebapps.edith.ui.components.PrimaryButton
import com.infinitywebapps.edith.ui.components.ScreenHeader
import com.infinitywebapps.edith.ui.components.SecondaryButton
import com.infinitywebapps.edith.ui.components.SectionLabel
import com.infinitywebapps.edith.ui.components.Segmented
import com.infinitywebapps.edith.ui.components.SettingSwitch
import com.infinitywebapps.edith.ui.theme.Edith
import com.infinitywebapps.edith.ui.theme.Type
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun blePermissions() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

private fun hasAll(context: Context, perms: Array<String>) = perms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

@Suppress("DEPRECATION")
private fun phoneIp(context: Context): String? {
    val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    val ip = wm.connectionInfo?.ipAddress ?: 0
    if (ip == 0) return null
    return "${ip and 0xFF}.${ip shr 8 and 0xFF}.${ip shr 16 and 0xFF}.${ip shr 24 and 0xFF}"
}

@Composable
fun DeviceScreen(graph: AppGraph) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by graph.device.status.collectAsState()
    val hw by graph.device.hw.collectAsState()
    val diag by graph.device.diag.collectAsState()
    val logs by graph.device.logs.collectAsState()
    val s by graph.settings.flow.collectAsState()
    val bleState by graph.device.ble.state.collectAsState()
    val scan by graph.device.ble.scanResults.collectAsState()
    val rssi by graph.device.ble.rssi.collectAsState()
    val fb by graph.device.preview.collectAsState()
    var result by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var perms by remember { mutableStateOf(hasAll(context, blePermissions())) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> perms = r.values.all { it } }
    fun say(label: String, block: suspend () -> com.infinitywebapps.edith.protocol.DeliveryResult) = scope.launch { result = "$label: ${graph.device.describe(block())}" }

    ScreenColumn {
        ScreenHeader("Device", "EDITH", "Glasses")
        Segmented(listOf("Simulation", "Hardware"), if (s.mode == DeviceMode.SIMULATION) 0 else 1, { i ->
            val m = if (i == 0) DeviceMode.SIMULATION else DeviceMode.HARDWARE
            if (m != s.mode) { graph.device.applyMode(m); if (m == DeviceMode.SIMULATION) EdithService.stop(context) }
        }, Modifier.fillMaxWidth())

        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(status.info?.id ?: if (status.simulated) "Virtual EDITH" else s.bondedName.ifBlank { "No glasses paired" }, style = Type.bodyStrong)
                    Text(
                        listOfNotNull(status.phase.name.lowercase().replace('_', ' '), status.info?.let { "fw ${it.fw} - proto ${it.proto}" },
                            if (status.info?.simulated == true) "simulated" else null).joinToString(" - "), style = Type.mono,
                    )
                }
                LinkChip(graph)
            }
            status.lastError?.let { Text(it, style = Type.small.copy(color = Edith.Amber)) }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyValue("Latency", status.lastLatencyMs?.let { "$it ms" } ?: "--", modifier = Modifier.weight(1f))
                KeyValue("Disconnects", status.disconnects.toString(), modifier = Modifier.weight(1f))
                KeyValue("Failed sends", status.failedSends.toString(), modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            if (status.simulated) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status.connected) SecondaryButton("Disconnect", { graph.device.disconnect(user = true) }, Modifier.weight(1f))
                    else PrimaryButton("Connect", { graph.device.connectVirtual() }, Modifier.weight(1f))
                    SecondaryButton("Simulate link failure", { graph.device.simulateDrop() }, Modifier.weight(1f), enabled = status.connected)
                }
            } else {
                if (!graph.device.ble.bluetoothAvailable) Text("This phone has no Bluetooth LE.", style = Type.small)
                else if (!perms) PrimaryButton("Allow Bluetooth access", { permLauncher.launch(blePermissions()) })
                else if (!graph.device.ble.bluetoothEnabled) Text("Turn on Bluetooth to connect.", style = Type.small)
                else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (status.connected || bleState == BleState.CONNECTING || bleState == BleState.DISCOVERING) SecondaryButton("Disconnect", { graph.device.disconnect(user = true) }, Modifier.weight(1f))
                        else PrimaryButton(if (bleState == BleState.SCANNING) "Scanning..." else "Scan for glasses", { graph.device.ble.startScan() }, Modifier.weight(1f), enabled = bleState != BleState.SCANNING)
                        if (s.bondedAddress.isNotBlank()) SecondaryButton("Forget", {
                            graph.device.disconnect(user = true); graph.device.ble.removeBond(s.bondedAddress)
                            graph.settings.update { it.copy(bondedAddress = "", bondedName = "") }
                        }, Modifier.weight(1f))
                    }
                    scan.forEach { d ->
                        Row(Modifier.fillMaxWidth().clickable {
                            graph.device.connectHardware(d.address, d.name); EdithService.start(context)
                        }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(d.name, style = Type.body); Text(d.address, style = Type.mono) }
                            Text("${d.rssi} dBm", style = Type.mono.copy(color = Edith.CyanSoft))
                        }
                    }
                    if (bleState == BleState.SCANNING && scan.isEmpty()) Text("Looking for EDITH glasses nearby. Make sure they are powered and advertising.", style = Type.small)
                    Text("On first connect Android asks for a pairing code - enter the 6 digits shown on the glasses.", style = Type.small)
                    SettingSwitch("Reconnect automatically", null, s.autoReconnect, { v -> graph.settings.update { it.copy(autoReconnect = v) } })
                }
            }
        }

        GlassCard(Modifier.fillMaxWidth()) {
            SectionLabel("Display & optics")
            OledBezel(fb, Modifier.fillMaxWidth(), label = "Display preview")
            Spacer(Modifier.height(8.dp))
            var bright by remember(s.brightness) { mutableFloatStateOf(s.brightness.toFloat()) }
            Row { Text("Brightness", style = Type.body); Grow(); Text("${(bright * 100 / 255).toInt()}%", style = Type.mono.copy(color = Edith.CyanSoft)) }
            Slider(bright, { bright = it }, valueRange = 10f..255f, onValueChangeFinished = {
                graph.settings.update { it.copy(brightness = bright.toInt()) }
                say("Brightness") { graph.device.send(MsgType.CONFIG_SET, buildJsonObject { put("brightness", bright.toInt()) }) }
            }, colors = SliderDefaults.colors(thumbColor = Edith.CyanSoft, activeTrackColor = Edith.CyanSoft))
            Text("Contrast (VCOMH level)", style = Type.body)
            Segmented(listOf("Low", "Normal", "High"), s.contrast, { c -> graph.settings.update { it.copy(contrast = c) }; say("Contrast") { graph.device.send(MsgType.CONFIG_SET, buildJsonObject { put("contrast", c) }) } })
            SettingSwitch("Mirror horizontally", "For prism/mirror optics that flip left-right", s.flipH, { v -> graph.settings.update { it.copy(flipH = v) }; say("Mirror") { graph.device.send(MsgType.CONFIG_SET, buildJsonObject { put("flipH", v) }) } })
            SettingSwitch("Mirror vertically", null, s.flipV, { v -> graph.settings.update { it.copy(flipV = v) }; say("Mirror") { graph.device.send(MsgType.CONFIG_SET, buildJsonObject { put("flipV", v) }) } })
            Text("Rotation", style = Type.body)
            Segmented(listOf("0", "90", "180", "270"), listOf(0, 90, 180, 270).indexOf(s.rotation), { i ->
                val r = listOf(0, 90, 180, 270)[i]
                graph.settings.update { it.copy(rotation = r) }; say("Rotation") { graph.device.send(MsgType.CONFIG_SET, buildJsonObject { put("rotation", r) }) }
            }, enabled = { it == 0 || it == 2 })
            Text("90/270 are not supported in V1: the 128x64 layouts are landscape only.", style = Type.small)
            SectionLabel("Screen timeout")
            val tmo = listOf(0, 15, 30, 60, 120)
            Segmented(listOf("Never", "15s", "30s", "1m", "2m"), tmo.indexOf(s.screenTimeoutS).coerceAtLeast(0), { i ->
                graph.settings.update { it.copy(screenTimeoutS = tmo[i]) }; say("Timeout") { graph.device.send(MsgType.CONFIG_SET, buildJsonObject { put("timeout", tmo[i]) }) }
            })
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Diagnostics"); Grow()
                if (hw?.simulated == true || status.simulated) Text("SIMULATED VALUES", style = Type.mono.copy(color = Edith.Amber))
            }
            val h = hw
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyValue("OLED I2C", h?.let { if (it.oled == true) it.i2c.joinToString().ifEmpty { "found" } else "not found" } ?: "--", if (h?.oled == true) Edith.CyanSoft else Edith.Text, Modifier.weight(1f))
                KeyValue("Microphone", h?.mic?.let { if (it) "driver ok" else "not available" } ?: "--", modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyValue("BLE RSSI", (if (!status.simulated && rssi != 0) rssi else h?.rssi)?.let { "$it dBm" } ?: "--", modifier = Modifier.weight(1f))
                KeyValue("Free heap", h?.heap?.let { "${it / 1024} KB" } ?: "--", modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyValue("Uptime", h?.uptimeS?.let { "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) } ?: "--", modifier = Modifier.weight(1f))
                KeyValue("Wi-Fi", h?.wifi ?: "--", modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyValue("Battery", h?.battery?.let { "$it%" } ?: "No sensor fitted", Edith.Muted, Modifier.weight(1f))
                KeyValue("Errors", h?.errors?.toString() ?: "--", modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Pixel test", { say("Pixel test") { graph.device.send(MsgType.DIAG_RUN, buildJsonObject { put("test", "pixels") }) } }, Modifier.weight(1f))
                SecondaryButton("Font test", { say("Font test") { graph.device.send(MsgType.DIAG_RUN, buildJsonObject { put("test", "font") }) } }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Mirror test", { say("Mirror test") { graph.device.send(MsgType.DIAG_RUN, buildJsonObject { put("test", "mirror") }) } }, Modifier.weight(1f))
                PrimaryButton("Run all tests", { say("Diagnostics") { graph.device.send(MsgType.DIAG_RUN, buildJsonObject { put("test", "all") }) } }, Modifier.weight(1f))
            }
            val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
            diag.take(6).forEach { d ->
                Text("${fmt.format(Date(d.at))} ${d.test}: ${if (d.ok) "PASS" else "FAIL"} - ${d.detail}${d.value?.let { " ($it)" } ?: ""}${if (d.simulated) " [simulated]" else ""}",
                    style = Type.mono.copy(color = if (d.ok) Edith.CyanSoft else Edith.Amber), modifier = Modifier.padding(top = 4.dp))
            }
            if (logs.isNotEmpty()) {
                SectionLabel("Hardware log")
                logs.take(8).forEach { l -> Text("${fmt.format(Date(l.at))} ${l.level} E${l.code} ${l.message}", style = Type.mono) }
            }
        }

        WifiAudioCard(graph) { result = it }

        if (status.simulated) GlassCard(Modifier.fillMaxWidth()) {
            SectionLabel("Simulation controls")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(if (graph.device.virtual.micMuted) "Unmute switch" else "Mute switch", { graph.device.virtual.pressMute(!graph.device.virtual.micMuted) }, Modifier.weight(1f))
                SecondaryButton("Reminder popup", { say("Reminder") { graph.device.send(MsgType.REMINDER, buildJsonObject { put("id", "sim"); put("title", "CALL CLIENT"); put("time", "18:00"); put("pri", 2) }) } }, Modifier.weight(1f))
            }
            SettingSwitch("Unreliable link (15% frame loss)", "Exercises retries and timeouts", s.simulateLinkFailures, { v ->
                graph.settings.update { it.copy(simulateLinkFailures = v) }; graph.device.virtual.dropRate = if (v) 0.15 else 0.0
            })
            SettingSwitch("Sample business data", "Clearly labelled sample meetings and follow-ups", s.sampleData, { v -> graph.settings.update { it.copy(sampleData = v) }; scope.launch { graph.business.refresh() } })
        }

        GlassCard(Modifier.fillMaxWidth()) {
            SectionLabel("Danger zone")
            SecondaryButton("Factory reset glasses...", { confirmReset = true }, Modifier.fillMaxWidth(), enabled = status.connected, danger = true)
            Text("Erases the glasses' saved settings and Bluetooth bonds. Requires confirmation.", style = Type.small)
        }
        ResultLine(result)
    }

    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { Text("Factory reset ${status.info?.id ?: "glasses"}?") },
        text = { Text("This erases display settings, Wi-Fi credentials and pairing on the glasses. You will need to pair again.") },
        confirmButton = { TextButton({ confirmReset = false; say("Factory reset") { graph.device.send(MsgType.SYSTEM, buildJsonObject { put("action", "factory_reset"); put("confirm", status.info?.id ?: "") }) } }) { Text("Erase", color = Edith.Red) } },
        dismissButton = { TextButton({ confirmReset = false }) { Text("Cancel") } },
    )
}

@Composable
private fun WifiAudioCard(graph: AppGraph, onResult: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by graph.settings.flow.collectAsState()
    var ssid by remember { mutableStateOf(s.wifiSsid) }
    var pass by remember { mutableStateOf("") }
    val ip = remember { phoneIp(context) }
    GlassCard(Modifier.fillMaxWidth()) {
        SectionLabel("Wi-Fi audio link")
        Text("The glasses stream microphone audio over your local Wi-Fi to this phone (BLE is too slow for audio). Credentials are sent over the encrypted Bluetooth link only.", style = Type.small)
        OutlinedTextField(ssid, { ssid = it }, Modifier.fillMaxWidth(), label = { Text("Wi-Fi name (2.4 GHz)") }, singleLine = true)
        OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text("Wi-Fi password") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
        Text("Phone address: ${ip ?: "not on Wi-Fi"}:${s.audioPort}", style = Type.mono)
        Spacer(Modifier.height(8.dp))
        PrimaryButton("Send to glasses", {
            if (ip == null) { onResult("Connect this phone to the same Wi-Fi first"); return@PrimaryButton }
            val token = AudioCodec.newToken()
            graph.secrets.put(SecretStore.AUDIO_TOKEN, token)
            if (pass.isNotEmpty()) graph.secrets.put(SecretStore.WIFI_PASSWORD, pass)
            graph.settings.update { it.copy(wifiSsid = ssid) }
            scope.launch {
                val r = graph.device.send(MsgType.WIFI_CONFIG, buildJsonObject {
                    put("ssid", ssid); put("pass", graph.secrets.get(SecretStore.WIFI_PASSWORD) ?: ""); put("host", ip); put("port", s.audioPort); put("token", token)
                })
                onResult("Wi-Fi config: ${graph.device.describe(r)}")
            }
        }, Modifier.fillMaxWidth(), enabled = ssid.isNotBlank())
        if (com.infinitywebapps.edith.BuildConfig.DEBUG) {
            var show by remember { mutableStateOf(false) }
            TextButton({ show = !show }) { Text(if (show) "Hide audio token" else "Show audio token (debug build only)", style = Type.small) }
            if (show) Text(graph.secrets.get(SecretStore.AUDIO_TOKEN) ?: "No token yet - tap Send to glasses first", style = Type.mono)
        }
    }
}
