package com.example.opendash.data

import android.content.Context
import com.example.opendash.util.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Requests made with the user's own keys, counted per calendar month, so Settings can show
 * how close each key is to its free monthly allowance. Local estimate only (this phone).
 */
object ApiUsage {
    const val GOOGLE_TILES = "google_tiles"
    const val GOOGLE_ROUTES = "google_routes"
    const val GOOGLE_PLACES = "google_places"
    const val MAPBOX = "mapbox"

    private const val PREFS = "api_usage"
    private var prefs: android.content.SharedPreferences? = null
    private val _counts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val counts = _counts.asStateFlow()
    /** Day of month → (what → count), for the Usage chart. Stored as "d<day>:<what>". */
    private val _daily = MutableStateFlow<Map<Int, Map<String, Int>>>(emptyMap())
    val daily = _daily.asStateFlow()

    /** Approximate free monthly allowance per counter (the provider's console is the real number). */
    val FREE = mapOf(GOOGLE_TILES to 100_000, GOOGLE_ROUTES to 5_000, GOOGLE_PLACES to 10_000, MAPBOX to 100_000)
    /** Price per 1,000 past the free amount, where confirmed (Map Tiles API 2D, first paid tier). */
    val PRICE_PER_1000 = mapOf(GOOGLE_TILES to 0.60)
    /**
     * Kill switch (Settings → Maps): once a counter reaches its free monthly amount, stop calling
     * that service until the counts reset on the 1st. Callers fall back to the free options.
     */
    private var killPrefs: android.content.SharedPreferences? = null
    private val _stopAtFree = MutableStateFlow(true)
    val stopAtFree = _stopAtFree.asStateFlow()
    fun setStopAtFree(on: Boolean) { _stopAtFree.value = on; killPrefs?.edit()?.putBoolean("stop_at_free", on)?.apply() }
    /** True when [what] has used its free amount and the kill switch is on. */
    fun blocked(what: String): Boolean =
        _stopAtFree.value && (_counts.value[what] ?: 0) >= (FREE[what] ?: Int.MAX_VALUE)

    private fun today() = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH)
    private fun load(p: android.content.SharedPreferences) {
        val ints = p.all.filterValues { it is Int }.mapValues { it.value as Int }
        _counts.value = ints.filterKeys { !it.startsWith("d") }
        _daily.value = ints.filterKeys { it.startsWith("d") && ':' in it }.entries
            .groupBy({ it.key.substring(1, it.key.indexOf(':')).toInt() }, { it.key.substringAfter(':') to it.value })
            .mapValues { it.value.toMap() }
    }
    private val pending = java.util.concurrent.ConcurrentHashMap<String, Int>()
    @Volatile private var lastFlush = 0L

    private fun month() = java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.US).format(java.util.Date())

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        killPrefs = context.applicationContext.getSharedPreferences("api_limits", Context.MODE_PRIVATE)
        _stopAtFree.value = killPrefs?.getBoolean("stop_at_free", true) ?: true
        if (p.getString("month", null) != month()) p.edit().clear().putString("month", month()).commit()
        load(p)
        // Count Google tiles the app maps load too: MapLibre's HTTP client with a counting hook.
        runCatching {
            org.maplibre.android.module.http.HttpRequestUtil.setOkHttpClient(okhttp3.OkHttpClient.Builder()
                .addInterceptor { ch ->
                    val u = ch.request().url
                    val resp = ch.proceed(ch.request())
                    // Count tiles actually served by Google (cache hits never reach the network).
                    if (u.host.endsWith(".google.com") && u.encodedPath.startsWith("/vt")) GoogleTiles.reportImage(resp.code)
                    if (u.host == "tile.googleapis.com" && u.encodedPath.startsWith("/v1/2dtiles")) {
                        if (resp.isSuccessful) {
                            add(GOOGLE_TILES)
                            val n = _counts.value[GOOGLE_TILES] ?: 0
                            if (n % 100 == 1) DebugLog.i("ApiUsage") { "Google tile OK (${u.encodedPath}); $n this month" }
                        } else DebugLog.w("ApiUsage") { "Google tile HTTP ${resp.code} for ${u.encodedPath}" }
                    }
                    resp
                }.build())
        }
    }

    fun add(what: String, n: Int = 1) {
        val p = prefs ?: return
        if (p.getString("month", null) != month()) {
            p.edit().clear().putString("month", month()).apply(); _counts.value = emptyMap(); _daily.value = emptyMap()
        }
        _counts.value = _counts.value + (what to ((_counts.value[what] ?: 0) + n))
        val d = today()
        val day = _daily.value[d].orEmpty()
        _daily.value = _daily.value + (d to (day + (what to ((day[what] ?: 0) + n))))
        pending.merge(what, n, Int::plus)
        pending.merge("d$d:$what", n, Int::plus)
        val now = System.currentTimeMillis()
        if (now - lastFlush > 10_000) {   // tiles come in bursts: write prefs at most every 10 s
            lastFlush = now
            val e = p.edit()
            for (k in pending.keys.toList()) {
                pending.remove(k)
                val v = if (k.startsWith("d")) _daily.value[k.substring(1, k.indexOf(':')).toInt()]?.get(k.substringAfter(':'))
                        else _counts.value[k]
                e.putInt(k, v ?: 0)
            }
            e.apply()
        }
    }
}

/**
 * Google Map Tiles API (official, needs the user's key with "Map Tiles API" enabled).
 * A session token (valid ~2 weeks) fixes the map type/style; tiles are then plain URLs.
 * Terms: no offline storage or pre-fetching — callers keep these tiles in memory only.
 */
object GoogleTiles {
    private const val TAG = "GoogleTiles"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private data class Session(val token: String, val expiresMs: Long, val key: String)
    private val sessions = java.util.concurrent.ConcurrentHashMap<String, Session>()
    private val inFlight = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Bumps whenever a new session arrives, so maps can rebuild their style. */
    private val _version = MutableStateFlow(0)
    val version = _version.asStateFlow()

    /** Real map: a key is set AND the user picked "Real map" (not map images) in the Google tab. */
    /**
     * The Google map normally uses Google's free map images (no key). Official tiles are only a
     * FALLBACK: used when those images get blocked (HTTP 403/429), a key is set, and the free
     * tile amount isn't used up. Without a key the fallback is OpenFreeMap.
     */
    val enabled: Boolean get() = ApiKeys.googleMaps.isNotBlank() && _imagesBlocked.value &&
        !ApiUsage.blocked(ApiUsage.GOOGLE_TILES)

    private val _imagesBlocked = MutableStateFlow(false)
    /** Google is refusing the free map images right now (retried every 30 min). */
    val imagesBlocked = _imagesBlocked.asStateFlow()
    @Volatile private var imageFails = 0

    /** Report a free map-image response (app maps and dash). 5 refusals in a row = blocked. */
    fun reportImage(code: Int) {
        if (code in 200..299) { imageFails = 0; return }
        if (code != 403 && code != 429) return   // offline / server hiccup ≠ blocked
        if (++imageFails < 5 || _imagesBlocked.value) return
        _imagesBlocked.value = true; _version.value++
        DebugLog.w(TAG) { "Google map images refused (HTTP $code): falling back to " +
            if (ApiKeys.googleMaps.isNotBlank()) "official tiles" else "OpenFreeMap" }
        scope.launch {
            kotlinx.coroutines.delay(30 * 60_000L)   // try the free images again later
            imageFails = 0; _imagesBlocked.value = false; _version.value++
        }
    }

    /** Tile URL template with {z}/{x}/{y}, or null while the session is being created. */
    fun template(satellite: Boolean, night: Boolean, traffic: Boolean = false): String? {
        val key = ApiKeys.googleMaps.ifBlank { return null }
        val kind = (if (satellite) "sat" else if (night) "night" else "day") + if (traffic) "_t" else ""
        val s = sessions[kind]
        if (s != null && s.key == key && s.expiresMs > System.currentTimeMillis() + 3_600_000) {
            return "https://tile.googleapis.com/v1/2dtiles/{z}/{x}/{y}?session=${s.token}&key=$key"
        }
        if (inFlight.add(kind)) scope.launch {
            runCatching { createSession(key, kind) }
                .onSuccess {
                    sessions[kind] = it; _version.value++
                    DebugLog.i(TAG) { "Session '$kind' created, valid until ${java.util.Date(it.expiresMs)}" }
                }
                .onFailure { DebugLog.w(TAG) { "createSession($kind) failed: ${it.message}" } }
            inFlight.remove(kind)
        }
        return null
    }

    fun tileUrl(z: Int, x: Int, y: Int, night: Boolean): String? =
        template(false, night)?.replace("{z}", "$z")?.replace("{x}", "$x")?.replace("{y}", "$y")

    private fun createSession(key: String, kind: String): Session {
        val body = JSONObject().apply {
            val sat = kind.startsWith("sat")
            put("mapType", if (sat) "satellite" else "roadmap")
            put("language", "en-IN"); put("region", "IN")
            val layers = JSONArray()
            if (sat) layers.put("layerRoadmap")                   // hybrid: labels on imagery
            if (kind.endsWith("_t")) layers.put("layerTraffic")   // live traffic colours on the roads
            if (layers.length() > 0) put("layerTypes", layers)
            if (kind.startsWith("night")) put("styles", NIGHT_STYLE)
        }
        val (code, resp) = post("https://tile.googleapis.com/v1/createSession?key=${URLEncoder.encode(key, "UTF-8")}", body.toString())
        if (code != 200) error("HTTP $code ${resp.take(200)}")
        val j = JSONObject(resp)
        val exp = j.optString("expiry").toLongOrNull()?.times(1000) ?: (System.currentTimeMillis() + 7 * 86_400_000L)
        return Session(j.getString("session"), exp, key)
    }

    /** Null when the key works for map tiles, else a short reason. */
    suspend fun check(key: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val (code, resp) = post("https://tile.googleapis.com/v1/createSession?key=${URLEncoder.encode(key, "UTF-8")}",
                """{"mapType":"roadmap","language":"en-IN","region":"IN"}""")
            when {
                code == 200 -> null
                resp.contains("SERVICE_DISABLED") || resp.contains("not been used") -> "Enable \"Map Tiles API\" for this key"
                code == 400 || code == 403 -> "Key rejected (${JSONObject(resp).optJSONObject("error")?.optString("status") ?: code})"
                else -> "HTTP $code"
            }
        }.getOrElse { "No connection" }
    }

    private fun post(url: String, json: String): Pair<Int, String> {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 10_000; readTimeout = 10_000
            setRequestProperty("Content-Type", "application/json")
        }
        c.outputStream.use { it.write(json.toByteArray()) }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        c.disconnect()
        return code to text
    }

    /** Google's classic "night" map style, in Map Tiles API styler form. */
    private val NIGHT_STYLE: JSONArray get() {
        fun s(feature: String?, element: String?, color: String) = JSONObject().apply {
            feature?.let { put("featureType", it) }; element?.let { put("elementType", it) }
            put("stylers", JSONArray().put(JSONObject().put("color", color)))
        }
        return JSONArray().apply {
            put(s(null, "geometry", "#242f3e")); put(s(null, "labels.text.stroke", "#242f3e")); put(s(null, "labels.text.fill", "#746855"))
            put(s("administrative.locality", "labels.text.fill", "#d59563"))
            put(s("poi", "labels.text.fill", "#d59563"))
            put(s("poi.park", "geometry", "#263c3f")); put(s("poi.park", "labels.text.fill", "#6b9a76"))
            put(s("road", "geometry", "#38414e")); put(s("road", "geometry.stroke", "#212a37")); put(s("road", "labels.text.fill", "#9ca5b3"))
            put(s("road.highway", "geometry", "#746855")); put(s("road.highway", "geometry.stroke", "#1f2835"))
            put(s("road.highway", "labels.text.fill", "#f3d19c"))
            put(s("transit", "geometry", "#2f3948")); put(s("transit.station", "labels.text.fill", "#d59563"))
            put(s("water", "geometry", "#17263c")); put(s("water", "labels.text.fill", "#515c6d")); put(s("water", "labels.text.stroke", "#17263c"))
        }
    }
}
