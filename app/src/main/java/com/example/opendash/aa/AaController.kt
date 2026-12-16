package com.example.opendash.aa

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
 * composites its video for the round dash, draws OpenDash's status strip and dock, and turns the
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

    /** Dock entries and the Android Auto key each one sends. */
    enum class DockItem(val label: String, val key: Int) {
        MAPS("Maps", AaSession.KEY_NAVIGATION),
        MUSIC("Music", AaSession.KEY_MEDIA),
        PLAY("Play / pause", AaSession.KEY_PLAY_PAUSE),
        PHONE("Phone", AaSession.KEY_TEL),
        VOICE("Voice", AaSession.KEY_SEARCH),
    }

    companion object {
        /** When Android Auto was last woken (elapsedRealtime), shared by every controller. */
        @Volatile private var lastWakeAt = 0L
        /** No answer to the version request in this long: the server is stuck or Android Auto is frozen. */
        const val NO_ANSWER_S = 12L
        /** Lifts the 2-minute wake limit for one wake (a settings restart is not the redirect loop). */
        fun allowWake() { lastWakeAt = 0L }
        private const val TAG = "AaController"
        private const val DOCK_TIMEOUT_MS = 6_000L
        private const val DOCK_SLOT = 30f
        private const val DOCK_H = 28f
    }

    private val app = context.applicationContext
    val options: AaOptions = AaSettings.options.value
    /** Layout of the current session (WayFindR's classic one at setup level 2). */
    @Volatile var geometry: AaGeometry = options.geometry()
        private set

    /** Connection steps, newest last (Dash view → Connection log). */
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()
    private val clockFmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
    private fun note(msg: String) {
        val line = "${clockFmt.format(java.util.Date())}  $msg"
        _log.value = (_log.value + line).takeLast(40)
        DebugLog.i(TAG) { msg }
    }
    private val nowPlaying = AaNowPlaying()
    private val nav = AaNav()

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
        onEncoded = onEncoded,
        onPreview = { _preview.value = it },
    )
    @Volatile private var session: AaSession? = null
    @Volatile private var running = false
    private var worker: Thread? = null
    private val input = Executors.newSingleThreadExecutor()
    private val timers = Executors.newSingleThreadScheduledExecutor()

    @Volatile private var dockOpen = false
    @Volatile private var selected = 0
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
        // Start at the setup level that last worked; step down after a session that ends before
        // any video (Android Auto refused something), back to 0 after 3 levels.
        var level = AaSettings.workingCompat()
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
            val s = AaSession(options, geometry, nowPlaying, night,
                nav = if (options.shape == AaSafeShape.MAP && geometry.mode == AaLayoutMode.DOME) nav else null,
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

    private fun handleJoystick(dir: AaJoy): String {
        lastInputAt = System.currentTimeMillis()
        if (dockOpen) {
            val n = DockItem.entries.size
            return when (dir) {
                AaJoy.LEFT -> { selected = (selected - 1 + n) % n; DockItem.entries[selected].label }
                AaJoy.RIGHT -> { selected = (selected + 1) % n; DockItem.entries[selected].label }
                AaJoy.PRESS -> {
                    val item = DockItem.entries[selected]
                    dockOpen = false
                    key(item.key)
                    item.label
                }
                AaJoy.UP, AaJoy.DOWN -> { dockOpen = false; "Dock closed" }
            }
        }
        return when (dir) {
            AaJoy.UP -> zoom(true)
            AaJoy.DOWN -> zoom(false)
            AaJoy.PRESS, AaJoy.LEFT, AaJoy.RIGHT -> {
                if (options.dock == DockMode.OFF) { key(AaSession.KEY_NAVIGATION); "Maps" }
                else { dockOpen = true; "Dock: ${DockItem.entries[selected].label}" }
            }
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
    private val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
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

    private fun drawOverlay(c: Canvas, w: Int, h: Int) {
        notRunningSince = 0L   // Android Auto's picture is on screen
        if (dockOpen && System.currentTimeMillis() - lastInputAt > DOCK_TIMEOUT_MS) dockOpen = false
        if (options.shape == AaSafeShape.MAP) AaTurnCard.draw(c, w, nav, clockShown = false)
        when (options.dock) {
            DockMode.ALWAYS -> drawDock(c, w, h)
            DockMode.ON_DEMAND -> if (dockOpen) drawDock(c, w, h)
            DockMode.OFF -> Unit
        }
    }

    /** Clock only, top centre where the dome is still ~180 px wide. */
    private fun drawStatusStrip(c: Canvas, w: Int) {
        val label = clock.format(java.util.Date())
        text.textSize = 14f; text.color = Color.WHITE; text.textAlign = Paint.Align.CENTER
        val pillW = text.measureText(label) + 24f
        val r = RectF(w / 2f - pillW / 2, 14f, w / 2f + pillW / 2, 34f)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(215, 0x1F, 0x23, 0x28); c.drawRoundRect(r, 10f, 10f, paint)
        c.drawText(label, r.centerX(), r.bottom - 5f, text)
    }

    /** Floating dock at the bottom of the dome; the selected icon is lit while it is open. */
    private fun drawDock(c: Canvas, w: Int, h: Int) {
        val items = DockItem.entries
        val dockW = items.size * DOCK_SLOT + 12f
        val bottom = h - 6f
        val r = RectF(w / 2f - dockW / 2, bottom - DOCK_H, w / 2f + dockW / 2, bottom)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(if (dockOpen) 235 else 190, 0x1F, 0x23, 0x28)
        c.drawRoundRect(r, DOCK_H / 2, DOCK_H / 2, paint)
        items.forEachIndexed { i, item ->
            val cx = r.left + 6f + DOCK_SLOT * i + DOCK_SLOT / 2
            val cy = r.centerY()
            val lit = dockOpen && i == selected
            if (lit) {
                paint.color = Color.rgb(0xB5, 0xD4, 0xF4)
                c.drawRoundRect(RectF(cx - 13f, cy - 11f, cx + 13f, cy + 11f), 11f, 11f, paint)
            }
            drawIcon(c, item, cx, cy, if (lit) Color.rgb(0x0C, 0x44, 0x7C) else Color.rgb(0xE6, 0xE6, 0xE6))
        }
        if (dockOpen) {
            val label = items[selected].label
            text.textSize = 13f
            val tw = text.measureText(label) + 20f
            val lr = RectF(w / 2f - tw / 2, r.top - 26f, w / 2f + tw / 2, r.top - 6f)
            paint.color = Color.argb(225, 0x1F, 0x23, 0x28); c.drawRoundRect(lr, 10f, 10f, paint)
            text.color = Color.WHITE
            c.drawText(label, lr.centerX(), lr.bottom - 6f, text)
        }
    }

    private fun drawIcon(c: Canvas, item: DockItem, cx: Float, cy: Float, color: Int) {
        paint.color = color
        paint.style = Paint.Style.FILL
        when (item) {
            DockItem.MAPS -> c.drawPath(Path().apply {
                moveTo(cx, cy - 7f); lineTo(cx + 6f, cy + 7f); lineTo(cx, cy + 4f); lineTo(cx - 6f, cy + 7f); close()
            }, paint)
            DockItem.MUSIC -> {
                c.drawCircle(cx - 2.5f, cy + 4f, 3f, paint)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.6f
                c.drawLine(cx + 0.5f, cy + 4f, cx + 0.5f, cy - 7f, paint)
                c.drawLine(cx + 0.5f, cy - 7f, cx + 5f, cy - 4.5f, paint)
            }
            DockItem.PLAY -> {
                c.drawPath(Path().apply { moveTo(cx - 6f, cy - 6f); lineTo(cx + 1f, cy); lineTo(cx - 6f, cy + 6f); close() }, paint)
                c.drawRect(cx + 2.5f, cy - 6f, cx + 4f, cy + 6f, paint)
                c.drawRect(cx + 5.5f, cy - 6f, cx + 7f, cy + 6f, paint)
            }
            DockItem.PHONE -> {
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.6f
                c.drawRoundRect(RectF(cx - 4.5f, cy - 7f, cx + 4.5f, cy + 7f), 2f, 2f, paint)
                c.drawLine(cx - 1.5f, cy + 4.5f, cx + 1.5f, cy + 4.5f, paint)
            }
            DockItem.VOICE -> {
                c.drawRoundRect(RectF(cx - 3f, cy - 8f, cx + 3f, cy + 2f), 3f, 3f, paint)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.4f
                c.drawArc(RectF(cx - 6f, cy - 4f, cx + 6f, cy + 5f), 0f, 180f, false, paint)
                c.drawLine(cx, cy + 5f, cx, cy + 8f, paint)
            }
        }
        paint.style = Paint.Style.FILL
    }
}
