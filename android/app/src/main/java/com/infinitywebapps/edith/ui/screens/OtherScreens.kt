package com.infinitywebapps.edith.ui.screens

import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.infinitywebapps.edith.AppGraph
import com.infinitywebapps.edith.business.SourceState
import com.infinitywebapps.edith.command.TimeParser
import com.infinitywebapps.edith.data.AiProviderType
import com.infinitywebapps.edith.data.Recurrence
import com.infinitywebapps.edith.data.ReminderEntity
import com.infinitywebapps.edith.data.ReminderKind
import com.infinitywebapps.edith.data.SecretStore
import com.infinitywebapps.edith.ui.components.ChipKind
import com.infinitywebapps.edith.ui.components.GlassCard
import com.infinitywebapps.edith.ui.components.Grow
import com.infinitywebapps.edith.ui.components.IconAction
import com.infinitywebapps.edith.ui.components.PrimaryButton
import com.infinitywebapps.edith.ui.components.ScreenHeader
import com.infinitywebapps.edith.ui.components.SecondaryButton
import com.infinitywebapps.edith.ui.components.SectionLabel
import com.infinitywebapps.edith.ui.components.Segmented
import com.infinitywebapps.edith.ui.components.SettingSwitch
import com.infinitywebapps.edith.ui.components.StatusChip
import com.infinitywebapps.edith.ui.theme.Edith
import com.infinitywebapps.edith.ui.theme.Type
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
private fun BackHeader(nav: NavHostController, kicker: String, title: String, accent: String? = null) =
    ScreenHeader(kicker, title, accent) { IconAction(Icons.AutoMirrored.Outlined.ArrowBack, "Back", { nav.popBackStack() }, size = 46.dp) }

@Composable
fun SettingsScreen(graph: AppGraph, nav: NavHostController) {
    val scope = rememberCoroutineScope()
    val s by graph.settings.flow.collectAsState()
    var confirmDelete by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    ScreenColumn {
        BackHeader(nav, "EDITH OS", "Settings")

        GlassCard(Modifier.fillMaxWidth()) {
            SectionLabel("AI provider (optional)")
            Text("Used only for questions that are not built-in commands. Hardware and routine commands never use AI. Off by default; nothing is sent anywhere until you configure it.", style = Type.small)
            Spacer(Modifier.height(8.dp))
            val types = AiProviderType.entries
            Segmented(listOf("Off", "Claude", "Local / OpenAI-compatible"), types.indexOf(s.aiProvider), { i -> graph.settings.update { it.copy(aiProvider = types[i]) } })
            if (s.aiProvider != AiProviderType.NONE) {
                var model by remember(s.aiProvider) { mutableStateOf(s.aiModel.ifBlank { if (s.aiProvider == AiProviderType.CLAUDE) "claude-opus-5-5" else "" }) }
                var url by remember { mutableStateOf(s.aiBaseUrl) }
                var key by remember { mutableStateOf("") }
                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
                if (s.aiProvider == AiProviderType.OPENAI_COMPATIBLE) OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Base URL, e.g. http://192.168.1.10:11434/v1") }, singleLine = true)
                OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text(if (graph.secrets.has(SecretStore.AI_API_KEY)) "API key (saved - enter to replace)" else "API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Save", {
                        graph.settings.update { it.copy(aiModel = model.trim(), aiBaseUrl = url.trim()) }
                        if (key.isNotBlank()) graph.secrets.put(SecretStore.AI_API_KEY, key.trim())
                        key = ""; msg = "AI settings saved (key stored encrypted with Android Keystore)"
                    }, Modifier.weight(1f))
                    SecondaryButton("Remove key", { graph.secrets.put(SecretStore.AI_API_KEY, null); msg = "API key removed" }, Modifier.weight(1f))
                }
                if (s.aiProvider == AiProviderType.CLAUDE) Text("Claude usage is billed to your Anthropic account per request.", style = Type.small)
            }
        }

        GlassCard(Modifier.fillMaxWidth()) {
            SectionLabel("Business integrations")
            Text("Infinity Lead OS, Client CRM and ORBIT AI connect through a documented JSON endpoint (docs/integrations.md). Until configured they show as disconnected.", style = Type.small)
            IntegrationEditor(graph, "lead_os", "Infinity Lead OS", s.leadOsUrl) { u -> graph.settings.update { it.copy(leadOsUrl = u) } }
            IntegrationEditor(graph, "crm", "Client CRM", s.crmUrl) { u -> graph.settings.update { it.copy(crmUrl = u) } }
            IntegrationEditor(graph, "orbit", "ORBIT AI", s.orbitUrl) { u -> graph.settings.update { it.copy(orbitUrl = u) } }
            val calPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) scope.launch { graph.business.refresh() } }
            SettingSwitch("Google Calendar (on this phone)", "Reads upcoming events from the calendar app; needs calendar permission", s.calendarEnabled, { v ->
                graph.settings.update { it.copy(calendarEnabled = v) }
                if (v) calPerm.launch(Manifest.permission.READ_CALENDAR)
            })
            Text("Gmail: not available in V1 (requires Google OAuth). Gmail previews still arrive through notification sync.", style = Type.small)
        }

        GlassCard(Modifier.fillMaxWidth()) {
            SectionLabel("Privacy")
            Text("All data is stored on this phone. Microphone audio is processed in memory and never recorded. Notification history is kept ${s.notificationRetentionDays} days; masked content is never stored.", style = Type.small)
            Spacer(Modifier.height(8.dp))
            Segmented(listOf("1 day", "2 days", "7 days"), listOf(1, 2, 7).indexOf(s.notificationRetentionDays).coerceAtLeast(0), { i -> graph.settings.update { it.copy(notificationRetentionDays = listOf(1, 2, 7)[i]) } })
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Delete all EDITH data...", { confirmDelete = true }, Modifier.fillMaxWidth(), danger = true)
        }
        ResultLine(msg)
        Text("EDITH OS 1.0.0 - Infinity Web & Apps", style = Type.small)
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete all data?") },
        text = { Text("Scripts, reminders, notification history, command history, API keys, Wi-Fi credentials, settings and the speech model will be deleted from this phone.") },
        confirmButton = { TextButton({ confirmDelete = false; scope.launch { graph.deleteAllData(); msg = "All local data deleted" } }) { Text("Delete", color = Edith.Red) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun IntegrationEditor(graph: AppGraph, id: String, name: String, url: String, save: (String) -> Unit) {
    var u by remember(url) { mutableStateOf(url) }
    var k by remember { mutableStateOf("") }
    val snap by graph.business.snapshot.collectAsState()
    val st = snap.sources.firstOrNull { it.id == id }
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = Type.bodyStrong); Grow()
            StatusChip(when (st?.state) { SourceState.CONNECTED -> ChipKind.LIVE; SourceState.ERROR -> ChipKind.ERROR; else -> ChipKind.DISCONNECTED },
                when (st?.state) { SourceState.CONNECTED -> "Connected"; SourceState.ERROR -> "Error"; else -> "Not connected" })
        }
        st?.detail?.takeIf { it.isNotBlank() }?.let { Text(it, style = Type.small) }
        OutlinedTextField(u, { u = it }, Modifier.fillMaxWidth(), label = { Text("Base URL") }, singleLine = true)
        OutlinedTextField(k, { k = it }, Modifier.fillMaxWidth(), label = { Text(if (graph.secrets.has(SecretStore.integrationKey(id))) "API key (saved)" else "API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
        TextButton({
            save(u.trim()); if (k.isNotBlank()) graph.secrets.put(SecretStore.integrationKey(id), k.trim()); k = ""
            scope.launch { graph.business.refresh() }
        }) { Text("Save & test", style = Type.body.copy(color = Edith.CyanSoft)) }
    }
}

@Composable
fun RemindersScreen(graph: AppGraph, nav: NavHostController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by graph.db.reminders().all().collectAsState(initial = emptyList())
    var title by remember { mutableStateOf("") }
    var whenText by remember { mutableStateOf("") }
    var client by remember { mutableStateOf("") }
    var rec by remember { mutableIntStateOf(0) }
    var pri by remember { mutableIntStateOf(1) }
    var kind by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf<String?>(null) }
    val fmt = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm")
    val now = System.currentTimeMillis()
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) }

    ScreenColumn {
        BackHeader(nav, "Reminders", "Tasks &", "follow-ups")
        if (!graph.reminders.exactAllowed) GlassCard(Modifier.fillMaxWidth()) {
            Text("Exact alarms are off", style = Type.bodyStrong)
            Text("Reminders may fire up to a minute late. On MIUI/POCO also allow Autostart and set battery saver to \"No restrictions\" for EDITH.", style = Type.small)
            if (Build.VERSION.SDK_INT >= 31) SecondaryButton("Allow exact alarms", { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))) })
        }
        GlassCard(Modifier.fillMaxWidth()) {
            SectionLabel("New reminder")
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("What") }, singleLine = true)
            OutlinedTextField(whenText, { whenText = it }, Modifier.fillMaxWidth(), label = { Text("When - e.g. 6 pm, tomorrow 9:30 am, in 20 minutes") }, singleLine = true)
            val parsed = TimeParser.parse(whenText, LocalDateTime.now())
            Text(parsed?.let { "Scheduled for " + it.at.format(fmt) } ?: if (whenText.isBlank()) "" else "Time not understood", style = Type.small.copy(color = if (parsed != null) Edith.CyanSoft else Edith.Amber))
            OutlinedTextField(client, { client = it }, Modifier.fillMaxWidth(), label = { Text("Client (optional)") }, singleLine = true)
            Segmented(listOf("General", "Meeting", "Follow-up"), kind, { kind = it }); Spacer(Modifier.height(6.dp))
            Segmented(listOf("Once", "Daily", "Weekdays", "Weekly", "Monthly"), rec, { rec = it }); Spacer(Modifier.height(6.dp))
            Segmented(listOf("Low", "Normal", "High"), pri, { pri = it }); Spacer(Modifier.height(8.dp))
            PrimaryButton("Add reminder", {
                val p = parsed ?: return@PrimaryButton
                scope.launch {
                    graph.reminders.create(ReminderEntity(title = title.trim(), triggerAt = p.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                        recurrence = Recurrence.entries[rec], priority = pri, kind = ReminderKind.entries[kind], client = client.trim()))
                    msg = "Reminder added"; title = ""; whenText = ""; client = ""
                }
            }, Modifier.fillMaxWidth(), enabled = title.isNotBlank() && parsed != null)
            ResultLine(msg)
        }
        if (all.isEmpty()) Text("No reminders yet. You can also say \"EDITH, remind me at six PM to call the client\".", style = Type.small)
        all.forEach { r ->
            GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.title, style = Type.bodyStrong.copy(color = if (r.done) Edith.Muted else Edith.Text))
                        val overdue = !r.done && r.triggerAt < now
                        Text(listOfNotNull(Instant.ofEpochMilli(r.snoozedUntil ?: r.triggerAt).atZone(ZoneId.systemDefault()).format(fmt),
                            r.recurrence.takeIf { it != Recurrence.NONE }?.name?.lowercase(), r.client.ifBlank { null },
                            if (overdue) "OVERDUE" else null, if (r.done) "done" else null, if (r.createdByVoice) "by voice" else null).joinToString(" - "),
                            style = Type.small.copy(color = if (overdue) Edith.Red else Edith.Muted))
                    }
                    if (!r.done) {
                        IconAction(Icons.Outlined.Snooze, "Snooze 10 minutes", { scope.launch { graph.reminders.snooze(r) } }, size = 44.dp)
                        Spacer(Modifier.padding(2.dp))
                        IconAction(Icons.Outlined.Check, "Mark done", { scope.launch { graph.reminders.complete(r) } }, size = 44.dp)
                    }
                    Spacer(Modifier.padding(2.dp))
                    IconAction(Icons.Outlined.Delete, "Delete reminder", { scope.launch { graph.reminders.delete(r) } }, size = 44.dp)
                }
            }
        }
    }
}

@Composable
fun BusinessScreen(graph: AppGraph, nav: NavHostController) {
    val scope = rememberCoroutineScope()
    val snap by graph.business.snapshot.collectAsState()
    LaunchedEffect(Unit) { graph.business.refresh() }
    val fmt = DateTimeFormatter.ofPattern("EEE HH:mm")
    fun t(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(fmt) } ?: ""
    ScreenColumn {
        BackHeader(nav, "Infinity Web & Apps", "Business")
        if (snap.simulated) StatusChip(ChipKind.SIMULATED, "Sample data - no real source connected")
        GlassCard(Modifier.fillMaxWidth()) {
            SectionLabel("Sources")
            snap.sources.forEach { src ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(src.name, style = Type.body); if (src.detail.isNotBlank()) Text(src.detail, style = Type.small) }
                    StatusChip(when (src.state) { SourceState.CONNECTED -> ChipKind.LIVE; SourceState.SIMULATED -> ChipKind.SIMULATED; SourceState.ERROR -> ChipKind.ERROR; else -> ChipKind.DISCONNECTED },
                        src.state.name.lowercase().replace('_', ' '))
                }
            }
            TextButton({ scope.launch { graph.business.refresh() } }) { Text("Refresh", style = Type.body.copy(color = Edith.CyanSoft)) }
        }
        Section("Upcoming meetings", snap.data.meetings.map { "${t(it.startAt)}  ${it.title}${if (it.isMeet) " (Meet)" else ""}" })
        Section("Client follow-ups", snap.data.followUps.map { "${if (it.done) "[x]" else if (it.urgent) "[!]" else "[ ]"} ${it.action} - ${it.client} ${t(it.dueAt)}" })
        Section("New enquiries", snap.data.enquiries.map { "${it.name}: ${it.summary}" })
        Section("Proposals", snap.data.proposals.map { "${it.client}: ${it.title} - ${it.status}" })
        Section("Outstanding client tasks", snap.data.tasks.map { "${it.client}: ${it.title} ${t(it.dueAt)}" })
        Section("Daily priorities", snap.data.priorities)
    }
}

@Composable
private fun Section(title: String, items: List<String>) {
    GlassCard(Modifier.fillMaxWidth()) {
        SectionLabel(title)
        if (items.isEmpty()) Text("Nothing from connected sources.", style = Type.small)
        items.forEach { Text(it, style = Type.body, modifier = Modifier.padding(vertical = 3.dp)) }
    }
}
