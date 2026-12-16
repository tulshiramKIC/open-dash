package com.example.opendash.aa

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.BatteryManager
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
        worker = Thread(::loop, "aa-session").apply { isDaemon = true; start() }
        timers.scheduleWithFixedDelay({ runCatching { session?.updateNight(night()) } }, 30, 30, TimeUnit.SECONDS)
        timers.scheduleWithFixedDelay(::refreshBattery, 0, 30, TimeUnit.SECONDS)
    }

    fun stop() {
        if (!running) return
        running = false
        session?.close()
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

    private fun loop() {
        var backoff = 2_000L
        // Start at the setup level that last worked; step down after a session that ends before
        // any video (Android Auto refused something), back to 0 after 3 levels.
        var level = AaSettings.workingCompat()
        var refusedAtLevel = 0
        // The decoder needs the compositor's surface, made on the GL thread at start.
        try {
            var waited = 0
            while (!pipeline.ready && running && waited < 5_000) { Thread.sleep(50); waited += 50 }
        } catch (_: InterruptedException) { return }
        if (!pipeline.ready) DebugLog.w(TAG) { "video pipeline not ready after 5 s" }
        while (running) {
            _state.value = State(Status.CONNECTING)
            geometry = if (level >= 2) AaLayout.classic(options.leftSeat) else options.geometry()
            var started = false
            var reached = false   // the socket connected: the server is there
            val s = AaSession(options, geometry, nowPlaying, night,
                onVideo = { d, o, l -> pipeline.feed(d, o, l) },
                onStarted = {
                    started = true
                    backoff = 2_000L
                    _state.value = State(Status.RUNNING)
                    AaSettings.setWorkingCompat(level)
                },
                log = { reached = true; note(it) },
                compat = level)
            session = s
            // Android Auto may also go silent instead of hanging up: give up after 15 s without video.
            val watchdog = runCatching {
                timers.schedule({
                    if (!started && session === s) { note("No video within 15 s, closing"); s.close() }
                }, 15, TimeUnit.SECONDS)
            }.getOrNull()
            try {
                pipeline.startDecoder()
                s.run()
            } catch (e: java.net.ConnectException) {
                if (running) note("Head unit server not reachable on port ${options.husPort}: start it in Android Auto")
                if (running) _state.value = State(Status.WAITING, "server off")
            } catch (e: Exception) {
                if (running) note("Stopped: ${e.message ?: e.javaClass.simpleName}")
                if (running) _state.value = State(Status.WAITING, e.message ?: "")
            } finally {
                watchdog?.cancel(false)
                session = null
                pipeline.stopDecoder()
            }
            if (running && reached && !started) {
                // Connected but no video: try a simpler setup next time.
                if (++refusedAtLevel >= 1) {
                    level = (level + 1) % 3
                    refusedAtLevel = 0
                    note("No video from Android Auto; retrying with setup level $level" +
                        if (level == 2) " (WayFindR's tested layout)" else "")
                }
            }
            if (!running) break
            try { Thread.sleep(backoff) } catch (_: InterruptedException) { break }
            backoff = (backoff * 2).coerceAtMost(10_000L)
        }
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
    @Volatile private var batteryPct = -1

    private fun refreshBattery() {
        batteryPct = runCatching {
            val i: Intent? = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level < 0) -1 else level * 100 / scale
        }.getOrDefault(-1)
    }

    private fun waitingText(): Pair<String, String> = when (_state.value.status) {
        Status.CONNECTING, Status.STARTING -> "Connecting to Android Auto" to "Phone: Android Auto, head unit server"
        else -> "Waiting for Android Auto" to
            "Start the head unit server. Turn off REau or other head unit apps: only one can connect"
    }

    private fun drawOverlay(c: Canvas, w: Int, h: Int) {
        if (dockOpen && System.currentTimeMillis() - lastInputAt > DOCK_TIMEOUT_MS) dockOpen = false
        if (options.ownStatusStrip) drawStatusStrip(c, w)
        when (options.dock) {
            DockMode.ALWAYS -> drawDock(c, w, h)
            DockMode.ON_DEMAND -> if (dockOpen) drawDock(c, w, h)
            DockMode.OFF -> Unit
        }
    }

    /** Clock + battery, top centre where the dome is still ~180 px wide. */
    private fun drawStatusStrip(c: Canvas, w: Int) {
        val label = clock.format(java.util.Date())
        val pct = batteryPct
        val pillW = if (pct >= 0) 104f else 64f
        val r = RectF(w / 2f - pillW / 2, 14f, w / 2f + pillW / 2, 34f)
        paint.color = Color.argb(215, 0x1F, 0x23, 0x28); c.drawRoundRect(r, 10f, 10f, paint)
        text.color = Color.WHITE; text.textSize = 14f; text.textAlign = Paint.Align.LEFT
        c.drawText(label, r.left + 10f, r.bottom - 5f, text)
        if (pct >= 0) {
            val bx = r.right - 44f; val by = r.top + 6f
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.2f; paint.color = Color.WHITE
            c.drawRoundRect(RectF(bx, by, bx + 18f, by + 9f), 2f, 2f, paint)
            paint.style = Paint.Style.FILL
            c.drawRect(bx + 18f, by + 3f, bx + 20f, by + 6f, paint)
            paint.color = if (pct <= 15) Color.rgb(0xE2, 0x4B, 0x4A) else Color.rgb(0x97, 0xC4, 0x59)
            c.drawRect(bx + 2f, by + 2f, bx + 2f + 14f * pct / 100f, by + 7f, paint)
            text.textSize = 11f; text.color = Color.rgb(0xE6, 0xE6, 0xE6)
            c.drawText("$pct", bx + 24f, r.bottom - 6f, text)
        }
        text.textAlign = Paint.Align.CENTER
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
