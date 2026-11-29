package com.infinitywebapps.edith

import android.app.Application
import android.content.Context
import com.infinitywebapps.edith.ai.AiClient
import com.infinitywebapps.edith.audio.AudioServer
import com.infinitywebapps.edith.business.BusinessHub
import com.infinitywebapps.edith.command.CommandEngine
import com.infinitywebapps.edith.data.AppDatabase
import com.infinitywebapps.edith.data.SecretStore
import com.infinitywebapps.edith.data.SettingsStore
import com.infinitywebapps.edith.device.DeviceManager
import com.infinitywebapps.edith.notify.NotificationRouter
import com.infinitywebapps.edith.reminders.ReminderScheduler
import com.infinitywebapps.edith.teleprompter.TeleprompterController
import com.infinitywebapps.edith.voice.VoiceEngine
import com.infinitywebapps.edith.voice.VoicePipeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Manual dependency graph (no DI framework needed at this size). */
class AppGraph(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(context)
    val secrets = SecretStore(context)
    val db = AppDatabase.create(context)
    val device = DeviceManager(context, scope, settings)
    val prompter = TeleprompterController(scope, device, db.scripts())
    val reminders = ReminderScheduler(context, db.reminders())
    val business = BusinessHub(context, settings, secrets)
    val ai = AiClient(settings, secrets)
    val commands = CommandEngine(device, prompter, reminders, db.reminders(), business, db.notifications(), db.commands(), db.scripts(), ai, settings)
    val notificationRouter = NotificationRouter(scope, device, db.appRules(), db.notifications(), settings, prompter)
    val audio = AudioServer { secrets.get(SecretStore.AUDIO_TOKEN) }
    val voiceEngine = VoiceEngine(context)
    val voice = VoicePipeline(scope, voiceEngine, audio, device, commands, settings)

    fun start() {
        reminders.ensureChannel()
        device.start()
        scope.launch {
            notificationRouter.seedDefaults()
            SampleScripts.seedIfEmpty(db.scripts())
            reminders.rescheduleAll()
            business.refresh()
        }
    }

    /** Privacy control: deletes all locally stored EDITH data and secrets. */
    suspend fun deleteAllData() {
        db.scripts().clear(); db.reminders().clear(); db.notifications().clear(); db.commands().clear(); db.appRules().clear()
        secrets.clearAll()
        settings.reset()
        voiceEngine.deleteModel()
        notificationRouter.seedDefaults()
    }
}

class EdithApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        graph.start()
    }
}
