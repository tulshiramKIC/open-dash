// Adapted from WayFindR Dash Bridge (https://github.com/1857rebels/WayFindR-Dash-Bridge),
// MIT License, Copyright (c) 2026 Rebellion. See NOTICE.
// OpenDash changes: video configuration from [AaGeometry] (VideoConfig field 11: margins,
// content insets, theme), head-unit-drawn status elements, driver seat, night sensor, voice key.
package com.example.opendash.aa

import com.example.opendash.util.DebugLog
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The phone's call, from Android Auto's phone status channel. */
class AaCall {
    /** AaController.CALL_NONE / CALL_RINGING / CALL_ACTIVE */
    @Volatile var state = 0
    @Volatile var caller = ""

    /** PhoneStatus: 1 calls { 1 state, 3 number, 4 caller id }; states 4 incoming, 1/2/5/6 in a call, 3 hanging up. */
    fun apply(pb: PbMsg) {
        val calls = pb.msgs(1)
        val ringing = calls.firstOrNull { it.int(1) == 4 }
        val live = calls.firstOrNull { it.int(1) in setOf(1, 2, 5, 6) }
        val c = ringing ?: live
        state = when { ringing != null -> 1; live != null -> 2; else -> 0 }
        caller = c?.let { it.str(4).ifBlank { it.str(3) } }.orEmpty()
    }
}

/** What the phone is playing, from Android Auto's media status channel. */
class AaNowPlaying {
    @Volatile var title = ""
    @Volatile var artist = ""
    @Volatile var album = ""
    /** none | change | play | pause */
    @Volatile var state = "none"
}

/**
 * A headless Android Auto head unit talking to the phone's own head unit server
 * (127.0.0.1:5277, Android Auto > Developer settings > Start head unit server).
 * Offers video (800x480, laid out by [AaGeometry]), touch + keys, driving-status and night
 * sensors, a microphone, the media status channel, and only the system audio sink, so music and
 * navigation voice stay on the phone and its Bluetooth intercom.
 */
class AaSession(
    private val options: AaOptions,
    private val geometry: AaGeometry,
    private val nowPlaying: AaNowPlaying,
    private val night: () -> Boolean,
    private val onVideo: (ByteArray, Int, Int) -> Unit,
    private val onStarted: () -> Unit = {},
    /** Step-by-step connection log for the rider (Dash view → Connection log). */
    private val log: (String) -> Unit = {},
    /** 0 = everything; 1 = no session flags / display name; 2 = WayFindR's exact proven setup
     *  (no VideoConfig field 11; the caller also passes the classic geometry). */
    private val compat: Int = 0,
    /** Turn-by-turn from Android Auto (MAP shape only: Maps' own card is off the dash). */
    private val nav: AaNav? = null,
    /** The phone's call state (caller on the dash, joystick answer/decline). */
    private val call: AaCall? = null,
) {
    companion object {
        private const val TAG = "AaSession"

        const val CH_CONTROL = 0
        const val CH_INPUT = 1
        const val CH_SENSOR = 2
        const val CH_VIDEO = 3
        const val CH_SYSTEM_AUDIO = 6
        const val CH_MIC = 7
        const val CH_MEDIA_STATUS = 10
        const val CH_NAV = 8
        const val CH_PHONE = 12
        const val PHONE_STATUS = 0x8001

        const val VERSION_RESPONSE = 0x0002
        const val VERSION_REQUEST = 0x0001
        const val SSL_HANDSHAKE = 0x0003
        const val AUTH_COMPLETE = 0x0004
        const val SERVICE_DISCOVERY_REQUEST = 0x0005
        const val SERVICE_DISCOVERY_RESPONSE = 0x0006
        const val CHANNEL_OPEN_REQUEST = 0x0007
        const val CHANNEL_OPEN_RESPONSE = 0x0008
        const val PING_REQUEST = 0x000b
        const val PING_RESPONSE = 0x000c
        const val NAVIGATION_FOCUS_REQUEST = 0x000d
        const val NAVIGATION_FOCUS_RESPONSE = 0x000e
        const val SHUTDOWN_REQUEST = 0x000f
        const val SHUTDOWN_RESPONSE = 0x0010
        private const val BYE_WAIT_MS = 400L
        const val AUDIO_FOCUS_REQUEST = 0x0012
        const val AUDIO_FOCUS_RESPONSE = 0x0013

        const val AV_MEDIA_WITH_TIMESTAMP = 0x0000
        const val AV_MEDIA = 0x0001
        const val AV_SETUP_REQUEST = 0x8000
        const val AV_START = 0x8001
        const val AV_STOP = 0x8002
        const val AV_SETUP_RESPONSE = 0x8003
        const val AV_MEDIA_ACK = 0x8004
        const val AV_INPUT_OPEN_REQUEST = 0x8005
        const val AV_INPUT_OPEN_RESPONSE = 0x8006
        const val VIDEO_FOCUS_REQUEST = 0x8007
        const val VIDEO_FOCUS_INDICATION = 0x8008

        const val SENSOR_START_REQUEST = 0x8001
        const val SENSOR_START_RESPONSE = 0x8002
        const val SENSOR_EVENT = 0x8003
        const val INPUT_EVENT = 0x8001
        const val BINDING_REQUEST = 0x8002
        const val BINDING_RESPONSE = 0x8003
        const val MEDIA_PLAYBACK = 0x8001
        const val MEDIA_METADATA = 0x8003

        const val SENSOR_NIGHT = 10
        const val SENSOR_DRIVING_STATUS = 13
        /** CAR_SPEED: the vehicle speed Maps uses while driving (speed-based zoom); m/s x 1000. */
        const val SENSOR_SPEED = 3

        // Android Auto's own buttons (aasdk ButtonCode) and Android key codes.
        const val KEY_SCROLL_WHEEL = 0x10000
        const val KEY_MEDIA = 0x10001
        const val KEY_NAVIGATION = 0x10002
        const val KEY_TEL = 0x10004
        const val KEY_SEARCH = 84          // voice assistant, as on steering wheels
        const val KEY_PLAY_PAUSE = 85
        const val KEY_NEXT = 87
        const val KEY_PREVIOUS = 88
        const val KEY_HOME = 3
        const val KEY_CALL = 5
        const val KEY_ENDCALL = 6
        const val KEY_DPAD_UP = 19
        const val KEY_DPAD_DOWN = 20
        const val KEY_DPAD_LEFT = 21
        const val KEY_DPAD_RIGHT = 22
        const val KEY_DPAD_CENTER = 23
        const val KEY_BACK = 4

        /** ServiceDiscoveryResponse.session_configuration bits: the head unit draws its own clock
         *  (1), phone signal (2) and battery (4), so Android Auto leaves them out. */
        const val SESSION_HU_CLOCK = 1
        const val SESSION_HU_SIGNAL = 2
        const val SESSION_HU_BATTERY = 4

        /** VideoConfig.additional_config (field 11): margins (1), content insets (2), stable
         *  content insets (3), UI theme (4). Field numbers from open-android-auto's
         *  UiConfigMessages.proto; insets are top (1), bottom (2), left (3), right (4). */
        fun uiConfig(g: AaGeometry, theme: Int): Pb {
            fun insets(i: AaInsets) = Pb().int(1, i.top).int(2, i.bottom).int(3, i.left).int(4, i.right)
            return Pb()
                .msg(1, insets(g.margins))
                .msg(2, insets(g.contentInsets))
                .msg(3, insets(g.contentInsets))
                .int(4, theme.coerceIn(0, 2))
                .apply {
                    // 8: blended UI config → 1: display corner radii (top-left, top-right, bottom-left, bottom-right).
                    g.cornerRadii?.let { c -> msg(8, Pb().msg(1, Pb().int(1, c[0]).int(2, c[1]).int(3, c[2]).int(4, c[3]))) }
                }
        }

        /** VideoConfig: 800x480, 30 fps (WayFindR's proven values), margins, DPI, field 11. */
        fun videoConfig(g: AaGeometry, theme: Int): Pb =
            Pb().int(1, 1).int(2, 1).int(3, g.marginWidth).int(4, g.marginHeight).int(5, g.dpi).apply {
                if (g.sendUiConfig) msg(11, uiConfig(g, theme))
            }
    }

    private var transport: AaTransport? = null
    private val sessions = HashMap<Int, Int>()
    private var videoFrames = 0L
    private val timers = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var nightSent: Boolean? = null

    @Volatile var connected = false
        private set

    /** Android Auto answered the version request (the server is alive and talking to us). */
    @Volatile var answered = false
        private set

    /** Connects and runs the session until the phone ends it or the socket drops. */
    /**
     * Runs the session until the phone ends it or the socket drops. With [accepted] null it dials
     * Android Auto's head unit server; otherwise Android Auto has already called in (self mode).
     */
    fun run(accepted: Socket? = null) {
        val socket = accepted ?: Socket().apply {
            connect(InetSocketAddress("127.0.0.1", options.husPort), 3000)
        }
        socket.tcpNoDelay = true
        val t = AaTransport(socket)
        transport = t
        // Give the server a moment and drop anything left over before the version request (as REau does).
        Thread.sleep(500)
        runCatching {
            socket.soTimeout = 50
            val inp = socket.getInputStream(); val buf = ByteArray(4096); var drained = 0
            while (true) { val n = try { inp.read(buf) } catch (_: java.net.SocketTimeoutException) { -1 }; if (n <= 0) break; drained += n }
            if (drained > 0) log("Dropped $drained stale bytes before the version request")
        }
        socket.soTimeout = 0
        DebugLog.i(TAG) { "connected (${if (accepted != null) "self mode" else "head unit server"})" }
        log(if (accepted != null) "Android Auto called in (self mode), setup level $compat"
            else "Connected to the head unit server (port ${options.husPort}), setup level $compat")
        try {
            // Protocol 1.2, as REau asks (1.1, WayFindR's, went unanswered on newer Android Auto).
            // Sent once only: a repeated request can leave the server answering nobody until it is
            // restarted (open-headunit, Android Auto 18.0).
            t.send(CH_CONTROL, VERSION_REQUEST, byteArrayOf(0, 1, 0, 2), encrypt = false)
            log("Asked Android Auto for protocol 1.2")
            while (true) handle(t.receive())
        } finally {
            connected = false
            timers.shutdownNow()
            t.close()
            DebugLog.i(TAG) { "session ended after $videoFrames video frames" }
            log("Session ended after $videoFrames video frames")
        }
    }

    /**
     * Ends the session the way a head unit should: a shutdown request ("bye", reason 1 = quit) first, then the
     * socket. Without it Android Auto's head unit server keeps the old session for a while and the next dial
     * (a settings change restarts the session) gets no answer; reopening the app only "fixed" it by time.
     */
    fun close() {
        val t = transport ?: return
        if (connected) {
            runCatching { t.send(CH_CONTROL, SHUTDOWN_REQUEST, Pb().int(1, 1).toBytes()) }
            runCatching { Thread.sleep(BYE_WAIT_MS) }   // time for the phone's shutdown response
        }
        t.close()
    }

    // ── Input (joystick → Android Auto) ─────────────────────────────────────────

    /** Press and release one button, like a steering-wheel key. */
    fun pressKey(code: Int) {
        for (pressed in listOf(true, false)) {
            val event = Pb().int(1, code).bool(2, pressed).int(3, 0).bool(4, false)
            sendInput(Pb().int(1, nowMicros()).msg(4, Pb().msg(1, event)))
        }
    }

    /** Turns the rotary wheel by [delta] notches (Maps zooms the map with it). */
    fun rotate(delta: Int) {
        val rel = Pb().msg(1, Pb().int(1, KEY_SCROLL_WHEEL).int(2, delta.toLong()))
        sendInput(Pb().int(1, nowMicros()).msg(6, rel))
    }

    /** A tap at (x, y) of the 800x480 frame. Blocks ~50 ms. */
    fun tap(x: Int, y: Int) {
        val (tx, ty) = geometry.frameToTouch(x, y)
        touch(0, tx, ty)
        Thread.sleep(50)
        touch(1, tx, ty)
    }

    /**
     * A touch from the phone's preview, in dash pixels (526x300): [action] 0 = down, 1 = up, 2 = move.
     * Returns false when the point is outside Android Auto's picture (nothing is sent).
     */
    fun touchDash(action: Int, dashX: Float, dashY: Float): Boolean {
        val (fx, fy) = geometry.dashToFrame(dashX, dashY) ?: return false
        val (tx, ty) = geometry.frameToTouch(fx, fy)
        touch(action, tx, ty)
        return true
    }

    private fun touch(action: Int, x: Int, y: Int) {
        val location = Pb().int(1, x).int(2, y).int(3, 0)
        val event = Pb().msg(1, location).int(2, 0).int(3, action)
        sendInput(Pb().int(1, nowMicros()).msg(3, event))
    }

    private fun sendInput(indication: Pb) {
        val t = transport ?: return
        if (!connected) return
        runCatching { t.send(CH_INPUT, INPUT_EVENT, indication.toBytes()) }
    }

    // Wall-clock microseconds: Maps ignored touches stamped with time-since-boot (WayFindR).
    private fun nowMicros() = System.currentTimeMillis() * 1000

    private val navSeen = java.util.Collections.synchronizedSet(HashSet<Int>())
    private fun navName(id: Int) = when (id) {
        AaNav.CLUSTER_START -> "start"; AaNav.CLUSTER_STOP -> "stop"; AaNav.STATUS -> "status"
        AaNav.NEXT_TURN -> "next turn"; AaNav.NEXT_TURN_DISTANCE -> "turn distance"
        AaNav.STATE -> "route state"; AaNav.POSITION -> "position"; else -> "other"
    }

    @Volatile private var speedStarted = false
    @Volatile private var lastSpeedMps = 0f
    private fun speedEvent(mps: Float) = Pb().msg(SENSOR_SPEED, Pb().int(1, (mps * 1000f).toInt().coerceAtLeast(0)))

    /** The bike's speed (phone GPS), once Android Auto has asked for the speed sensor. */
    fun updateSpeed(mps: Float) {
        lastSpeedMps = mps
        val t = transport ?: return
        if (!connected || !speedStarted) return
        runCatching { t.send(CH_SENSOR, SENSOR_EVENT, speedEvent(mps).toBytes()) }
    }

    /** Day/night for Android Auto's theme; sent only when it changes. */
    fun updateNight(on: Boolean) {
        val t = transport ?: return
        if (!connected || nightSent == on) return
        nightSent = on
        runCatching { t.send(CH_SENSOR, SENSOR_EVENT, Pb().msg(10, Pb().bool(1, on)).toBytes()) }
    }

    // ── Messages from the phone ─────────────────────────────────────────────────

    private fun handle(m: AaMessage) {
        val t = transport ?: return
        if (m.control && m.id == CHANNEL_OPEN_REQUEST) {
            if (m.channel == CH_VIDEO) log("Android Auto opened the video channel")
            if (m.channel == CH_NAV) log("Android Auto opened the turn-by-turn channel")
            if (m.channel == CH_PHONE) log("Android Auto opened the phone status channel")
            t.send(m.channel, CHANNEL_OPEN_RESPONSE, Pb().int(1, 0).toBytes(), control = true)
            return
        }
        when (m.channel) {
            CH_CONTROL -> control(t, m)
            CH_VIDEO -> video(t, m)
            CH_SYSTEM_AUDIO -> audio(t, m)
            CH_MIC -> mic(t, m)
            CH_SENSOR -> sensor(t, m)
            CH_INPUT -> if (m.id == BINDING_REQUEST) t.send(CH_INPUT, BINDING_RESPONSE, Pb().int(1, 0).toBytes())
            CH_MEDIA_STATUS -> mediaStatus(m)
            CH_NAV -> nav?.let { n ->
                // First message of each kind goes to the connection log: which turn-by-turn form this phone uses.
                if (navSeen.add(m.id)) log("Turn-by-turn: ${navName(m.id)} (0x${Integer.toHexString(m.id)})")
                runCatching { n.apply(m.id, m.pb()) }.onFailure { log("Turn-by-turn message unreadable: ${it.message}") }
            }
            CH_PHONE -> if (m.id == PHONE_STATUS) call?.let { c -> runCatching { c.apply(m.pb()) } }
        }
    }

    private fun control(t: AaTransport, m: AaMessage) {
        when (m.id) {
            VERSION_RESPONSE -> {
                val d = m.data; val o = m.offset
                val major = ((d[o].toInt() and 0xFF) shl 8) or (d[o + 1].toInt() and 0xFF)
                val minor = ((d[o + 2].toInt() and 0xFF) shl 8) or (d[o + 3].toInt() and 0xFF)
                val mismatch = m.size >= 6 && d[o + 4].toInt() != 0
                answered = true
                DebugLog.i(TAG) { "phone protocol $major.$minor${if (mismatch) " (MISMATCH)" else ""}" }
                log("Android Auto protocol $major.$minor${if (mismatch) " — version mismatch" else ""}")
                if (mismatch) throw IllegalStateException("protocol version mismatch")
                t.beginHandshake()
                t.handshakeStep(null)?.let { t.send(CH_CONTROL, SSL_HANDSHAKE, it, encrypt = false) }
            }
            SSL_HANDSHAKE -> {
                val reply = t.handshakeStep(m.data.copyOfRange(m.offset, m.data.size))
                if (reply != null && reply.isNotEmpty()) t.send(CH_CONTROL, SSL_HANDSHAKE, reply, encrypt = false)
                if (t.encrypted) {
                    log("Encryption handshake done")
                    t.send(CH_CONTROL, AUTH_COMPLETE, Pb().int(1, 0).toBytes(), encrypt = false)
                }
            }
            SERVICE_DISCOVERY_REQUEST -> {
                val req = m.pb()
                log("Android Auto asked what this head unit offers (${req.str(4).ifBlank { "phone" }} ${req.str(5)})")
                t.send(CH_CONTROL, SERVICE_DISCOVERY_RESPONSE, serviceDiscovery().toBytes())
            }
            PING_REQUEST -> t.send(CH_CONTROL, PING_RESPONSE, Pb().int(1, m.pb().long(1)).toBytes())
            NAVIGATION_FOCUS_REQUEST -> t.send(CH_CONTROL, NAVIGATION_FOCUS_RESPONSE, Pb().int(1, 2).toBytes())
            AUDIO_FOCUS_REQUEST -> {
                val state = when (m.pb().int(1)) { 4 -> 3; 2 -> 2; else -> 1 }
                t.send(CH_CONTROL, AUDIO_FOCUS_RESPONSE, Pb().int(1, state).toBytes())
            }
            SHUTDOWN_REQUEST -> {
                log("Android Auto ended the session (reason ${m.pb().int(1)})")
                runCatching { t.send(CH_CONTROL, SHUTDOWN_RESPONSE, ByteArray(0)) }
                throw IllegalStateException("phone ended the session")
            }
        }
    }

    private fun serviceDiscovery(): Pb {
        val g = geometry
        fun channel(id: Int, field: Int, body: Pb) = Pb().int(1, id).msg(field, body)
        val audioConfig = Pb().int(1, 16000).int(2, 16).int(3, 1)
        val video = Pb().int(1, 3).bool(5, true).msg(4, videoConfig(g, options.theme))
        val sensors = Pb().msg(1, Pb().int(1, SENSOR_DRIVING_STATUS)).msg(1, Pb().int(1, SENSOR_NIGHT))
            .apply { if (compat == 0) msg(1, Pb().int(1, SENSOR_SPEED)) }
        val keys = listOf(KEY_HOME, KEY_BACK, 19, 20, 21, 22, 23, KEY_SEARCH, KEY_PLAY_PAUSE, KEY_NEXT, KEY_PREVIOUS,
            KEY_MEDIA, KEY_NAVIGATION, KEY_TEL, KEY_SCROLL_WHEEL, KEY_CALL, KEY_ENDCALL)
            .filter { compat < 2 || (it != KEY_SEARCH && it != KEY_CALL && it != KEY_ENDCALL) }   // level 2: WayFindR's exact list
        val input = Pb().apply { keys.forEach { int(1, it) } }.msg(2, Pb().int(1, g.uiWidth).int(2, g.uiHeight))
        val mic = Pb().int(1, 1).msg(2, audioConfig)
        val systemAudio = Pb().int(1, 1).int(2, 2).msg(3, audioConfig).bool(5, true)
        DebugLog.i(TAG) {
            "offering ${g.mode} video 800x480, margins ${g.margins}, content insets ${g.contentInsets}, dpi ${g.dpi}" +
                " (${"%.0f".format(AaLayout.widthDp(g))} dp wide)"
        }
        return Pb()
            .msg(1, channel(CH_VIDEO, 3, video))
            .msg(1, channel(CH_SENSOR, 2, sensors))
            .msg(1, channel(CH_INPUT, 4, input))
            .msg(1, channel(CH_MIC, 5, mic))
            .msg(1, channel(CH_MEDIA_STATUS, 9, Pb()))
            .apply {
                // Navigation status service (field 8): min interval 1 s, type 2 = image codes only.
                if (nav != null && compat == 0) msg(1, channel(CH_NAV, 8, Pb().int(1, 1000).int(2, 2)))
                // Phone status service (field 10): Android Auto then sends the calls, with the caller.
                if (call != null && compat == 0) msg(1, channel(CH_PHONE, 10, Pb()))
            }
            .msg(1, channel(CH_SYSTEM_AUDIO, 3, systemAudio))
            .str(2, "OpenDash")
            .str(3, "Tripper Dash")
            .str(4, "2026")
            .str(5, "0")
            .int(6, if (options.leftSeat) 0 else 1)
            .str(7, "OpenDash")
            .str(8, "Tripper Dash bridge")
            .str(9, "1")
            .str(10, "0.1")
            .bool(11, false)
            .bool(12, false)
            .apply {
                if (compat == 0) str(14, "OpenDash")   // display_name: how Android Auto lists this head unit
                // Always: with these the redesign has no separate status bar at the top (its clock moves into the bottom
                // bar). Without them that status bar eats height, the screen drops under 480 dp and Auto/Map lose
                // the bottom bar for a side bar that falls off the dome (seen after OpenDash's own clock was removed).
                if (compat == 0) int(13, SESSION_HU_CLOCK or SESSION_HU_SIGNAL or SESSION_HU_BATTERY)
            }
    }

    private fun avSetup(t: AaTransport, channel: Int) =
        t.send(channel, AV_SETUP_RESPONSE, Pb().int(1, 2).int(2, 1).int(3, 0).toBytes())

    private fun ack(t: AaTransport, channel: Int) =
        t.send(channel, AV_MEDIA_ACK, Pb().int(1, sessions[channel] ?: 0).int(2, 1).toBytes())

    private fun sendVideoFocus(t: AaTransport) =
        t.send(CH_VIDEO, VIDEO_FOCUS_INDICATION, Pb().int(1, 1).bool(2, false).toBytes())

    private fun video(t: AaTransport, m: AaMessage) {
        when (m.id) {
            AV_SETUP_REQUEST -> { avSetup(t, CH_VIDEO); sendVideoFocus(t) }
            AV_START -> {
                sessions[CH_VIDEO] = m.pb().int(1)
                connected = true
                DebugLog.i(TAG) { "video started" }
                log("Video started")
                onStarted()
            }
            AV_STOP -> { DebugLog.i(TAG) { "video stopped after $videoFrames frames" }; log("Android Auto stopped the video") }
            VIDEO_FOCUS_REQUEST -> sendVideoFocus(t)
            AV_MEDIA_WITH_TIMESTAMP, AV_MEDIA -> {
                val skip = if (m.id == AV_MEDIA_WITH_TIMESTAMP) 8 else 0
                onVideo(m.data, m.offset + skip, m.size - skip)
                if (++videoFrames == 1L) onFirstFrame()
                ack(t, CH_VIDEO)
            }
        }
    }

    private fun onFirstFrame() {
        log("First Android Auto picture received")
        val key = when (options.launch) { "maps" -> KEY_NAVIGATION; "media" -> KEY_MEDIA; else -> return }
        // Android Auto opens its home screen first; once it has settled, open the app full screen.
        timers.schedule({ pressKey(key) }, 3, TimeUnit.SECONDS)
    }

    private fun audio(t: AaTransport, m: AaMessage) {
        when (m.id) {
            AV_SETUP_REQUEST -> avSetup(t, m.channel)
            AV_START -> sessions[m.channel] = m.pb().int(1)
            AV_MEDIA_WITH_TIMESTAMP, AV_MEDIA -> ack(t, m.channel)   // the dash has no speaker
        }
    }

    private fun mic(t: AaTransport, m: AaMessage) {
        when (m.id) {
            AV_SETUP_REQUEST -> avSetup(t, CH_MIC)
            AV_INPUT_OPEN_REQUEST -> t.send(CH_MIC, AV_INPUT_OPEN_RESPONSE, Pb().int(1, 0).int(2, 0).toBytes())
        }
    }

    private fun sensor(t: AaTransport, m: AaMessage) {
        if (m.id != SENSOR_START_REQUEST) return
        val type = m.pb().int(1)
        t.send(CH_SENSOR, SENSOR_START_RESPONSE, Pb().int(1, 0).toBytes())
        val event = when (type) {
            SENSOR_DRIVING_STATUS -> Pb().msg(13, Pb().int(1, 0))   // UNRESTRICTED
            SENSOR_NIGHT -> { val n = night(); nightSent = n; Pb().msg(10, Pb().bool(1, n)) }
            SENSOR_SPEED -> { speedStarted = true; speedEvent(lastSpeedMps) }
            else -> return
        }
        t.send(CH_SENSOR, SENSOR_EVENT, event.toBytes())
    }

    private fun mediaStatus(m: AaMessage) {
        val pb = m.pb()
        when (m.id) {
            MEDIA_METADATA -> { nowPlaying.title = pb.str(1); nowPlaying.artist = pb.str(2); nowPlaying.album = pb.str(3) }
            MEDIA_PLAYBACK -> nowPlaying.state = when (pb.int(1)) { 1 -> "change"; 2 -> "play"; 3 -> "pause"; else -> "none" }
        }
    }
}
