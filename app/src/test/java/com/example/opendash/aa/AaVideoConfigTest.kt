package com.example.opendash.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The bytes the phone receives for the video channel: VideoConfig with field 11 (UiConfig). */
class AaVideoConfigTest {
    @Test fun domeSendsMarginsContentInsetsAndTheme() {
        val g = AaLayout.dome(110)
        val vc = PbMsg(AaSession.videoConfig(g, theme = 2).toBytes())
        assertEquals(1, vc.int(1))       // 800x480
        assertEquals(0, vc.int(3))       // margin width
        assertEquals(24, vc.int(4))      // margin height
        assertEquals(110, vc.int(5))     // dpi
        assertNotNull(vc.msg(11))
        val ui = vc.msg(11)!!
        fun insets(m: PbMsg) = AaInsets(m.int(1), m.int(2), m.int(3), m.int(4))
        assertEquals(g.margins, insets(ui.msg(1)!!))
        assertEquals(g.contentInsets, insets(ui.msg(2)!!))
        assertEquals(g.contentInsets, insets(ui.msg(3)!!))   // stable content insets
        assertEquals(2, ui.int(4))
    }

    @Test fun classicSendsNoUiConfig() {
        val vc = PbMsg(AaSession.videoConfig(AaLayout.classic(true), theme = 0).toBytes())
        assertEquals(240, vc.int(3))
        assertEquals(180, vc.int(4))
        assertNull(vc.msg(11))
    }

    @Test fun negativeDeltaRoundTrips() {
        // Rotary zoom out sends a negative int32 delta (10-byte varint).
        val m = PbMsg(Pb().int(2, (-1).toLong()).toBytes())
        assertEquals(-1, m.int(2))
    }
}
