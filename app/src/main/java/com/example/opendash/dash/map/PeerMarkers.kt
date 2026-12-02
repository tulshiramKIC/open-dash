package com.example.opendash.dash.map

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import com.example.opendash.data.GroupRide
import com.example.opendash.dash.nav.GeoPoint
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Group-ride riders on the dash video. Visible riders get a coloured initial pin; riders
 * outside the round dash view get an edge badge pinned to the circle, pointing their way,
 * with their distance — so you always know where your group is.
 */
object PeerMarkers {
    private val COLORS = intArrayOf(
        Color.rgb(234, 67, 53), Color.rgb(52, 168, 83), Color.rgb(161, 66, 244),
        Color.rgb(249, 171, 0), Color.rgb(36, 193, 224),
    )
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val dist = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; textSize = 12f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun colorOf(p: GroupRide.Peer) =
        if (p.isStale) Color.rgb(154, 160, 166) else COLORS[(p.id.hashCode() and 0x7fffffff) % COLORS.size]

    /**
     * @param project geo → screen (frame px); null when it can't be projected.
     * @param rider rider's screen position (edge arrows point from here); null = frame centre.
     */
    fun draw(
        c: Canvas, w: Int, h: Int, night: Boolean,
        riderLat: Double?, riderLng: Double?,
        rider: Pair<Float, Float>?, project: (Double, Double) -> Pair<Float, Float>?,
    ) {
        if (!com.example.opendash.data.NavSettings.ridersOnDash.value) return
        val peers = GroupRide.state.value.peers
        if (peers.isEmpty()) return
        // Visible region of the round dash inside the 526×300 frame: circle centre (w/2, w/2),
        // radius w/2, cut by the frame bottom. Keep markers a margin inside it.
        val cx = w / 2f; val cy = w / 2f; val r = w / 2f - 22f; val top = 22f; val bottom = h - 16f
        fun inside(x: Float, y: Float) = hypot(x - cx, y - cy) <= r && y in top..bottom && x in 16f..(w - 16f)
        val (ox, oy) = rider ?: (w / 2f to h * 0.6f)
        dist.color = if (night) Color.rgb(230, 232, 236) else Color.rgb(30, 32, 34)
        for (p in peers) {
            if (p.isStale) continue   // gone quiet (left / reconnected under a new id): not on the dash
            val pt = project(p.lat, p.lng) ?: continue
            val col = colorOf(p)
            if (inside(pt.first, pt.second)) {
                pin(c, pt.first, pt.second, col, p.name, 13f)
                continue
            }
            // Off-screen: walk from the rider toward the peer, stop at the visible edge.
            var lo = 0f; var hi = 1f
            repeat(18) { val m = (lo + hi) / 2; if (inside(ox + (pt.first - ox) * m, oy + (pt.second - oy) * m)) lo = m else hi = m }
            val ex = ox + (pt.first - ox) * lo; val ey = oy + (pt.second - oy) * lo
            val ang = atan2(pt.second - oy, pt.first - ox)
            // pointer triangle on the outer side
            c.save(); c.rotate(Math.toDegrees(ang.toDouble()).toFloat(), ex, ey)
            fill.color = col
            c.drawPath(Path().apply { moveTo(ex + 20f, ey); lineTo(ex + 10f, ey - 7f); lineTo(ex + 10f, ey + 7f); close() }, fill)
            c.restore()
            pin(c, ex, ey, col, p.name, 11f)
            if (riderLat != null && riderLng != null) {
                val d = GeoPoint.distMeters(GeoPoint(riderLat, riderLng), GeoPoint(p.lat, p.lng))
                val label = if (d >= 1000) "%.1f km".format(d / 1000) else "${d.toInt()} m"
                val ly = if (ey > cy - 40) ey - 16f else ey + 26f   // label on the inner side
                c.drawText(label, ex, ly, dist)
            }
        }
    }

    private fun pin(c: Canvas, x: Float, y: Float, col: Int, name: String, rad: Float) {
        fill.color = Color.argb(70, 0, 0, 0); c.drawCircle(x, y + 1.5f, rad + 3f, fill)
        fill.color = Color.WHITE; c.drawCircle(x, y, rad + 2.5f, fill)
        fill.color = col; c.drawCircle(x, y, rad, fill)
        text.textSize = rad * 1.15f
        c.drawText(name.take(1).uppercase(), x, y + rad * 0.4f, text)
    }
}
