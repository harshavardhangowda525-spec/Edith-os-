package com.infinitywebapps.edith.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Subject
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.infinitywebapps.edith.AppGraph
import com.infinitywebapps.edith.business.SourceState
import com.infinitywebapps.edith.device.LinkPhase
import com.infinitywebapps.edith.protocol.MsgType
import com.infinitywebapps.edith.ui.components.ChipKind
import com.infinitywebapps.edith.ui.components.GlassCard
import com.infinitywebapps.edith.ui.components.Grow
import com.infinitywebapps.edith.ui.components.IconAction
import com.infinitywebapps.edith.ui.components.MetricTile
import com.infinitywebapps.edith.ui.components.OledBezel
import com.infinitywebapps.edith.ui.components.ScreenHeader
import com.infinitywebapps.edith.ui.components.StatusChip
import com.infinitywebapps.edith.ui.theme.Edith
import com.infinitywebapps.edith.ui.theme.Type
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
    )
}

@Composable
fun LinkChip(graph: AppGraph) {
    val s by graph.device.status.collectAsState()
    when {
        s.simulated -> StatusChip(ChipKind.SIMULATED, if (s.connected) "Simulated" else "Sim offline")
        s.connected -> StatusChip(ChipKind.LIVE, "Live")
        s.phase == LinkPhase.ERROR || s.phase == LinkPhase.INCOMPATIBLE -> StatusChip(ChipKind.ERROR, "Error")
        s.phase == LinkPhase.CONNECTING || s.phase == LinkPhase.HANDSHAKE -> StatusChip(ChipKind.NEUTRAL, "Connecting")
        else -> StatusChip(ChipKind.DISCONNECTED, "Disconnected")
    }
}

@Composable
fun ResultLine(text: String?) {
    if (text != null) Text(text, style = Type.small)
}

@Composable
fun HomeScreen(graph: AppGraph, nav: NavHostController) {
    val scope = rememberCoroutineScope()
    val status by graph.device.status.collectAsState()
    val fb by graph.device.preview.collectAsState()
    val snap by graph.business.snapshot.collectAsState()
    val reminders by graph.db.reminders().all().collectAsState(initial = emptyList())
    val notifs by graph.db.notifications().recent().collectAsState(initial = emptyList())
    val settings by graph.settings.flow.collectAsState()
    val mic by graph.device.mic.collectAsState()
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { graph.business.refresh() }

    val now = System.currentTimeMillis()
    val hour = LocalTime.now().hour
    val greeting = when (hour) { in 5..11 -> "morning."; in 12..16 -> "afternoon."; else -> "evening." }
    val hhmm = DateTimeFormatter.ofPattern("HH:mm")
    val next = snap.nextMeeting
    val alerts24 = notifs.count { now - it.postedAt < 86_400_000 && (it.outcome == "SENT" || it.outcome == "HELD") }
    val overdue = reminders.count { !it.done && it.triggerAt < now }

    ScreenColumn {
        ScreenHeader("EDITH OS", "Good", greeting) { IconAction(Icons.Outlined.Settings, "Settings", { nav.navigate("settings") }, size = 46.dp) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            LinkChip(graph)
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    status.simulated -> "Virtual device" + if (snap.simulated) " - sample data" else ""
                    status.info != null -> status.info!!.id
                    else -> "Pair your glasses in Device"
                }, style = Type.small,
            )
        }

        GlassCard(Modifier.fillMaxWidth()) {
            OledBezel(fb, Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(status.info?.id ?: if (status.simulated) "EDITH-SIM1" else "No device", style = Type.bodyStrong)
                Grow()
                Text(
                    listOfNotNull(status.info?.fw?.let { "fw $it" }, status.lastLatencyMs?.let { "$it ms" },
                        mic?.let { if (it.muted) "mic muted" else if (it.streaming) "mic live" else "mic idle" }).joinToString(" - ").ifEmpty { status.phase.name.lowercase() },
                    style = Type.mono,
                )
            }
            Text("Preview is rendered by the same code as the glasses firmware" + if (status.simulated) " (virtual device)." else ".", style = Type.small)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricTile(next?.let { Instant.ofEpochMilli(it.startAt).atZone(ZoneId.systemDefault()).format(hhmm) } ?: "--:--", "Next meeting", Modifier.weight(1f))
            MetricTile(alerts24.toString(), "Alerts (24h)", Modifier.weight(1f), Edith.Text)
            MetricTile(overdue.toString(), "Overdue", Modifier.weight(1f), if (overdue > 0) Edith.Red else Edith.Text)
        }

        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            QuickAction(Icons.Outlined.Dashboard, "Show dashboard") { scope.launch { result = graph.device.describe(graph.device.send(MsgType.DASHBOARD, graph.commands.dashboardPayload())).let { "Dashboard: $it" } } }
            QuickAction(Icons.Outlined.Subject, "Teleprompter") { nav.navigate("prompter") }
            QuickAction(Icons.Outlined.Mic, "Voice") { nav.navigate("voice") }
            QuickAction(Icons.Outlined.Alarm, "Reminders") { nav.navigate("reminders") }
            QuickAction(Icons.Outlined.PowerSettingsNew, "Display off") { scope.launch { result = "Display off: " + graph.device.describe(graph.device.send(MsgType.SYSTEM, buildJsonObject { put("action", "display_off") })) } }
        }
        ResultLine(result)

        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Today", style = Type.section); Grow()
                TextButton({ nav.navigate("business") }) { Text("Business", style = Type.body.copy(color = Edith.CyanSoft)) }
            }
            val todays = reminders.filter { !it.done }.sortedBy { it.triggerAt }.take(3)
            if (next != null) AgendaRow(Instant.ofEpochMilli(next.startAt).atZone(ZoneId.systemDefault()).format(hhmm), next.title, if (snap.simulated) "Sample event" else if (next.isMeet) "Google Meet" else next.location, Edith.CyanSoft)
            todays.forEach { r ->
                val t = Instant.ofEpochMilli(r.triggerAt).atZone(ZoneId.systemDefault()).format(hhmm)
                AgendaRow(t, r.title, if (r.triggerAt < now) "Overdue" else if (r.createdByVoice) "Reminder - created by voice" else "Reminder", if (r.triggerAt < now) Edith.Red else Edith.Champagne)
            }
            if (next == null && todays.isEmpty()) Text("Nothing scheduled.", style = Type.small)
            val crm = snap.sources.filter { it.id in setOf("lead_os", "crm", "orbit") }
            val crmConnected = crm.any { it.state == SourceState.CONNECTED }
            Spacer(Modifier.height(8.dp))
            GlassCard(Modifier.fillMaxWidth(), radius = 12.dp, padding = 10.dp, dashed = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            crmConnected -> "Client follow-ups: ${snap.openFollowUps.size} open"
                            snap.simulated -> "Client follow-ups: ${snap.openFollowUps.size} (sample)"
                            else -> "Client follow-ups - Lead OS not connected"
                        }, style = Type.small, modifier = Modifier.weight(1f),
                    )
                    TextButton({ nav.navigate("settings") }) { Text(if (crmConnected) "Manage" else "Connect", style = Type.body.copy(color = Edith.CyanSoft)) }
                }
            }
        }
        if (!settings.notificationsEnabled) Text("Notification sync is off (Alerts > Rules).", style = Type.small)
    }
}

@Composable
private fun QuickAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconAction(icon, label, onClick, size = 52.dp)
        Spacer(Modifier.height(4.dp))
        Text(label.substringBefore(' '), style = Type.small)
    }
}

@Composable
fun AgendaRow(time: String, title: String, sub: String, accent: androidx.compose.ui.graphics.Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(time, style = Type.mono.copy(color = accent), modifier = Modifier.width(52.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.body)
            Text(sub, style = Type.small)
        }
    }
}
