package com.infinitywebapps.edith.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class DeviceMode { SIMULATION, HARDWARE }
enum class TeleprompterNotifPolicy { URGENT_ONLY, HOLD_ALL, SHOW_ALL }
enum class AiProviderType { NONE, CLAUDE, OPENAI_COMPATIBLE }

@Serializable
data class Settings(
    val mode: DeviceMode = DeviceMode.SIMULATION,
    val bondedAddress: String = "",
    val bondedName: String = "",
    val autoReconnect: Boolean = true,
    // display / optics
    val brightness: Int = 180,
    val contrast: Int = 1,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val rotation: Int = 0,
    val notifDurMs: Long = 5000,
    val screenTimeoutS: Int = 30,
    val prompterFont: String = "small",
    // notifications
    val notificationsEnabled: Boolean = true,
    val maskSensitive: Boolean = true,
    val quietHoursEnabled: Boolean = false,
    val quietStartMin: Int = 22 * 60,
    val quietEndMin: Int = 7 * 60,
    val groupByApp: Boolean = true,
    val suppressDuplicates: Boolean = true,
    val duringTeleprompter: TeleprompterNotifPolicy = TeleprompterNotifPolicy.URGENT_ONLY,
    val notificationRetentionDays: Int = 2,
    // voice
    val wakeWordEnabled: Boolean = false,
    val pushToTalk: Boolean = true,
    val devPhoneMic: Boolean = false,
    val voskModelPath: String = "",
    // AI (API key lives in SecretStore)
    val aiProvider: AiProviderType = AiProviderType.NONE,
    val aiModel: String = "claude-opus-5-5",
    val aiBaseUrl: String = "",
    // Wi-Fi audio link (password + token in SecretStore)
    val wifiSsid: String = "",
    val audioPort: Int = 8787,
    // integrations: base URLs (keys in SecretStore)
    val leadOsUrl: String = "",
    val crmUrl: String = "",
    val orbitUrl: String = "",
    val calendarEnabled: Boolean = false,
    // simulation
    val sampleData: Boolean = true,
    val simulateLinkFailures: Boolean = false,
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("edith_settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<Settings> = _flow
    val value get() = _flow.value

    private fun load(): Settings = prefs.getString("settings", null)?.let {
        runCatching { json.decodeFromString(Settings.serializer(), it) }.getOrNull()
    } ?: Settings()

    @Synchronized fun update(block: (Settings) -> Settings) {
        val next = block(_flow.value)
        prefs.edit().putString("settings", json.encodeToString(Settings.serializer(), next)).apply()
        _flow.value = next
    }

    fun reset() { prefs.edit().clear().apply(); _flow.value = Settings() }
}
