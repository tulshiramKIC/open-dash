package com.example.opendash.dash.nav

import android.content.Context
import com.example.opendash.util.DebugLog
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Offline routing with BRouter (MIT, official v1.7.8 jar in app/libs). Runs on the phone from
 * per-region "segment" files (5°×5° tiles, *.rd5) downloaded with Offline maps. Used by
 * [Router] when online routing fails (no signal / no key). Profile: BRouter's car-fast.
 */
object OfflineRouter {
    private const val TAG = "OfflineRouter"
    private const val SEGMENTS_URL = "https://brouter.de/brouter/segments4/"
    @Volatile private var app: Context? = null

    fun init(context: Context) { if (app == null) app = context.applicationContext }

    private fun dir(ctx: Context) = File(ctx.filesDir, "brouter").apply { mkdirs() }
    fun segmentsDir(ctx: Context) = File(dir(ctx), "segments4").apply { mkdirs() }

    /** car-fast.brf + lookups.dat must sit together (BRouter reads lookups from the profile dir). */
    private fun profile(ctx: Context): File {
        val pDir = File(dir(ctx), "profiles2").apply { mkdirs() }
        for (n in listOf("car-fast.brf", "lookups.dat")) {
            val f = File(pDir, n)
            if (!f.exists()) ctx.assets.open("brouter/$n").use { i -> f.outputStream().use { i.copyTo(it) } }
        }
        return File(pDir, "car-fast.brf")
    }

    /** Segment tile file name for a point, e.g. E70_N15.rd5 (south-west corner, 5° grid). */
    fun tileName(lat: Double, lng: Double): String {
        val lon5 = Math.floorDiv(Math.floor(lng).toInt(), 5) * 5
        val lat5 = Math.floorDiv(Math.floor(lat).toInt(), 5) * 5
        val ew = if (lon5 < 0) "W${-lon5}" else "E$lon5"
        val ns = if (lat5 < 0) "S${-lat5}" else "N$lat5"
        return "${ew}_$ns.rd5"
    }

    /** All tiles covering a bounding box. */
    fun tilesFor(south: Double, west: Double, north: Double, east: Double): List<String> {
        val out = linkedSetOf<String>()
        var lat = Math.floor(south / 5) * 5
        while (lat <= north) {
            var lon = Math.floor(west / 5) * 5
            while (lon <= east) { out += tileName(lat, lon); lon += 5 }
            lat += 5
        }
        return out.toList()
    }

    fun hasTile(ctx: Context, name: String) = File(segmentsDir(ctx), name).let { it.exists() && it.length() > 0 }

    /** Download missing routing tiles (blocking; call off the main thread). Returns tiles fetched. */
    fun downloadTiles(ctx: Context, tiles: List<String>, onProgress: (String) -> Unit = {}): Int {
        var n = 0
        for (t in tiles) {
            if (hasTile(ctx, t)) continue
            onProgress(t)
            val tmp = File(segmentsDir(ctx), "$t.part"); val dst = File(segmentsDir(ctx), t)
            runCatching {
                val c = URL(SEGMENTS_URL + t).openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", "OpenDash/1.0 (personal Android dash-navigation app)")
                c.connectTimeout = 15_000; c.readTimeout = 60_000
                if (c.responseCode == 200) {
                    c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                    if (tmp.renameTo(dst)) n++
                } else DebugLog.w(TAG) { "Tile $t: HTTP ${c.responseCode}" }
                c.disconnect()
            }.onFailure { tmp.delete(); DebugLog.w(TAG) { "Tile $t failed: ${it.message}" } }
        }
        return n
    }

    /** Route offline, or null if the needed tiles aren't downloaded / BRouter finds nothing. */
    fun route(from: GeoPoint, to: GeoPoint, stops: List<GeoPoint> = emptyList()): Route? {
        val ctx = app ?: return null
        val pts = listOf(from) + stops + to
        if (pts.any { !hasTile(ctx, tileName(it.lat, it.lng)) }) {
            DebugLog.w(TAG) { "No offline routing data for this area" }
            return null
        }
        return runCatching {
            val rc = btools.router.RoutingContext().apply {
                localFunction = profile(ctx).absolutePath
                turnInstructionMode = 1   // compute turn hints
            }
            val wps = pts.mapIndexed { i, p ->
                btools.router.OsmNodeNamed().apply {
                    name = "via$i"; ilon = ((p.lng + 180.0) * 1e6).toInt(); ilat = ((p.lat + 90.0) * 1e6).toInt()
                }
            }
            val engine = btools.router.RoutingEngine(null, null, segmentsDir(ctx), wps, rc)
            engine.quite = true
            engine.doRun(30_000)
            val track = engine.foundTrack ?: run {
                DebugLog.w(TAG) { "BRouter: ${engine.errorMessage}" }; return null
            }
            toRoute(track)
        }.onFailure { DebugLog.e(TAG, { "BRouter failed" }, it) }.getOrNull()
    }

    private fun toRoute(track: btools.router.OsmTrack): Route {
        val geometry = track.nodes.map { GeoPoint(it.iLat / 1e6 - 90.0, it.iLon / 1e6 - 180.0) }
        val cum = DoubleArray(geometry.size)
        for (i in 1 until geometry.size) cum[i] = cum[i - 1] + GeoPoint.distMeters(geometry[i - 1], geometry[i])
        val maneuvers = mutableListOf<Maneuver>()
        // VoiceHint fields are package-private: read cmd + indexInTrack reflectively.
        runCatching {
            val hints = track.voiceHints ?: return@runCatching
            val list = btools.router.VoiceHintList::class.java.getDeclaredField("list").apply { isAccessible = true }
                .get(hints) as List<*>
            val hc = Class.forName("btools.router.VoiceHint")
            val fCmd = hc.getDeclaredField("cmd").apply { isAccessible = true }
            val fIdx = hc.getDeclaredField("indexInTrack").apply { isAccessible = true }
            fun const(n: String) = hc.getDeclaredField(n).apply { isAccessible = true }.getInt(null)
            val map = mapOf(
                const("TL") to ManeuverType.TURN_LEFT, const("TR") to ManeuverType.TURN_RIGHT,
                const("TSLL") to ManeuverType.SLIGHT_LEFT, const("TSLR") to ManeuverType.SLIGHT_RIGHT,
                const("KL") to ManeuverType.SLIGHT_LEFT, const("KR") to ManeuverType.SLIGHT_RIGHT,
                const("TSHL") to ManeuverType.SHARP_LEFT, const("TSHR") to ManeuverType.SHARP_RIGHT,
                const("TU") to ManeuverType.UTURN, const("TLU") to ManeuverType.UTURN, const("TRU") to ManeuverType.UTURN,
                const("RNDB") to ManeuverType.ROUNDABOUT, const("RNLB") to ManeuverType.ROUNDABOUT,
                const("END") to ManeuverType.ARRIVE,
            )
            for (h in list) {
                val type = map[fCmd.getInt(h)] ?: continue
                val idx = fIdx.getInt(h).coerceIn(0, geometry.lastIndex)
                maneuvers += Maneuver(type, instruction(type), geometry[idx], cum[idx])
            }
        }.onFailure { DebugLog.w(TAG) { "No turn hints: ${it.message}" } }
        if (maneuvers.none { it.type == ManeuverType.ARRIVE } && geometry.isNotEmpty())
            maneuvers += Maneuver(ManeuverType.ARRIVE, instruction(ManeuverType.ARRIVE), geometry.last(), cum.last())
        val meters = if (track.distance > 0) track.distance.toDouble() else cum.lastOrNull() ?: 0.0
        val secs = track.totalSeconds.takeIf { it > 0 }?.toDouble() ?: (meters / 11.0)
        return Route(geometry = geometry, maneuvers = maneuvers.sortedBy { it.cumulativeMeters },
            totalMeters = meters, totalSeconds = secs, cumulative = cum)
    }

    private fun instruction(t: ManeuverType) = when (t) {
        ManeuverType.TURN_LEFT -> "Turn left"; ManeuverType.TURN_RIGHT -> "Turn right"
        ManeuverType.SLIGHT_LEFT -> "Slight left"; ManeuverType.SLIGHT_RIGHT -> "Slight right"
        ManeuverType.SHARP_LEFT -> "Sharp left"; ManeuverType.SHARP_RIGHT -> "Sharp right"
        ManeuverType.UTURN -> "Make a U-turn"; ManeuverType.ROUNDABOUT -> "At the roundabout, take the exit"
        ManeuverType.ARRIVE -> "Arrive at destination"; else -> "Continue"
    }
}
