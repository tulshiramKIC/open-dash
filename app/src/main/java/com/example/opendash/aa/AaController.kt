package com.example.opendash.aa

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.example.opendash.util.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Joystick gestures, as OpenDash decodes them from the dash. */
enum class AaJoy { UP, DOWN, LEFT, RIGHT, PRESS }

/**
 * Android Auto mode on the dash: runs the head unit session against the phone's own Android Auto,
 * composites its video for the round dash, draws OpenDash's turn pill, call card and menu tag, and turns the
 * bike's joystick into Android Auto keys. Everything Android Auto lives here, so the legacy
 * OpenDash map streaming is untouched; [com.example.opendash.viewmodel.DashViewModel] only hands
 * over the encoded frames' sink and the joystick.
 *
 * Settings are read once at [start]; changes apply on the next start (reconnect).
 */
class AaController(
    context: Context,
    /** Encoded H.264 for the dash (same sink as the legacy encoder: NAL processor → RTP). */
    private val onEncoded: (ByteArray, Boolean) -> Unit,
    /** Day/night for Android Auto's theme. */
    private val night: () -> Boolean,
    /** The bike's speed in m/s from the phone's GPS (null when unknown): Android Auto's vehicle speed. */
    private val speedMps: () -> Float? = { null },
) {
    enum class Status { STARTING, WAITING, CONNECTING, RUNNING, STOPPED }
    data class State(val status: Status, val message: String = "")


    companion object {
        /** When Android Auto was last woken (elapsedRealtime), shared by every controller. */
        @Volatile private var lastWakeAt = 0L
        private val sharedLog = MutableStateFlow<List<String>>(emptyList())
        /** No answer to the version request in this long: the server is stuck or Android Auto is frozen. */
        const val NO_ANSWER_S = 12L
        const val MENU_IDLE_MS = 8_000L
        const val CALL_NONE = 0
        const val CALL_RINGING = 1
        const val CALL_ACTIVE = 2
        /** Lifts the 2-minute wake limit for one wake (a settings restart is not the redirect loop). */
        fun allowWake() { lastWakeAt = 0L }
        private const val TAG = "AaController"
    }

    private val app = context.applicationContext
    val options: AaOptions = AaSettings.options.value
    /** Layout of the current session (WayFindR's classic one at setup level 2). */
    @Volatile var geometry: AaGeometry = options.geometry()
        private set

    /** Connection steps, newest last (Dash view → Connection log). */
    // The log outlives one controller (settings restarts, Retry): the lines before a drop are the useful ones.
    private val _log = sharedLog
    val log: StateFlow<List<String>> = _log.asStateFlow()
    private val clockFmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
    private fun note(msg: String) {
        val line = "${clockFmt.format(java.util.Date())}  $msg"
        _log.value = (_log.value + line).takeLast(80)
        DebugLog.i(TAG) { msg }
    }
    private val nowPlaying = AaNowPlaying()
    private val nav = AaNav()
    private val callInfo = AaCall()
    private val callState: Int get() = callInfo.state
    /** The caller while a call rings or is on (for the dash's own call card); null otherwise. */
    val caller: String? get() = callInfo.caller.takeIf { callInfo.state != CALL_NONE && it.isNotBlank() }

    private val _state = MutableStateFlow(State(Status.STARTING))
    val state: StateFlow<State> = _state.asStateFlow()

    /** The frame last sent to the dash, about once a second. */
    private val _preview = MutableStateFlow<android.graphics.Bitmap?>(null)
    val preview: StateFlow<android.graphics.Bitmap?> = _preview.asStateFlow()

    /** Label of the last joystick action, for the app's dash view. */
    private val _lastAction = MutableStateFlow("")
    val lastAction: StateFlow<String> = _lastAction.asStateFlow()

    private val pipeline = AaVideoPipeline(
        geometry = { geometry },
        fps = options.fps,
        bitrate = options.bitrate,
        waitingText = ::waitingText,
        drawOverlay = ::drawOverlay,
        overlayKey = ::overlayKey,
        onEncoded = onEncoded,
        onPreview = { _preview.value = it },
    )
    @Volatile private var session: AaSession? = null
    @Volatile private var running = false
    private var worker: Thread? = null
    private val input = Executors.newSingleThreadExecutor()
    private val timers = Executors.newSingleThreadScheduledExecutor()

    @Volatile private var lastInputAt = 0L

    fun start() {
        if (running) return
        running = true
        DebugLog.i(TAG) { "Android Auto mode: ${geometry.mode}, insets ${geometry.contentInsets}, dpi ${geometry.dpi}" }
        pipeline.start()
        note("Android Auto ${AaHeadUnitServer.androidAutoVersion(app) ?: "not installed"}" +
            if (AaHeadUnitServer.isBatteryRestricted(app)) ", battery optimized" else ", battery unrestricted")
        worker = Thread(::loop, "aa-session").apply { isDaemon = true; start() }
        timers.scheduleWithFixedDelay({ runCatching { session?.updateNight(night()) } }, 30, 30, TimeUnit.SECONDS)
        // Vehicle speed once a second, like a car's speed sensor: Maps' speed-based zoom and driving behaviour.
        timers.scheduleWithFixedDelay({ runCatching { speedMps()?.let { session?.updateSpeed(it) } } }, 1, 1, TimeUnit.SECONDS)
    }

    private val kickLock = Object()
    @Volatile private var kicked = false

    /**
     * Sleeps [ms] between attempts, but wakes early when [kick] is called (OpenDash came back to the front, or
     * Retry was tapped). False when the controller is stopping.
     */
    private fun napOrKick(ms: Long): Boolean {
        try {
            synchronized(kickLock) {
                if (!kicked) kickLock.wait(ms)
                kicked = false
            }
        } catch (_: InterruptedException) { return false }
        return running
    }

    /** Try again now instead of waiting out the back-off (only does anything while not connected). */
    fun kick() {
        if (_state.value.status == Status.RUNNING) return
        synchronized(kickLock) { kicked = true; kickLock.notifyAll() }
    }

    /** Android Auto's current turn-by-turn (read-only use: the dash's turn circle). */
    val turn: AaNav get() = nav

    /** Set before [start] when this replaces a session that was just running (settings change). */
    @Volatile var warmStart = false

    /**
     * [waitForBye]: block until Android Auto has been told goodbye (the settings restart does this off the UI
     * thread, so the next dial finds the server free); otherwise the goodbye goes out on its own thread.
     */
    fun stop(waitForBye: Boolean = false) {
        if (!running) return
        running = false
        val s = session
        if (waitForBye) s?.close() else Thread({ s?.close() }, "aa-bye").start()
        AaSelfMode.close(selfServer); selfServer = null
        worker?.interrupt()
        timers.shutdownNow()
        input.shutdownNow()
        pipeline.stop()
        _state.value = State(Status.STOPPED)
    }

    fun requestKeyFrame() = pipeline.requestKeyFrame()

    /** SPS/PPS of the running encoder (null before it produced any). */
    fun codecConfig(): ByteArray? = pipeline.codecConfig

    /** Saves Android Auto's latest full frame, to measure where an app draws its buttons. */
    fun captureFrame(done: (File?) -> Unit) {
        val dir = app.getExternalFilesDir("aa") ?: app.filesDir
        val file = File(dir, "aa-frame-${System.currentTimeMillis()}.png")
        pipeline.capture(file) { ok -> done(if (ok) file else null) }
    }

    /** Self mode's listening socket, open while the loop needs it. */
    @Volatile private var selfServer: java.net.ServerSocket? = null

    /** Android Auto 17.4+ only answers through its head unit server; older ones take self mode. */
    private fun callInEra(): Boolean {
        val v = AaHeadUnitServer.androidAutoVersion(app) ?: return false
        val p = v.split('.', '-')
        val major = p.getOrNull(0)?.toIntOrNull() ?: return false
        val minor = p.getOrNull(1)?.toIntOrNull() ?: 0
        return major < 17 || (major == 17 && minor < 4)
    }

    /**
     * Wakes Android Auto the way REau does: Android pauses a battery-optimized Android Auto and
     * its head unit server then takes connections without answering; opening Android Auto's own
     * settings screen brings it back. OpenDash then tries to return to the front.
     */
    private fun wakeAndroidAuto() {
        // At most once every 2 minutes (across restarts): opening Android Auto sends OpenDash to
        // the background, and repeating it bounced the rider between the two apps.
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastWakeAt != 0L && now - lastWakeAt < 60_000) return
        lastWakeAt = now
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        main.post {
            val host = AaSelfMode.host
            AaHeadUnitServer.openAndroidAutoSettings(host ?: app)
        }
        note("Opened Android Auto's settings to wake it")
        main.postDelayed({
            val host = AaSelfMode.host ?: return@postDelayed
            runCatching {
                app.getSystemService(android.app.ActivityManager::class.java)?.moveTaskToFront(host.taskId, 0)
            }
        }, 2_500)
        try { Thread.sleep(1_500) } catch (_: InterruptedException) {}
    }

    /** The head unit server is listening (checked without connecting to it). */
    private fun serverReachable(): Boolean = AaHeadUnitServer.isListening(options.husPort)

    private fun loop() {
        var backoff = 2_000L
        // Step down after a session that ends before any video (Android Auto refused something),
        // back to 0 after 3 levels.
        // Always start with the full setup (field 11, session flags): a fallback that once worked must not stick,
        // or the dome layout is quietly replaced by the classic crop for good. Step down only within this run.
        var level = 0
        var refusedAtLevel = 0
        var silentServer = 0
        // How to reach Android Auto: "server" dials its head unit server, "self" has Android Auto
        // call OpenDash (self mode), "auto" starts with what worked last and switches on failure.
        var useSelf = when (options.connection) {
            "self" -> true
            "server" -> false
            else -> callInEra()
        }
        // A restart from a settings change: Android Auto was answering a moment ago, so don't open its screen
        // before dialling (that bounced the rider out of OpenDash), but do allow a wake if it then stays silent.
        // Never open Android Auto's screen up front (riders saw it pop up on every start); only after it has stayed
        // silent three times, and then without the 2-minute limit holding it back.
        var woken = true
        allowWake()
        // The decoder needs the compositor's surface, made on the GL thread at start.
        try {
            var waited = 0
            while (!pipeline.ready && running && waited < 5_000) { Thread.sleep(50); waited += 50 }
        } catch (_: InterruptedException) { return }
        if (!pipeline.ready) DebugLog.w(TAG) { "video pipeline not ready after 5 s" }
        while (running) {
            _state.value = State(Status.CONNECTING)
            if (options.connection == "auto" && !useSelf && !serverReachable() && callInEra()) {
                note("Head unit server is off: using self mode (Android Auto calls OpenDash)")
                useSelf = true
            }
            // Through the head unit server: wake Android Auto before the first dial and after a silent one.
            // After a settings restart the goodbye frees the server, so a slow answer gets two more tries before
            // Android Auto's screen is opened (that's the jump to Android Auto riders saw on every settings change).
            // Server not listening (stopped, or Android Auto restarting it): check every 2 s with the cheap bind
            // test instead of dialling and backing off, and dial the moment it is back.
            if (!useSelf && !serverReachable()) {
                _state.value = State(Status.WAITING, "server off")
                if (!napOrKick(2_000L)) break
                continue
            }
            val silentLimit = 2   // one quiet retry (a previous session may still be closing), then wake
            if (!useSelf && serverReachable() && (!woken || silentServer >= silentLimit)) {
                wakeAndroidAuto()
                woken = true
            }
            geometry = if (level >= 2) AaLayout.classic(options.leftSeat) else options.geometry()
            var started = false
            var reached = false   // Android Auto is on the line
            val method = if (useSelf) "self" else "server"
            nav.clear()
            callInfo.state = CALL_NONE
            val s = AaSession(options, geometry, nowPlaying, night,
                // Turn-by-turn for the dash's own turn circle (any shape) and our turn pill (Map shape).
                nav = if (geometry.mode == AaLayoutMode.DOME) nav else null,
                call = callInfo,
                onVideo = { d, o, l -> pipeline.feed(d, o, l) },
                onStarted = {
                    started = true
                    backoff = 2_000L
                    _state.value = State(Status.RUNNING)
                    AaSettings.setWorkingCompat(level)
                    AaSettings.setWorkingMethod(method)
                },
                log = { reached = true; note(it) },
                compat = level)

            // Self mode: listen, ask Android Auto to call in, wait for it.
            var accepted: java.net.Socket? = null
            if (useSelf) {
                try {
                    val fresh = selfServer == null
                    val server = selfServer ?: AaSelfMode.listen(app) { note(it) }.also { selfServer = it }
                    note("Listening on port ${AaSelfMode.PORT}, asking Android Auto to connect")
                    if (fresh) Thread.sleep(900)   // bound and announced before Android Auto is asked
                    android.os.Handler(android.os.Looper.getMainLooper()).post { AaSelfMode.ask(app) { note(it) } }
                    accepted = AaSelfMode.accept(server, 20_000)
                    if (accepted == null) {
                        note("Android Auto didn't connect in 20 s. Keep OpenDash open in front; is Android Auto set up on this phone?")
                        _state.value = State(Status.WAITING, "no call-in")
                        if (options.connection == "auto" && serverReachable()) { useSelf = false; note("Trying the head unit server instead") }
                        else if (!callInEra()) note("Android Auto ${AaHeadUnitServer.androidAutoVersion(app)} only connects through its head unit server: start it in Android Auto's developer settings")
                    }
                } catch (e: Exception) {
                    note("Self mode failed: ${e.message ?: e.javaClass.simpleName}")
                    if (options.connection == "auto") useSelf = false
                }
                if (accepted == null) {
                    if (!running) break
                    try { Thread.sleep(backoff) } catch (_: InterruptedException) { break }
                    backoff = (backoff * 2).coerceAtMost(10_000L)
                    continue
                }
            }

            session = s
            // Android Auto's first answer usually takes 6-9 s, so 12 s leaves room.
            // Two stages: no answer at all in NO_ANSWER_S → the server is stuck or Android Auto is frozen;
            // answered but no video by 20 s → it refused something in our setup.
            val watchdog = runCatching {
                timers.schedule({
                    if (!started && session === s) {
                        if (!s.answered) {
                            note("Android Auto didn't answer in $NO_ANSWER_S s")
                            s.close()
                        } else {
                            runCatching {
                                timers.schedule({
                                    if (!started && session === s) { note("No video within 20 s, closing"); s.close() }
                                }, 20L - NO_ANSWER_S, TimeUnit.SECONDS)
                            }
                        }
                    }
                }, NO_ANSWER_S, TimeUnit.SECONDS)
            }.getOrNull()
            try {
                pipeline.startDecoder()
                s.run(accepted)
            } catch (e: java.net.ConnectException) {
                if (running) note("Head unit server not reachable on port ${options.husPort}")
                if (running) _state.value = State(Status.WAITING, "server off")
                if (options.connection == "auto" && callInEra()) useSelf = true   // self mode only exists up to AA 17.3
            } catch (e: Exception) {
                if (running) note("Stopped: ${e.message ?: e.javaClass.simpleName}")
                if (running) _state.value = State(Status.WAITING, e.message ?: "")
            } finally {
                watchdog?.cancel(false)
                session = null
                pipeline.stopDecoder()
            }
            if (s.answered) silentServer = 0
            if (running && reached && !s.answered) {
                // Connected but never answered. Through the head unit server this is Android
                // freezing Android Auto (restricted battery) or a stuck server: in auto mode,
                // switch to self mode; otherwise wake Android Auto by opening its screen (REau).
                silentServer++
                _state.value = State(Status.WAITING, "server silent")
                if (!useSelf && options.connection == "auto" && callInEra()) {
                    note("Head unit server didn't answer: switching to self mode")
                    useSelf = true
                    backoff = 2_000L
                } else if (silentServer <= 6) {
                    note(if (silentServer < 2) "Android Auto didn't answer yet: trying again"
                         else "Android Auto didn't answer: waking it and trying again")
                    backoff = 2_000L
                } else {
                    note("Still silent: in Android Auto, ⋮ → Stop head unit server, then Start it again.")
                    backoff = 10_000L
                }
            } else if (running && reached && !started) {
                // Answered but no video: try a simpler setup next time.
                if (++refusedAtLevel >= 1) {
                    level = (level + 1) % 3
                    refusedAtLevel = 0
                    note("No video from Android Auto; retrying with setup level $level" +
                        if (level == 2) " (WayFindR's tested layout)" else "")
                }
            }
            if (!running) break
            if (!napOrKick(backoff)) break
            backoff = (backoff * 2).coerceAtMost(10_000L)
        }
        AaSelfMode.close(selfServer); selfServer = null
    }

    // ── Joystick ────────────────────────────────────────────────────────────────

    /** Handles one joystick gesture; returns a short label for the app's "last button" line. */
    fun onJoystick(dir: AaJoy): String = handleJoystick(dir).also { _lastAction.value = it }

    /**
     * Two joystick modes.
     *  Map (default): Up/Down zoom, Left/Right previous/next track, Press → menu mode.
     *  Menu: the four directions move Android Auto's focus (D-pad, like a car's controller knob), Press selects;
     *  back to map mode after [MENU_IDLE_MS] without input. An incoming call takes over (see [onCallKey]).
     */
    private fun handleJoystick(dir: AaJoy): String {
        val now = System.currentTimeMillis()
        lastInputAt = now
        onCallKey(dir)?.let { return it }
        if (menuMode && now - menuSince > MENU_IDLE_MS) menuMode = false
        if (menuMode) {
            menuSince = now
            return when (dir) {
                AaJoy.UP -> { key(AaSession.KEY_DPAD_UP); "Up" }
                AaJoy.DOWN -> { key(AaSession.KEY_DPAD_DOWN); "Down" }
                AaJoy.LEFT -> { key(AaSession.KEY_DPAD_LEFT); "Left" }
                AaJoy.RIGHT -> { key(AaSession.KEY_DPAD_RIGHT); "Right" }
                AaJoy.PRESS -> { key(AaSession.KEY_DPAD_CENTER); "Select" }
            }
        }
        return when (dir) {
            AaJoy.UP -> zoom(true)
            AaJoy.DOWN -> zoom(false)
            AaJoy.LEFT -> { key(AaSession.KEY_PREVIOUS); "Previous track" }
            AaJoy.RIGHT -> { key(AaSession.KEY_NEXT); "Next track" }
            AaJoy.PRESS -> { menuMode = true; menuSince = now; "Menu: move with the joystick, press to select" }
        }
    }

    @Volatile private var menuMode = false
    @Volatile private var menuSince = 0L

    /** While a call rings: Press answers, Left declines. While on a call: Left hangs up. Null otherwise. */
    private fun onCallKey(dir: AaJoy): String? {
        val call = callState
        return when {
            call == CALL_RINGING && dir == AaJoy.PRESS -> { key(AaSession.KEY_CALL); "Answer" }
            call == CALL_RINGING && dir == AaJoy.LEFT -> { key(AaSession.KEY_ENDCALL); "Decline" }
            call == CALL_ACTIVE && dir == AaJoy.LEFT -> { key(AaSession.KEY_ENDCALL); "Hang up" }
            else -> null
        }
    }

    /** A finger on the phone's preview, in dash pixels: [action] 0 down, 1 up, 2 move. */
    fun touchDash(action: Int, x: Float, y: Float) {
        input.execute { runCatching { session?.touchDash(action, x, y) } }
    }

    private fun key(code: Int) = input.execute { runCatching { session?.pressKey(code) } }

    /** Taps Maps' zoom buttons where known, otherwise turns the rotary wheel (zooms the map). */
    private fun zoom(zoomIn: Boolean): String {
        val pts = options.zoomPoints()
        input.execute {
            runCatching {
                val s = session ?: return@runCatching
                if (pts != null) {
                    val (x, y) = if (zoomIn) pts.first else pts.second
                    s.tap(x, y)
                } else {
                    s.rotate(if (zoomIn) 1 else -1)
                }
            }
        }
        return if (zoomIn) "Zoom in" else "Zoom out"
    }

    // ── Overlay (dash px, 526x300) ──────────────────────────────────────────────

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    /** Just "Connecting" on the dash; a hint only once it has taken longer than it should (after 25 s). */
    private fun waitingText(): Pair<String, String> {
        if (notRunningSince == 0L) notRunningSince = android.os.SystemClock.elapsedRealtime()
        val since = notRunningSince
        val slow = since != 0L && android.os.SystemClock.elapsedRealtime() - since > 25_000L
        return "Connecting" to (if (slow) "Taking longer than usual: check Android Auto's head unit server is on" else "")
    }

    /** When Android Auto last stopped showing video (0 while it shows it); the UI reads it for the same hint. */
    @Volatile var notRunningSince = android.os.SystemClock.elapsedRealtime()
        private set

    /** Everything the overlay shows, as one string: the pipeline re-renders when it changes. */
    private fun overlayKey(): String {
        val menuOn = menuMode && System.currentTimeMillis() - menuSince <= MENU_IDLE_MS
        val turn = if (options.shape == AaSafeShape.MAP && nav.active)
            "${nav.maneuver}|${nav.roundaboutExit}|${nav.distanceLabel()}|${nav.road}|${nav.rerouting}" else ""
        return "$turn|$menuOn|${callInfo.state}|${callInfo.caller}"
    }

    /** Incoming / ongoing call: caller and what the joystick does, top centre of the dome. */
    private fun drawCallCard(c: Canvas, w: Int) {
        val st = callState
        if (st == CALL_NONE) return
        val who = callInfo.caller.ifBlank { "Unknown caller" }
        val title = if (st == CALL_RINGING) "Call · $who" else "On call · $who"
        val hint = if (st == CALL_RINGING) "Press answer · Left decline" else "Left: hang up"
        val r = RectF(w / 2f - 130f, 60f, w / 2f + 130f, 112f)
        paint.style = Paint.Style.FILL
        paint.color = if (st == CALL_RINGING) Color.rgb(0x1E, 0x8E, 0x3E) else Color.argb(230, 0x1F, 0x23, 0x28)
        c.drawRoundRect(r, 16f, 16f, paint)
        text.textAlign = Paint.Align.CENTER; text.color = Color.WHITE
        text.textSize = 16f; text.isFakeBoldText = true
        c.drawText(android.text.TextUtils.ellipsize(title, android.text.TextPaint(text), 240f,
            android.text.TextUtils.TruncateAt.END).toString(), r.centerX(), r.top + 22f, text)
        text.isFakeBoldText = false; text.textSize = 12f; text.color = Color.rgb(0xDD, 0xF0, 0xE2)
        c.drawText(hint, r.centerX(), r.bottom - 10f, text)
    }

    /** "Menu" tag while the joystick moves Android Auto's focus: bottom centre, just above the bottom bar. */
    private fun drawMenuTag(c: Canvas, w: Int, h: Int) {
        if (!menuMode || System.currentTimeMillis() - menuSince > MENU_IDLE_MS) return
        val label = "Menu"
        text.textSize = 13f; text.color = Color.BLACK; text.textAlign = Paint.Align.CENTER
        val tw = text.measureText(label) + 22f
        val r = RectF(w / 2f - tw / 2, h - 86f, w / 2f + tw / 2, h - 64f)
        paint.style = Paint.Style.FILL; paint.color = Color.rgb(0xE4, 0xF2, 0x22)
        c.drawRoundRect(r, 11f, 11f, paint)
        c.drawText(label, r.centerX(), r.bottom - 6f, text)
    }

    private fun drawOverlay(c: Canvas, w: Int, h: Int) {
        notRunningSince = 0L   // Android Auto's picture is on screen
        if (options.shape == AaSafeShape.MAP) AaTurnCard.draw(c, w, nav, clockShown = false)
        drawMenuTag(c, w, h)
        drawCallCard(c, w)
    }

}
