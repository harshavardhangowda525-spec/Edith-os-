package com.infinitywebapps.edith.oled

/** Port of firmware/lib/edith_core/device_state.cpp (display state machine + teleprompter buffer). */
enum class Overlay { NONE, NOTIFICATION, VOICE, REMINDER }

enum class TpAction(val id: String) {
    PLAY("play"), PAUSE("pause"), NEXT("next"), PREV("prev"), RESTART("restart"), SPEED("speed"), STOP("stop");

    companion object {
        fun of(id: String): TpAction? = if (id == "continue") PLAY else entries.firstOrNull { it.id == id }
    }
}

class DisplayConfig(
    var brightness: Int = 180,
    var contrast: Int = 1,
    var flipH: Boolean = false,
    var flipV: Boolean = false,
    var rotation: Int = 0,
    var notifDurMs: Long = 5000,
    var timeoutS: Int = 30,
)

class Teleprompter {
    companion object { const val BUF = 48 }

    var active = false; private set
    var playing = false; private set
    var id = ""; private set
    var total = 0; private set
    var line = 0; private set
    var font = OledFont.SMALL; private set
    var interval = 2200L; private set
    private var last = 0L
    private var dirty = false
    private val abs = IntArray(BUF) { -1 }
    private val lines = Array(BUF) { "" }

    fun init(id: String, total: Int, font: OledFont, intervalMs: Long, now: Long) {
        this.id = cap(id, 16); this.total = total
        this.font = if (font == OledFont.DOT) OledFont.LARGE else font
        interval = intervalMs.coerceIn(300, 60000)
        line = 0; playing = false; active = true; last = now; dirty = true
        abs.fill(-1)
    }

    fun chunk(id: String, start: Int, chunk: List<String>) {
        if (!active || id != this.id) return
        for ((j, s) in chunk.withIndex()) {
            val idx = start + j
            if (idx >= total) break
            val slot = idx % BUF
            abs[slot] = idx
            lines[slot] = cap(s, LINE_CAP)
        }
        dirty = true
    }

    fun play(now: Long) { if (active && total > 0) { playing = true; last = now } }
    fun pause() { playing = false }
    fun next() { if (active && line + 1 < total) { line++; dirty = true } }
    fun prev() { if (active && line > 0) { line--; dirty = true } }
    fun restart(now: Long) { line = 0; last = now; dirty = true }
    fun stop() { active = false; playing = false; dirty = true }
    fun setInterval(ms: Long) { if (ms in 300..60000) interval = ms }

    fun tick(now: Long) {
        if (!playing || now - last < interval) return
        last = now
        if (line + 1 < total) line++ else playing = false
        dirty = true
    }

    fun lineAt(idx: Int): String? { val slot = idx % BUF; return if (abs[slot] == idx) lines[slot] else null }

    fun need(): Int {
        if (!active || total == 0) return -1
        val lo = if (line > 0) line - 1 else 0
        val hi = minOf(total, line + OledMetrics.tpVisibleRows(font) + 12)
        for (i in lo until hi) if (lineAt(i) == null) return i
        return -1
    }

    fun takeDirty(): Boolean { val d = dirty; dirty = false; return d }

    fun view(): TpView {
        val label = "${(interval / 1000) % 100}.${(interval % 1000) / 100}S"
        val rows = OledMetrics.tpVisibleRows(font)
        val focus = if (line > 0 && rows >= 2) 1 else 0
        val start = line - focus
        val list = (0 until rows).map { r -> val idx = start + r; if (idx >= total) "" else lineAt(idx) }
        return TpView(font, total, line, playing, label, list, focus)
    }
}

class DeviceState {
    val status = StatusInfo()
    var dashboard = DashboardModel()
    var meeting = MeetingModel()
    var followups = FollowupsModel()
    var ai = AiModel()
    var text = TextModel()
    var diag = DiagModel()
    var error = ErrorModel()
    var pairing = PairingModel()
    val voice = VoiceModel()
    var notification = NotificationModel()
    var reminder = ReminderModel()
    val tp = Teleprompter()
    val config = DisplayConfig()

    var base = Screen.BOOT; private set
    var overlay = Overlay.NONE; private set
    var connected = false; private set
    var tpHeld = false; private set
    private var beforeSleep = Screen.STANDBY
    private var beforeDisconnect = Screen.STANDBY
    private var overlayStart = 0L
    private var overlayDur = 0L
    private var lastActivity = 0L
    private var disconnectedAt = 0L
    private var bootStart = 0L
    private var tpWasPlaying = false
    private var disconnectPending = false
    private var queuedNotif: NotificationModel? = null
    private var queuedRem: ReminderModel? = null

    val asleep get() = base == Screen.SLEEP

    fun begin(now: Long) { base = Screen.BOOT; bootStart = now; status.bootProgress = 0; lastActivity = now }
    fun touch(now: Long) { lastActivity = now }

    private fun isRestorable(s: Screen) = s !in setOf(
        Screen.BOOT, Screen.PAIRING, Screen.DISCONNECTED, Screen.SLEEP,
        Screen.NOTIFICATION, Screen.REMINDER, Screen.LISTENING, Screen.PROCESSING,
    )

    fun tick(now: Long) {
        if (base == Screen.BOOT) {
            val p = (now - bootStart) / 15
            status.bootProgress = minOf(100L, p).toInt()
            if (p >= 100) base = if (connected) Screen.STANDBY else Screen.DISCONNECTED
        }
        if (base == Screen.TELEPROMPTER && overlay == Overlay.NONE) tp.tick(now)
        if ((overlay == Overlay.NOTIFICATION || overlay == Overlay.REMINDER) && overlayDur > 0 && now - overlayStart >= overlayDur) endOverlay(now)
        if (disconnectPending && now - disconnectedAt >= 2000) {
            disconnectPending = false
            if (isRestorable(base)) beforeDisconnect = base
            if (base != Screen.SLEEP && base != Screen.BOOT) base = Screen.DISCONNECTED
            tp.pause()
        }
        if (config.timeoutS > 0 && connected && overlay == Overlay.NONE && isRestorable(base) &&
            base != Screen.STANDBY && base != Screen.TELEPROMPTER && now - lastActivity >= config.timeoutS * 1000L
        ) base = Screen.STANDBY
    }

    fun onPairing(code: String, id: String, seconds: Int) { pairing = PairingModel(code, id, seconds); base = Screen.PAIRING }

    fun onConnected(now: Long) {
        connected = true; disconnectPending = false
        if (base == Screen.DISCONNECTED || base == Screen.PAIRING) base = beforeDisconnect
        touch(now)
    }

    fun onDisconnected(now: Long) {
        connected = false; disconnectPending = true; disconnectedAt = now
        if (overlay == Overlay.VOICE) overlay = Overlay.NONE
        voice.state = VoiceState.IDLE
    }

    fun showBase(s: Screen, now: Long) {
        if (s in setOf(Screen.NOTIFICATION, Screen.REMINDER, Screen.LISTENING, Screen.PROCESSING)) return
        if (s == Screen.SLEEP) { sleep(now); return }
        if (base == Screen.TELEPROMPTER && s != Screen.TELEPROMPTER) { tp.pause(); tpWasPlaying = false }
        base = s
        touch(now)
    }

    fun visible(): Screen {
        if (base == Screen.SLEEP) return Screen.SLEEP
        return when (overlay) {
            Overlay.REMINDER -> Screen.REMINDER
            Overlay.NOTIFICATION -> Screen.NOTIFICATION
            Overlay.VOICE -> if (voice.state == VoiceState.LISTENING) Screen.LISTENING else Screen.PROCESSING
            Overlay.NONE -> base
        }
    }

    fun showNotification(m: NotificationModel, now: Long) {
        if (asleep || overlay == Overlay.REMINDER || overlay == Overlay.VOICE) { queuedNotif = m; return }
        notification = m
        overlay = Overlay.NOTIFICATION
        overlayStart = now
        overlayDur = if (m.durMs > 0) m.durMs else config.notifDurMs
        notification.durMs = overlayDur
        if (base == Screen.TELEPROMPTER && tp.playing) { tpWasPlaying = true; tp.pause() }
        touch(now)
    }

    fun showReminder(m: ReminderModel, now: Long) {
        if (asleep) {
            if (m.pri >= 2) wake(now) else { queuedRem = m; return }
        }
        if (overlay == Overlay.VOICE) { queuedRem = m; return }
        if (overlay == Overlay.NOTIFICATION) queuedNotif = notification
        reminder = m
        overlay = Overlay.REMINDER
        overlayStart = now
        overlayDur = m.durMs
        if (base == Screen.TELEPROMPTER && (tp.playing || tpWasPlaying)) { tpHeld = true; tp.pause(); tpWasPlaying = false }
        touch(now)
    }

    fun dismissOverlay(now: Long) {
        queuedRem = null
        if (overlay == Overlay.NOTIFICATION || overlay == Overlay.REMINDER) endOverlay(now)
    }

    private fun endOverlay(now: Long) {
        val prev = overlay
        overlay = Overlay.NONE
        if ((prev == Overlay.NOTIFICATION || prev == Overlay.VOICE) && tpWasPlaying && base == Screen.TELEPROMPTER && queuedRem == null) {
            tp.play(now); tpWasPlaying = false
        }
        val r = queuedRem
        val n = queuedNotif
        if (r != null) { queuedRem = null; showReminder(r, now) }
        else if (n != null) { queuedNotif = null; showNotification(n, now) }
    }

    fun setVoice(s: VoiceState, t: String, now: Long) {
        voice.text = cap(t, 44)
        voice.state = s
        if (s == VoiceState.IDLE) { if (overlay == Overlay.VOICE) endOverlay(now); return }
        if (asleep) wake(now)
        if (overlay == Overlay.REMINDER) queuedRem = reminder
        overlay = Overlay.VOICE
        if (base == Screen.TELEPROMPTER && tp.playing) { tpWasPlaying = true; tp.pause() }
        touch(now)
    }

    fun pushMicLevel(level: Int) {
        for (i in 0 until 8) voice.levels[i] = voice.levels[i + 1]
        voice.levels[8] = minOf(12, level)
    }

    fun tpControl(a: TpAction, intervalMs: Long, now: Long) {
        when (a) {
            TpAction.PLAY -> {
                tpHeld = false
                if (overlay == Overlay.REMINDER) { queuedRem = null; overlay = Overlay.NONE }
                base = Screen.TELEPROMPTER
                tp.play(now)
            }
            TpAction.PAUSE -> { tp.pause(); tpWasPlaying = false }
            TpAction.NEXT -> tp.next()
            TpAction.PREV -> tp.prev()
            TpAction.RESTART -> tp.restart(now)
            TpAction.SPEED -> tp.setInterval(intervalMs)
            TpAction.STOP -> { tp.stop(); tpHeld = false; if (base == Screen.TELEPROMPTER) base = Screen.STANDBY }
        }
        touch(now)
    }

    fun sleep(@Suppress("UNUSED_PARAMETER") now: Long) {
        if (base == Screen.SLEEP) return
        beforeSleep = if (isRestorable(base)) base else Screen.STANDBY
        base = Screen.SLEEP
        overlay = Overlay.NONE
        tp.pause(); tpWasPlaying = false
    }

    fun wake(now: Long) {
        if (base != Screen.SLEEP) return
        base = if (connected) beforeSleep else Screen.DISCONNECTED
        touch(now)
        val r = queuedRem
        val n = queuedNotif
        if (r != null) { queuedRem = null; showReminder(r, now) }
        else if (n != null) { queuedNotif = null; showNotification(n, now) }
    }

    fun render(fb: Framebuffer, now: Long) {
        fb.clear()
        val r = OledRenderer(fb)
        when (visible()) {
            Screen.BOOT -> r.boot(status)
            Screen.PAIRING -> r.pairing(pairing)
            Screen.STANDBY -> r.standby(status)
            Screen.DASHBOARD -> r.dashboard(dashboard, status)
            Screen.LISTENING -> r.listening(voice)
            Screen.PROCESSING -> r.processing(voice, now)
            Screen.TELEPROMPTER -> if (!tp.active) r.textCard(TextModel("PROMPTER", listOf("NO SCRIPT LOADED")), status) else r.teleprompter(tp.view())
            Screen.NOTIFICATION -> { val el = now - overlayStart; r.notification(notification, if (el >= overlayDur) 0 else overlayDur - el) }
            Screen.REMINDER -> r.reminder(reminder, tpHeld && base == Screen.TELEPROMPTER, tp.line)
            Screen.MEETING -> r.meeting(meeting)
            Screen.FOLLOWUPS -> r.followups(followups)
            Screen.AI -> r.ai(ai)
            Screen.DIAGNOSTICS -> r.diagnostics(diag)
            Screen.DISCONNECTED -> r.disconnected(now)
            Screen.SLEEP -> r.sleep()
            Screen.ERROR -> r.error(error)
            Screen.TEXT -> r.textCard(text, status)
        }
    }
}
