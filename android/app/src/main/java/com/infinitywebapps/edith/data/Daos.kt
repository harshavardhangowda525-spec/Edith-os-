package com.infinitywebapps.edith.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ScriptDao {
    @Query("SELECT * FROM scripts ORDER BY updatedAt DESC") fun all(): Flow<List<ScriptEntity>>
    @Query("SELECT * FROM scripts WHERE title LIKE '%' || :q || '%' OR body LIKE '%' || :q || '%' ORDER BY updatedAt DESC")
    fun search(q: String): Flow<List<ScriptEntity>>
    @Query("SELECT * FROM scripts WHERE id = :id") suspend fun get(id: Long): ScriptEntity?
    @Query("SELECT DISTINCT folder FROM scripts WHERE folder != '' ORDER BY folder") fun folders(): Flow<List<String>>
    @Insert suspend fun insert(s: ScriptEntity): Long
    @Update suspend fun update(s: ScriptEntity)
    @Delete suspend fun delete(s: ScriptEntity)
    @Query("UPDATE scripts SET lastLine = :line WHERE id = :id") suspend fun saveLine(id: Long, line: Int)
    @Query("DELETE FROM scripts") suspend fun clear()
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY done ASC, triggerAt ASC") fun all(): Flow<List<ReminderEntity>>
    @Query("SELECT * FROM reminders WHERE done = 0 ORDER BY triggerAt ASC") suspend fun pending(): List<ReminderEntity>
    @Query("SELECT * FROM reminders WHERE id = :id") suspend fun get(id: Long): ReminderEntity?
    @Insert suspend fun insert(r: ReminderEntity): Long
    @Update suspend fun update(r: ReminderEntity)
    @Delete suspend fun delete(r: ReminderEntity)
    @Query("DELETE FROM reminders") suspend fun clear()
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications ORDER BY postedAt DESC LIMIT 100") fun recent(): Flow<List<NotificationEntity>>
    @Insert suspend fun insert(n: NotificationEntity): Long
    @Query("DELETE FROM notifications WHERE postedAt < :before") suspend fun prune(before: Long)
    @Query("DELETE FROM notifications") suspend fun clear()
}

@Dao
interface AppRuleDao {
    @Query("SELECT * FROM app_rules ORDER BY enabled DESC, label ASC") fun all(): Flow<List<AppRuleEntity>>
    @Query("SELECT * FROM app_rules") suspend fun snapshot(): List<AppRuleEntity>
    @Upsert suspend fun upsert(r: AppRuleEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertIfMissing(r: AppRuleEntity)
    @Query("DELETE FROM app_rules") suspend fun clear()
}

@Dao
interface CommandDao {
    @Query("SELECT * FROM command_history ORDER BY at DESC LIMIT 50") fun recent(): Flow<List<CommandEntity>>
    @Insert suspend fun insert(c: CommandEntity): Long
    @Query("DELETE FROM command_history") suspend fun clear()
}
