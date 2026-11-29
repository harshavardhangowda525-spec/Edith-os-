package com.infinitywebapps.edith

import com.infinitywebapps.edith.data.ScriptCategory
import com.infinitywebapps.edith.data.ScriptDao
import com.infinitywebapps.edith.data.ScriptEntity
import kotlinx.coroutines.flow.first

/** Editable starter templates (placeholders in [BRACKETS] are for the user to fill in). */
object SampleScripts {
    private val templates = listOf(
        ScriptEntity(title = "Cold call opener", folder = "Templates", category = ScriptCategory.COLD_CALL, body =
            "Hi [NAME], this is [YOUR NAME] from Infinity Web & Apps. I'll be quick.\n\n" +
            "We help [INDUSTRY] businesses get more enquiries from their website and follow up automatically.\n\n" +
            "Would a 15 minute call this week be useful? I can show you exactly how it would work for [BUSINESS]."),
        ScriptEntity(title = "Google Meet product demo", folder = "Templates", category = ScriptCategory.MEET_DEMO, body =
            "Thanks for joining, [NAME]. Today I'll show you three things.\n\n" +
            "First, the enquiry inbox, where every lead lands automatically.\n\n" +
            "Second, the proposal builder, which turns a call into a priced quote in minutes.\n\n" +
            "Finally, follow-up reminders, so no client is forgotten. Let's start with the inbox."),
        ScriptEntity(title = "Instagram Reel - 30 seconds", folder = "Templates", category = ScriptCategory.REELS, body =
            "Stop losing clients to slow replies.\n\nHere's the one system we set up for every business we work with.\n\n" +
            "[POINT ONE].\n\n[POINT TWO].\n\nFollow for more and message me AUDIT for a free review."),
    )

    suspend fun seedIfEmpty(dao: ScriptDao) {
        if (dao.all().first().isEmpty()) templates.forEach { dao.insert(it) }
    }
}
