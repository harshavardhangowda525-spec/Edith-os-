package com.infinitywebapps.edith.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class ScriptCategory(val label: String) {
    REELS("Instagram Reels"), COLD_CALL("Cold calls"), PRESENTATION("Client presentations"),
    MEET_DEMO("Google Meet demos"), PUBLIC_SPEAKING("Public speaking"), PROPOSAL("Business proposals"), OTHER("Other")
}

@Entity(tableName = "scripts", indices = [Index("folder"), Index("updatedAt")])
data class ScriptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val body: String,
    val folder: String = "",
    val category: ScriptCategory = ScriptCategory.OTHER,
    val font: String = "small",
    val wpm: Int = 140,
    val lastLine: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)

enum class Recurrence { NONE, DAILY, WEEKDAYS, WEEKLY, MONTHLY }
enum class ReminderKind { GENERAL, MEETING, FOLLOW_UP }

@Entity(tableName = "reminders", indices = [Index("triggerAt"), Index("done")])
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val notes: String = "",
    val triggerAt: Long,
    val recurrence: Recurrence = Recurrence.NONE,
    val priority: Int = 1, // 0 low, 1 normal, 2 high
    val kind: ReminderKind = ReminderKind.GENERAL,
    val client: String = "",
    val done: Boolean = false,
    val completedAt: Long? = null,
    val snoozedUntil: Long? = null,
    val createdByVoice: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "notifications", indices = [Index("postedAt")])
data class NotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pkg: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postedAt: Long,
    val priority: Int,
    val masked: Boolean,
    val outcome: String, // SENT, HELD, QUIET_HOURS, BLOCKED, DUPLICATE, NOT_CONNECTED
    val simulated: Boolean = false,
)

@Entity(tableName = "app_rules")
data class AppRuleEntity(
    @PrimaryKey val pkg: String,
    val label: String,
    val enabled: Boolean,
    val priority: Int = 1, // 0 low, 1 normal, 2 urgent
    val mask: Boolean = true,
)

@Entity(tableName = "command_history", indices = [Index("at")])
data class CommandEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val transcript: String,
    val intent: String,
    val result: String,
    val success: Boolean,
    val durationMs: Long,
    val source: String, // typed, glasses_mic, phone_mic_dev, simulated
)
