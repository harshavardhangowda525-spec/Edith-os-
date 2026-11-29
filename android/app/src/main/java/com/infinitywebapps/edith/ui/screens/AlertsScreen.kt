package com.infinitywebapps.edith.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.infinitywebapps.edith.AppGraph
import com.infinitywebapps.edith.data.TeleprompterNotifPolicy
import com.infinitywebapps.edith.notify.IncomingNotification
import com.infinitywebapps.edith.notify.NotificationFilter
import com.infinitywebapps.edith.notify.NotificationRouter
import com.infinitywebapps.edith.ui.components.GlassCard
import com.infinitywebapps.edith.ui.components.PrimaryButton
import com.infinitywebapps.edith.ui.components.ScreenHeader
import com.infinitywebapps.edith.ui.components.SecondaryButton
import com.infinitywebapps.edith.ui.components.SectionLabel
import com.infinitywebapps.edith.ui.components.Segmented
import com.infinitywebapps.edith.ui.components.SettingSwitch
import com.infinitywebapps.edith.ui.theme.Edith
import com.infinitywebapps.edith.ui.theme.Type
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AlertsScreen(graph: AppGraph) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var access by remember { mutableStateOf(NotificationRouter.accessGranted(context)) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { access = NotificationRouter.accessGranted(context) } }
    val feed by graph.db.notifications().recent().collectAsState(initial = emptyList())
    val rules by graph.db.appRules().all().collectAsState(initial = emptyList())
    val s by graph.settings.flow.collectAsState()
    val link by graph.device.status.collectAsState()
    val postPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    ScreenColumn {
        ScreenHeader("Notifications", "Alerts")
        if (!access) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text("Notification access is off", style = Type.bodyStrong)
                Text("EDITH can only show previews after you allow notification access in Android settings. It never reads full chats or inbox history.", style = Type.small)
                Spacer(Modifier.height(8.dp))
                PrimaryButton("Open notification access", { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
            }
        }
        if (Build.VERSION.SDK_INT >= 33) SecondaryButton("Allow EDITH phone notifications (reminders)", { postPerm.launch(Manifest.permission.POST_NOTIFICATIONS) })
        Segmented(listOf("Feed", "Rules", "Apps"), tab, { tab = it }, Modifier.fillMaxWidth())

        when (tab) {
            0 -> {
                if (link.simulated) SecondaryButton("Inject simulated WhatsApp notification", {
                    graph.notificationRouter.submit(IncomingNotification("sim-${System.nanoTime()}", "com.whatsapp", "WhatsApp", "Sample Contact", "Simulated message for testing", System.currentTimeMillis()), simulated = true)
                })
                if (feed.isEmpty()) Text("No notifications received yet.", style = Type.small)
                val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                    feed.take(40).forEach { n ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
                            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Edith.Cyan.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                                Text(NotificationFilter.chip(n.pkg, n.appLabel), style = Type.mono.copy(color = Edith.CyanSoft))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row { Text(n.appLabel + if (n.simulated) " (simulated)" else "", style = Type.bodyStrong, modifier = Modifier.weight(1f)); Text(fmt.format(Date(n.postedAt)), style = Type.small) }
                                Text(if (n.masked) "Content hidden (masked)" else listOf(n.title, n.text).filter { it.isNotBlank() }.joinToString(": "), style = Type.small, maxLines = 2)
                                Text(outcomeLabel(n.outcome), style = Type.mono.copy(color = if (n.outcome == "SENT") Edith.CyanSoft else Edith.Amber))
                            }
                        }
                    }
                }
            }
            1 -> GlassCard(Modifier.fillMaxWidth()) {
                SettingSwitch("Sync notifications to glasses", null, s.notificationsEnabled, { v -> graph.settings.update { it.copy(notificationsEnabled = v) } })
                SettingSwitch("Mask sensitive content", "Show the app name only on the glasses", s.maskSensitive, { v -> graph.settings.update { it.copy(maskSensitive = v) } })
                SettingSwitch("Quiet hours", "%02d:%02d - %02d:%02d, urgent only".format(s.quietStartMin / 60, s.quietStartMin % 60, s.quietEndMin / 60, s.quietEndMin % 60), s.quietHoursEnabled, { v -> graph.settings.update { it.copy(quietHoursEnabled = v) } })
                if (s.quietHoursEnabled) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Start ${s.quietStartMin / 60}:00", { graph.settings.update { it.copy(quietStartMin = (it.quietStartMin + 60) % 1440) } }, Modifier.weight(1f))
                    SecondaryButton("End ${s.quietEndMin / 60}:00", { graph.settings.update { it.copy(quietEndMin = (it.quietEndMin + 60) % 1440) } }, Modifier.weight(1f))
                }
                SettingSwitch("Group by app", "\"WHATSAPP - 3\" instead of three popups", s.groupByApp, { v -> graph.settings.update { it.copy(groupByApp = v) } })
                SettingSwitch("Suppress duplicates", "Same message within 60 s", s.suppressDuplicates, { v -> graph.settings.update { it.copy(suppressDuplicates = v) } })
                SectionLabel("During teleprompter")
                val pol = TeleprompterNotifPolicy.entries
                Segmented(listOf("Urgent only", "Hold all", "Show all"), pol.indexOf(s.duringTeleprompter), { i -> graph.settings.update { it.copy(duringTeleprompter = pol[i]) } })
                SectionLabel("Auto-dismiss on glasses")
                val durs = listOf(3000L, 5000L, 8000L, 12000L)
                Segmented(durs.map { "${it / 1000}s" }, durs.indexOf(s.notifDurMs).coerceAtLeast(0), { i ->
                    graph.settings.update { it.copy(notifDurMs = durs[i]) }
                    scope.launch { graph.device.pushConfig() }
                })
                Spacer(Modifier.height(8.dp))
                Text("Only previews Android shares with notification access are used. Full chat or inbox history is not available. Masked content is not stored.", style = Type.small)
            }
            else -> GlassCard(Modifier.fillMaxWidth()) {
                Text("Allowed apps", style = Type.bodyStrong)
                Text("Apps appear here after they post a notification. Only enabled apps reach the glasses.", style = Type.small)
                rules.forEach { r ->
                    SettingSwitch(r.label, "${listOf("Low", "Normal", "Urgent")[r.priority.coerceIn(0, 2)]} priority${if (r.mask) " - masked" else ""}", r.enabled, { v -> scope.launch { graph.db.appRules().upsert(r.copy(enabled = v)) } })
                    if (r.enabled) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                        Segmented(listOf("Low", "Normal", "Urgent"), r.priority, { p -> scope.launch { graph.db.appRules().upsert(r.copy(priority = p)) } }, Modifier.weight(1f))
                        SecondaryButton(if (r.mask) "Masked" else "Full text", { scope.launch { graph.db.appRules().upsert(r.copy(mask = !r.mask)) } })
                    }
                }
            }
        }
    }
}

private fun outcomeLabel(o: String) = when (o) {
    "SENT" -> "Sent to glasses"
    "HELD" -> "Held during teleprompter"
    "QUIET_HOURS" -> "Held - quiet hours"
    "BLOCKED" -> "App not allowed"
    "DUPLICATE" -> "Duplicate suppressed"
    "NOT_CONNECTED" -> "Glasses not connected"
    else -> o
}
