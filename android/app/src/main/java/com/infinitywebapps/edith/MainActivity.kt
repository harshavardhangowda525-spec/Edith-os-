package com.infinitywebapps.edith

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Subject
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.infinitywebapps.edith.ui.components.EdithBackground
import com.infinitywebapps.edith.ui.screens.AlertsScreen
import com.infinitywebapps.edith.ui.screens.BusinessScreen
import com.infinitywebapps.edith.ui.screens.DeviceScreen
import com.infinitywebapps.edith.ui.screens.HomeScreen
import com.infinitywebapps.edith.ui.screens.PrompterScreen
import com.infinitywebapps.edith.ui.screens.RemindersScreen
import com.infinitywebapps.edith.ui.screens.ScriptEditorScreen
import com.infinitywebapps.edith.ui.screens.SettingsScreen
import com.infinitywebapps.edith.ui.screens.VoiceScreen
import com.infinitywebapps.edith.ui.theme.Edith
import com.infinitywebapps.edith.ui.theme.EdithTheme

enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    HOME("home", "Home", Icons.Outlined.Home), PROMPTER("prompter", "Teleprompter", Icons.Outlined.Subject),
    VOICE("voice", "Voice", Icons.Outlined.Mic), ALERTS("alerts", "Alerts", Icons.Outlined.Notifications),
    DEVICE("device", "Device", Icons.Outlined.Visibility),
}

class MainActivity : ComponentActivity() {
    /** Text shared into EDITH from another app ("Share > EDITH") becomes a new teleprompter script draft. */
    val sharedText = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShare(intent)
        val graph = (application as EdithApp).graph
        setContent {
            EdithTheme {
                val nav = rememberNavController()
                val shared by sharedText
                if (shared != null) { sharedText.value = null; nav.navigate("editor/0?text=" + android.net.Uri.encode(shared)) }
                EdithBackground {
                    Box(Modifier.fillMaxSize().statusBarsPadding()) {
                        NavHost(nav, startDestination = Tab.HOME.route, modifier = Modifier.fillMaxSize()) {
                            composable("home") { HomeScreen(graph, nav) }
                            composable("prompter") { PrompterScreen(graph, nav) }
                            composable("voice") { VoiceScreen(graph) }
                            composable("alerts") { AlertsScreen(graph) }
                            composable("device") { DeviceScreen(graph) }
                            composable("settings") { SettingsScreen(graph, nav) }
                            composable("reminders") { RemindersScreen(graph, nav) }
                            composable("business") { BusinessScreen(graph, nav) }
                            composable("editor/{id}?text={text}") { e ->
                                ScriptEditorScreen(graph, nav, e.arguments?.getString("id")?.toLongOrNull() ?: 0L, e.arguments?.getString("text"))
                            }
                        }
                        PillNav(nav, Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND && i.type == "text/plain") sharedText.value = i.getStringExtra(Intent.EXTRA_TEXT)
    }
}

@Composable
private fun PillNav(nav: NavHostController, modifier: Modifier) {
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    if (route?.startsWith("editor") == true) return
    val shape = RoundedCornerShape(32.dp)
    Row(
        modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth().height(64.dp)
            .clip(shape).background(Color(0xE6101419)).border(1.dp, Color.White.copy(alpha = 0.08f), shape),
        horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { t ->
            val on = route == t.route
            Box(
                Modifier.width(if (on) 64.dp else 52.dp).height(48.dp).clip(RoundedCornerShape(24.dp))
                    .background(if (on) Edith.CyanSoft else Color.Transparent)
                    .clickable { if (!on) nav.navigate(t.route) { popUpTo("home"); launchSingleTop = true } }
                    .semantics { contentDescription = t.label; role = Role.Tab; selected = on },
                contentAlignment = Alignment.Center,
            ) { Icon(t.icon, null, tint = if (on) Edith.OnCyan else Edith.Muted, modifier = Modifier.size(22.dp)) }
        }
    }
}
