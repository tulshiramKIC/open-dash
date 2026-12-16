package com.example.opendash.aa

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Insets top / bottom / left / right in Android Auto pixels (the proto's VideoInsets order). */
data class AaInsets(val top: Int, val bottom: Int, val left: Int, val right: Int) {
    companion object { val ZERO = AaInsets(0, 0, 0, 0) }
}

data class AaRect(val x: Int, val y: Int, val w: Int, val h: Int)
data class AaRectF(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right get() = x + w
    val bottom get() = y + h
}

/** DOME = map over the whole visible dome, controls kept in a safe area (field 11).
 *  CLASSIC = WayFindR's measured crop of the 560x300 UI with a blurred fill (proven fallback). */
enum class AaLayoutMode { DOME, CLASSIC }

/** WIDE = biggest safe area (Android Auto likely keeps a side rail).
 *  SQUARE = narrower, taller safe area (to try for a bottom dock). */
/** TALL: starts high in the dome, narrower but ~30% taller, so Android Auto's side bar has room for all its icons. */
/** AUTO: no safe area at all; the redesign (18.3 beta) lays itself out on the whole dome-shaped screen. */
enum class AaSafeShape { WIDE, SQUARE, TALL, MAP, AUTO }

/** The dash's visible circle inside its 526x300 video frame (WayFindR's measurement, fw 11.63). */
data class DashDome(
    val cx: Float = 263f,
    val cy: Float = 257f,
    val r: Float = 259f,
    /** Keep controls this far inside the visible edge. */
    val border: Float = 6f,
) {
    fun halfWidthAt(y: Float): Float {
        val dy = y - cy
        val v = r * r - dy * dy
        return if (v <= 0f) 0f else sqrt(v)
    }

    fun contains(x: Float, y: Float): Boolean {
        val dx = x - cx; val dy = y - cy
        return dx * dx + dy * dy <= r * r
    }
}

/**
 * Everything the head unit tells Android Auto about the screen, and how the decoded
 * 800x480 picture is placed on the dash's 526x300 frame.
 */
data class AaGeometry(
    val mode: AaLayoutMode,
    val dpi: Int,
    /** Legacy VideoConfig fields 3/4: total margin width/height, split evenly by the phone. */
    val marginWidth: Int,
    val marginHeight: Int,
    /** UiConfig.margins (field 11.1): where the phone draws nothing. */
    val margins: AaInsets,
    /** UiConfig.content_insets (11.2) and stable_content_insets (11.3), relative to the UI area. */
    val contentInsets: AaInsets,
    /** Send VideoConfig field 11 at all (CLASSIC keeps WayFindR's proven setup without it). */
    val sendUiConfig: Boolean,
    /** Part of the 800x480 frame sent to the dash. */
    val crop: AaRect,
    /** Where [crop] lands in the 526x300 dash frame. */
    val dst: AaRect,
    /** Fill the rest of the frame with a blurred copy of the crop (CLASSIC). */
    val blurFill: Boolean,
    /** Safe area in dash pixels (DOME only), for drawing and tests. */
    val safeDash: AaRectF?,
    /**
     * The screen's rounded-corner radii in UI-area pixels (top-left, top-right, bottom-left, bottom-right), sent as
     * VideoConfig 11 → 8 (blended UI config) → 1: how a car with a rounded screen tells the redesign about its shape.
     */
    val cornerRadii: List<Int>? = null,
) {
    /** Android Auto's UI (and touch) area inside the 800x480 frame. */
    val uiLeft get() = margins.left
    val uiTop get() = margins.top
    val uiWidth get() = AaLayout.SRC_W - marginWidth
    val uiHeight get() = AaLayout.SRC_H - marginHeight

    /** A point of the 800x480 frame → touch coordinates (which start at the UI area). */
    fun frameToTouch(x: Int, y: Int): Pair<Int, Int> =
        (x - uiLeft).coerceIn(0, uiWidth - 1) to (y - uiTop).coerceIn(0, uiHeight - 1)

    /** A point on the dash (526x300) → the 800x480 frame, or null if it is outside the map crop. */
    fun dashToFrame(x: Float, y: Float): Pair<Int, Int>? {
        if (x < dst.x || y < dst.y || x > dst.x + dst.w || y > dst.y + dst.h) return null
        val fx = crop.x + (x - dst.x) * crop.w / dst.w
        val fy = crop.y + (y - dst.y) * crop.h / dst.h
        return fx.roundToInt() to fy.roundToInt()
    }
}

object AaLayout {
    const val SRC_W = 800
    const val SRC_H = 480
    const val DASH_W = 526
    const val DASH_H = 300

    /** Width/height cap of the SQUARE safe area. */
    const val SQUARE_ASPECT = 1.43f
    const val DEFAULT_TOP_WIDE = 84   // 386x210: Wide's full width, 20 px taller than before
    /** Wide's width is the dome's width at this row (386 px), whatever its top. */
    const val WIDE_WIDTH_ROW = 104f
    const val DEFAULT_TOP_SQUARE = 80
    /** Just under OpenDash's clock pill (y 14–34). */
    const val DEFAULT_TOP_TALL = 64   // ~314x230: the side bar's icons fit, cards stay readable
    /** Room kept free at the bottom of the dome for OpenDash's own dock (dash px). */
    const val DOCK_RESERVE = 36
    /** Extra room inside the dome's edge at the safe area's corners (dash px). */
    const val CORNER_PAD = 10f

    /**
     * Largest axis-aligned rectangle (dash px) whose top edge is [topY] and that stays inside
     * the visible dome, [reserveBottom] px above the frame's bottom edge.
     */
    fun safeRect(dome: DashDome, shape: AaSafeShape, topY: Float, reserveBottom: Float = 0f): AaRectF {
        val bottom = DASH_H - dome.border - reserveBottom
        val top = topY.coerceIn(dome.border, bottom - 40f)
        // The narrowest row is the one farthest from the circle's centre: one of the two edges.
        // CORNER_PAD: Android Auto's side-bar icons overhang the bar, so the top corners sit a little further in.
        // WIDE keeps the width of a rectangle starting at WIDE_WIDTH_ROW even when it starts higher: it only grows
        // taller, and its top corners then sit at the glass's edge (cards and the bar have rounded corners).
        val widthRow = if (shape == AaSafeShape.WIDE) max(top, WIDE_WIDTH_ROW) else top
        val half = min(dome.halfWidthAt(widthRow), dome.halfWidthAt(bottom)) - dome.border - CORNER_PAD
        var left = max(dome.cx - half, dome.border)
        val right = min(dome.cx + half, DASH_W - dome.border)
        var w = right - left
        val h = bottom - top
        if (shape == AaSafeShape.SQUARE) {
            val maxW = h * SQUARE_ASPECT
            if (w > maxW) { left += (w - maxW) / 2f; w = maxW }
        }
        return AaRectF(left, top, w, h)
    }

    /**
     * Full-dome layout: the phone renders 800 x 456 (the dash's own 526:300 shape, 12 px margins
     * top and bottom), the map fills it edge to edge, and content insets keep Android Auto's
     * cards and buttons inside the part of the dome the dash actually shows.
     */
    fun dome(
        dpi: Int,
        shape: AaSafeShape = AaSafeShape.WIDE,
        topY: Int = when (shape) {
            AaSafeShape.WIDE -> DEFAULT_TOP_WIDE
            AaSafeShape.SQUARE -> DEFAULT_TOP_SQUARE
            AaSafeShape.TALL, AaSafeShape.MAP, AaSafeShape.AUTO -> DEFAULT_TOP_TALL
        },
        reserveBottom: Int = 0,
        dome: DashDome = DashDome(),
    ): AaGeometry {
        val uiH = (SRC_W * DASH_H / DASH_W.toFloat()).roundToInt()   // 456
        val marginH = SRC_H - uiH                                     // 24
        val mTop = marginH / 2
        val mBottom = marginH - mTop
        val s = SRC_W / DASH_W.toFloat()                              // dash px → AA px
        val safe = safeRect(dome, shape, topY.toFloat(), reserveBottom.toFloat())
        fun px(v: Float) = ceil(v * s - 1e-3f).toInt().coerceAtLeast(0)
        val content = AaInsets(
            top = px(safe.y),
            bottom = px(DASH_H - safe.bottom),
            left = px(safe.x),
            right = px(DASH_W - safe.right),
        )
        return AaGeometry(
            mode = AaLayoutMode.DOME,
            dpi = dpi,
            marginWidth = 0,
            marginHeight = marginH,
            margins = AaInsets(mTop, mBottom, 0, 0),
            contentInsets = content,
            sendUiConfig = true,
            crop = AaRect(0, mTop, SRC_W, uiH),
            dst = AaRect(0, 0, DASH_W, DASH_H),
            blurFill = false,
            safeDash = safe,
        )
    }

    /**
     * MAP shape: Android Auto lays out on its whole 800x480 picture with content insets of 0 on the top and left,
     * so its side bar (left strip) and Maps' turn card (top strip) sit where the dash never looks. Only the part
     * below the turn-card strip (scaled with the density) goes to the dash: the map, slightly zoomed.
     * The right/bottom insets keep Maps' buttons and ETA bar inside the visible dome.
     */
    fun mapOnly(dpi: Int): AaGeometry {
        // Hide just Maps' turn card: its strip scales with the density (109 px at 150 dpi). A smaller density
        // means a shorter strip, so a wider crop: the map and the bottom bar are zoomed less, not only drawn smaller.
        val hideTop = ceil(MAP_TOP_AT_150 * dpi / 150.0).toInt()
        val h = SRC_H - hideTop
        val w = (h * DASH_W / DASH_H.toFloat()).roundToInt().coerceAtMost(SRC_W)
        val crop = AaRect(SRC_W - w, SRC_H - h, w, h)
        return AaGeometry(
            mode = AaLayoutMode.DOME,
            dpi = dpi,
            marginWidth = 0,
            marginHeight = 0,
            margins = AaInsets(0, 0, 0, 0),
            // left 230: with the redesign's bottom taskbar there is no side bar, and Maps' ETA panel sits at the
            // left of the content; 230 keeps it clear of the dome's curved edge (visible from ~x 207 here).
            // bottom 0: the bottom bar sits on the frame's bottom edge (fully visible on the dash, side to side).
            contentInsets = AaInsets(top = 0, bottom = 0, left = crop.x + MAP_LEFT_PAD, right = 85),
            sendUiConfig = true,
            crop = crop,
            dst = AaRect(0, 0, DASH_W, DASH_H),
            blurFill = false,
            safeDash = null,
        )
    }

    /**
     * AUTO shape: the dash's own 526:300 screen (800x456, like the full-dome layout) with no content insets, so
     * Android Auto's adaptive layout decides where its bar and cards go. Some may touch the dome's curved corners.
     */
    fun adaptive(dpi: Int, glass: DashDome = DashDome()): AaGeometry {
        val d = minOf(dpi, AUTO_MAX_DPI)
        val base = dome(d)
        // Height left over above the 480 dp line (0 at 150 dpi, ~64 px at 130): spend it on the top, and move the
        // left edge in far enough that the top-left card's corner is inside the glass at that height.
        val spare = base.uiHeight - ceil(480.0 * d / 160.0).toInt() - 2
        // A few pixels buy nothing (the top rows are only a sliver of glass): use it from 24 px up.
        val top = if (spare >= 24) spare else 0
        val toDash = DASH_W / SRC_W.toFloat()
        var left = AUTO_SIDE
        if (top > 0) {
            val yDash = top * toDash
            val r = glass.r - glass.border - CORNER_PAD
            val dy = glass.cy - yDash
            val half = if (r * r > dy * dy) sqrt(r * r - dy * dy) else 0f
            left = maxOf(AUTO_SIDE, ceil((glass.cx - half) / toDash).toInt())
        }
        // The dome's top is round: tell the redesign so (largest radius a corner of the UI area can have, half its
        // height), the way a round-screened car does. The bottom edge of the frame is fully visible: no radius.
        val r = base.uiHeight / 2
        return base.copy(contentInsets = AaInsets(top = top, bottom = 0, left = left, right = AUTO_SIDE), safeDash = null,
            cornerRadii = listOf(r, r, 0, 0))
    }

    /**
     * The redesign puts its taskbar at the bottom only while the content area is >= 480 dp tall (measured: 486/501 dp
     * gave the bottom bar, 373/257 dp the side rail) — Android's "medium height". The dome's UI area is 456 px, so
     * AUTO can't take anything off the top or bottom, and its density is capped at 456*160/480 = 152.
     */
    const val AUTO_MAX_DPI = 152

    /**
     * Side insets (Android Auto px) for AUTO: the dome's edge is ~24 dash px in at the height of Maps' zoom
     * buttons and speed bubble; 52 px (34 dash px) keeps them inside the glass. Sides don't touch the height.
     */
    const val AUTO_SIDE = 52

    /** Left strip (side bar) hidden by the MAP shape, in Android Auto px; the top strip follows from the aspect. */
    const val MAP_TOP_AT_150 = 109
    /** Content starts this far right of the crop's left edge: Maps' ETA panel clear of the dome's curve. */
    const val MAP_LEFT_PAD = 80

    /**
     * WayFindR Dash Bridge's layout, measured on the bike (DPI 110, margins 240x180): the map and
     * its button column beside Android Auto's side bar, placed in the circle over a blurred copy.
     */
    fun classic(leftSeat: Boolean): AaGeometry {
        val crop = if (leftSeat) AaRect(176, 90, 504, 300) else AaRect(120, 90, 500, 300)
        val k = if (leftSeat) 0.876f else 0.846f
        val mx = if (leftSeat) 87 else 100
        val my = if (leftSeat) 41 else 49
        return AaGeometry(
            mode = AaLayoutMode.CLASSIC,
            dpi = 110,
            marginWidth = 240,
            marginHeight = 180,
            margins = AaInsets(90, 90, 120, 120),
            contentInsets = AaInsets.ZERO,
            sendUiConfig = false,
            crop = crop,
            dst = AaRect(mx, my, (crop.w * k).toInt(), (crop.h * k).toInt()),
            blurFill = true,
            safeDash = null,
        )
    }

    /** WayFindR's measured Maps zoom buttons for [classic] (800x480 frame px). */
    fun classicZoom(leftSeat: Boolean): Pair<Pair<Int, Int>, Pair<Int, Int>> =
        if (leftSeat) (204 to 313) to (204 to 357) else (596 to 313) to (596 to 357)

    /** Android density width in dp the phone will lay out (rail turns horizontal below ~450 dp). */
    fun widthDp(g: AaGeometry): Float = g.uiWidth * 160f / g.dpi

    /** Smallest DPI at which Android Auto should switch to a horizontal (bottom) rail. */
    fun bottomRailDpi(g: AaGeometry, breakpointDp: Int = 450): Int =
        ceil(g.uiWidth * 160.0 / breakpointDp).toInt() + 1
}
