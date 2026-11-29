package com.infinitywebapps.edith.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.infinitywebapps.edith.AppGraph
import com.infinitywebapps.edith.data.ScriptCategory
import com.infinitywebapps.edith.data.ScriptEntity
import com.infinitywebapps.edith.oled.OledFont
import com.infinitywebapps.edith.oled.TpAction
import com.infinitywebapps.edith.teleprompter.TeleprompterController
import com.infinitywebapps.edith.ui.components.GlassCard
import com.infinitywebapps.edith.ui.components.Grow
import com.infinitywebapps.edith.ui.components.IconAction
import com.infinitywebapps.edith.ui.components.OledBezel
import com.infinitywebapps.edith.ui.components.PrimaryButton
import com.infinitywebapps.edith.ui.components.ScreenHeader
import com.infinitywebapps.edith.ui.components.SecondaryButton
import com.infinitywebapps.edith.ui.components.Segmented
import com.infinitywebapps.edith.ui.theme.Edith
import com.infinitywebapps.edith.ui.theme.Type
import kotlinx.coroutines.launch

@Composable
fun PrompterScreen(graph: AppGraph, nav: NavHostController) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf<String?>(null) }
    val all by (if (query.isBlank()) graph.db.scripts().all() else graph.db.scripts().search(query)).collectAsState(initial = emptyList())
    val folders by graph.db.scripts().folders().collectAsState(initial = emptyList())
    val session by graph.prompter.session.collectAsState()
    val result by graph.prompter.lastResult.collectAsState()
    val fb by graph.device.preview.collectAsState()
    val settings by graph.settings.flow.collectAsState()
    val scripts = all.filter { folder == null || it.folder == folder }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            val text = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            if (text != null) nav.navigate("editor/0?text=" + Uri.encode(text.take(60_000)))
        }
    }

    ScreenColumn {
        ScreenHeader("Teleprompter", "Studio") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconAction(Icons.Outlined.FileOpen, "Import text file", { importer.launch("text/plain") }, size = 46.dp)
                IconAction(Icons.Outlined.Add, "New script", { nav.navigate("editor/0") }, size = 46.dp, highlighted = true)
            }
        }

        session?.let { s ->
            GlassCard(Modifier.fillMaxWidth()) {
                Text("ACTIVE SCRIPT", style = Type.kicker.copy(color = Edith.Muted))
                Text(s.title, style = Type.bodyStrong)
                Text("${s.lines.size} OLED lines - ${s.font.name.lowercase()} font - ${s.wpm} wpm (${s.intervalMs} ms/line)", style = Type.small)
                Spacer(Modifier.height(10.dp))
                OledBezel(fb, Modifier.fillMaxWidth(), label = "Teleprompter preview")
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(progress = { if (s.lines.isEmpty()) 0f else (s.line + 1f) / s.lines.size }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)), color = Edith.CyanSoft, trackColor = Color.White.copy(alpha = 0.08f))
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    IconAction(Icons.Outlined.Replay, "Restart", { scope.launch { graph.prompter.control(TpAction.RESTART) } })
                    IconAction(Icons.Outlined.KeyboardArrowUp, "Previous line", { scope.launch { graph.prompter.control(TpAction.PREV) } })
                    IconAction(if (s.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (s.playing) "Pause scrolling" else "Start scrolling",
                        { scope.launch { graph.prompter.control(if (s.playing) TpAction.PAUSE else TpAction.PLAY) } }, highlighted = true, size = 64.dp)
                    IconAction(Icons.Outlined.KeyboardArrowDown, "Next line", { scope.launch { graph.prompter.control(TpAction.NEXT) } })
                    IconAction(Icons.AutoMirrored.Outlined.Send, "Resend to glasses", {
                        scope.launch { graph.db.scripts().get(s.scriptId)?.let { graph.prompter.load(it, s.font, s.wpm) } }
                    })
                }
                Spacer(Modifier.height(12.dp))
                Row { Text("Scroll speed", style = Type.body); Grow(); Text("${s.wpm} wpm", style = Type.mono.copy(color = Edith.CyanSoft)) }
                var wpm by remember(s.scriptId) { mutableIntStateOf(s.wpm) }
                Slider(wpm.toFloat(), { wpm = it.toInt() }, valueRange = 60f..260f, steps = 9, onValueChangeFinished = { scope.launch { graph.prompter.setWpm(wpm) } },
                    colors = SliderDefaults.colors(thumbColor = Edith.CyanSoft, activeTrackColor = Edith.CyanSoft))
                Text("Font size", style = Type.body)
                Spacer(Modifier.height(6.dp))
                val fonts = listOf(OledFont.SMALL, OledFont.BOLD, OledFont.LARGE)
                Segmented(listOf("Small (20/line)", "Medium (17)", "Large (10)"), fonts.indexOf(s.font).coerceAtLeast(0), { i ->
                    scope.launch {
                        graph.settings.update { it.copy(prompterFont = listOf("small", "medium", "large")[i]) }
                        graph.db.scripts().get(s.scriptId)?.let { graph.prompter.load(it, fonts[i], s.wpm) }
                    }
                })
                Spacer(Modifier.height(8.dp))
                Text("Voice: \"EDITH, pause\", \"continue\", \"slow down\", \"next line\".", style = Type.small)
                ResultLine(result?.let { "Last action: $it" })
            }
        }

        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search scripts", style = Type.small) }, singleLine = true, label = null)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FolderChip("All - ${all.size}", folder == null) { folder = null }
            folders.forEach { f -> FolderChip(f, folder == f) { folder = f } }
        }

        if (scripts.isEmpty()) Text(if (query.isBlank()) "No scripts yet. Tap + to write one, paste text, or import a .txt file." else "No scripts match \"$query\".", style = Type.small)
        scripts.forEach { sc ->
            GlassCard(Modifier.fillMaxWidth().clickable { nav.navigate("editor/${sc.id}") }, padding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(sc.title, style = Type.bodyStrong)
                        val lines = graph.prompter.prepare(sc, TeleprompterController.fontOf(settings.prompterFont)).lines.size
                        Text("${sc.category.label}${if (sc.folder.isNotBlank()) " - ${sc.folder}" else ""} - ${sc.body.split(Regex("\\s+")).count { it.isNotBlank() }} words - $lines lines", style = Type.small)
                    }
                    TextButton({ scope.launch { graph.prompter.load(sc, TeleprompterController.fontOf(settings.prompterFont), sc.wpm) } }) {
                        Text(if (session?.scriptId == sc.id) "Reload" else "Load", style = Type.body.copy(color = Edith.CyanSoft))
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderChip(text: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected, onClick, label = { Text(text, style = Type.small.copy(color = if (selected) Edith.CyanSoft else Edith.Muted)) },
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Edith.Cyan.copy(alpha = 0.12f), containerColor = Color.White.copy(alpha = 0.03f)))
}

@Composable
fun ScriptEditorScreen(graph: AppGraph, nav: NavHostController, id: Long, initialText: String?) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf<ScriptEntity?>(null) }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf(initialText ?: "") }
    var folder by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(ScriptCategory.OTHER) }
    var menu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(id) {
        if (id > 0) graph.db.scripts().get(id)?.let { loaded = it; title = it.title; body = it.body; folder = it.folder; category = it.category }
    }
    val words = body.split(Regex("\\s+")).count { it.isNotBlank() }
    val lines = com.infinitywebapps.edith.oled.TextLayout.wrapTeleprompter(body, OledFont.SMALL).size

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ScreenHeader("Script", if (id > 0) "Edit" else "New")
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(folder, { folder = it }, Modifier.weight(1f), label = { Text("Folder") }, singleLine = true)
                Box {
                    SecondaryButton(category.label, { menu = true })
                    DropdownMenu(menu, { menu = false }) {
                        ScriptCategory.entries.forEach { c -> DropdownMenuItem({ Text(c.label) }, { category = c; menu = false }) }
                    }
                }
            }
            OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth().heightIn(min = 280.dp), label = { Text("Script text (paste or type)") })
            Text("$words words - $lines OLED lines at small size. Long scripts are streamed to the glasses in chunks; nothing is cut off.", style = Type.small)
            ResultLine(error)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("Save", {
                    if (title.isBlank() || body.isBlank()) { error = "Title and text are required"; return@PrimaryButton }
                    scope.launch {
                        val e = (loaded ?: ScriptEntity(title = title, body = body)).copy(title = title.trim(), body = body, folder = folder.trim(), category = category, updatedAt = System.currentTimeMillis())
                        if (e.id == 0L) graph.db.scripts().insert(e) else graph.db.scripts().update(e)
                        nav.popBackStack()
                    }
                }, Modifier.weight(1f))
                SecondaryButton("Cancel", { nav.popBackStack() }, Modifier.weight(1f))
                loaded?.let { l -> IconAction(Icons.Outlined.Delete, "Delete script", { scope.launch { graph.db.scripts().delete(l); nav.popBackStack() } }) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
