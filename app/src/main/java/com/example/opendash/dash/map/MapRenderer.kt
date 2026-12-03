package com.example.opendash.dash.map

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import com.example.opendash.dash.nav.GeoPoint

/**
 * Draws the navigation frame for the Tripper Dash (526 × 300).
 *
 * Layers: OSM tiles (already dark-filtered by TileProvider) → road route polyline
 * → destination pin → rider marker → top banner (name + remaining) → maneuver chip.
 * Optional heading-up rotation. Paint/Path/Rect objects are reused across frames
 * to avoid per-frame allocation churn.
 */
class MapRenderer(private val tiles: TileProvider) {

    data class Frame(
        val centerLat: Double,
        val centerLng: Double,
        val zoom: Int,
        val headingUp: Boolean = false,
        val heading: Float = 0f,           // travel bearing, degrees
        val riderLat: Double? = null,
        val riderLng: Double? = null,
        val destLat: Double? = null,
        val destLng: Double? = null,
        val destName: String? = null,
        val route: List<GeoPoint> = emptyList(),
        /** Geometry index the rider has passed — route[0..idx] draws grey (ridden). */
        val travelledIdx: Int = 0,
        val alternates: List<List<GeoPoint>> = emptyList(), // drawn faded under [route]
        val maneuverText: String? = null,  // e.g. "Turn left · 400 m"
        val remainingText: String? = null, // e.g. "186 km"
        val tilt3d: Boolean = false,       // perspective 3D view (nav heading-up only)
        val etaPrimary: String? = null,    // big glance value, e.g. "24 min" (nav only)
        val etaSecondary: String? = null,  // smaller line, e.g. "18 km · 13:32"
        val gpsWeak: Boolean = false,
        val gpsLost: Boolean = false,
        val showMediaOverlay: Boolean = false,
        val gpsTopOffset: Float = 14f,
        val night: Boolean = false,        // Settings → Map look (Auto/Day/Night)
    )

    private val bgColor   = Color.rgb(229, 227, 223) // Google Maps land colour, behind missing tiles
    private val routeBlue = Color.rgb(66, 133, 244)  // Google Maps directions blue (#4285F4)
    private val googleRed = Color.rgb(234, 67, 53)   // Google destination pin red (#EA4335)

    private val tilePaint  = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        // Google tiles already carry the right colours/contrast — only a gentle
        // saturation nudge to help against the dash TFT's daylight wash-out. No
        // brightness/contrast tricks (those flattened or clipped the map before).
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.2f) })
    }
    // Night: Google has no dark tiles — invert brightness, rotate hue 180° (water stays blue,
    // parks green), then dim a little. Same idea as the app maps' night look.
    private val nightTilePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        val m = ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,  0f, -1f, 0f, 0f, 255f,  0f, 0f, -1f, 0f, 255f,  0f, 0f, 0f, 1f, 0f))
        m.postConcat(ColorMatrix(floatArrayOf(            // hue rotate 180°
            -0.574f, 1.430f, 0.144f, 0f, 0f,
             0.426f, 0.430f, 0.144f, 0f, 0f,
             0.426f, 1.430f, -0.856f, 0f, 0f,
             0f, 0f, 0f, 1f, 0f)))
        m.postConcat(ColorMatrix().apply { setScale(0.85f, 0.85f, 0.88f, 1f) })
        colorFilter = ColorMatrixColorFilter(m)
    }
    private val routeCasing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor(com.example.opendash.ui.theme.RouteColors.STROKE); style = Paint.Style.STROKE
        strokeWidth = 11f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    // Ridden part of the route: flat grey — congestion/blue only matter ahead.
    private val travelledPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(154, 160, 166); style = Paint.Style.STROKE
        strokeWidth = 6f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor(com.example.opendash.ui.theme.RouteColors.ACTIVE); style = Paint.Style.STROKE
        strokeWidth = 6f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    // Alternative routes: grey, thinner, drawn under the active blue route.
    private val altRoutePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(154, 160, 166); style = Paint.Style.STROKE
        strokeWidth = 5f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint     = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint    = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 22f; isFakeBoldText = true }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = routeBlue; textSize = 19f; isFakeBoldText = true }
    private val bannerPaint  = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 13, 15, 17) }
    private val standbyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(60, 64, 67); textSize = 22f; isFakeBoldText = true }

    // ETA pill (drawn in screen space, bottom-centre, inside the round safe zone)
    private val etaBgPaint     = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(232, 20, 22, 26) }
    private val etaBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 1.5f }
    private val etaBigPaint    = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(126, 217, 87); textSize = 20f; isFakeBoldText = true; textAlign = Paint.Align.CENTER }   // Google-nav green
    private val etaSmallPaint  = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(196, 201, 208); textSize = 12f; textAlign = Paint.Align.CENTER }
    private val gpsPillText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13f
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    // Reused across frames
    private val routePath = Path()
    private val riderPath = Path()
    private val tmpRect = RectF()
    private val pillRect = RectF()
    private val textBounds = Rect()
    private val tiltMatrix = Matrix()
    private val tiltSrc = FloatArray(8)
    private val tiltDst = FloatArray(8)

    fun draw(canvas: Canvas, f: Frame) {
        val w = canvas.width
        val h = canvas.height
        canvas.drawColor(if (f.night) Color.rgb(36, 47, 62) else bgColor)
        tiles.night = f.night

        val rotate = f.headingUp
        val tilt = rotate && f.tilt3d
        // Nav view: bias the rider toward the lower third so the road AHEAD fills the
        // screen (like Google Maps navigation). 3D pushes it lower still. North-up
        // view keeps the rider centred.
        val pivotY = if (rotate) (if (tilt) h * 0.80f else h * 0.78f) else h / 2f   // rider low like the RE app's Google view, more road ahead

        val ts = Mercator.TILE_SIZE
        val cx = Mercator.lngToTileX(f.centerLng, f.zoom) * ts
        val cy = Mercator.latToTileY(f.centerLat, f.zoom) * ts
        val left = cx - w / 2.0
        val top  = cy - pivotY

        fun sx(lng: Double) = (Mercator.lngToTileX(lng, f.zoom) * ts - left).toFloat()
        fun sy(lat: Double) = (Mercator.latToTileY(lat, f.zoom) * ts - top).toFloat()

        if (rotate) {
            canvas.save()
            if (tilt) {
                // Perspective tilt: warp the flat frame into a trapezoid that converges
                // toward the top, so the road ahead recedes into the distance (the
                // Google-Maps 3D look). Near things (rider, bottom) stay ~undistorted;
                // far things (dest, route ahead) shrink, which is exactly right.
                val inset = w * 0.18f
                tiltSrc[0] = 0f;          tiltSrc[1] = 0f
                tiltSrc[2] = w.toFloat(); tiltSrc[3] = 0f
                tiltSrc[4] = w.toFloat(); tiltSrc[5] = h.toFloat()
                tiltSrc[6] = 0f;          tiltSrc[7] = h.toFloat()
                tiltDst[0] = inset;          tiltDst[1] = 0f
                tiltDst[2] = w - inset;      tiltDst[3] = 0f
                tiltDst[4] = w.toFloat();    tiltDst[5] = h.toFloat()
                tiltDst[6] = 0f;             tiltDst[7] = h.toFloat()
                tiltMatrix.setPolyToPoly(tiltSrc, 0, tiltDst, 0, 4)
                canvas.concat(tiltMatrix)
            }
            canvas.rotate(-f.heading, w / 2f, pivotY)
        }

        // ── Tiles (padded when rotating so corners are covered) ──
        val pad = if (rotate) (maxOf(w, h) * 0.45).toInt() else 0
        val txMin = Math.floorDiv((left - pad).toInt(), ts)
        val tyMin = Math.floorDiv((top - pad).toInt(), ts)
        val txMax = Math.floorDiv((left + w + pad).toInt(), ts)
        val tyMax = Math.floorDiv((top + h + pad).toInt(), ts)
        for (tx in txMin..txMax) for (ty in tyMin..tyMax) {
            val bmp = tiles.get(f.zoom, tx, ty) ?: continue
            val dstL = (tx * ts - left).toFloat()
            val dstT = (ty * ts - top).toFloat()
            tmpRect.set(dstL, dstT, dstL + ts, dstT + ts)
            // Night: Google serves real night tiles; OpenStreetMap has none, so darken those here.
            val osmNight = f.night && !com.example.opendash.data.NavSettings.googleMaps.value
            canvas.drawBitmap(bmp, null, tmpRect, if (osmNight) nightTilePaint else tilePaint)
        }

        // ── Alternative routes (grey, under the active route) ──
        for (alt in f.alternates) {
            if (alt.size < 2) continue
            routePath.reset()
            routePath.moveTo(sx(alt[0].lng), sy(alt[0].lat))
            for (i in 1 until alt.size) routePath.lineTo(sx(alt[i].lng), sy(alt[i].lat))
            canvas.drawPath(routePath, altRoutePaint)
        }

        // ── Road route polyline: ridden part grey, ahead blue ──
        if (f.route.size >= 2) {
            routePath.reset()
            routePath.moveTo(sx(f.route[0].lng), sy(f.route[0].lat))
            for (i in 1 until f.route.size) routePath.lineTo(sx(f.route[i].lng), sy(f.route[i].lat))

            val split = f.travelledIdx.coerceIn(0, f.route.size - 1)
            if (split > 0) {
                // Ridden part: plain grey, no outline (matches the phone map).
                routePath.reset()
                routePath.moveTo(sx(f.route[0].lng), sy(f.route[0].lat))
                for (i in 1..split) routePath.lineTo(sx(f.route[i].lng), sy(f.route[i].lat))
                canvas.drawPath(routePath, travelledPaint)
                routePath.reset()
                routePath.moveTo(sx(f.route[split].lng), sy(f.route[split].lat))
                for (i in split + 1 until f.route.size) routePath.lineTo(sx(f.route[i].lng), sy(f.route[i].lat))
                canvas.drawPath(routePath, routeCasing)
                canvas.drawPath(routePath, routePaint)
            } else {
                canvas.drawPath(routePath, routeCasing)
                canvas.drawPath(routePath, routePaint)
            }
        }

        // ── Destination pin ──
        if (f.destLat != null && f.destLng != null) {
            val dx = sx(f.destLng); val dy = sy(f.destLat)
            // Google-style red destination pin (white ring + red fill).
            dotPaint.color = Color.WHITE; canvas.drawCircle(dx, dy, 12f, dotPaint)
            dotPaint.color = googleRed; canvas.drawCircle(dx, dy, 9f, dotPaint)
            dotPaint.color = Color.WHITE; canvas.drawCircle(dx, dy, 3.5f, dotPaint)
        }

        // ── Rider marker: Google-Maps nav arrow — blue arrow in a white disc, soft shadow.
        //    Always blue (no amber/grey GPS states: the RE app's Google view has none). ──
        if (f.riderLat != null && f.riderLng != null) {
            val rx = sx(f.riderLng); val ry = sy(f.riderLat)
            dotPaint.color = Color.argb(40, 0, 0, 0); canvas.drawCircle(rx, ry, 19f, dotPaint)   // shadow
            dotPaint.color = Color.WHITE; canvas.drawCircle(rx, ry, 16f, dotPaint)
            // Navigation arrow with a notched tail, pointing along the travel bearing (when the
            // map is heading-up the canvas is already turned, so this ends up pointing up).
            riderPath.reset()
            riderPath.moveTo(rx, ry - 11f)
            riderPath.lineTo(rx + 8.5f, ry + 9f)
            riderPath.lineTo(rx, ry + 4.5f)
            riderPath.lineTo(rx - 8.5f, ry + 9f)
            riderPath.close()
            canvas.save(); canvas.rotate(f.heading, rx, ry)
            dotPaint.color = routeBlue; canvas.drawPath(riderPath, dotPaint)
            canvas.restore()
        }

        if (rotate) canvas.restore()

        // ── Group-ride riders (screen space; off-view riders pinned to the dash edge) ──
        val rad = Math.toRadians(-f.heading.toDouble())
        val cosA = Math.cos(rad).toFloat(); val sinA = Math.sin(rad).toFloat()
        val proj: (Double, Double) -> Pair<Float, Float> = { lat, lng ->
            val x = sx(lng); val y = sy(lat)
            if (!rotate) x to y else {
                val dx = x - w / 2f; val dy = y - pivotY
                (w / 2f + dx * cosA - dy * sinA) to (pivotY + dx * sinA + dy * cosA)
            }
        }
        PeerMarkers.draw(canvas, w, h, f.night, f.riderLat, f.riderLng,
            if (f.riderLat != null && f.riderLng != null) proj(f.riderLat, f.riderLng) else null, proj)

        // (No ETA pill on the dash video: it covered the road ahead, and the RE-style view
        //  keeps the map clear — remaining km + arrival go to the dash's own band.)
        // (No GPS-quality pill on the dash: the app doesn't show one, nor does the RE app.)

        // No other on-map text overlays — the dash's own widgets show name/turn, and the
        // round bezel clips anything near the top edge.

        // ── Standby when nothing to show (dark text on the light map bg) ──
        if (f.riderLat == null && f.destLat == null) {
            val msg = "OpenDash · waiting for GPS"
            standbyPaint.getTextBounds(msg, 0, msg.length, textBounds)
            canvas.drawText(msg, (w - textBounds.width()) / 2f, h / 2f, standbyPaint)
        }
    }
}
