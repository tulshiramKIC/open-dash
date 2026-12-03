package com.example.opendash.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Navigation preferences. [liveTraffic] controls whether the route's traffic coloring is
 * refreshed periodically while riding (a routing API call every couple of minutes) versus
 * only computed once at planning time. Off by default — turn it on once a billed API key is
 * ready, since it costs a handful of extra calls per ride.
 */
object NavSettings {
    private const val PREFS = "appearance"
    private const val KEY_LIVE_TRAFFIC = "live_traffic"
    private const val KEY_CUSTOM_TRAILS = "custom_trails_enabled"
    private const val KEY_BIKE_MARKER = "bike_marker"
    private const val KEY_MUSIC_ALWAYS = "music_always_on"
    private const val KEY_DASH_TURN_CIRCLE = "dash_turn_circle"
    private const val KEY_ROAD_NAME_ON_DASH = "road_name_on_dash"
    private const val KEY_GOOGLE_MAPS = "google_map_images"
    private const val KEY_MAP_MODE = "map_mode"
    private const val KEY_ROUTING = "routing_provider"
    private const val KEY_OLD_DASH = "dash_old_renderer"
    private const val KEY_RIDERS_ON_DASH = "riders_on_dash"

    private val _liveTraffic = MutableStateFlow(false)
    val liveTraffic = _liveTraffic.asStateFlow()

    private val _expensesEnabled = MutableStateFlow(true)
    val expensesEnabled = _expensesEnabled.asStateFlow()
    private val _garageEnabled = MutableStateFlow(true)
    val garageEnabled = _garageEnabled.asStateFlow()

    private val _customTrailsEnabled = MutableStateFlow(true)
    val customTrailsEnabled = _customTrailsEnabled.asStateFlow()

    // Dash-map rider marker style: false = arrow (fresh-install default), true = bike.
    private val _bikeMarker = MutableStateFlow(false)
    val bikeMarker = _bikeMarker.asStateFlow()

    // Now-playing banner on the dash: true = always shown while music plays,
    // false = flash for 6 s on track change / joystick skip.
    private val _musicAlwaysOn = MutableStateFlow(true)
    val musicAlwaysOn = _musicAlwaysOn.asStateFlow()

    // Turn-by-turn in the dash's own circle (big, like the RE app) instead of nothing.
    private val _dashTurnCircle = MutableStateFlow(true)
    val dashTurnCircle = _dashTurnCircle.asStateFlow()

    // While navigating, the dash's gold band shows the road name + km (true) or the dash's own
    // music widget (false). The dash can't show both: its music widget takes over the band.
    private val _roadNameOnDash = MutableStateFlow(true)
    val roadNameOnDash = _roadNameOnDash.asStateFlow()

    // Google Maps' own map pictures (unofficial) for the dash and, when online, the app maps.
    private val _googleMaps = MutableStateFlow(true)
    val googleMaps = _googleMaps.asStateFlow()

    /** App map look: 0 = Auto (night between sunset and sunrise), 1 = Day, 2 = Night. */
    /** Preferred routing provider: 0 Auto, 1 Google, 3 Mapbox. The others still take over on failure. */
    private val _routing = MutableStateFlow(0)
    val routing = _routing.asStateFlow()
    fun setRouting(context: Context, v: Int) {
        _routing.value = v
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_ROUTING, v).apply()
    }

    private val _mapMode = MutableStateFlow(0)
    val mapMode = _mapMode.asStateFlow()

    /**
     * The dash follows the chosen map: OpenFreeMap → MapLibre drawn off-screen on the GPU;
     * Google → map pictures (Google tiles). [oldDashRenderer] is the OpenFreeMap-tab fallback to
     * the picture renderer (OpenStreetMap) until MapLibre is proven on the bike. Next connect.
     */
    private val _oldDashRenderer = MutableStateFlow(false)
    val oldDashRenderer = _oldDashRenderer.asStateFlow()
    fun setOldDashRenderer(context: Context, on: Boolean) {
        _oldDashRenderer.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_OLD_DASH, on).apply()
    }
    fun mapLibreDash(): Boolean = !googleMaps.value && !oldDashRenderer.value

    /** Show group-ride riders (pins + edge badges) on the dash video. */
    private val _ridersOnDash = MutableStateFlow(true)
    val ridersOnDash = _ridersOnDash.asStateFlow()
    fun setRidersOnDash(context: Context, on: Boolean) {
        _ridersOnDash.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_RIDERS_ON_DASH, on).apply()
    }

    fun setMapMode(context: Context, mode: Int) {
        _mapMode.value = mode
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_MAP_MODE, mode).apply()
    }

    /** Google's own night styling for its map tiles (apistyle = "Night" theme: navy land,
     *  grey-blue roads, teal parks, light labels). Appended to the tile URL at night. */
    const val GOOGLE_NIGHT_APISTYLE = "s.e%3Ag%7Cp.c%3A%23ff242f3e%2Cs.e%3Al.t.f%7Cp.c%3A%23ff8f9bb0%2Cs.e%3Al.t.s%7Cp.c%3A%23ff242f3e%2Cs.t%3A21%7Cs.e%3Al.t.f%7Cp.c%3A%23ffd59563%2Cs.t%3A2%7Cs.e%3Al.t.f%7Cp.c%3A%23ffd59563%2Cs.t%3A40%7Cs.e%3Ag%7Cp.c%3A%23ff263c3f%2Cs.t%3A40%7Cs.e%3Al.t.f%7Cp.c%3A%23ff6b9a76%2Cs.t%3A3%7Cs.e%3Ag%7Cp.c%3A%23ff38414e%2Cs.t%3A3%7Cs.e%3Ag.s%7Cp.c%3A%23ff212a37%2Cs.t%3A3%7Cs.e%3Al.t.f%7Cp.c%3A%23ff9ca5b3%2Cs.t%3A49%7Cs.e%3Ag%7Cp.c%3A%23ff746855%2Cs.t%3A49%7Cs.e%3Ag.s%7Cp.c%3A%23ff1f2835%2Cs.t%3A49%7Cs.e%3Al.t.f%7Cp.c%3A%23fff3d19c%2Cs.t%3A4%7Cs.e%3Ag%7Cp.c%3A%23ff2f3948%2Cs.t%3A6%7Cs.e%3Ag%7Cp.c%3A%23ff17263c%2Cs.t%3A6%7Cs.e%3Al.t.f%7Cp.c%3A%23ff515c6d%2Cs.t%3A6%7Cs.e%3Al.t.s%7Cp.c%3A%23ff17263c"

    /** Sun below the horizon at this place right now (NOAA approximation; ±few min). */
    fun isNight(lat: Double?, lng: Double?, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (lat == null || lng == null) {
            val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            return h >= 19 || h < 6
        }
        val day = nowMs / 86_400_000.0 + 2440587.5 - 2451545.0          // days since J2000
        val n = kotlin.math.floor(day - lng / 360.0 + 0.5)
        val jStar = n + 0.0009 - lng / 360.0
        val m = Math.toRadians((357.5291 + 0.98560028 * jStar) % 360)
        val c = 1.9148 * kotlin.math.sin(m) + 0.02 * kotlin.math.sin(2 * m) + 0.0003 * kotlin.math.sin(3 * m)
        val lambda = Math.toRadians((Math.toDegrees(m) + c + 180 + 102.9372) % 360)
        val jTransit = 2451545.0 + jStar + 0.0053 * kotlin.math.sin(m) - 0.0069 * kotlin.math.sin(2 * lambda)
        val decl = kotlin.math.asin(kotlin.math.sin(lambda) * kotlin.math.sin(Math.toRadians(23.44)))
        val phi = Math.toRadians(lat)
        val cosH = (kotlin.math.sin(Math.toRadians(-0.83)) - kotlin.math.sin(phi) * kotlin.math.sin(decl)) /
            (kotlin.math.cos(phi) * kotlin.math.cos(decl))
        if (cosH > 1) return true; if (cosH < -1) return false        // polar night / day
        val h = Math.toDegrees(kotlin.math.acos(cosH)) / 360.0
        val nowJ = nowMs / 86_400_000.0 + 2440587.5
        return nowJ < jTransit - h || nowJ > jTransit + h
    }

    fun setGoogleMaps(context: Context, on: Boolean) {
        _googleMaps.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_GOOGLE_MAPS, on).apply()
    }

    fun setRoadNameOnDash(context: Context, on: Boolean) {
        _roadNameOnDash.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ROAD_NAME_ON_DASH, on).apply()
    }

    fun setDashTurnCircle(context: Context, on: Boolean) {
        _dashTurnCircle.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_DASH_TURN_CIRCLE, on).apply()
    }

    fun setMusicAlwaysOn(context: Context, on: Boolean) {
        _musicAlwaysOn.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_MUSIC_ALWAYS, on).apply()
    }

    fun init(context: Context) {
        com.example.opendash.dash.nav.OfflineRouter.init(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _liveTraffic.value = prefs.getBoolean(KEY_LIVE_TRAFFIC, false)
        _customTrailsEnabled.value = prefs.getBoolean(KEY_CUSTOM_TRAILS, true)
        _expensesEnabled.value = prefs.getBoolean("expenses_enabled", true)
        _garageEnabled.value = prefs.getBoolean("garage_enabled", true)
        _bikeMarker.value = prefs.getBoolean(KEY_BIKE_MARKER, false)
        _musicAlwaysOn.value = prefs.getBoolean(KEY_MUSIC_ALWAYS, true)
        _dashTurnCircle.value = prefs.getBoolean(KEY_DASH_TURN_CIRCLE, true)
        _roadNameOnDash.value = prefs.getBoolean(KEY_ROAD_NAME_ON_DASH, true)
        _googleMaps.value = prefs.getBoolean(KEY_GOOGLE_MAPS, true)
        _mapMode.value = prefs.getInt(KEY_MAP_MODE, 0)
        _routing.value = prefs.getInt(KEY_ROUTING, 0)
        ApiUsage.init(context)
        _oldDashRenderer.value = prefs.getBoolean(KEY_OLD_DASH, false)
        _ridersOnDash.value = prefs.getBoolean(KEY_RIDERS_ON_DASH, true)
    }

    fun setLiveTraffic(context: Context, on: Boolean) {
        _liveTraffic.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LIVE_TRAFFIC, on).apply()
    }

    fun setExpensesEnabled(context: Context, on: Boolean) {
        _expensesEnabled.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("expenses_enabled", on).apply()
    }

    fun setGarageEnabled(context: Context, on: Boolean) {
        _garageEnabled.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("garage_enabled", on).apply()
    }

    fun setCustomTrailsEnabled(context: Context, on: Boolean) {
        _customTrailsEnabled.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_CUSTOM_TRAILS, on).apply()
    }

    fun setBikeMarker(context: Context, on: Boolean) {
        _bikeMarker.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BIKE_MARKER, on).apply()
    }
}
