package com.example.opendash.dash

import com.example.opendash.dash.protocol.DashCommands
import com.example.opendash.dash.protocol.K1GPacket
import com.example.opendash.util.DebugLog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DashState { IDLE, CONNECTING, AUTHENTICATING, READY, STREAMING, ERROR }

/**
 * Tripper Dash session, sequenced to match better-dash (tripper_app_like_nav.py):
 *   1. Open sockets (RX :2002 bound first).
 *   2. Send initial burst on :2000 (includes q3c.e request-auth).
 *   3. RX loop ingests 07 00 / 07 03 → sends q3c.d → waits for 07 01 01.
 *   4. Nav entry: route-card ×4 → projectionFrame → z2 (once) → route-card.
 *   5. Start RTP + 4 Hz projection heartbeat + 1 Hz route-card keep-alive.
 * The RX loop runs the WHOLE time, answering auth, 09 06 IDR-decoded acks,
 * and 09 00 button events.
 */
class DashSession(private val scope: CoroutineScope) {
    companion object {
        private const val TAG           = "DashSession"
        private const val AUTH_TIMEOUT  = 15_000L
        private const val BURST_PAUSE   = 20L
        private const val PROJ_HB_MS     = 250L   // 4 Hz
        private const val ROUTE_CARD_MS  = 1_000L // 1 Hz keep-alive
        private const val HOSTNAME       = "OpenDash"
        private const val BURST_RESEND_MS = 3_000L  // re-ask a still-booting dash (dash-nav)
        private const val WATCHDOG_MS     = 6_000L  // no RX this long after the first ack → link dead
        private const val MEDIA_REFRESH_MS = 5_000L
    }

    private val _state = MutableStateFlow(DashState.IDLE)
    val state = _state.asStateFlow()

    private var socket: DashSocket? = null
    private var auth: DashAuth? = null
    @Volatile private var authConfirmed = false
    @Volatile private var authRetries = 0

    var onButton: ((Byte) -> Unit)? = null
    var onError:  ((String) -> Unit)? = null

    @Volatile var destinationName: String = "OpenDash"

    private var sessionJob: Job? = null
    private var rxJob: Job? = null
    private var projHbJob: Job? = null
    private var routeCardJob: Job? = null
    private var heartbeatJob: Job? = null
    private var navInfoJob: Job? = null
    private var mediaInfoJob: Job? = null

    @Volatile private var mediaTitle: String? = null
    @Volatile private var mediaAlbum = ""
    @Volatile private var mediaArtist = ""
    @Volatile private var mediaPlaying = false
    @Volatile private var callerName: String? = null

    // Link health (dash-nav parity): RX watchdog + frame-ack counter for adaptive fps.
    @Volatile private var keyReceived = false
    /** type:sub of every TLV the dash sent this session (firmware fingerprint). */
    private val seenTlvs = java.util.Collections.synchronizedSortedSet(java.util.TreeSet<String>())
    @Volatile private var lastRxMs = 0L
    @Volatile private var firstAckMs = 0L
    private val acks = java.util.concurrent.atomic.AtomicLong(0)
    /** Frame-decoded acks (09 06 + 09 04) received this session; the frame-rate controller diffs it. */
    val ackCount: Long get() = acks.get()

    /** Draw the dash's own turn circle too? Off by default: the turn is drawn in our video,
     *  and dash-nav found the native glyph duplicates/goes stale. */
    @Volatile var dashTurnCircle = false
    /** Turn-circle glyph while not navigating. Android Auto mode sets a "continue" arrow here:
     *  the dash only sends map-mode joystick presses while the circle shows a symbol. */
    @Volatile var idleGlyph = DashCommands.GLYPH_NONE

    /** While navigating, keep the gold band for the road name (true) instead of the dash's
     *  music widget, which would take it over (false). */
    @Volatile var roadNameOnDash = true

    fun updateNowPlaying(title: String?, album: String, artist: String, playing: Boolean = true) {
        mediaTitle = title?.takeIf { it.isNotBlank() }
        mediaAlbum = album
        mediaArtist = artist
        mediaPlaying = playing
    }

    fun updateCall(caller: String?) {
        callerName = caller?.takeIf { it.isNotBlank() }
    }

    // Live nav-info pushed to the dash bubble at ~1 Hz (set by NavEngine output).
    @Volatile private var navManeuver = DashCommands.NAV_MANEUVER_CONTINUE
    @Volatile private var navPrimaryDist = 0
    @Volatile private var navPrimaryUnit = DashCommands.NAV_UNIT_METERS
    @Volatile private var navTotalDist = 0
    @Volatile private var navTotalUnit = DashCommands.NAV_UNIT_METERS
    @Volatile private var navEta: String? = null
    @Volatile private var navActive = false
    @Volatile private var navChromeEnabled = false

    /** Push the latest turn-by-turn figures; sent to the dash at 1 Hz. */
    fun updateNavInfo(
        maneuver: Int, primaryDist: Int, primaryUnit: Int,
        totalDist: Int, totalUnit: Int, etaHHMM: String? = null,
    ) {
        navManeuver = maneuver
        navPrimaryDist = primaryDist
        navPrimaryUnit = primaryUnit
        navTotalDist = totalDist
        navTotalUnit = totalUnit
        navEta = etaHHMM
        navActive = true
        navChromeEnabled = true
    }

    /**
     * Route card with the LIVE nav figures patched in. The template's captured
     * values (7.9 km / glyph 0x3C / ETA 03:03) must never reach the dash once
     * real guidance is running — the card repeats at 1 Hz and would stomp the
     * activeNavPacket numbers every second.
     */
    private fun liveRouteCard(projectionOn: Boolean): ByteArray = when {
        // Idle (wallpaper / free roam): the card is still required — the dash drops
        // projection without it — but blank: no title, no glyph, 0 km.
        !navChromeEnabled -> DashCommands.routeCard("", projectionOn, maneuver = idleGlyph, totalDist = 0)
        navActive -> DashCommands.routeCard(
            destinationName, projectionOn,
            maneuver = if (dashTurnCircle) navManeuver else DashCommands.GLYPH_NONE,
            primaryUnit = navPrimaryUnit,
            totalDist = navTotalDist,
            totalUnit = navTotalUnit,
            etaHHMM = navEta,
        )
        else -> DashCommands.routeCard(destinationName, projectionOn, maneuver = DashCommands.GLYPH_NONE)
    }

    // ── Public API ────────────────────────────────────────────────────────

    fun connect(ssid: String, network: android.net.Network? = null) {
        if (_state.value != DashState.IDLE && _state.value != DashState.ERROR) return
        DebugLog.i(TAG) { "connect() — ssid='$ssid' network=$network" }
        sessionJob = scope.launch(Dispatchers.IO) { runSession(ssid, network) }
    }

    fun startStreaming() {
        if (_state.value != DashState.READY) return
        _state.value = DashState.STREAMING
        // Projection heartbeat is always needed. Route-card/nav-info keepalives are
        // only for active navigation; idle wallpaper mode should stay chrome-free.
        launchProjectionHeartbeat()
        launchRouteCardKeepAlive()
        launchNavInfo()
        launchMediaInfo()
    }

    fun sendRtp(packet: ByteArray) { socket?.sendRtp(packet) }

    /** Re-assert map projection (same as the compass button / digital-mode switch). */
    fun reassertProjection() {
        scope.launch(Dispatchers.IO) { runCatching { socket?.send(DashCommands.projectionFrame()) } }
    }

    /** Swap the route-card title — the text in the dash's olive banner under the video —
     *  without resetting nav state. Used for per-step guidance ("towards Bypass Rd"),
     *  matching the RE app's behavior. The 1 Hz keepalive would pick the new title up
     *  anyway; push one card now so the banner flips with the step, not a second later. */
    fun updateGuidanceText(text: String) {
        val t = text.trim()
        if (t.isEmpty() || t == destinationName) return
        destinationName = t
        if (_state.value == DashState.READY || _state.value == DashState.STREAMING) {
            scope.launch(Dispatchers.IO) { socket?.send(liveRouteCard(projectionOn = true)) }
        }
    }

    /** Guidance ended: back to the idle card (no turn figures). */
    fun clearNavInfo() {
        navActive = false
        navChromeEnabled = false
    }

    fun updateRouteCard(name: String) {
        destinationName = name.ifBlank { "OpenDash" }
        navActive = false   // new destination — old figures are stale until the next updateNavInfo
        navChromeEnabled = destinationName != "OpenDash"
        // Nav and idle both just swap the card (dash-nav never toggles projection off/on).
        if (_state.value == DashState.READY || _state.value == DashState.STREAMING) {
            scope.launch(Dispatchers.IO) { socket?.send(liveRouteCard(projectionOn = true)) }
        }
    }

    fun disconnect() {
        // Cancel the session coroutine FIRST so it can't race past auth and flip state to
        // READY after we tear down (which would re-trigger streaming on a dead socket).
        sessionJob?.cancel(); sessionJob = null
        com.example.opendash.data.ConnectionHealth.clearAll()
        rxJob?.cancel(); projHbJob?.cancel(); routeCardJob?.cancel(); heartbeatJob?.cancel()
        navInfoJob?.cancel(); mediaInfoJob?.cancel()
        navActive = false
        navChromeEnabled = false
        socket?.let {
            runCatching { it.send(DashCommands.projectionStop()) }
            runCatching { it.send(DashCommands.projectionOff()) }
            it.close()
        }
        socket = null
        _state.value = DashState.IDLE
        DebugLog.i(TAG) { "Disconnected" }
    }

    // ── Internal ──────────────────────────────────────────────────────────

    private suspend fun runSession(ssid: String, network: android.net.Network? = null) {
        try {
            _state.value = DashState.CONNECTING
            val sock = try {
                DashSocket(network).also { socket = it }
            } catch (e: java.net.BindException) {
                fail("Port ${DashSocket.RX_PORT}/${DashSocket.CTRL_PORT} in use (${e.message})")
                return
            }

            auth = DashAuth(ssid)
            authConfirmed = false
            authRetries = 0
            keyReceived = false
            seenTlvs.clear()
            com.example.opendash.data.DashFirmware.reportedThisSession = false
            lastRxMs = 0L; firstAckMs = 0L; acks.set(0)
            mediaSentKey = null; mediaSentAt = 0L

            // RX loop MUST be running before the burst (early pubkey + no ICMP).
            launchReceiveLoop(sock)

            _state.value = DashState.AUTHENTICATING
            DebugLog.i(TAG) { "Sending initial burst…" }
            suspend fun burst() { for (pkt in DashCommands.initialBurst(HOSTNAME)) { sock.send(pkt); delay(BURST_PAUSE) } }
            burst()

            DebugLog.i(TAG) { "Waiting up to ${AUTH_TIMEOUT}ms for auth (07 01 01)…" }
            val deadline = System.currentTimeMillis() + AUTH_TIMEOUT
            var lastBurst = System.currentTimeMillis()
            while (!authConfirmed && System.currentTimeMillis() < deadline) {
                delay(100)
                // A dash that's still booting (ignition just on) ignores early packets: ask again.
                if (!keyReceived && System.currentTimeMillis() - lastBurst > BURST_RESEND_MS) {
                    DebugLog.i(TAG) { "No key yet — resending start burst" }
                    burst(); lastBurst = System.currentTimeMillis()
                }
            }

            if (!authConfirmed) {
                fail(if (lastRxMs == 0L) "No answer from the dash (is the bike on?)"
                     else "Auth timed out — no 07 01 01 from dash. Check SSID matches '$ssid'.")
                return
            }
            DebugLog.i(TAG) { "Authenticated ✓" }
            // Status heartbeat + clock only once authenticated (dash-nav order).
            launchStatusHeartbeat(sock)

            // Always the full nav entry — VDash/real dash only enable projection after it.
            enterNavMode(sock)
            _state.value = DashState.READY
            DebugLog.i(TAG) { "READY ✓" }
            // Ask the cluster for its firmware version (same request the RE app sends on connect).
            scope.launch(Dispatchers.IO) {
                repeat(3) {
                    if (com.example.opendash.data.DashFirmware.reportedThisSession) return@launch
                    runCatching { sock.send(DashCommands.swVersionRequest()) }
                    delay(2_000)
                }
            }
            // Firmware fingerprint: RSA size + message types seen in the first 15 s.
            scope.launch {
                delay(15_000)
                if (_state.value != DashState.READY && _state.value != DashState.STREAMING) return@launch
                val types = synchronized(seenTlvs) { seenTlvs.joinToString(",") }
                com.example.opendash.data.DashFirmware.record("RSA-${auth?.keyBits ?: 0} [$types]")
            }

        } catch (e: Exception) {
            DebugLog.e(TAG, { "Session error" }, e)
            fail("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * Nav entry in the exact phone order (nav_open_ok.pcap):
     *   route-card ×4 (establishes destination) → projectionFrame
     *   → z2 once → route-card confirmation.
     */
    private suspend fun enterNavMode(sock: DashSocket) {
        sock.send(DashCommands.navContext()); delay(40)
        sock.send(DashCommands.emptyLists()); delay(40)

        repeat(4) {
            sock.send(liveRouteCard(projectionOn = false))
            delay(if (it < 1) 100 else 500)
        }
        sock.send(DashCommands.projectionFrame()); delay(60)
        sock.send(DashCommands.navPlaceholder()); delay(10)
        sock.send(DashCommands.navStart()); delay(40)                 // z2, ONCE
        sock.send(liveRouteCard(projectionOn = true))
        DebugLog.i(TAG) { "Nav mode kick sent" }
    }

    private fun launchReceiveLoop(sock: DashSocket) {
        rxJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                val pkt = try {
                    sock.receive()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Link dropped (EBADF/ENETUNREACH) — end the loop cleanly instead of
                    // crashing the app; DashWifiManager handles reconnect.
                    DebugLog.w(TAG) { "RX loop stopped — socket error: ${e.message}" }
                    onError?.invoke("Lost connection to dash")
                    break
                } ?: continue
                dispatchIncoming(pkt, sock)
            }
        }
    }

    private fun dispatchIncoming(pkt: ByteArray, sock: DashSocket) {
        lastRxMs = System.currentTimeMillis()
        val tlvs = K1GPacket.parseIncoming(pkt)
        // Dump the full raw packet for anything that ISN'T just the per-frame decode
        // acks (09 06 55 / 09 04 55) — those fire ~8×/s and would drown the log. This
        // captures joystick events, telemetry, and any unknown TLV in full hex so a
        // single `adb logcat -s DashSession` session is enough to reverse the protocol.
        val onlyAcks = tlvs.isNotEmpty() && tlvs.all {
            it.type == 0x09 && (it.sub == 0x06 || it.sub == 0x04) &&
                it.value.firstOrNull()?.toInt() == 0x55
        }
        if (!onlyAcks) DebugLog.i(TAG) { "RX RAW (${pkt.size}B): ${pkt.toHexFull()}" }
        for (tlv in tlvs) {
            if (tlv.type != 0x09 || tlv.sub != 0x00) seenTlvs.add("%02X%02X".format(tlv.type, tlv.sub))
            // ── Auth (07 xx) ──
            if (tlv.type == 0x07) {
                when (val ev = auth?.ingest(tlv)) {
                    is AuthEvent.SendKey -> {
                        keyReceived = true
                        DebugLog.i(TAG) { "Got RSA pubkey — sending q3c.d" }
                        sock.send(ev.packet)
                    }
                    AuthEvent.Confirmed -> { authConfirmed = true }
                    AuthEvent.Rejected -> {
                        authRetries++
                        DebugLog.w(TAG) { "Auth rejected — retry #$authRetries" }
                        auth?.reset()
                        if (authRetries <= 5) sock.send(DashCommands.authRequest())
                    }
                    else -> {}
                }
                continue
            }
            // ── 09 06 55: per-IDR frame-decoded notify → mandatory q3c.L2 ──
            if (tlv.type == 0x09 && tlv.sub == 0x06 &&
                tlv.value.firstOrNull()?.toInt() == 0x55
            ) {
                sock.send(DashCommands.frameDecodedIdr())
                acks.incrementAndGet()
                if (firstAckMs == 0L) firstAckMs = System.currentTimeMillis()
                continue
            }
            // ── 09 04 55: P-frame decoded → q3c.K2 ──
            if (tlv.type == 0x09 && tlv.sub == 0x04 &&
                tlv.value.firstOrNull()?.toInt() == 0x55
            ) {
                sock.send(DashCommands.frameDecodedP())
                acks.incrementAndGet()
                continue
            }
            // ── 09 07: dash display mode. 55 = analog (no map shown), AA = digital. The RE app
            //    pauses guidance in analog and re-enters navigation on digital (yfm.O / m9). ──
            if (tlv.type == 0x09 && tlv.sub == 0x07 && tlv.value.isNotEmpty()) {
                val analog = (tlv.value[0].toInt() and 0xFF) == 0x55
                DebugLog.i(TAG) { "DASH MODE 09 07 → ${if (analog) "ANALOG (map hidden)" else "DIGITAL"}" }
                if (analog) {
                    com.example.opendash.data.ConnectionHealth.set(com.example.opendash.data.ConnectionHealth.ANALOG,
                        "Dash is in analog mode", "Switch the dash to digital mode to see the map")
                } else {
                    com.example.opendash.data.ConnectionHealth.clear(com.example.opendash.data.ConnectionHealth.ANALOG)
                    sock.send(DashCommands.projectionFrame())   // bring the map straight back
                }
                continue
            }
            // ── 09 00: button / joystick event → echo ack + notify UI ──
            if (tlv.type == 0x09 && tlv.sub == 0x00 && tlv.value.isNotEmpty()) {
                val btn = tlv.value.last()  // 0900 0001 <code>
                DebugLog.i(TAG) { "JOYSTICK 09 00 → code 0x${(btn.toInt() and 0xFF).toString(16).uppercase()}  full=${tlv.value.toHexFull()}" }
                sock.send(DashCommands.buttonAck(btn))
                // Compass button: dash-nav re-asserts projection so the map comes straight back.
                if (btn == DashCommands.BTN_22) sock.send(DashCommands.projectionFrame())
                scope.launch(Dispatchers.Main) { onButton?.invoke(btn) }
                continue
            }
            // ── 0F: vehicle-secure telemetry (AES-256-CBC under the session key,
            //    IV = first 16 bytes). This is the dash's instrument-cluster data
            //    (likely trip/odo/fuel/speed/temp). The better-dash reference only
            //    logs these as ciphertext — we actually DECRYPT with our session key
            //    and log the plaintext for field-mapping (P1b). It arrives over our
            //    own session, so plain `adb logcat -s DashSession` captures it — no
            //    root, no monitor mode. ──
            if (tlv.type == 0x0F) {
                val key = auth?.sessionKey
                val plain = key?.let { aesDecryptCbc(tlv.value, it) }
                DebugLog.i(TAG) { "DASH TELEMETRY 0F sub=0x%02X enc(%dB)=%s  dec=%s".format(
                    tlv.sub, tlv.value.size, tlv.value.toHexFull(),
                    plain?.toHexFull() ?: "<key=${key != null}; decrypt failed>") }
                // 0F 0A = firmware ("FOTA") version, sent unasked after auth. RE app (yfm.o0):
                // UTF-8 text, drop the first 4 chars, split into pairs, join with "." → e.g. 11.63.
                if (tlv.sub == 0x0A && plain != null) {
                    val txt = String(plain, Charsets.UTF_8).trim { it <= ' ' || it == '\u0000' }
                    val ver = txt.drop(4).chunked(2).joinToString(".")
                    DebugLog.i(TAG) { "FIRMWARE 0F 0A text='$txt' → $ver" }
                    if (ver.isNotBlank()) com.example.opendash.data.DashFirmware.reported(ver)
                }
                continue
            }
            // ── 0B 02: software-version answer (see DashCommands.swVersionRequest) ──
            if (tlv.type == 0x0B && tlv.sub == 0x02) {
                val v = tlv.value
                DebugLog.i(TAG) { "SW VERSION 0B 02 (${v.size}B): ${v.toHexFull()}" }
                if (v.isNotEmpty() && (v[0].toInt() and 0xFF) == 0xAA) {
                    fun d(i: Int) = v.getOrNull(i)?.toInt()?.minus('0'.code)?.takeIf { it in 0..9 }
                    val parts = (0 until (v.size - 2) / 8).map { k ->
                        val o = 2 + 8 * k
                        val raw = String(v.copyOfRange(o, o + 8), Charsets.ISO_8859_1).filter { it in ' '..'~' }
                        val maj = d(o + 3)?.let { a -> d(o + 4)?.let { b -> a * 10 + b } }
                        val min = d(o + 6)?.let { a -> d(o + 7)?.let { b -> a * 10 + b } }
                        Triple(raw, maj, min)
                    }
                    parts.forEachIndexed { k, (raw, maj, min) -> DebugLog.i(TAG) { "  partition $k: '$raw' → $maj.$min" } }
                    parts.getOrNull(1)?.let { (_, maj, min) ->
                        if (maj != null && min != null)
                            com.example.opendash.data.DashFirmware.reported("%d.%02d".format(maj, min))
                    }
                } else DebugLog.w(TAG) { "SW version request refused/pending" }
                continue
            }
            // ── 0C xx: dash → app telemetry (trip/odo/fuel/temp — P1b) ──
            if (tlv.type == 0x0C) {
                DebugLog.i(TAG) { "DASH TELEMETRY 0C sub=0x%02X (%dB) val=%s"
                    .format(tlv.sub, tlv.value.size, tlv.value.toHexFull()) }
                continue
            }
            // Log every OTHER incoming event (e.g. joystick in nav view, or the dash's
            // 'exit navigation' selection) in FULL so its TLV can be identified + mapped.
            DebugLog.i(TAG) { "DASH EVENT type=0x%02X sub=0x%02X (%dB) val=%s"
                .format(tlv.type, tlv.sub, tlv.value.size, tlv.value.toHexFull()) }
        }
    }

    private fun launchStatusHeartbeat(sock: DashSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            var n = 0
            while (isActive) {
                runCatching { sock.send(DashCommands.heartbeat()) }
                // Keep the dash clock correct — it only shows what the phone feeds it.
                if (n++ % 30 == 0) runCatching { sock.send(DashCommands.timeSync()) }
                delay(1_000)
            }
        }
    }

    private fun launchProjectionHeartbeat() {
        projHbJob?.cancel()
        projHbJob = scope.launch(Dispatchers.IO) {
            while (isActive && _state.value == DashState.STREAMING) {
                socket?.send(DashCommands.projectionFrame())
                // Watchdog: once the dash has acked a frame, silence means the link is dead
                // even if Wi-Fi still looks up. Fail so the view-model reconnects.
                if (firstAckMs > 0 && System.currentTimeMillis() - lastRxMs > WATCHDOG_MS) {
                    fail("The dash stopped answering")
                    break
                }
                delay(PROJ_HB_MS)
            }
        }
    }

    private fun launchRouteCardKeepAlive() {
        routeCardJob?.cancel()
        routeCardJob = scope.launch(Dispatchers.IO) {
            while (isActive && _state.value == DashState.STREAMING) {
                // Always — idle too (blank card). The dash drops projection without it.
                socket?.send(liveRouteCard(projectionOn = true))
                delay(ROUTE_CARD_MS)
            }
        }
    }

    private fun launchNavInfo() {
        navInfoJob?.cancel()
        navInfoJob = scope.launch(Dispatchers.IO) {
            while (isActive && _state.value == DashState.STREAMING) {
                if (dashTurnCircle && navChromeEnabled && navActive) {
                    socket?.send(
                        DashCommands.activeNavPacket(
                            maneuver = navManeuver,
                            primaryDist = navPrimaryDist,
                            primaryUnit = navPrimaryUnit,
                            totalDist = navTotalDist,
                            totalUnit = navTotalUnit,
                        )
                    )
                }
                delay(ROUTE_CARD_MS)
            }
        }
    }

    private fun launchMediaInfo() {
        mediaInfoJob?.cancel()
        mediaInfoJob = scope.launch(Dispatchers.IO) {
            var previousCaller: String? = null
            while (isActive && _state.value == DashState.STREAMING) {
                val caller = callerName
                when {
                    caller != null -> runCatching { socket?.send(DashCommands.callNotify(caller)) }
                    previousCaller != null -> runCatching { socket?.send(DashCommands.callClear()) }
                }
                previousCaller = caller
                runCatching { sendMedia() }
                delay(ROUTE_CARD_MS)
            }
        }
    }

    @Volatile private var mediaSentKey: String? = null
    @Volatile private var mediaSentAt = 0L

    /** Music widget (dash-nav): on + playing + track on change and every 5 s; off when gone. */
    private fun sendMedia() {
        val sock = socket ?: return
        // While a route is running the gold band must show the road + km, and the dash's
        // music widget would take it over — so it's only used off-route. (The song still
        // shows in our own music label in the video.)
        val title = mediaTitle?.takeIf { !(navChromeEnabled && roadNameOnDash) }
        if (title == null) {
            if (mediaSentKey != null) { sock.send(DashCommands.musicActive(false)); mediaSentKey = null }
            return
        }
        val key = "$title\u0000$mediaAlbum\u0000$mediaArtist\u0000$mediaPlaying"
        val now = System.currentTimeMillis()
        if (key == mediaSentKey && now - mediaSentAt < MEDIA_REFRESH_MS) return
        sock.send(DashCommands.musicActive(true))
        sock.send(DashCommands.musicPlaying(mediaPlaying))
        sock.send(DashCommands.nowPlaying(title, mediaAlbum, mediaArtist))
        mediaSentKey = key; mediaSentAt = now
    }

    private fun fail(msg: String) {
        DebugLog.e(TAG, { "ERROR — $msg" })
        rxJob?.cancel(); heartbeatJob?.cancel(); mediaInfoJob?.cancel()
        projHbJob?.cancel(); routeCardJob?.cancel(); navInfoJob?.cancel()
        socket?.close(); socket = null
        _state.value = DashState.ERROR
        onError?.invoke(msg)
    }

    /** Full hex dump (no truncation) — used for protocol-capture logging. */
    private fun ByteArray.toHexFull(): String =
        joinToString(" ") { "%02X".format(it) }

    /** AES-256-CBC/PKCS5 decrypt of an [iv(16) ‖ ciphertext] blob under the session key. */
    private fun aesDecryptCbc(ivAndCt: ByteArray, key: ByteArray): ByteArray? = runCatching {
        if (ivAndCt.size <= 16) return null
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            javax.crypto.Cipher.DECRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.IvParameterSpec(ivAndCt.copyOfRange(0, 16)),
        )
        cipher.doFinal(ivAndCt.copyOfRange(16, ivAndCt.size))
    }.getOrNull()
}
