package com.example.opendash.aa

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextUtils
import android.text.TextPaint
import kotlin.math.cos
import kotlin.math.sin

/**
 * OpenDash's own turn card for the MAP shape (Maps' card is off the dash there): a compact pill in the
 * dome's top cap, just under the clock — arrow, distance, road. Drawn in dash pixels (526x300).
 */
object AaTurnCard {
    private const val W = 232f
    private const val H = 50f
    private const val TEAL = 0xFF0B6E63.toInt()

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEAL }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 19f; isFakeBoldText = true
    }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD6EFEA.toInt(); textSize = 12.5f }

    /** Nothing is drawn while there is no active guidance (or it went stale). */
    fun draw(c: Canvas, w: Int, nav: AaNav, clockShown: Boolean) {
        // Shown from the first guidance message until Android Auto says guidance ended (or the session ends):
        // Maps sends nothing new while you stand still, so no timeout.
        if (!nav.active) return
        val top = if (clockShown) 38f else 14f
        val r = RectF(w / 2f - W / 2, top, w / 2f + W / 2, top + H)
        c.drawRoundRect(r, 14f, 14f, bg)

        val ax = r.left + 28f
        val ay = r.centerY()
        if (nav.rerouting) drawRerouting(c, ax, ay) else drawArrow(c, nav.maneuver, nav.roundaboutExit, ax, ay)

        val textX = r.left + 54f
        val maxW = r.right - 12f - textX
        val dist = if (nav.rerouting) "Rerouting" else nav.distanceLabel().ifBlank { "Go" }
        val road = TextUtils.ellipsize(nav.road, small, maxW, TextUtils.TruncateAt.END).toString()
        if (road.isBlank()) {
            c.drawText(dist, textX, ay + 7f, big)
        } else {
            c.drawText(dist, textX, ay - 1f, big)
            c.drawText(road, textX, ay + 15f, small)
        }
    }

    private fun drawArrow(c: Canvas, type: Int, exit: Int, cx: Float, cy: Float) {
        when {
            AaNav.isRoundabout(type) -> {
                c.drawCircle(cx, cy, 9f, ink)
                if (exit > 0) {
                    val t = exit.toString()
                    small.color = Color.WHITE
                    c.drawText(t, cx - small.measureText(t) / 2, cy + 4.5f, small)
                    small.color = 0xFFD6EFEA.toInt()
                }
                c.drawLine(cx, cy + 9f, cx, cy + 17f, ink)
            }
            AaNav.isDestination(type) -> {
                c.drawCircle(cx, cy - 4f, 8f, ink)
                c.drawCircle(cx, cy - 4f, 2.5f, fill)
                c.drawLine(cx, cy + 4f, cx, cy + 16f, ink)
            }
            AaNav.isUTurn(type) -> {
                val s = if (AaNav.isUTurnLeft(type)) -1f else 1f
                val p = Path().apply {
                    moveTo(cx + 6f * s, cy + 16f); lineTo(cx + 6f * s, cy - 4f)
                    quadTo(cx + 6f * s, cy - 14f, cx - 1f * s, cy - 14f)
                    quadTo(cx - 8f * s, cy - 14f, cx - 8f * s, cy - 4f); lineTo(cx - 8f * s, cy + 6f)
                }
                c.drawPath(p, ink)
                head(c, cx - 8f * s, cy + 8f, 180f)
            }
            else -> {
                val a = AaNav.angle(type) ?: 0f
                // Stem up to the junction, then a leg in the turn's direction, with the head on its end.
                val jx = cx; val jy = cy + 2f
                c.drawLine(cx, cy + 17f, jx, jy, ink)
                val rad = Math.toRadians(a.toDouble())
                val ex = (jx + 15f * sin(rad)).toFloat()
                val ey = (jy - 15f * cos(rad)).toFloat()
                c.drawLine(jx, jy, ex, ey, ink)
                head(c, ex, ey, a)
            }
        }
    }

    /** A filled arrow head at (x, y) pointing [deg] (0 = up, 90 = right). */
    private fun head(c: Canvas, x: Float, y: Float, deg: Float) {
        c.save()
        c.rotate(deg, x, y)
        c.drawPath(Path().apply { moveTo(x, y - 6f); lineTo(x - 6f, y + 3f); lineTo(x + 6f, y + 3f); close() }, fill)
        c.restore()
    }

    private fun drawRerouting(c: Canvas, cx: Float, cy: Float) {
        c.drawArc(RectF(cx - 10f, cy - 10f, cx + 10f, cy + 10f), -60f, 280f, false, ink)
        head(c, cx + 5f, cy - 9f, 60f)
    }

}
