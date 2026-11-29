package com.infinitywebapps.edith.oled

/** Port of firmware/lib/edith_core/display_models.h. Strings are truncated to the same capacities. */
enum class Screen(val id: String) {
    BOOT("boot"), PAIRING("pairing"), STANDBY("standby"), DASHBOARD("dashboard"), LISTENING("listening"),
    PROCESSING("processing"), TELEPROMPTER("teleprompter"), NOTIFICATION("notification"), REMINDER("reminder"),
    MEETING("meeting"), FOLLOWUPS("followups"), AI("ai"), DIAGNOSTICS("diagnostics"), DISCONNECTED("disconnected"),
    SLEEP("sleep"), ERROR("error"), TEXT("text");

    companion object { fun of(id: String): Screen? = entries.firstOrNull { it.id == id } }
}

enum class OledFont(val advance: Int, val glyphW: Int, val glyphH: Int, val lineH: Int) {
    SMALL(6, 5, 7, 9), BOLD(7, 6, 7, 10), LARGE(12, 10, 14, 16), DOT(18, 14, 20, 22);

    companion object {
        fun of(name: String): OledFont? = when (name) {
            "small" -> SMALL; "medium", "bold" -> BOLD; "large" -> LARGE; else -> null
        }
    }
}

const val LINE_CAP = 24
internal fun cap(s: String?, capacity: Int): String = (s ?: "").let { if (it.length > capacity - 1) it.substring(0, capacity - 1) else it }

class Tile(icon: String = "", value: String = "", label: String = "") {
    val icon = cap(icon, 8); val value = cap(value, 8); val label = cap(label, 10)
}

class DashboardModel(tiles: List<Tile> = emptyList(), footer: String = "") {
    val tiles = tiles.take(3); val footer = cap(footer, LINE_CAP)
}

class NotificationModel(app: String = "", title: String = "", lines: List<String> = emptyList(), var durMs: Long = 0, val pri: Int = 1) {
    val app = cap(app, 4); val title = cap(title, LINE_CAP); val lines = lines.take(3).map { cap(it, LINE_CAP) }
}

class ReminderModel(id: String = "", title: String = "", time: String = "", lines: List<String> = emptyList(), val pri: Int = 2, val durMs: Long = 0) {
    val id = cap(id, 16); val title = cap(title, LINE_CAP); val time = cap(time, 8); val lines = lines.take(2).map { cap(it, LINE_CAP) }
}

class MeetingModel(time: String = "", inText: String = "", title: String = "", sub: String = "", val progress: Int = 0) {
    val time = cap(time, 8); val inText = cap(inText, 10); val title = cap(title, LINE_CAP); val sub = cap(sub, LINE_CAP)
}

class FollowupItem(text: String, val done: Boolean = false, val urgent: Boolean = false) { val text = cap(text, LINE_CAP) }
class FollowupsModel(items: List<FollowupItem> = emptyList()) { val items = items.take(3) }

class AiModel(pages: List<List<String>> = emptyList(), val page: Int = 0) {
    val pages = pages.take(8).map { p -> p.take(3).map { cap(it, LINE_CAP) } }
}

class TextModel(title: String = "", lines: List<String> = emptyList()) {
    val title = cap(title, LINE_CAP); val lines = lines.take(5).map { cap(it, LINE_CAP) }
}

enum class VoiceState { IDLE, LISTENING, PROCESSING }

class VoiceModel {
    var state = VoiceState.IDLE
    var text = ""
    val levels = IntArray(9)
}

data class DiagModel(
    val oledOk: Boolean = false, val i2cAddr: Int = 0, val micOk: Boolean = false, val micPeakDb: Int = 0,
    val bleConnected: Boolean = false, val rssi: Int = 0, val freeHeap: Long = 0, val totalHeap: Long = 0, val uptimeS: Long = 0,
)

class ErrorModel(val code: Int = 0, title: String = "", lines: List<String> = emptyList()) {
    val title = cap(title, 16); val lines = lines.take(3).map { cap(it, LINE_CAP) }
}

class PairingModel(code: String = "", id: String = "", var secondsLeft: Int = 0) {
    val code = cap(code, 8); val id = cap(id, 12)
}

class StatusInfo {
    var time = "--:--"; var date = ""; var alerts = 0; var nextMeeting = ""; var muted = false
    var fw = "1.0.0"; var bootProgress = 0
}

class TpView(
    val font: OledFont, val total: Int, val line: Int, val playing: Boolean, val label: String,
    val rows: List<String?>, val focusRow: Int,
)
