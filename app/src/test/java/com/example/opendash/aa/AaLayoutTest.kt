package com.example.opendash.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AaLayoutTest {
    private val dome = DashDome()

    private fun cornersInside(r: AaRectF) =
        listOf(r.x to r.y, r.right to r.y, r.x to r.bottom, r.right to r.bottom).all { (x, y) -> dome.contains(x, y) }

    @Test fun domeUsesDashAspectAndCropsMargins() {
        val g = AaLayout.dome(110)
        assertEquals(0, g.marginWidth)
        assertEquals(24, g.marginHeight)
        assertEquals(AaInsets(12, 12, 0, 0), g.margins)
        assertEquals(AaRect(0, 12, 800, 456), g.crop)
        assertEquals(AaRect(0, 0, 526, 300), g.dst)
        assertEquals(800, g.uiWidth); assertEquals(456, g.uiHeight)
        assertTrue(g.sendUiConfig)
        assertFalse(g.blurFill)
    }

    @Test fun domeSafeAreaMatchesTheWorkedNumbers() {
        val g = AaLayout.dome(110)
        // Safe area x 70–456, y 104–294 on the dash (10 px corner pad) → 159, 10, 107, 107 in Android Auto px.
        assertEquals(AaInsets(159, 10, 107, 107), g.contentInsets)
        assertTrue(cornersInside(g.safeDash!!))
    }

    @Test fun everySafeAreaStaysInsideTheDome() {
        for (top in listOf(40, 80, 104, 140, 200)) for (reserve in listOf(0, 36)) {
            val r = AaLayout.dome(110, top, reserve).safeDash!!
            assertTrue("top=$top reserve=$reserve $r", cornersInside(r))
            assertTrue(r.x >= 0f && r.right <= AaLayout.DASH_W && r.y >= 0f && r.bottom <= AaLayout.DASH_H)
        }
    }

    @Test fun bottomReserveRaisesTheBottomInset() {
        val plain = AaLayout.dome(110).contentInsets
        val reserved = AaLayout.dome(110, reserveBottom = 36).contentInsets
        assertTrue(reserved.bottom > plain.bottom + 50)
    }

    @Test fun dashPointsMapToTheFrame() {
        val g = AaLayout.dome(110)
        assertEquals(0 to 12, g.dashToFrame(0f, 0f))
        assertEquals(800 to 468, g.dashToFrame(526f, 300f))
        assertEquals(0 to 0, g.frameToTouch(0, 12))
    }

    @Test fun classicKeepsWayfindrsProvenSetup() {
        val g = AaLayout.classic(leftSeat = true)
        assertEquals(240, g.marginWidth); assertEquals(180, g.marginHeight)
        assertEquals(560, g.uiWidth); assertEquals(300, g.uiHeight)
        assertFalse(g.sendUiConfig)
        assertTrue(g.blurFill)
        assertEquals(56 to 0, g.frameToTouch(176, 90))
        assertNull(g.dashToFrame(0f, 0f))           // outside the placed map
        assertNotNull(g.dashToFrame(263f, 150f))
    }

    @Test fun zoomPointsParseAndFallBack() {
        assertEquals(204 to 313, AaOptions.parsePoint(" 204, 313 "))
        assertNull(AaOptions.parsePoint("900,10"))
        assertNull(AaOptions.parsePoint("abc"))
        assertNull(AaOptions(layout = AaLayoutMode.DOME).zoomPoints())
        assertEquals(AaLayout.classicZoom(true), AaOptions(layout = AaLayoutMode.CLASSIC).zoomPoints())
        assertEquals((10 to 20) to (30 to 40), AaOptions(zoomIn = "10,20", zoomOut = "30,40").zoomPoints())
    }

    @Test fun mapShapeHidesTheTurnCardStripAndKeepsTheDashAspect() {
        for (dpi in listOf(130, 150, 180)) {
            val g = AaLayout.mapOnly(dpi)
            assertEquals(AaLayout.SRC_W, g.crop.x + g.crop.w)
            assertEquals(AaLayout.SRC_H, g.crop.y + g.crop.h)
            assertEquals(526f / 300f, g.crop.w.toFloat() / g.crop.h, 0.01f)
            assertTrue(g.crop.y >= 109 * dpi / 150)                       // the turn card's strip is hidden
            assertEquals(g.crop.x + AaLayout.MAP_LEFT_PAD, g.contentInsets.left)
        }
        // Smaller density, wider crop: less zoom on the map and the bar.
        assertTrue(AaLayout.mapOnly(130).crop.w > AaLayout.mapOnly(150).crop.w)
    }

    @Test fun navParsesStateAndPosition() {
        val nav = AaNav()
        val step = Pb().msg(1, Pb().int(1, 7)).msg(2, Pb().str(1, "MG Road"))
        nav.apply(AaNav.STATE, PbMsg(Pb().msg(1, step).toBytes()))
        nav.apply(AaNav.POSITION, PbMsg(Pb().msg(1, Pb().msg(1, Pb().int(1, 950))).toBytes()))
        assertTrue(nav.active)
        assertEquals(7, nav.maneuver)
        assertEquals("MG Road", nav.road)
        assertEquals("950 m", nav.distanceLabel())
        nav.apply(AaNav.STATUS, PbMsg(Pb().int(1, 2).toBytes()))
        assertFalse(nav.active)
    }

    @Test fun autoKeepsTheRedesignsBottomBarHeight() {
        for (dpi in listOf(130, 150, 180)) {
            val g = AaLayout.adaptive(dpi)
            val heightDp = (g.uiHeight - g.contentInsets.top - g.contentInsets.bottom) * 160f / g.dpi
            assertTrue("dpi $dpi: $heightDp dp", heightDp >= 480f)
            assertTrue(g.dpi <= AaLayout.AUTO_MAX_DPI)
        }
        assertEquals(AaInsets(0, 0, AaLayout.AUTO_SIDE, AaLayout.AUTO_SIDE), AaLayout.adaptive(150).contentInsets)
        val small = AaLayout.adaptive(130).contentInsets
        assertTrue(small.top > 40 && small.left > 150)   // room to bring the top-left card inside
    }

    @Test fun navGivesTheDashItsTurnAndRemainingDistance() {
        val nav = AaNav()
        val pos = Pb().msg(1, Pb().msg(1, Pb().int(1, 350))).msg(2, Pb().msg(1, Pb().int(1, 12_400)))
        nav.apply(AaNav.POSITION, PbMsg(pos.toBytes()))
        assertEquals(350, nav.distanceMeters)
        assertEquals(12_400, nav.remainingMeters)
        val M = com.example.opendash.dash.nav.ManeuverType.TURN_RIGHT
        assertEquals(M, AaNav.toManeuverType(8))                                    // TURN_NORMAL_RIGHT
        assertEquals(com.example.opendash.dash.nav.ManeuverType.SLIGHT_LEFT, AaNav.toManeuverType(5))
        assertEquals(com.example.opendash.dash.nav.ManeuverType.ROUNDABOUT, AaNav.toManeuverType(32))
        assertEquals(com.example.opendash.dash.nav.ManeuverType.ARRIVE, AaNav.toManeuverType(39))
        assertNull(AaNav.toManeuverType(-1))
    }

    @Test fun callStatusReadsRingingAndOngoingCalls() {
        val call = AaCall()
        call.apply(PbMsg(Pb().msg(1, Pb().int(1, 4).str(3, "+91 98").str(4, "Mom")).toBytes()))
        assertEquals(AaController.CALL_RINGING, call.state); assertEquals("Mom", call.caller)
        call.apply(PbMsg(Pb().msg(1, Pb().int(1, 1).str(3, "+91 98")).toBytes()))
        assertEquals(AaController.CALL_ACTIVE, call.state); assertEquals("+91 98", call.caller)
        call.apply(PbMsg(Pb().toBytes()))
        assertEquals(AaController.CALL_NONE, call.state)
    }
}
