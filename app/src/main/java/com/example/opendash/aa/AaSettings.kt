package com.example.opendash.aa

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the dash shows: OpenDash's own map (the original streaming) or the phone's Android Auto. */
enum class StreamMode { LEGACY, ANDROID_AUTO }

/** OpenDash's dock at the bottom of the dome in Android Auto mode. */
enum class DockMode { ALWAYS, ON_DEMAND, OFF }

/** Everything the Android Auto mode needs, read once per Android Auto connection. */
data class AaOptions(
    val layout: AaLayoutMode = AaLayoutMode.DOME,
    val shape: AaSafeShape = AaSafeShape.WIDE,
    /** Top edge of the safe area in dash px; 0 = the shape's default. */
    val safeTop: Int = 0,
    val dpi: Int = 150,   // big enough to read, small enough to leave map around the cards
    val leftSeat: Boolean = true,
    /** 0 auto, 1 light, 2 dark (UiConfig.ui_theme). */
    val theme: Int = 0,
    /** OpenDash draws the clock + battery itself and tells Android Auto not to. */
    val ownStatusStrip: Boolean = true,
    val dock: DockMode = DockMode.OFF,
    /** maps | media | none: app opened full screen once the video starts. */
    val launch: String = "maps",
    val husPort: Int = 5277,
    /** auto | server | self: how to reach Android Auto (see AaController.loop). */
    val connection: String = "auto",
    val fps: Int = 6,   // REau's full rate on the bike (dash decodes in software; 6 is proven)
    val bitrate: Int = 400_000,   // REau's ceiling on the bike; same size/fps, fewer blocky frames
    /** Keep a "continue" glyph in the dash's turn circle when not navigating: the dash only
     *  sends map-mode joystick presses while the circle shows a symbol (WayFindR finding). */
    val keepJoystickAlive: Boolean = true,
    /** "x,y" of Maps' zoom buttons in the 800x480 frame; blank = layout default (CLASSIC only). */
    val zoomIn: String = "",
    val zoomOut: String = "",
) {
    fun geometry(): AaGeometry = when (layout) {
        AaLayoutMode.CLASSIC -> AaLayout.classic(leftSeat)
        AaLayoutMode.DOME -> {
            val reserve = if (dock == DockMode.ALWAYS) AaLayout.DOCK_RESERVE else 0
            if (safeTop > 0) AaLayout.dome(dpi, shape, safeTop, reserve)
            else AaLayout.dome(dpi, shape, reserveBottom = reserve)
        }
    }

    fun zoomPoints(): Pair<Pair<Int, Int>, Pair<Int, Int>>? {
        val a = parsePoint(zoomIn); val b = parsePoint(zoomOut)
        if (a != null && b != null) return a to b
        return if (layout == AaLayoutMode.CLASSIC) AaLayout.classicZoom(leftSeat) else null
    }

    companion object {
        fun parsePoint(s: String): Pair<Int, Int>? {
            val p = s.split(",").map { it.trim() }
            if (p.size != 2) return null
            val x = p[0].toIntOrNull() ?: return null
            val y = p[1].toIntOrNull() ?: return null
            if (x !in 0 until AaLayout.SRC_W || y !in 0 until AaLayout.SRC_H) return null
            return x to y
        }
    }
}

/**
 * Settings for the streaming mode choice and the Android Auto mode. Kept apart from
 * [com.example.opendash.data.NavSettings] so the two modes never share a switch.
 */
object AaSettings {
    private const val PREFS = "android_auto"

    private val _mode = MutableStateFlow(StreamMode.LEGACY)
    val mode: StateFlow<StreamMode> = _mode.asStateFlow()

    /** Show the "Legacy or Android Auto?" choice every time the app opens. */
    private val _askOnLaunch = MutableStateFlow(true)
    val askOnLaunch: StateFlow<Boolean> = _askOnLaunch.asStateFlow()

    private val _options = MutableStateFlow(AaOptions())
    val options: StateFlow<AaOptions> = _options.asStateFlow()

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        _mode.value = runCatching { StreamMode.valueOf(p.getString("mode", null)!!) }.getOrDefault(StreamMode.LEGACY)
        _askOnLaunch.value = p.getBoolean("ask_on_launch", true)
        val d = AaOptions()
        _options.value = AaOptions(
            layout = runCatching { AaLayoutMode.valueOf(p.getString("layout", null)!!) }.getOrDefault(d.layout),
            shape = runCatching { AaSafeShape.valueOf(p.getString("shape", null)!!) }.getOrDefault(d.shape),
            safeTop = p.getInt("safe_top", d.safeTop),
            // 1.3.16: old default 110 → 180 (bigger UI on the dome); a size picked on purpose is kept.
            dpi = p.getInt("dpi", d.dpi).let { v -> val ver = p.getInt("defaults_v", 1)
                if ((v == 110 && ver < 2) || (v == 180 && ver < 3)) d.dpi else v },
            leftSeat = p.getBoolean("left_seat", d.leftSeat),
            theme = p.getInt("theme", d.theme),
            ownStatusStrip = p.getBoolean("own_status", d.ownStatusStrip),
            dock = DockMode.OFF, // shortcuts bar removed
            launch = p.getString("launch", d.launch) ?: d.launch,
            husPort = p.getInt("hus_port", d.husPort),
            connection = p.getString("connection", d.connection) ?: d.connection,
            fps = p.getInt("fps", d.fps).let { if (it == 4 && p.getInt("defaults_v", 1) < 3) d.fps else it },
            bitrate = p.getInt("bitrate", d.bitrate).let { if (it == 200_000 && p.getInt("defaults_v", 1) < 3) d.bitrate else it },
            keepJoystickAlive = p.getBoolean("keep_joystick", d.keepJoystickAlive),
            zoomIn = p.getString("zoom_in", d.zoomIn) ?: "",
            zoomOut = p.getString("zoom_out", d.zoomOut) ?: "",
        )
    }

    /** Setup level Android Auto last accepted (see AaSession.compat). */
    fun workingCompat(): Int = prefs?.getInt("compat_level", 0)?.coerceIn(0, 2) ?: 0
    fun setWorkingCompat(level: Int) { prefs?.edit()?.putInt("compat_level", level)?.apply() }

    /** How Android Auto was last reached with video: "server" or "self". */
    fun workingMethod(): String = prefs?.getString("connect_method", "self") ?: "self"
    fun setWorkingMethod(m: String) { prefs?.edit()?.putString("connect_method", m)?.apply() }

    fun setMode(m: StreamMode) {
        _mode.value = m
        prefs?.edit()?.putString("mode", m.name)?.apply()
    }

    fun setAskOnLaunch(on: Boolean) {
        _askOnLaunch.value = on
        prefs?.edit()?.putBoolean("ask_on_launch", on)?.apply()
    }

    fun update(change: (AaOptions) -> AaOptions) {
        val o = change(_options.value)
        _options.value = o
        prefs?.edit()?.apply {
            putString("layout", o.layout.name); putString("shape", o.shape.name)
            putInt("safe_top", o.safeTop); putInt("dpi", o.dpi); putBoolean("left_seat", o.leftSeat); putInt("defaults_v", 3)
            putInt("theme", o.theme); putBoolean("own_status", o.ownStatusStrip); putString("dock", o.dock.name)
            putString("launch", o.launch); putInt("hus_port", o.husPort); putString("connection", o.connection); putInt("fps", o.fps)
            putInt("bitrate", o.bitrate); putBoolean("keep_joystick", o.keepJoystickAlive)
            putString("zoom_in", o.zoomIn); putString("zoom_out", o.zoomOut)
        }?.apply()
    }
}
