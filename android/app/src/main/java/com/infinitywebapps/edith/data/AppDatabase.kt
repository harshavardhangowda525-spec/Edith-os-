package com.infinitywebapps.edith.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class Converters {
    @TypeConverter fun cat(v: ScriptCategory): String = v.name
    @TypeConverter fun cat(v: String): ScriptCategory = runCatching { ScriptCategory.valueOf(v) }.getOrDefault(ScriptCategory.OTHER)
    @TypeConverter fun rec(v: Recurrence): String = v.name
    @TypeConverter fun rec(v: String): Recurrence = runCatching { Recurrence.valueOf(v) }.getOrDefault(Recurrence.NONE)
    @TypeConverter fun kind(v: ReminderKind): String = v.name
    @TypeConverter fun kind(v: String): ReminderKind = runCatching { ReminderKind.valueOf(v) }.getOrDefault(ReminderKind.GENERAL)
}

@Database(
    entities = [ScriptEntity::class, ReminderEntity::class, NotificationEntity::class, AppRuleEntity::class, CommandEntity::class],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun scripts(): ScriptDao
    abstract fun reminders(): ReminderDao
    abstract fun notifications(): NotificationDao
    abstract fun appRules(): AppRuleDao
    abstract fun commands(): CommandDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "edith.db").build()
    }
}
