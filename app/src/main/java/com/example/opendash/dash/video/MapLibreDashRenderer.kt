package com.example.opendash.dash.video

import android.app.Presentation
import android.content.Context
import android.graphics.Canvas
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.View
import android.widget.FrameLayout
import com.example.opendash.dash.map.MapRenderer
import com.example.opendash.util.DebugLog
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * Phase 2 dash renderer: a MapLibre map (OpenFreeMap vector, same look as the app maps) drawn
 * on an off-screen VirtualDisplay whose Surface IS the H.264 encoder's input — GPU → encoder,
 * no pixel copies, works with the phone screen off. A transparent overlay view on top draws
 * the rider arrow and our labels (music / turn / call) with the existing Canvas code.
 *
 * All calls must be on the main thread ([update] posts itself).
 */
class MapLibreDashRenderer(
    context: Context,
    surface: Surface,
    private val width: Int,
    private val height: Int,
    private val drawOverlays: (Canvas, Int, Int) -> Unit,
) {
    companion object {
        const val TAG = "MapLibreDash"
        const val STYLE_URL = com.example.opendash.data.OfflineMaps.MAP_STYLE_URL
        const val DPI = 200            // ~1.25x: labels readable on the small round dash
        const val RIDER_Y = 0.78f      // rider low on screen, like the RE app's Google view
    }

    private val main = Handler(Looper.getMainLooper())
    private val app = context.applicationContext
    private val vd: VirtualDisplay = (app.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
        .createVirtualDisplay("OpenDashDash", width, height, DPI, surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION)
    private var presentation: Presentation? = null
    private var mapView: MapView? = null
    private var map: MapLibreMap? = null
    private var styleNight: Boolean? = null
    private var overlay: View? = null
    @Volatile private var last: MapRenderer.Frame? = null
    @Volatile private var maxFps = 6

    /** Cap MapLibre's render rate to the adaptive stream fps (4-12). */
    fun setMaxFps(fps: Int) { maxFps = fps; main.post { mapView?.setMaximumFps(fps) } }

    init {
        main.post {
            runCatching {
                val themed = android.view.ContextThemeWrapper(app, android.R.style.Theme_DeviceDefault_NoActionBar)
                val p = Presentation(themed, vd.display)
                val opts = MapLibreMapOptions.createFromAttributes(p.context).textureMode(false)
                    .attributionEnabled(false).logoEnabled(false).compassEnabled(false)
                val mv = MapView(p.context, opts)
                val ov = object : View(p.context) {
                    init { setWillNotDraw(false) }
                    override fun onDraw(c: Canvas) {
                        val f = last ?: return
                        drawRider(c, f)
                        val pj = map?.projection
                        val proj: (Double, Double) -> Pair<Float, Float>? = { la, ln ->
                            pj?.toScreenLocation(LatLng(la, ln))?.let { it.x to it.y } }
                        com.example.opendash.dash.map.PeerMarkers.draw(c, width, height, f.night, f.riderLat, f.riderLng,
                            if (f.riderLat != null && f.riderLng != null) proj(f.riderLat, f.riderLng) else null, proj)
                        drawOverlays(c, width, height)
                    }
                }
                p.setContentView(FrameLayout(p.context).apply {
                    addView(mv, FrameLayout.LayoutParams(-1, -1)); addView(ov, FrameLayout.LayoutParams(-1, -1))
                })
                p.show()
                mv.onCreate(null); mv.onStart(); mv.onResume()
                mv.setMaximumFps(maxFps)   // render at the stream rate, not the display's 30-60 fps
                mv.getMapAsync { m -> m.uiSettings.setAllGesturesEnabled(false); map = m }
                presentation = p; mapView = mv; overlay = ov
                DebugLog.i(TAG) { "Off-screen MapLibre dash up (${width}x$height @${DPI}dpi)" }
            }.onFailure { DebugLog.e(TAG, { "Failed to start off-screen map" }, it) }
        }
    }

    /** Move the camera + refresh route/overlays for this frame. Thread-safe. */
    fun update(f: MapRenderer.Frame) {
        last = f
        main.post { applyFrame(f) }
    }

    private fun applyFrame(f: MapRenderer.Frame) {
        val m = map ?: return
        if (styleNight != f.night) {          // (re)load style on first frame and day/night change
            styleNight = f.night
            m.setStyle(Style.Builder().fromUri(STYLE_URL)) { st ->
                com.example.opendash.ui.components.disable3dBuildingsPublic(st)
                if (f.night) com.example.opendash.ui.components.applyGoogleNightPublic(st)
                st.addSource(GeoJsonSource("route-done"))
                st.addSource(GeoJsonSource("route"))
                // Ridden part: plain grey, no outline, under the road ahead (matches the phone map).
                st.addLayer(LineLayer("route-done-line", "route-done").withProperties(
                    PropertyFactory.lineColor(android.graphics.Color.rgb(154, 160, 166)), PropertyFactory.lineWidth(6f),
                    PropertyFactory.lineCap("round"), PropertyFactory.lineJoin("round")))
                st.addLayer(LineLayer("route-casing", "route").withProperties(
                    PropertyFactory.lineColor(android.graphics.Color.parseColor(com.example.opendash.ui.theme.RouteColors.STROKE)), PropertyFactory.lineWidth(9f),
                    PropertyFactory.lineCap("round"), PropertyFactory.lineJoin("round")))
                st.addLayer(LineLayer("route-line", "route").withProperties(
                    PropertyFactory.lineColor(android.graphics.Color.parseColor(com.example.opendash.ui.theme.RouteColors.ACTIVE)), PropertyFactory.lineWidth(6f),
                    PropertyFactory.lineCap("round"), PropertyFactory.lineJoin("round")))
                setRoute(st, f)
            }
        }
        m.style?.let { setRoute(it, f) }
        // Raster z with 256-px tiles ≈ MapLibre zoom-1 (512-px vector tiles).
        val top = (height * (2 * RIDER_Y - 1)).toDouble()
        m.moveCamera(org.maplibre.android.camera.CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder()
                .target(LatLng(f.centerLat, f.centerLng))
                .zoom(f.zoom - 1.0)
                .bearing(if (f.headingUp) f.heading.toDouble() else 0.0)
                .padding(0.0, if (f.headingUp) top else 0.0, 0.0, 0.0)
                .build()))
        overlay?.invalidate()
    }

    private var routeSig = 0
    private fun setRoute(st: Style, f: MapRenderer.Frame) {
        val split = if (f.route.size >= 2) f.travelledIdx.coerceIn(0, f.route.size - 1) else 0
        val sig = (f.route.size * 31 + (f.route.firstOrNull()?.lat?.hashCode() ?: 0)) * 31 + split
        if (sig == routeSig && st.getSource("route") != null) return
        routeSig = sig
        val src = st.getSourceAs<GeoJsonSource>("route") ?: return
        val done = st.getSourceAs<GeoJsonSource>("route-done")
        val empty = org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList())
        if (f.route.size < 2) { src.setGeoJson(empty); done?.setGeoJson(empty); return }
        fun line(pts: List<com.example.opendash.dash.nav.GeoPoint>) =
            LineString.fromLngLats(pts.map { Point.fromLngLat(it.lng, it.lat) })
        if (split > 0) {
            done?.setGeoJson(line(f.route.subList(0, split + 1)))
            src.setGeoJson(line(f.route.subList(split, f.route.size)))
        } else {
            done?.setGeoJson(empty)
            src.setGeoJson(line(f.route))
        }
    }

    /** Google-style blue arrow in a white disc where the rider is on screen. */
    private fun drawRider(c: Canvas, f: MapRenderer.Frame) {
        if (f.riderLat == null) return
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        // Project the real rider position (camera follows a smoothed/look-ahead centre).
        val pt = map?.projection?.toScreenLocation(LatLng(f.riderLat, f.riderLng ?: return))
        val x = pt?.x ?: (width / 2f); val y = pt?.y ?: (if (f.headingUp) height * RIDER_Y else height / 2f)
        p.color = android.graphics.Color.argb(40, 0, 0, 0); c.drawCircle(x, y, 19f, p)
        p.color = android.graphics.Color.WHITE; c.drawCircle(x, y, 16f, p)
        val path = android.graphics.Path().apply {
            moveTo(x, y - 11f); lineTo(x + 8.5f, y + 9f); lineTo(x, y + 4.5f); lineTo(x - 8.5f, y + 9f); close()
        }
        c.save(); if (!f.headingUp) c.rotate(f.heading, x, y)
        p.color = android.graphics.Color.rgb(66, 133, 244); c.drawPath(path, p); c.restore()
    }

    fun release() {
        main.post {
            runCatching { mapView?.onPause(); mapView?.onStop(); mapView?.onDestroy() }
            runCatching { presentation?.dismiss() }
            runCatching { vd.release() }
            map = null; mapView = null; presentation = null
        }
    }
}
