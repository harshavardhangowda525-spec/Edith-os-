package com.infinitywebapps.edith.business

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.infinitywebapps.edith.data.DeviceMode
import com.infinitywebapps.edith.data.SecretStore
import com.infinitywebapps.edith.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

@Serializable data class FollowUp(val client: String, val action: String, val dueAt: Long? = null, val urgent: Boolean = false, val done: Boolean = false)
@Serializable data class Enquiry(val name: String, val summary: String, val receivedAt: Long? = null, val source: String = "")
@Serializable data class Proposal(val client: String, val title: String, val status: String, val value: String = "")
@Serializable data class ClientTask(val client: String, val title: String, val dueAt: Long? = null)
@Serializable data class Meeting(val title: String, val startAt: Long, val endAt: Long? = null, val location: String = "", val isMeet: Boolean = false)

/** Response schema for Infinity Lead OS / CRM / ORBIT adapters: GET {baseUrl}/edith/v1/summary. See docs/integrations.md. */
@Serializable
data class BusinessSummary(
    val followUps: List<FollowUp> = emptyList(),
    val enquiries: List<Enquiry> = emptyList(),
    val proposals: List<Proposal> = emptyList(),
    val tasks: List<ClientTask> = emptyList(),
    val meetings: List<Meeting> = emptyList(),
    val priorities: List<String> = emptyList(),
)

enum class SourceState { NOT_CONFIGURED, CONNECTED, ERROR, NEEDS_PERMISSION, NOT_AVAILABLE, SIMULATED }

data class SourceStatus(val id: String, val name: String, val state: SourceState, val detail: String = "", val updatedAt: Long? = null)

data class BusinessSnapshot(
    val sources: List<SourceStatus> = emptyList(),
    val data: BusinessSummary = BusinessSummary(),
    val simulated: Boolean = false,
    val refreshedAt: Long? = null,
) {
    val nextMeeting get() = data.meetings.filter { it.startAt > System.currentTimeMillis() - 10 * 60_000 }.minByOrNull { it.startAt }
    val openFollowUps get() = data.followUps.filter { !it.done }
}

private val json = Json { ignoreUnknownKeys = true }

/** HTTP JSON adapter for an Infinity Web & Apps system with a documented summary endpoint and Bearer key. */
class HttpSummaryAdapter(val id: String, val name: String, private val baseUrl: String, private val key: String?) {
    suspend fun fetch(): Pair<SourceStatus, BusinessSummary?> = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) return@withContext SourceStatus(id, name, SourceState.NOT_CONFIGURED, "No endpoint set") to null
        try {
            val conn = (URL(baseUrl.trimEnd('/') + "/edith/v1/summary").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 15000
                setRequestProperty("Accept", "application/json")
                if (!key.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $key")
            }
            val code = conn.responseCode
            if (code !in 200..299) return@withContext SourceStatus(id, name, SourceState.ERROR, "HTTP $code") to null
            val body = conn.inputStream.readBytes().toString(Charsets.UTF_8)
            SourceStatus(id, name, SourceState.CONNECTED, updatedAt = System.currentTimeMillis()) to json.decodeFromString(BusinessSummary.serializer(), body)
        } catch (e: Exception) {
            SourceStatus(id, name, SourceState.ERROR, e.javaClass.simpleName) to null
        }
    }
}

/** Reads upcoming events from the on-device calendar provider (includes synced Google Calendar). */
class CalendarAdapter(private val context: Context) {
    suspend fun fetch(enabled: Boolean): Pair<SourceStatus, List<Meeting>> = withContext(Dispatchers.IO) {
        val name = "Google Calendar"
        if (!enabled) return@withContext SourceStatus("calendar", name, SourceState.NOT_CONFIGURED, "Turn on in Business settings") to emptyList()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED)
            return@withContext SourceStatus("calendar", name, SourceState.NEEDS_PERMISSION, "Calendar permission needed") to emptyList()
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now - 15 * 60_000); ContentUris.appendId(it, now + 7 * 24 * 3600_000L)
        }.build()
        val out = ArrayList<Meeting>()
        context.contentResolver.query(
            uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.DESCRIPTION, CalendarContract.Instances.ALL_DAY),
            null, null, CalendarContract.Instances.BEGIN + " ASC",
        )?.use { c ->
            while (c.moveToNext() && out.size < 30) {
                if (c.getInt(5) == 1) continue
                val loc = c.getString(3) ?: ""
                val desc = c.getString(4) ?: ""
                out.add(Meeting(c.getString(0) ?: "(no title)", c.getLong(1), c.getLong(2), loc, (loc + desc).contains("meet.google.com")))
            }
        }
        SourceStatus("calendar", name, SourceState.CONNECTED, "${out.size} upcoming", now) to out
    }
}

/** Aggregates all business sources. Never invents data: unconfigured sources stay disconnected. */
class BusinessHub(private val context: Context, private val settings: SettingsStore, private val secrets: SecretStore) {
    private val _snapshot = MutableStateFlow(BusinessSnapshot())
    val snapshot: StateFlow<BusinessSnapshot> = _snapshot
    private val calendar = CalendarAdapter(context)

    suspend fun refresh(): BusinessSnapshot = coroutineScope {
        val s = settings.value
        val adapters = listOf(
            HttpSummaryAdapter("lead_os", "Infinity Lead OS", s.leadOsUrl, secrets.get(SecretStore.integrationKey("lead_os"))),
            HttpSummaryAdapter("crm", "Client CRM", s.crmUrl, secrets.get(SecretStore.integrationKey("crm"))),
            HttpSummaryAdapter("orbit", "ORBIT AI", s.orbitUrl, secrets.get(SecretStore.integrationKey("orbit"))),
        )
        val results = adapters.map { a -> async { withTimeoutOrNull(20000) { a.fetch() } ?: (SourceStatus(a.id, a.name, SourceState.ERROR, "Timeout") to null) } }.map { it.await() }
        val (calStatus, meetings) = calendar.fetch(s.calendarEnabled)
        val gmail = SourceStatus("gmail", "Gmail", SourceState.NOT_AVAILABLE, "Needs Google OAuth (not in V1). Gmail previews come via notifications.")
        val merged = results.mapNotNull { it.second }.fold(BusinessSummary(meetings = meetings)) { acc, b ->
            BusinessSummary(acc.followUps + b.followUps, acc.enquiries + b.enquiries, acc.proposals + b.proposals,
                acc.tasks + b.tasks, (acc.meetings + b.meetings).sortedBy { it.startAt }, acc.priorities + b.priorities)
        }
        val anyReal = results.any { it.second != null } || calStatus.state == SourceState.CONNECTED
        val snap = if (!anyReal && s.mode == DeviceMode.SIMULATION && s.sampleData) {
            BusinessSnapshot(results.map { it.first } + calStatus + gmail + SourceStatus("sample", "Sample data", SourceState.SIMULATED, "Simulation mode"),
                SampleData.summary(), simulated = true, refreshedAt = System.currentTimeMillis())
        } else {
            BusinessSnapshot(results.map { it.first } + calStatus + gmail, merged, simulated = false, refreshedAt = System.currentTimeMillis())
        }
        _snapshot.value = snap
        snap
    }
}

/** Clearly fake data used ONLY in simulation mode when no real source is connected. */
object SampleData {
    fun summary(now: Long = System.currentTimeMillis()): BusinessSummary {
        val h = 3600_000L
        return BusinessSummary(
            followUps = listOf(
                FollowUp("Sample Clinic", "Proposal revision", now - h, urgent = true),
                FollowUp("Sample Bakery", "Quote reply", now + 3 * h),
                FollowUp("Sample Gym", "Logo feedback", now - 2 * h, done = true),
            ),
            enquiries = listOf(Enquiry("Sample Lead", "Website for a dental clinic", now - 2 * h, "Website form")),
            proposals = listOf(Proposal("Sample Clinic", "Website + booking", "Sent", "[PRICE]")),
            tasks = listOf(ClientTask("Sample Bakery", "Upload menu photos", now + 24 * h)),
            meetings = listOf(Meeting("Website demo (sample)", now + 2 * h + 10 * 60_000, now + 2 * h + 40 * 60_000, "meet.google.com/sample", true)),
            priorities = listOf("Send revised proposal", "Prepare demo"),
        )
    }
}
