package com.example.opendash.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.opendash.dash.nav.GeoPoint
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.plugins.annotation.LineManager
import com.example.opendash.ui.theme.RouteColors
import org.maplibre.android.plugins.annotation.LineOptions
import org.maplibre.android.plugins.annotation.SymbolManager
import org.maplibre.android.plugins.annotation.SymbolOptions
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.State

/** Device compass azimuth (degrees from north), from the rotation-vector sensor.
 *  Quantized to 5° steps so consumers don't re-render on every sensor tick. Used to spin
 *  the rider marker's arrow while standing still, Google-blue-dot style — never the camera. */
@Composable
fun rememberDeviceAzimuth(): State<Float> {
    val context = LocalContext.current
    val azimuth = remember { mutableStateOf(0f) }
    DisposableEffect(Unit) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val listener = object : SensorEventListener {
            private val rot = FloatArray(9)
            private val orient = FloatArray(3)
            override fun onSensorChanged(e: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                SensorManager.getOrientation(rot, orient)
                val deg = (Math.toDegrees(orient[0].toDouble()).toFloat() + 360f) % 360f
                azimuth.value = (deg / 5f).toInt() * 5f
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        if (sensor != null) sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }
    return azimuth
}

// Free, keyless, redistributable vector basemap (look-first, per the distribution decision).
// Shared with OfflineMaps so downloaded tile regions match what the live map requests.
private const val STYLE_URL = com.example.opendash.data.OfflineMaps.MAP_STYLE_URL
private const val STYLE_URL_DARK = "https://tiles.openfreemap.org/styles/dark"   // OpenFreeMap night style

/** Online basemap: Google Maps' own map tiles (same look as the dash). Offline we fall back to
 *  OpenFreeMap so downloaded offline areas keep working. Glyphs from OpenFreeMap so annotation
 *  text still renders. */
private const val GOOGLE_STYLE_JSON = """{"version":8,
 "glyphs":"https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf",
 "sources":{"g":{"type":"raster","tiles":["https://mt1.google.com/vt/lyrs=m&hl=en&x={x}&y={y}&z={z}"],"tileSize":256,"maxzoom":20}},
 "layers":[{"id":"bg","type":"background","paint":{"background-color":"#E5E3DF"}},{"id":"g","type":"raster","source":"g"}]}"""

/** True while the phone has a validated internet connection (updates live). */
@Composable
private fun rememberOnline(): Boolean {
    val ctx = LocalContext.current
    val cm = remember { ctx.getSystemService(android.net.ConnectivityManager::class.java) }
    fun now() = runCatching {
        cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(false)
    var online by remember { mutableStateOf(now()) }
    DisposableEffect(cm) {
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: android.net.Network, c: android.net.NetworkCapabilities) { online = now() }
            override fun onLost(n: android.net.Network) { online = now() }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
        onDispose { runCatching { cm.unregisterNetworkCallback(cb) } }
    }
    return online
}

// Satellite imagery: Esri World Imagery raster tiles — also keyless (attribution required).
// Satellite mode is a hybrid like Google's: the vector style loads as usual, and this
// imagery is inserted *below* its label layers — Esri's own label overlays run out of
// data around z13 outside the US and tile "Map data not available" placeholders.
private const val SATELLITE_SOURCE_ID = "esri-imagery"
private const val SATELLITE_LAYER_ID = "esri-imagery"
private const val SATELLITE_TILE_URL =
    "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
private const val SATELLITE_ATTRIBUTION = "Esri, Maxar, Earthstar Geographics"
private const val FOLLOW_ZOOM = 15.5
private const val NAV_ZOOM = 17.5
private const val NAV_TILT = 0.0
private const val PREVIEW_TOP_PADDING = 320
private const val PREVIEW_BOTTOM_PADDING = 1500
private const val RIDER_ICON = "rider-bike"
private const val CHEVRON_ICON = "rider-chevron"
private const val DOT_ICON = "rider-dot"
private const val DOT_BEAM_ICON = "rider-dot-beam"
private const val RIDER_SRC = "od-rider-src"
private const val RIDER_LAYER = "od-rider-layer"
private const val DEST_ICON = "dest-pin"
private const val STOP_ICON = "stop-pin"
private const val TRAIL_START_ICON = "trail-start-pin"

// Group Ride peers: a small palette of colored rider dots (color picked by peer-id hash,
// stable for the whole ride) + a grey one for stale riders.
private const val PEER_ICON_PREFIX = "peer-"
private val PEER_COLORS = intArrayOf(
    0xFFEA4335.toInt(), // red
    0xFF34A853.toInt(), // green
    0xFFA142F4.toInt(), // purple
    0xFFF9AB00.toInt(), // amber
    0xFF24C1E0.toInt(), // cyan
)

/**
 * In-app phone map (MapLibre + OpenFreeMap). Keyless and redistributable — no Google
 * Maps SDK / API key. The physical dash still uses the off-screen power-efficient renderer.
 *
 * Modes: [fitRoute] frames the whole route; [navMode] tilts/zooms/rotates to heading with a
 * rider chevron; default follows the rider north-up.
 */
@Composable
fun OpenDashMap(
    riderLat: Double?,
    riderLng: Double?,
    dest: Pair<Double, Double>?,
    routePoints: List<GeoPoint>,
    hasLocationPermission: Boolean,
    modifier: Modifier = Modifier,
    fitRoute: Boolean = false,
    navMode: Boolean = false,
    riderBearing: Float = 0f,
    recenterKey: Int = 0,
    /** Alternative routes drawn faded/grey under the selected [routePoints]. */
    alternateRoutes: List<List<GeoPoint>> = emptyList(),
    /** Per-segment traffic level for [routePoints] (0/1/2) — colors the route line. */
    routeCongestion: List<Int> = emptyList(),
    /**
     * All candidate routes for on-map selection (Google-style). When non-empty, every route
     * is drawn with a tappable duration bubble; the [selectedRouteIndex] one is highlighted
     * and tapping another calls [onSelectRoute]. Takes precedence over [alternateRoutes].
     */
    allRoutes: List<List<GeoPoint>> = emptyList(),
    routeDurations: List<String> = emptyList(),
    selectedRouteIndex: Int = 0,
    onSelectRoute: (Int) -> Unit = {},
    /** Satellite imagery basemap instead of the vector street style. */
    satellite: Boolean = false,
    compassBottomMarginDp: Int = 16,
    zoom: Double? = null,
    /** Visible-area insets for "fit route" (dp): space taken by overlays above/below the map. */
    fitTopDp: Int = 0,
    fitBottomDp: Int = 0,
    followMode: Boolean = true,
    /** Hide the ⓘ attribution button (dash preview — chrome-free like the real dash). */
    showAttribution: Boolean = true,
    /** Scale factor for the rider chevron/dot marker. */
    riderIconScale: Float = 1f,
    /** Place the rider low in the viewport so more map ahead is visible (nav follow mode). */
    cameraAheadOffset: Boolean = false,
    /** Nav follow tilt (deg); 0 for a flat north-up view. */
    navTiltDeg: Double = NAV_TILT,
    /** Extra bottom inset (dp) so the rider stays above bottom overlays. */
    cameraBottomPadDp: Float = 0f,
    /** On-map turn label at the next turn: white pill with arrow + road name. */
    maneuverPoint: Pair<Double, Double>? = null,
    maneuverType: com.example.opendash.dash.nav.ManeuverType? = null,
    maneuverText: String? = null,
    /** Overrides the MARKER arrow direction only (camera keeps [riderBearing]). Pass the
     *  device compass azimuth while stationary for the Google-blue-dot effect. */
    markerBearing: Float? = null,
    /** Nav-mode rider marker style: true = top-down bike, false = classic chevron arrow. */
    bikeMarker: Boolean = true,
    recordedPoints: List<GeoPoint> = emptyList(),
    /** Group Ride: other riders shown as named colored dots (grey when stale). */
    peers: List<com.example.opendash.data.GroupRide.Peer> = emptyList(),
    stops: List<GeoPoint> = emptyList(),
    isCustomTrail: Boolean = false,
    trailStart: Pair<Double, Double>? = null,
    showTravelledGrey: Boolean = false,
) {
    val context = LocalContext.current
    remember { MapLibre.getInstance(context) }
    val mapView = remember { MapView(context) }

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var lineMgr by remember { mutableStateOf<LineManager?>(null) }
    var symbolMgr by remember { mutableStateOf<SymbolManager?>(null) }
    // Rider gets its own manager and one symbol that is MOVED on each fix (never deleted
    // and re-created), so symbol fade can't leave a ghost dot behind the live one.
    var riderMgr by remember { mutableStateOf<SymbolManager?>(null) }
    var riderSym by remember { mutableStateOf<org.maplibre.android.plugins.annotation.Symbol?>(null) }
    var styleGen by remember { mutableStateOf(0) }
    var styleReady by remember { mutableStateOf(false) }
    var destroyed by remember { mutableStateOf(false) }

    // Latest routes + select callback, read live by the one-time map-click listener.
    val routesRef = remember { mutableStateOf<List<List<GeoPoint>>>(emptyList()) }
    routesRef.value = allRoutes
    val selectCb = androidx.compose.runtime.rememberUpdatedState(onSelectRoute)

    // Update compass margins dynamically when the bottom offset changes.
    LaunchedEffect(compassBottomMarginDp, map) {
        val m = map ?: return@LaunchedEffect
        val d = context.resources.displayMetrics.density
        m.uiSettings.compassGravity = android.view.Gravity.BOTTOM or android.view.Gravity.END
        m.uiSettings.setCompassMargins(0, 0, (16 * d).toInt(), (compassBottomMarginDp * d).toInt())
    }

    // Bind the MapView to the composition lifecycle.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_CREATE  -> mapView.onCreate(null)
                Lifecycle.Event.ON_START   -> mapView.onStart()
                Lifecycle.Event.ON_RESUME  -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE   -> mapView.onPause()
                Lifecycle.Event.ON_STOP    -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            destroyed = true
            lifecycleOwner.lifecycle.removeObserver(obs)
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            if (destroyed) return@getMapAsync
            m.uiSettings.apply {
                isRotateGesturesEnabled = true
                isTiltGesturesEnabled = true
                isCompassEnabled = false
                // Compass on the bottom right (END), vertically above floating buttons.
                compassGravity = android.view.Gravity.BOTTOM or android.view.Gravity.END
                val d = context.resources.displayMetrics.density
                setCompassMargins(0, 0, (16 * d).toInt(), (compassBottomMarginDp * d).toInt())
                isAttributionEnabled = showAttribution   // OSM/OpenFreeMap/Esri attribution
                isLogoEnabled = false
            }
            // Tap a route line or duration bubble on the map to select it (Google-style).
            m.addOnMapClickListener { point ->
                val routes = routesRef.value
                if (routes.size <= 1) return@addOnMapClickListener false
                // Hit-test in screen pixels so it works at any zoom (a metre threshold is
                // a few pixels when zoomed out to a region). Nearest line within ~40 dp wins;
                // that zone also covers the duration bubble sitting on the line.
                val proj = m.projection
                val tapPx = proj.toScreenLocation(point)
                val slop = 40f * context.resources.displayMetrics.density
                var best = -1
                var bestD = Float.MAX_VALUE
                routes.forEachIndexed { i, geo ->
                    if (geo.size < 2) return@forEachIndexed
                    val step = (geo.size / 400).coerceAtLeast(1)
                    var prev = proj.toScreenLocation(LatLng(geo[0].lat, geo[0].lng))
                    var idx = step
                    while (idx < geo.size + step - 1) {
                        val g = geo[minOf(idx, geo.size - 1)]
                        val cur = proj.toScreenLocation(LatLng(g.lat, g.lng))
                        val dx = cur.x - prev.x; val dy = cur.y - prev.y
                        val len2 = dx * dx + dy * dy
                        val t = if (len2 == 0f) 0f else (((tapPx.x - prev.x) * dx + (tapPx.y - prev.y) * dy) / len2).coerceIn(0f, 1f)
                        val ex = prev.x + t * dx - tapPx.x; val ey = prev.y + t * dy - tapPx.y
                        val d = kotlin.math.sqrt(ex * ex + ey * ey)
                        if (d < bestD) { bestD = d; best = i }
                        prev = cur; idx += step
                    }
                }
                if (best >= 0 && bestD < slop) { selectCb.value(best); true } else false
            }
            map = m
        }
    }

    // (Re)apply the basemap style — runs on first map-ready and on satellite toggle.
    // Annotation managers are bound to a style, so they're rebuilt on every swap.
    val online = rememberOnline()
    // Map look: Settings → Map (Auto by sunrise/sunset, Day, Night). Auto re-checks each minute.
    val mapMode by com.example.opendash.data.NavSettings.mapMode.collectAsState()
    var clockTick by remember { mutableStateOf(0L) }
    LaunchedEffect(mapMode) { while (mapMode == 0) { clockTick = System.currentTimeMillis(); kotlinx.coroutines.delay(60_000) } }
    val dark = when (mapMode) {
        1 -> false; 2 -> true
        else -> remember(clockTick, riderLat == null) { com.example.opendash.data.NavSettings.isNight(riderLat, riderLng) }
    }
    val googleOn by com.example.opendash.data.NavSettings.googleMaps.collectAsState()
    val tilesVersion by com.example.opendash.data.GoogleTiles.version.collectAsState()
    val keyUser by com.example.opendash.data.ApiKeys.user.collectAsState()
    val imagesBlocked by com.example.opendash.data.GoogleTiles.imagesBlocked.collectAsState()
    val stopAtFree by com.example.opendash.data.ApiUsage.stopAtFree.collectAsState()
    val usageNow by com.example.opendash.data.ApiUsage.counts.collectAsState()
    val tilesBlocked = remember(stopAtFree, usageNow) { com.example.opendash.data.ApiUsage.blocked(com.example.opendash.data.ApiUsage.GOOGLE_TILES) }
    // Live traffic (Settings → Maps → Google): Google's traffic colours on every road, not just
    // the route line. Re-fetched every 5 min while shown (traffic tiles go stale).
    val trafficOn by com.example.opendash.data.NavSettings.liveTraffic.collectAsState()
    val traffic = trafficOn   // road traffic needs no key (Google's own traffic layer)
    var trafficBucket by remember { mutableStateOf(0L) }
    LaunchedEffect(traffic) {
        while (traffic) { trafficBucket = System.currentTimeMillis() / 300_000L; kotlinx.coroutines.delay(60_000) }
    }
    // With the user's Google key: official Map Tiles API. Null while its session is created
    // (OpenFreeMap meanwhile; the version bump re-runs this effect).
    val officialTpl = remember(tilesVersion, keyUser, imagesBlocked, tilesBlocked, satellite, dark, traffic, trafficBucket) {
        if (com.example.opendash.data.GoogleTiles.enabled)
            com.example.opendash.data.GoogleTiles.template(satellite, dark, traffic)?.let { if (traffic) "$it&t=$trafficBucket" else it }
        else null
    }
    var showGoogleCredit by remember { mutableStateOf(false) }
    LaunchedEffect(map, satellite, online, dark, googleOn, officialTpl, imagesBlocked, if (traffic) trafficBucket else -1L) {
        val m = map ?: return@LaunchedEffect
        styleReady = false
        runCatching { lineMgr?.onDestroy() }
        runCatching { symbolMgr?.onDestroy() }
        runCatching { riderMgr?.onDestroy() }
        lineMgr = null; symbolMgr = null; riderMgr = null; riderSym = null
        val gen = ++styleGen
        // OpenFreeMap vector tiles stop at z14; past ~z17 MapLibre only stretches simplified
        // road shapes, so roads drift off the (exact) route line. Satellite has real z19.
        val official = com.example.opendash.data.GoogleTiles.enabled
        // Google map (free images); official tiles only as the fallback when images are blocked;
        // blocked with no key → OpenFreeMap.
        val google = online && googleOn && (if (official) officialTpl != null else !imagesBlocked)
        m.setMaxZoomPreference(if (satellite || google) 19.0 else 17.0)
        val googleJson = if (officialTpl != null) GOOGLE_STYLE_JSON
            .replace("https://mt1.google.com/vt/lyrs=m&hl=en&x={x}&y={y}&z={z}", officialTpl)
            .let { if (dark && !satellite) it.replace("\"background-color\":\"#E5E3DF\"", "\"background-color\":\"#242f3e\"") else it }
        else when {
            satellite -> GOOGLE_STYLE_JSON.replace("lyrs=m", "lyrs=y")
            // Night: Google has no dark tiles, so invert brightness and rotate hue 180°
            // (roads go dark-grey, water/parks keep their tint) — Google-night-like look.
            dark -> GOOGLE_STYLE_JSON   // Google's own night tiles (apistyle)
                .replace("\"background-color\":\"#E5E3DF\"", "\"background-color\":\"#242f3e\"")
                .replace("&z={z}", "&z={z}&apistyle=" + com.example.opendash.data.NavSettings.GOOGLE_NIGHT_APISTYLE)
            else -> GOOGLE_STYLE_JSON
        }
        val googleJsonT = if (traffic && officialTpl == null)   // map images: Google's own traffic layer
            googleJson.replace("lyrs=m&", "lyrs=m,traffic&").replace("lyrs=y&", "lyrs=y,traffic&")
                .replace("&x={x}", "&t=$trafficBucket&x={x}")
            else googleJson
        showGoogleCredit = google && officialTpl != null
        com.example.opendash.util.DebugLog.i("MapSource") {
            "App map: " + when {
                google && officialTpl != null -> "Google official tiles (your key)"
                google -> "Google without a key (unofficial)"
                else -> "OpenFreeMap"
            } + " | setting=${if (googleOn) "Google" else "OpenFreeMap"} online=$online key=$official " +
                "session=${officialTpl != null} satellite=$satellite night=$dark"
        }
        val builder = if (google) Style.Builder().fromJson(googleJsonT) else Style.Builder().fromUri(STYLE_URL)
        m.setStyle(builder) { style ->
            // A superseded setStyle can still call back; building managers for it left an
            // orphan rider marker frozen where navigation started.
            if (destroyed || gen != styleGen) return@setStyle
            if (satellite && !google) addSatelliteImagery(style)
            if (!google) disable3dBuildings(style)
            if (!google && dark && !satellite) applyGoogleNight(style)
            style.addImage(RIDER_ICON, bikeMarkerBitmap(context))
            style.addImage(CHEVRON_ICON, chevronBitmap())
            style.addImage(DOT_ICON, riderDotBitmap())
            style.addImage(DOT_BEAM_ICON, riderDotBeamBitmap())
            // Peer pins are added lazily per (color, initial) when peers render.
            style.addImage(DEST_ICON, destPinBitmap())
            style.addImage(STOP_ICON, stopPinBitmap())
            style.addImage(TRAIL_START_ICON, trailStartPinBitmap())
            lineMgr = LineManager(mapView, m, style)
            symbolMgr = SymbolManager(mapView, m, style).apply {
                iconAllowOverlap = true; iconIgnorePlacement = true
                textAllowOverlap = true; textIgnorePlacement = true
                // Labels and pins (route time capsules, destination, stops, group-ride pins)
                // stay upright on screen however the map is rotated. Only the rider marker
                // (its own manager below) turns with the map.
                iconRotationAlignment = org.maplibre.android.style.layers.Property.ICON_ROTATION_ALIGNMENT_VIEWPORT
                textRotationAlignment = org.maplibre.android.style.layers.Property.TEXT_ROTATION_ALIGNMENT_VIEWPORT
                // Tapping a duration bubble selects its route (bubbles carry the route index).
                addClickListener { sym ->
                    val idx = runCatching { sym.data?.asInt }.getOrNull()
                    if (idx != null) { selectCb.value(idx); true } else false
                }
            }
            // Rider marker: one fixed-id source + layer, so there can never be two.
            style.getLayer(RIDER_LAYER)?.let { style.removeLayer(it) }
            style.getSource(RIDER_SRC)?.let { style.removeSource(it) }
            style.addSource(org.maplibre.android.style.sources.GeoJsonSource(RIDER_SRC))
            style.addLayer(SymbolLayer(RIDER_LAYER, RIDER_SRC).withProperties(
                PropertyFactory.iconImage(org.maplibre.android.style.expressions.Expression.get("icon")),
                PropertyFactory.iconRotate(org.maplibre.android.style.expressions.Expression.get("rot")),
                PropertyFactory.iconSize(riderIconScale),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconRotationAlignment(org.maplibre.android.style.layers.Property.ICON_ROTATION_ALIGNMENT_MAP),
            ))
            styleReady = true
        }
    }

    // Redraw route + markers whenever the data or mode changes.
    LaunchedEffect(styleReady, maneuverPoint, maneuverType, maneuverText, routePoints, routeCongestion, alternateRoutes, allRoutes, routeDurations, selectedRouteIndex, dest, stops, riderLat, riderLng, riderBearing, markerBearing, bikeMarker, navMode, recordedPoints, isCustomTrail, trailStart, showTravelledGrey, peers) {
        if (destroyed) return@LaunchedEffect
        val style = map?.style ?: return@LaunchedEffect
        val lm = lineMgr ?: return@LaunchedEffect
        val sm = symbolMgr ?: return@LaunchedEffect
        lm.deleteAll(); sm.deleteAll()

        if (isCustomTrail && trailStart != null) {
            if (routePoints.size >= 2) {
                val startGeo = GeoPoint(trailStart.first, trailStart.second)
                val trailStartIdx = closestPointIndex(routePoints, startGeo)
                val riderIdx = if (showTravelledGrey && riderLat != null && riderLng != null) {
                    val riderGeo = GeoPoint(riderLat, riderLng)
                    val idx = closestPointIndex(routePoints, riderGeo)
                    val dist = GeoPoint.distMeters(riderGeo, routePoints[idx])
                    if (dist <= 50.0) idx else -1
                } else -1

                if (riderIdx in routePoints.indices) {
                    if (riderIdx < trailStartIdx) {
                        // Travelled standard route: grey
                        if (riderIdx > 0) {
                            lm.create(
                                LineOptions().withLatLngs(routePoints.subList(0, riderIdx + 1).map { LatLng(it.lat, it.lng) })
                                    .withLineColor("#9AA0A6").withLineWidth(5.5f)
                            )
                        }
                        // Custom trail: red
                        lm.create(
                            LineOptions().withLatLngs(routePoints.subList(trailStartIdx, routePoints.size).map { LatLng(it.lat, it.lng) })
                                .withLineColor("#E5341F").withLineWidth(5.5f)
                        )
                        // Remaining standard route: blue
                        routeLine(lm, routePoints.subList(riderIdx, trailStartIdx + 1).map { LatLng(it.lat, it.lng) }, RouteColors.ACTIVE, 5.5f)
                    } else {
                        // Rider is already on the trail
                        // Travelled portion (standard route + travelled custom trail): grey
                        if (riderIdx > 0) {
                            lm.create(
                                LineOptions().withLatLngs(routePoints.subList(0, riderIdx + 1).map { LatLng(it.lat, it.lng) })
                                    .withLineColor("#9AA0A6").withLineWidth(5.5f)
                            )
                        }
                        // Remaining custom trail: red
                        lm.create(
                            LineOptions().withLatLngs(routePoints.subList(riderIdx, routePoints.size).map { LatLng(it.lat, it.lng) })
                                .withLineColor("#E5341F").withLineWidth(5.5f)
                        )
                    }
                } else {
                    // No rider location yet: draw custom trail in red first, then standard route in blue on top
                    lm.create(
                        LineOptions().withLatLngs(routePoints.subList(trailStartIdx, routePoints.size).map { LatLng(it.lat, it.lng) })
                            .withLineColor("#E5341F").withLineWidth(5.5f)
                    )
                    if (trailStartIdx > 0) {
                        routeLine(lm, routePoints.subList(0, trailStartIdx + 1).map { LatLng(it.lat, it.lng) }, RouteColors.ACTIVE, 5.5f)
                    }
                }
            }
        } else if (allRoutes.isNotEmpty() && !showTravelledGrey) {
            // Route preview only. While navigating (showTravelledGrey) we fall through to the
            // single-route branch and draw [routePoints] = the ACTIVE route, exactly what the dash
            // draws — the options list can be stale after a reroute/traffic refresh, which left the
            // phone map with no route line at all.
            // Multi-route selection mode: grey alternates, colored selected, duration bubbles.
            allRoutes.forEachIndexed { i, geo ->
                if (i != selectedRouteIndex && geo.size >= 2) {
                    routeLine(lm, geo.map { LatLng(it.lat, it.lng) }, RouteColors.ALTERNATE, 4.0f)
                }
            }
            (allRoutes.getOrNull(selectedRouteIndex) ?: routePoints.takeIf { it.size >= 2 })?.let { sel ->
                // Active navigation: flatten the ridden part to grey — congestion only
                // matters for road still ahead. Ahead keeps its traffic coloring.
                val splitIdx = if (showTravelledGrey && riderLat != null && riderLng != null && sel.size >= 2) {
                    val riderGeo = GeoPoint(riderLat, riderLng)
                    val idx = closestPointIndex(sel, riderGeo)
                    if (idx > 0 && GeoPoint.distMeters(riderGeo, sel[idx]) <= 50.0) idx else 0
                } else 0
                if (splitIdx > 0) {
                    lm.create(
                        LineOptions().withLatLngs(sel.subList(0, splitIdx + 1).map { LatLng(it.lat, it.lng) })
                            .withLineColor("#9AA0A6").withLineWidth(5.5f)
                    )
                    val aheadCongestion =
                        if (routeCongestion.size == sel.size - 1) routeCongestion.subList(splitIdx, routeCongestion.size)
                        else emptyList()
                    drawColoredRoute(lm, sel.subList(splitIdx, sel.size), aheadCongestion)
                } else {
                    drawColoredRoute(lm, sel, routeCongestion)
                }
            }
            // Draw duration bubbles at the midpoints of the routes
            allRoutes.forEachIndexed { i, geo ->
                if (geo.size >= 2) {
                    val durationText = routeDurations.getOrNull(i)
                    if (!durationText.isNullOrBlank()) {
                        val (midPoint, nearest) = labelPoint(geo, allRoutes.filterIndexed { j, _ -> j != i })
                        val isSelected = (i == selectedRouteIndex)
                        // Body goes away from the closest other route (Google-style callout):
                        // north of it -> above, east of it -> right. Tail tip sits on the line.
                        val above = nearest == null || midPoint.lat >= nearest.lat
                        val right = nearest == null || midPoint.lng >= nearest.lng
                        val corner = when { above && right -> 0; above -> 1; right -> 2; else -> 3 }
                        val anchor = arrayOf("bottom-left", "bottom-right", "top-left", "top-right")[corner]
                        val bubbleBitmap = durationBubbleBitmap(context, durationText, isSelected, corner)
                        val iconId = "bubble_${i}_${isSelected}_${corner}_${durationText.hashCode()}"
                        style.addImage(iconId, bubbleBitmap)
                        sm.create(
                            SymbolOptions()
                                .withLatLng(LatLng(midPoint.lat, midPoint.lng))
                                .withIconImage(iconId)
                                .withIconSize(1.0f)
                                .withIconAnchor(anchor)
                                .withSymbolSortKey(if (isSelected) 10f else 1f)
                                .withData(com.google.gson.JsonPrimitive(i))
                        )
                    }
                }
            }
        } else {
            // Single-route mode (dash view): alternates + selected + traffic coloring.
            alternateRoutes.forEach { alt ->
                if (alt.size >= 2) {
                    routeLine(lm, alt.map { LatLng(it.lat, it.lng) }, RouteColors.ALTERNATE, 4.0f)
                }
            }
            if (routePoints.size >= 2) {
                // Only split grey if showTravelledGrey is true
                if (showTravelledGrey && riderLat != null && riderLng != null) {
                    val riderGeo = GeoPoint(riderLat, riderLng)
                    val splitIdx = closestPointIndex(routePoints, riderGeo)
                    val dist = GeoPoint.distMeters(riderGeo, routePoints[splitIdx])
                    if (splitIdx > 0 && dist <= 50.0) {
                        val travelled = routePoints.subList(0, splitIdx + 1)
                        lm.create(LineOptions().withLatLngs(travelled.map { LatLng(it.lat, it.lng) }).withLineColor("#9AA0A6").withLineWidth(5.5f))
                        val remaining = routePoints.subList(splitIdx, routePoints.size)
                        val aheadCongestion =
                            if (routeCongestion.size == routePoints.size - 1) routeCongestion.subList(splitIdx, routeCongestion.size)
                            else emptyList()
                        drawColoredRoute(lm, remaining, aheadCongestion)
                    } else {
                        drawColoredRoute(lm, routePoints, routeCongestion)
                    }
                } else {
                    drawColoredRoute(lm, routePoints, routeCongestion)
                }
            }
        }
        if (recordedPoints.size >= 2) {
            lm.create(
                LineOptions().withLatLngs(recordedPoints.map { LatLng(it.lat, it.lng) })
                    .withLineColor("#E5341F").withLineWidth(5.5f)
            )
            // Draw a dedicated start pin at the trail origin so the rider dot
            // icon doesn't appear "stuck" at the starting location.
            val startPt = recordedPoints.first()
            sm.create(
                SymbolOptions().withLatLng(LatLng(startPt.lat, startPt.lng))
                    .withIconImage(TRAIL_START_ICON).withIconSize(1.1f)
            )
        }
        if (isCustomTrail && trailStart != null) {
            sm.create(
                SymbolOptions().withLatLng(LatLng(trailStart.first, trailStart.second))
                    .withIconImage(TRAIL_START_ICON).withIconSize(1.1f)
            )
        }
        dest?.let { sm.create(SymbolOptions().withLatLng(LatLng(it.first, it.second)).withIconImage(DEST_ICON).withIconSize(0.9f).withIconAnchor("bottom")) }
        stops.forEach { pt ->
            sm.create(
                SymbolOptions().withLatLng(LatLng(pt.lat, pt.lng))
                    .withIconImage(STOP_ICON).withIconSize(1.1f)
            )
        }
        if (maneuverPoint != null && maneuverType != null && maneuverType != com.example.opendash.dash.nav.ManeuverType.ARRIVE) {
            val road = maneuverText?.substringAfter(" onto ", "")?.ifBlank { null }
                ?: maneuverText?.substringAfter(" on ", "")?.ifBlank { null } ?: ""
            val arrow = when (maneuverType) {
                com.example.opendash.dash.nav.ManeuverType.TURN_LEFT, com.example.opendash.dash.nav.ManeuverType.SHARP_LEFT -> "\u21B0"
                com.example.opendash.dash.nav.ManeuverType.TURN_RIGHT, com.example.opendash.dash.nav.ManeuverType.SHARP_RIGHT -> "\u21B1"
                com.example.opendash.dash.nav.ManeuverType.SLIGHT_LEFT -> "\u2196"
                com.example.opendash.dash.nav.ManeuverType.SLIGHT_RIGHT -> "\u2197"
                com.example.opendash.dash.nav.ManeuverType.UTURN -> "\u21BA"
                com.example.opendash.dash.nav.ManeuverType.ROUNDABOUT -> "\u27F3"
                else -> "\u2191"
            }
            val label = (arrow + "  " + road.take(22)).trim()
            val id = "turn_${label.hashCode()}"
            if (style.getImage(id) == null) style.addImage(id, durationBubbleBitmap(context, label, selected = false, corner = 0))
            sm.create(
                SymbolOptions().withLatLng(LatLng(maneuverPoint.first, maneuverPoint.second))
                    .withIconImage(id).withIconAnchor("bottom-left").withSymbolSortKey(20f)
            )
        }

        // Group Ride peers: delivery-app-style pin — colored teardrop with the rider's
        // initial, name labeled beneath the tip. Grey pin when the rider went stale.
        peers.forEach { peer ->
            val colorIdx = Math.abs(peer.id.hashCode()) % PEER_COLORS.size
            val color = if (peer.isStale) 0xFF9AA0A6.toInt() else PEER_COLORS[colorIdx]
            val initial = peer.name.trim().take(1).uppercase().ifBlank { "?" }
            val iconId = "$PEER_ICON_PREFIX$colorIdx-$initial-${peer.isStale}"
            if (style.getImage(iconId) == null) style.addImage(iconId, peerPinBitmap(color, initial))
            // Label: name + live distance from me (straight-line), updating as either moves.
            val label = if (riderLat != null && riderLng != null) {
                val d = GeoPoint.distMeters(GeoPoint(riderLat, riderLng), GeoPoint(peer.lat, peer.lng))
                peer.name + "\n" + (if (d >= 1000) "%.1f km".format(d / 1000) else "${d.toInt()} m")
            } else peer.name
            sm.create(
                SymbolOptions().withLatLng(LatLng(peer.lat, peer.lng))
                    .withIconImage(iconId)
                    .withIconSize(1.0f)
                    .withIconAnchor("bottom")   // pin tip marks the exact position
                    .withSymbolSortKey(5f)
                    .withTextField(label)
                    // Font MUST exist in the style's glyph set (liberty = Noto Sans only);
                    // an unknown font 404s and silently kills the whole symbol layer.
                    .withTextFont(arrayOf("Noto Sans Bold"))
                    .withTextSize(12f)
                    .withTextColor(if (peer.isStale) "#9AA0A6" else "#FFFFFF")
                    .withTextHaloColor("#000000")
                    .withTextHaloWidth(1.6f)
                    .withTextAnchor("top")
                    .withTextOffset(arrayOf(0f, 0.4f))
            )
        }
    }

    // Rider marker: move the single feature in the fixed rider source.
    LaunchedEffect(styleReady, riderLat, riderLng, riderBearing, markerBearing, bikeMarker, navMode) {
        if (destroyed || !styleReady) return@LaunchedEffect
        val src = map?.style?.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(RIDER_SRC) ?: return@LaunchedEffect
        if (riderLat == null || riderLng == null) {
            src.setGeoJson(org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList()))
            return@LaunchedEffect
        }
        val icon = if (navMode) CHEVRON_ICON   // always the blue arrow (bike marker removed)
            else if (markerBearing != null) DOT_BEAM_ICON else DOT_ICON
        val rot = if (navMode) (markerBearing ?: riderBearing) else (markerBearing ?: 0f)
        val f = org.maplibre.geojson.Feature.fromGeometry(org.maplibre.geojson.Point.fromLngLat(riderLng, riderLat))
        f.addStringProperty("icon", icon)
        f.addNumberProperty("rot", rot)
        src.setGeoJson(f)
    }

    // Camera control. In fitRoute (preview) mode, moves are one-shot per target — the
    // rider dot updates every GPS fix and continuously re-centering would fight panning.
    var camKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(styleReady, riderLat, riderLng, riderBearing, navMode, fitRoute, routePoints.size, dest, zoom, followMode, fitTopDp, fitBottomDp, allRoutes.size) {
        if (destroyed) return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        when {
            fitRoute && routePoints.size >= 2 -> {
                val key = "$recenterKey:$fitTopDp:$fitBottomDp:route:${routePoints.size}:${routePoints.first().lat}:${routePoints.last().lat}:${riderLat != null && riderLng != null}"
                if (camKey != key) {
                    camKey = key
                    val b = LatLngBounds.Builder()
                    routePoints.forEach { b.include(LatLng(it.lat, it.lng)) }
                    allRoutes.forEach { g -> g.forEach { b.include(LatLng(it.lat, it.lng)) } }
                    if (riderLat != null && riderLng != null) {
                        b.include(LatLng(riderLat, riderLng))
                    }
                    runCatching {
                        m.animateCamera(
                            CameraUpdateFactory.newLatLngBounds(
                                b.build(),
                                (40 * context.resources.displayMetrics.density).toInt(),
                                if (fitTopDp > 0) ((fitTopDp + 24) * context.resources.displayMetrics.density).toInt() else PREVIEW_TOP_PADDING,
                                ((if (fitTopDp > 0) 80 else 40) * context.resources.displayMetrics.density).toInt(),
                                if (fitBottomDp > 0) ((fitBottomDp + 24) * context.resources.displayMetrics.density).toInt() else PREVIEW_BOTTOM_PADDING,
                            )
                        )
                    }
                }
            }
            fitRoute && dest != null && riderLat != null && riderLng != null -> {
                // Offline fit camera: show both current location and destination pin
                val key = "$recenterKey:$fitTopDp:$fitBottomDp:rider-dest:${riderLat}:${riderLng}:${dest.first}:${dest.second}"
                if (camKey != key) {
                    camKey = key
                    val b = LatLngBounds.Builder()
                        .include(LatLng(riderLat, riderLng))
                        .include(LatLng(dest.first, dest.second))
                    runCatching {
                        m.animateCamera(
                            CameraUpdateFactory.newLatLngBounds(
                                b.build(),
                                (40 * context.resources.displayMetrics.density).toInt(),
                                if (fitTopDp > 0) ((fitTopDp + 24) * context.resources.displayMetrics.density).toInt() else PREVIEW_TOP_PADDING,
                                ((if (fitTopDp > 0) 80 else 40) * context.resources.displayMetrics.density).toInt(),
                                if (fitBottomDp > 0) ((fitBottomDp + 24) * context.resources.displayMetrics.density).toInt() else PREVIEW_BOTTOM_PADDING,
                            )
                        )
                    }
                }
            }
            followMode && !fitRoute && riderLat != null && riderLng != null -> {
                // Follow modes (dash preview / navigation): keep tracking the rider. With
                // cameraAheadOffset the rider sits low in the view (top padding pushes the
                // camera target down) so the road ahead gets most of the screen.
                val target = LatLng(riderLat, riderLng)
                val z = zoom ?: if (navMode) NAV_ZOOM else FOLLOW_ZOOM
                val topPad = if (cameraAheadOffset) mapView.height * 0.55 else 0.0
                val pos = if (navMode)
                    CameraPosition.Builder().target(target).zoom(z).tilt(navTiltDeg).bearing(riderBearing.toDouble())
                        .padding(0.0, topPad, 0.0, (cameraBottomPadDp * context.resources.displayMetrics.density).toDouble()).build()
                else
                    CameraPosition.Builder().target(target).zoom(z).tilt(0.0).bearing(0.0)
                        .padding(0.0, topPad, 0.0, 0.0).build()
                runCatching { m.animateCamera(CameraUpdateFactory.newCameraPosition(pos), 600) }
            }
            riderLat != null && riderLng != null -> {
                // Preview with no route yet: open on the rider once, then leave the camera alone.
                if (camKey != "rider") {
                    camKey = "rider"
                    val z = zoom ?: FOLLOW_ZOOM
                    runCatching {
                        m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(riderLat, riderLng), z))
                    }
                }
            }
            dest != null -> {
                val key = "dest:${dest.first}:${dest.second}"
                if (camKey != key) {
                    camKey = key
                    runCatching { m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(dest.first, dest.second), 13.0)) }
                }
            }
        }
    }

    LaunchedEffect(styleReady, recenterKey, zoom) {
        if (recenterKey == 0 || destroyed) return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        val lat = riderLat ?: return@LaunchedEffect
        val lng = riderLng ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val target = LatLng(lat, lng)
        val z = zoom ?: if (navMode) NAV_ZOOM else FOLLOW_ZOOM
        val topPad = if (cameraAheadOffset) mapView.height * 0.55 else 0.0
        val position = if (navMode) {
            CameraPosition.Builder()
                .target(target)
                .zoom(z)
                .tilt(NAV_TILT)
                .bearing(riderBearing.toDouble())
                .padding(0.0, topPad, 0.0, 0.0)
                .build()
        } else {
            CameraPosition.Builder()
                .target(target)
                .zoom(z)
                .tilt(0.0)
                .bearing(0.0)
                .padding(0.0, topPad, 0.0, 0.0)
                .build()
        }
        runCatching { m.animateCamera(CameraUpdateFactory.newCameraPosition(position), 500) }
    }

    androidx.compose.foundation.layout.Box(modifier) {
        AndroidView(factory = { mapView }, modifier = androidx.compose.ui.Modifier.matchParentSize())
        // Map Tiles API terms: credit Google on the map.
        if (showGoogleCredit) androidx.compose.material3.Text("Google Maps",
            color = if (dark || satellite) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color(0xFF5F6368),
            fontSize = androidx.compose.ui.unit.TextUnit(11f, androidx.compose.ui.unit.TextUnitType.Sp),
            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
            modifier = androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.BottomStart)
                .padding(start = androidx.compose.ui.unit.Dp(10f), bottom = androidx.compose.ui.unit.Dp(6f)))
    }
}

/**
 * Hybrid satellite: slide Esri imagery under the vector style's symbol (label) layers.
 * Everything below the first symbol layer — land, water, road lines — is covered by the
 * imagery; the vector labels and road names stay on top and stay crisp at every zoom.
 */
private fun addSatelliteImagery(style: Style) {
    val tileSet = TileSet("2.2.0", SATELLITE_TILE_URL).apply {
        maxZoom = 19f
        attribution = SATELLITE_ATTRIBUTION
    }
    style.addSource(RasterSource(SATELLITE_SOURCE_ID, tileSet, 256))
    val layer = RasterLayer(SATELLITE_LAYER_ID, SATELLITE_SOURCE_ID)
    val firstSymbolLayerId = style.layers.firstOrNull { it is SymbolLayer }?.id
    if (firstSymbolLayerId != null) style.addLayerBelow(layer, firstSymbolLayerId)
    else style.addLayer(layer)
    // The style interleaves non-label layers (building footprints/3D) among the symbol
    // layers, so they'd draw ON TOP of the imagery as white boxes — hide everything
    // above the raster that isn't a label.
    val layers = style.layers
    val rasterIdx = layers.indexOfFirst { it.id == SATELLITE_LAYER_ID }
    for (i in rasterIdx + 1 until layers.size) {
        val l = layers[i]
        if (l !is SymbolLayer) {
            runCatching { l.setProperties(PropertyFactory.visibility("none")) }
        }
    }
}

/** Recolour OpenFreeMap "liberty" to Google Maps' night palette (navy land, grey-blue roads,
 *  tan highways, teal parks, dark-navy water, light labels). Same style = offline packs work. */
internal fun applyGoogleNightPublic(style: Style) = applyGoogleNight(style)
internal fun disable3dBuildingsPublic(style: Style) = disable3dBuildings(style)

private fun applyGoogleNight(style: Style) {
    fun c(hex: String) = android.graphics.Color.parseColor(hex)
    for (layer in style.layers) {
        val id = layer.id.lowercase()
        runCatching {
            when (layer) {
                is org.maplibre.android.style.layers.BackgroundLayer ->
                    layer.setProperties(PropertyFactory.backgroundColor(c("#242f3e")))
                is FillLayer -> layer.setProperties(PropertyFactory.fillColor(c(when {
                    "water" in id -> "#17263c"
                    listOf("park", "wood", "grass", "forest", "wetland", "scrub").any { it in id } -> "#263c3f"
                    "building" in id -> "#2b3544"
                    else -> "#242f3e"
                })), PropertyFactory.fillOutlineColor(c("#242f3e")))
                is org.maplibre.android.style.layers.LineLayer -> layer.setProperties(PropertyFactory.lineColor(c(when {
                    "water" in id -> "#17263c"
                    "casing" in id -> if ("motorway" in id || "trunk" in id) "#1f2835" else "#212a37"
                    "motorway" in id || "trunk" in id -> "#746855"
                    "rail" in id || "transit" in id -> "#2f3948"
                    "boundary" in id || "admin" in id -> "#4b6878"
                    else -> "#38414e"
                })))
                is SymbolLayer -> layer.setProperties(
                    PropertyFactory.textColor(c(when {
                        "water" in id -> "#515c6d"
                        "place" in id || "poi" in id -> "#d59563"
                        "road" in id || "highway" in id || "street" in id -> "#9ca5b3"
                        else -> "#8f9bb0"
                    })),
                    PropertyFactory.textHaloColor(c("#242f3e")),
                )
                else -> Unit
            }
        }
    }
}

private fun disable3dBuildings(style: Style) {
    val isSatellite = style.getLayer(SATELLITE_LAYER_ID) != null
    val layers = ArrayList(style.layers)
    for (layer in layers) {
        if (layer.javaClass.simpleName == "FillExtrusionLayer" && layer is org.maplibre.android.style.layers.FillExtrusionLayer) {
            val sourceId = layer.sourceId
            val sourceLayer = layer.sourceLayer
            val filter = layer.filter
            
            val flatLayerId = layer.id + "-flat-2d"
            if (style.getLayer(flatLayerId) == null) {
                val flatLayer = FillLayer(flatLayerId, sourceId).apply {
                    withSourceLayer(sourceLayer)
                    if (filter != null) withFilter(filter)
                    setProperties(
                        PropertyFactory.visibility(if (isSatellite) "none" else "visible"),
                        PropertyFactory.fillColor(android.graphics.Color.rgb(218, 218, 218)),
                        PropertyFactory.fillOpacity(0.8f)
                    )
                }
                style.addLayerBelow(flatLayer, layer.id)
            } else {
                val flatLayer = style.getLayer(flatLayerId)
                flatLayer?.setProperties(PropertyFactory.visibility(if (isSatellite) "none" else "visible"))
            }
            
            runCatching { layer.setProperties(PropertyFactory.visibility("none")) }
        }
    }
}

/** Route-line traffic color by segment level: 0 free-flow (blue), 1 slow (orange), 2 jam (red). */
private fun congestionColor(level: Int): String = when (level) {
    1 -> "#F4A000"
    2 -> "#E5341F"
    else -> RouteColors.ACTIVE
}

/** Draw a route line, colored by [congestion] runs when present, else solid blue. */
/** Google-style route line: [RouteColors.STROKE] outline under the [fill] colour. */
private fun routeLine(lm: LineManager, pts: List<LatLng>, fill: String, width: Float) {
    if (pts.size < 2) return
    lm.create(LineOptions().withLatLngs(pts).withLineColor(RouteColors.STROKE).withLineWidth(width + 3f))
    lm.create(LineOptions().withLatLngs(pts).withLineColor(fill).withLineWidth(width))
}

private fun drawColoredRoute(lm: LineManager, points: List<GeoPoint>, congestion: List<Int>) {
    if (points.size < 2) return
    val hasTraffic = congestion.size == points.size - 1 && congestion.any { it > 0 }
    if (hasTraffic) {
        // One outline under the whole route, then the traffic-coloured runs on top.
        lm.create(LineOptions().withLatLngs(points.map { LatLng(it.lat, it.lng) })
            .withLineColor(RouteColors.STROKE).withLineWidth(9.0f))
        var start = 0
        while (start < congestion.size) {
            var end = start + 1
            while (end < congestion.size && congestion[end] == congestion[start]) end++
            val pts = (start..end).map { LatLng(points[it].lat, points[it].lng) }
            lm.create(LineOptions().withLatLngs(pts).withLineColor(congestionColor(congestion[start])).withLineWidth(6.0f))
            start = end
        }
    } else {
        routeLine(lm, points.map { LatLng(it.lat, it.lng) }, RouteColors.ACTIVE, 5.5f)
    }
}

/** Google-style route time bubble: rounded pill with the duration text. */
private fun durationBubbleBitmap(context: android.content.Context, text: String, selected: Boolean, corner: Int = 0): Bitmap {
    // corner: where the tail is. 0 bottom-left, 1 bottom-right, 2 top-left, 3 top-right.
    val d = context.resources.displayMetrics.density
    val pad = 10f * d
    val textSize = 13.5f * d
    val tail = 9f * d
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.textSize = textSize
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    val tw = paint.measureText(text)
    val bw = tw + pad * 2
    val bh = textSize + pad * 1.4f
    val bmp = Bitmap.createBitmap(bw.toInt() + 2, (bh + tail).toInt() + 2, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val top = if (corner >= 2) tail else 0f            // body below the tail for top corners
    val body = android.graphics.RectF(1f, top + 1f, bw + 1f, top + bh + 1f)
    val r = 10f * d
    val left = corner % 2 == 0
    val bottomTail = corner < 2
    // Tail grows out of the flat edge just past the corner curve; its tip is the bitmap
    // corner (the symbol anchor), so the tip lands exactly on the route.
    val tipX = if (left) 1f else bw + 1f
    val tipY = if (bottomTail) bh + tail + 1f else 1f
    val edgeY = if (bottomTail) body.bottom else body.top
    val inner = if (bottomTail) -2f else 2f              // overlap into the body: no seam
    val b1 = if (left) body.left + r * 0.6f else body.right - r * 0.6f
    val b2 = if (left) b1 + tail * 1.6f else b1 - tail * 1.6f
    val shape = Path().apply { addRoundRect(body, r, r, Path.Direction.CW) }
    val tailPath = Path().apply {
        moveTo(tipX, tipY); lineTo(b1, edgeY + inner); lineTo(b2, edgeY + inner); close()
    }
    shape.op(tailPath, Path.Op.UNION)
    if (!selected) {
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f
        paint.color = android.graphics.Color.argb(70, 0, 0, 0)
        c.drawPath(shape, paint)
        paint.style = Paint.Style.FILL
    }
    paint.color = if (selected) android.graphics.Color.parseColor(RouteColors.ACTIVE) else android.graphics.Color.WHITE
    c.drawPath(shape, paint)
    paint.color = if (selected) android.graphics.Color.WHITE else android.graphics.Color.rgb(17, 17, 20)
    val fm = paint.fontMetrics
    c.drawText(text, body.left + pad, body.centerY() - (fm.ascent + fm.descent) / 2f, paint)
    return bmp
}

/** Google-style blue chevron-in-a-circle, pointing "up" (rotated to heading by the symbol). */
/** Classic navigation chevron: white arrow in a blue circle. The alternate rider marker. */
private fun chevronBitmap(): Bitmap {
    val s = 84
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = android.graphics.Color.WHITE
    c.drawCircle(s / 2f, s / 2f, s * 0.34f, p)
    p.color = android.graphics.Color.rgb(66, 133, 244)
    c.drawCircle(s / 2f, s / 2f, s * 0.30f, p)
    p.color = android.graphics.Color.WHITE
    val cx = s / 2f
    c.drawPath(Path().apply {
        moveTo(cx, s * 0.24f); lineTo(s * 0.72f, s * 0.70f); lineTo(cx, s * 0.58f); lineTo(s * 0.28f, s * 0.70f); close()
    }, p)
    return bmp
}

/** Top-down bike marker rendered from the bundled SVG asset (res/raw/bike_marker.svg,
 *  blue shades recolored to gold). Falls back to the hand-drawn Himalayan if the SVG
 *  fails to parse. Front points up; rotated by bearing. */
private fun bikeMarkerBitmap(context: Context): Bitmap {
    runCatching {
        val svg = com.caverock.androidsvg.SVG.getFromResource(context.resources, com.example.opendash.R.raw.bike_marker)
        val h = 120
        val w = (h * svg.documentViewBox.width() / svg.documentViewBox.height()).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        svg.documentWidth = w.toFloat()
        svg.documentHeight = h.toFloat()
        svg.renderToCanvas(Canvas(bmp))
        return bmp
    }
    return drawnBikeMarkerBitmap()
}

/** Hand-drawn fallback: golden beak fender and tank, windscreen, wide bars with
 *  handguards, black seat and tyres — with a white contrast outline. */
private fun drawnBikeMarkerBitmap(): Bitmap {
    val w = 64
    val h = 112
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = 32f
    val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fun drawPathPart(p: Path, color: Int) {
        c.drawPath(p, outline); fill.color = color; c.drawPath(p, fill)
    }
    fun roundRect(l: Float, t: Float, r: Float, b: Float, rad: Float, color: Int) {
        val rect = android.graphics.RectF(l, t, r, b)
        c.drawRoundRect(rect, rad, rad, outline)
        fill.color = color
        c.drawRoundRect(rect, rad, rad, fill)
    }
    // Front wheel peeking out under the fender.
    roundRect(cx - 5f, 10f, cx + 5f, 32f, 4f, 0xFF17191B.toInt())
    // The Himalayan's pointed beak front fender (gold bodywork).
    drawPathPart(Path().apply {
        moveTo(cx, 2f)
        lineTo(cx + 8f, 15f); lineTo(cx + 7f, 27f)
        lineTo(cx - 7f, 27f); lineTo(cx - 8f, 15f)
        close()
    }, 0xFFC8941F.toInt())
    // Windscreen (light slate, like the tall touring screen).
    drawPathPart(Path().apply {
        moveTo(cx - 10f, 27f); lineTo(cx + 10f, 27f)
        lineTo(cx + 7f, 35f); lineTo(cx - 7f, 35f)
        close()
    }, 0xFF9FB4C4.toInt())
    // Wide adventure handlebar with round handguard knobs.
    roundRect(9f, 33f, 55f, 40f, 3.5f, 0xFF23272B.toInt())
    c.drawCircle(11f, 36.5f, 5.5f, fill.apply { color = 0xFF2E3338.toInt() })
    c.drawCircle(53f, 36.5f, 5.5f, fill)
    // Fuel tank, tapering back to the seat (gold bodywork).
    drawPathPart(Path().apply {
        moveTo(cx - 13f, 41f); lineTo(cx + 13f, 41f)
        quadTo(cx + 11f, 58f, cx + 8f, 66f)
        lineTo(cx - 8f, 66f)
        quadTo(cx - 11f, 58f, cx - 13f, 41f)
        close()
    }, 0xFFE0A62E.toInt())
    // Seat, black, running back from the tank (no rider on the marker).
    roundRect(cx - 10f, 64f, cx + 10f, 92f, 7f, 0xFF1C1E20.toInt())
    // Rear wheel.
    roundRect(cx - 6f, 94f, cx + 6f, 110f, 5f, 0xFF17191B.toInt())
    return bmp
}

/** Rider dot + compass beam in app colours: ink cone fanning out above an ink-ringed dot
 *  with a lime centre. The dot sits at bitmap center, so icon rotation sweeps the beam. */
private fun riderDotBeamBitmap(): Bitmap {
    val s = 224
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val cx = s / 2f
    val cy = s / 2f
    p.shader = android.graphics.LinearGradient(
        cx, cy, cx, s * 0.04f,
        android.graphics.Color.argb(110, 66, 133, 244),
        android.graphics.Color.argb(0, 66, 133, 244),
        android.graphics.Shader.TileMode.CLAMP,
    )
    c.drawPath(Path().apply { moveTo(cx, cy); lineTo(cx - 70f, s * 0.04f); lineTo(cx + 70f, s * 0.04f); close() }, p)
    p.shader = null
    drawRiderDot(c, cx, cy)
    return bmp
}

/** Shared dot, Google-Maps style: light-blue halo, soft shadow, thick white ring, blue disc. */
private fun drawRiderDot(c: Canvas, cx: Float, cy: Float) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = android.graphics.Color.argb(48, 66, 133, 244); c.drawCircle(cx, cy, 44f, p)    // halo
    p.color = android.graphics.Color.argb(60, 0, 0, 0); c.drawCircle(cx, cy + 2f, 27f, p)    // shadow
    p.color = android.graphics.Color.WHITE; c.drawCircle(cx, cy, 26f, p)                     // ring
    p.color = android.graphics.Color.rgb(26, 115, 232); c.drawCircle(cx, cy, 19f, p)          // Google blue
}

/** Group Ride peer pin: teardrop marker (colored fill, white ring, drop shadow) with the
 *  rider's initial inside — delivery-app style, sized to be readable at a glance. */
private fun peerPinBitmap(color: Int, initial: String): Bitmap {
    val w = 76
    val h = 92
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = w / 2f
    val headR = 26f
    val headCy = 6f + headR
    val p = Paint(Paint.ANTI_ALIAS_FLAG)

    // Soft shadow under the tip.
    p.color = android.graphics.Color.argb(60, 0, 0, 0)
    c.drawOval(android.graphics.RectF(cx - 13f, h - 9f, cx + 13f, h - 1f), p)

    // Teardrop: circle head + tail down to the tip.
    val tipY = h - 6f
    val tail = Path().apply {
        moveTo(cx - headR * 0.62f, headCy + headR * 0.72f)
        lineTo(cx, tipY)
        lineTo(cx + headR * 0.62f, headCy + headR * 0.72f)
        close()
    }
    // White outline pass.
    val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    c.drawPath(tail, outline)
    c.drawCircle(cx, headCy, headR, outline)
    // Colored fill.
    p.color = color
    c.drawPath(tail, p)
    c.drawCircle(cx, headCy, headR, p)

    // Rider initial, white and bold, centered in the head.
    val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = android.graphics.Color.WHITE
        textSize = 30f
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }
    val baseline = headCy - (t.descent() + t.ascent()) / 2f
    c.drawText(initial, cx, baseline, t)
    return bmp
}

/** Current-location dot in app colours (see [drawRiderDot]). */
private fun riderDotBitmap(): Bitmap {
    val s = 96
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    drawRiderDot(Canvas(bmp), s / 2f, s / 2f)
    return bmp
}

/** Destination pin in app colours: ink teardrop, white edge, lime centre. Tip = bottom centre. */
private fun destPinBitmap(): Bitmap {
    val w = 72; val h = 92
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = w / 2f; val headR = 26f; val headCy = 6f + headR; val tipY = h - 4f
    val drop = Path().apply {
        addCircle(cx, headCy, headR, Path.Direction.CW)
        moveTo(cx - headR * 0.70f, headCy + headR * 0.70f); lineTo(cx, tipY); lineTo(cx + headR * 0.70f, headCy + headR * 0.70f); close()
    }
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.style = Paint.Style.STROKE; p.strokeWidth = 6f; p.strokeJoin = Paint.Join.ROUND; p.color = android.graphics.Color.WHITE
    c.drawPath(drop, p)
    p.style = Paint.Style.FILL; p.color = android.graphics.Color.rgb(17, 17, 20)
    c.drawPath(drop, p)
    p.color = android.graphics.Color.rgb(228, 242, 34); c.drawCircle(cx, headCy, 10f, p)
    return bmp
}

/** Google-style intermediate stop pin (white ring + blue fill). */
private fun stopPinBitmap(): Bitmap {
    val s = 72
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = android.graphics.Color.WHITE; c.drawCircle(s / 2f, s / 2f, s * 0.30f, p)
    p.color = android.graphics.Color.rgb(66, 133, 244); c.drawCircle(s / 2f, s / 2f, s * 0.24f, p)
    p.color = android.graphics.Color.WHITE; c.drawCircle(s / 2f, s / 2f, s * 0.09f, p)
    return bmp
}

/** Green pin for the trail recording start point. White ring + green fill + white dot. */
private fun trailStartPinBitmap(): Bitmap {
    val s = 72
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = android.graphics.Color.WHITE; c.drawCircle(s / 2f, s / 2f, s * 0.30f, p)
    p.color = android.graphics.Color.rgb(52, 168, 83); c.drawCircle(s / 2f, s / 2f, s * 0.24f, p)
    p.color = android.graphics.Color.WHITE; c.drawCircle(s / 2f, s / 2f, s * 0.09f, p)
    return bmp
}

/**
 * Returns the index in [points] of the point closest to [rider].
 * Used to split the route into a grey "already travelled" prefix and a blue remaining suffix.
 */
private fun closestPointIndex(points: List<GeoPoint>, rider: GeoPoint): Int {
    var bestIdx = 0
    var bestDist = Double.MAX_VALUE
    points.forEachIndexed { i, pt ->
        val d = GeoPoint.distMeters(rider, pt)
        if (d < bestDist) { bestDist = d; bestIdx = i }
    }
    return bestIdx
}


/**
 * Where to put a route's duration bubble: the point farthest from every other route, i.e.
 * the middle of the stretch where this route goes its own way (so a label never sits on a
 * road two routes share). With no other routes, the geometric middle.
 */
private fun labelPoint(route: List<GeoPoint>, others: List<List<GeoPoint>>): Pair<GeoPoint, GeoPoint?> {
    if (others.isEmpty() || route.size < 3) return route[route.size / 2] to null
    fun sample(g: List<GeoPoint>, n: Int) = if (g.size <= n) g else List(n) { k -> g[k * (g.size - 1) / (n - 1)] }
    val cand = sample(route, 160)
    val otherPts = others.map { sample(it, 160) }
    var best = cand[cand.size / 2]
    var bestNear: GeoPoint? = null
    var bestScore = -1.0
    // Ignore the shared start and end (first/last 5%): every route meets there.
    val lo = (cand.size * 0.05).toInt(); val hi = (cand.size * 0.95).toInt().coerceAtLeast(lo + 1)
    for (k in lo until hi) {
        val p = cand[k]
        var near: GeoPoint? = null
        var score = Double.MAX_VALUE
        otherPts.forEach { o -> o.forEach { q -> val dd = GeoPoint.distMeters(p, q); if (dd < score) { score = dd; near = q } } }
        if (score > bestScore) { bestScore = score; best = p; bestNear = near }
    }
    return best to bestNear
}
