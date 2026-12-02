package com.example.opendash.ui.screens

import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.pointerInput
import android.graphics.PointF
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.runtime.key
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.opendash.data.OfflineMaps
import com.example.opendash.dash.map.LocationTracker
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.components.BtnSize
import com.example.opendash.ui.components.BtnVariant
import com.example.opendash.ui.components.OpenDashBtn
import com.example.opendash.ui.components.OpenDashIconBtn
import com.example.opendash.ui.components.ScreenHeader
import com.example.opendash.ui.theme.*
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/**
 * Offline maps — frame an area on the map and download just its tiles for use with no
 * signal. Reuses the same [OfflineMaps.MAP_STYLE_URL] the live map renders, so a
 * downloaded area is served from disk automatically during navigation.
 */
@Composable
fun OfflineMapsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    remember { OfflineMaps.init(ctx); true }
    val areas by OfflineMaps.areas.collectAsState()
    val download by OfflineMaps.download.collectAsState()

    val lifecycleOwner = LocalLifecycleOwner.current
    remember { MapLibre.getInstance(ctx) }
    val mapView = remember { MapView(ctx) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var mapTouched by remember { mutableStateOf(false) }
    var destroyed by remember { mutableStateOf(false) }
    var namingBounds by remember { mutableStateOf<LatLngBounds?>(null) }
    var deleting by remember { mutableStateOf<OfflineMaps.Area?>(null) }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_CREATE -> mapView.onCreate(null)
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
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

    // Downloaded areas drawn as boxes on the map (light fill + ink outline).
    LaunchedEffect(map, areas) {
        val m = map ?: return@LaunchedEffect
        m.getStyle { st ->
            val fc = org.maplibre.geojson.FeatureCollection.fromFeatures(areas.mapNotNull { a ->
                val b = a.bounds ?: return@mapNotNull null
                org.maplibre.geojson.Feature.fromGeometry(org.maplibre.geojson.Polygon.fromLngLats(listOf(listOf(
                    org.maplibre.geojson.Point.fromLngLat(b.longitudeWest, b.latitudeSouth),
                    org.maplibre.geojson.Point.fromLngLat(b.longitudeEast, b.latitudeSouth),
                    org.maplibre.geojson.Point.fromLngLat(b.longitudeEast, b.latitudeNorth),
                    org.maplibre.geojson.Point.fromLngLat(b.longitudeWest, b.latitudeNorth),
                    org.maplibre.geojson.Point.fromLngLat(b.longitudeWest, b.latitudeSouth),
                ))))
            })
            val src = st.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>("od-areas")
            if (src != null) src.setGeoJson(fc) else {
                st.addSource(org.maplibre.android.style.sources.GeoJsonSource("od-areas", fc))
                st.addLayer(org.maplibre.android.style.layers.FillLayer("od-areas-fill", "od-areas").withProperties(
                    org.maplibre.android.style.layers.PropertyFactory.fillColor(android.graphics.Color.parseColor("#E4F222")),
                    org.maplibre.android.style.layers.PropertyFactory.fillOpacity(0.12f)))
                st.addLayer(org.maplibre.android.style.layers.LineLayer("od-areas-line", "od-areas").withProperties(
                    org.maplibre.android.style.layers.PropertyFactory.lineColor(android.graphics.Color.parseColor("#111114")),
                    org.maplibre.android.style.layers.PropertyFactory.lineWidth(2.5f),
                    org.maplibre.android.style.layers.PropertyFactory.lineDasharray(arrayOf(2f, 1.5f))))
            }
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            if (destroyed) return@getMapAsync
            m.uiSettings.apply { isLogoEnabled = false; isAttributionEnabled = true }
            m.setStyle(Style.Builder().fromUri(OfflineMaps.MAP_STYLE_URL)) {
                // Open on the rider's last-known position so they frame where they are.
                val last = LocationTracker(ctx).lastKnown()
                val target = if (last != null) LatLng(last.latitude, last.longitude) else LatLng(20.5937, 78.9629)
                val zoom = if (last != null) 11.0 else 4.0
                m.moveCamera(CameraUpdateFactory.newLatLngZoom(target, zoom))
            }
            map = m
        }
    }

    // Live size estimate for the framed area (updates when the camera settles).
    var estimate by remember { mutableStateOf<Pair<Long, Long>?>(null) }   // tiles to bytes
    DisposableEffect(map) {
        val m = map
        val listener = MapLibreMap.OnCameraIdleListener {
            if (m != null && mapView.width > 0) {
                val b = selectionBounds(mapView, m)
                val tiles = tileCount(b, OfflineMaps.MIN_ZOOM.toInt(), OfflineMaps.MAX_ZOOM.toInt())
                estimate = tiles to tiles * AVG_TILE_BYTES
            }
        }
        m?.addOnCameraIdleListener(listener)
        onDispose { m?.removeOnCameraIdleListener(listener) }
    }
    val freeBytes = remember { runCatching { android.os.StatFs(ctx.filesDir.path).availableBytes }.getOrDefault(0L) }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            // Whole page scrolls — except while a finger is on the map (pan/zoom the map instead).
            .verticalScroll(androidx.compose.foundation.rememberScrollState(), enabled = !mapTouched)
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(OpenDashIcons.ChevronLeft, "Back", onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Text("Offline maps", color = MaterialTheme.colorScheme.onSurface, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                fontFamily = AppFont, letterSpacing = (-0.5).sp)
        }
        Text("Download an area and ride it with no signal.", color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.5.sp, fontFamily = AppFont, modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 12.dp))

        // Map with the selection frame: everything outside it is dimmed, like a crop tool.
        // Watch (never consume) the whole gesture: page scroll is off only while a finger is on the map.
        Box(Modifier.fillMaxWidth().height(340.dp).clip(RoundedCornerShape(24.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    mapTouched = true
                    do {
                        val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    } while (ev.changes.any { it.pressed })
                    mapTouched = false
                }
            }) {
            AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val inset = SELECTION_INSET.dp.toPx()
                val r = 16.dp.toPx()
                val frame = androidx.compose.ui.geometry.RoundRect(inset, inset, size.width - inset, size.height - inset,
                    androidx.compose.ui.geometry.CornerRadius(r))
                val outside = androidx.compose.ui.graphics.Path().apply {
                    fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                    addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
                    addRoundRect(frame)
                }
                drawPath(outside, Color.Black.copy(alpha = 0.35f))
                drawPath(androidx.compose.ui.graphics.Path().apply { addRoundRect(frame) }, Ink,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5.dp.toPx()))
            }
        }
        Text(
            estimate?.let { (t, b) -> "About ${OfflineMaps.formatSize(b)} · %,d tiles · ${OfflineMaps.formatSize(freeBytes)} free".format(t) }
                ?: "Pan and zoom to frame the area",
            color = if (estimate != null && estimate!!.second > freeBytes) UrgDue else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.5.sp, fontFamily = AppFont, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )

        Spacer(Modifier.height(12.dp))
        val dl = download
        if (dl != null) DownloadCard(dl)
        else LimePill("Download this area", OpenDashIcons.Download, Modifier.fillMaxWidth(), fill = true) {
            map?.let { namingBounds = selectionBounds(mapView, it) }
        }

        Text("Downloaded areas", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            fontFamily = AppFont, modifier = Modifier.padding(start = 4.dp, top = 22.dp, bottom = 10.dp))
        if (areas.isEmpty()) {
            Text("Nothing downloaded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.5.sp,
                fontFamily = AppFont, modifier = Modifier.padding(start = 4.dp))
        } else {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(vertical = 4.dp),
            ) {
                areas.forEach { area -> key(area.id) { AreaRow(area) { deleting = area } } }
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(32.dp))
    }

    namingBounds?.let { bounds ->
        NameAreaSheet(
            defaultName = "Area ${areas.size + 1}",
            sizeText = estimate?.let { "About ${OfflineMaps.formatSize(it.second)}" },
            onConfirm = { name -> OfflineMaps.startDownload(ctx, name, bounds); namingBounds = null },
            onDismiss = { namingBounds = null },
        )
    }
    deleting?.let { area ->
        DeleteAreaSheet(area, onDelete = { OfflineMaps.delete(area); deleting = null }, onDismiss = { deleting = null })
    }
}

@Composable
private fun DownloadCard(dl: OfflineMaps.Download) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(InkCard).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when { dl.error != null -> "Download failed"; dl.done -> "${dl.name} is ready"; else -> "Downloading ${dl.name}" },
                    color = OnInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
                )
                Text(
                    dl.error ?: if (dl.done) "${OfflineMaps.formatSize(dl.sizeBytes)} saved for offline use"
                    else "${dl.percent}% · ${OfflineMaps.formatSize(dl.sizeBytes)}",
                    color = if (dl.error != null) UrgDue else OnInkMuted, fontSize = 12.5.sp, fontFamily = AppFont,
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape).background(InkCardHi)
                    .clickable { if (dl.done || dl.error != null) OfflineMaps.clearDownloadStatus() else OfflineMaps.cancelDownload() },
            ) { Icon(OpenDashIcons.X, if (dl.done || dl.error != null) "Dismiss" else "Cancel download", tint = OnInk, modifier = Modifier.size(16.dp)) }
        }
        if (dl.error == null && !dl.done) {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(6.dp).clip(androidx.compose.foundation.shape.CircleShape).background(InkCardHi)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((dl.percent / 100f).coerceIn(0.03f, 1f))
                    .clip(androidx.compose.foundation.shape.CircleShape).background(Lime))
            }
        }
    }
}

@Composable
private fun AreaRow(area: OfflineMaps.Area, onDelete: () -> Unit) {
    val indexing = area.name in OfflineMaps.indexing.collectAsState().value
    val failed = area.name in OfflineMaps.indexFailed.collectAsState().value
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(38.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) { Icon(OpenDashIcons.Mountains, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(19.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(area.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont)
            val bad = !area.complete || (area.placesCount == 0 && !indexing)
            Text(
                when {
                    !area.complete -> "Incomplete · ${OfflineMaps.formatSize(area.sizeBytes)}"
                    indexing -> "${OfflineMaps.formatSize(area.sizeBytes)} · indexing search…"
                    failed -> "${OfflineMaps.formatSize(area.sizeBytes)} · search index failed · tap to retry"
                    area.placesCount == 0 -> "${OfflineMaps.formatSize(area.sizeBytes)} · search not indexed · tap to retry"
                    else -> "${OfflineMaps.formatSize(area.sizeBytes)} · %,d places".format(area.placesCount)
                },
                color = if (bad) UrgSoon else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, fontFamily = AppFont,
                modifier = if (area.complete && area.placesCount == 0 && !indexing)
                    Modifier.clickable { OfflineMaps.retryIndex(area) } else Modifier,
            )
            // Indexing needs internet (Overpass); one request, so an indeterminate bar.
            if (indexing) androidx.compose.material3.LinearProgressIndicator(
                color = Lime, trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).clip(androidx.compose.foundation.shape.CircleShape),
            )
        }
        RoundIcon(OpenDashIcons.Trash, "Delete ${area.name}", onClick = onDelete)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun OSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = null,
        sheetGesturesEnabled = false,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp).padding(top = 18.dp, bottom = 16.dp), content = content)
    }
}

@Composable
internal fun OSheetHead(title: String, sub: String?, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = AppFont)
            if (sub != null) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont)
        }
        RoundIcon(OpenDashIcons.X, "Close", onClick = onClose)
    }
}

@Composable
private fun NameAreaSheet(defaultName: String, sizeText: String?, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(defaultName) }
    OSheet(onDismiss) {
        OSheetHead("Name this area", sizeText, onDismiss)
        Spacer(Modifier.height(16.dp))
        FieldLabel("Name")
        InputBox(name, { name = it.take(40) }, "e.g. Spiti valley")
        Spacer(Modifier.height(20.dp))
        LimePill("Download", OpenDashIcons.Download, Modifier.fillMaxWidth(), fill = true) { onConfirm(name) }
    }
}

@Composable
private fun DeleteAreaSheet(area: OfflineMaps.Area, onDelete: () -> Unit, onDismiss: () -> Unit) {
    OSheet(onDismiss) {
        OSheetHead("Delete ${area.name}?", "Frees ${OfflineMaps.formatSize(area.sizeBytes)}. You'll need signal to ride there again.", onDismiss)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Keep", Modifier.weight(1f), dark = false, onClick = onDismiss)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.weight(1f).clip(androidx.compose.foundation.shape.CircleShape).background(UrgDue)
                    .clickable(onClick = onDelete).padding(vertical = 14.dp),
            ) { Text("Delete", color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont) }
        }
    }
}

/** Rough average for OpenFreeMap vector tiles across z6 to z16 (calibrated on a real download). */
private const val AVG_TILE_BYTES = 5_000L

/** Number of tiles covering [b] across zoom levels [z0]..[z1] (web mercator). */
private fun tileCount(b: LatLngBounds, z0: Int, z1: Int): Long {
    fun x(lon: Double, z: Int) = ((lon + 180.0) / 360.0 * (1 shl z)).toInt()
    fun y(lat: Double, z: Int): Int {
        val r = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        return ((1 - kotlin.math.ln(kotlin.math.tan(r) + 1 / kotlin.math.cos(r)) / Math.PI) / 2 * (1 shl z)).toInt()
    }
    var n = 0L
    for (z in z0..z1) {
        val dx = (x(b.longitudeEast, z) - x(b.longitudeWest, z)).let { kotlin.math.abs(it) } + 1
        val dy = (y(b.latitudeSouth, z) - y(b.latitudeNorth, z)).let { kotlin.math.abs(it) } + 1
        n += dx.toLong() * dy
    }
    return n
}

/** Inset from the map edge to the selection frame, in dp — must match the drawn frame. */
private const val SELECTION_INSET = 22f

/** Bounds of the on-screen selection frame, from its pixel corners. */
private fun selectionBounds(mapView: MapView, map: MapLibreMap): LatLngBounds {
    val density = mapView.resources.displayMetrics.density
    val inset = SELECTION_INSET * density
    val w = mapView.width.toFloat()
    val h = mapView.height.toFloat()
    val proj = map.projection
    val a = proj.fromScreenLocation(PointF(inset, inset))
    val b = proj.fromScreenLocation(PointF(w - inset, h - inset))
    return LatLngBounds.Builder().include(a).include(b).build()
}
