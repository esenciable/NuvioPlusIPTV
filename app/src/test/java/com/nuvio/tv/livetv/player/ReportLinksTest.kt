package com.nuvio.tv.livetv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportLinksTest {
    @Test
    fun portalMacAndTokenAreHidden() {
        val out = ReportLinks.hide("http://host.example:80/play/live.php?mac=00:1A:79:AA:BB:CC&stream=8339&extension=ts&play_token=AbC123xyz")
        assertFalse(out.contains("00:1A:79"))
        assertFalse(out.contains("AbC123xyz"))
        assertTrue(out.contains("stream=8339"))
        assertTrue(out.contains("mac=***"))
        assertTrue(out.contains("play_token=***"))
    }

    @Test
    fun xtreamLinksStillHideUserAndPassword() {
        assertEquals("http://h:80/live/***/***/123.ts", ReportLinks.hide("http://h:80/live/user/pass/123.ts"))
        assertEquals("http://h/get.php?username=***&password=***", ReportLinks.hide("http://h/get.php?username=bob&password=secret"))
    }

    @Test
    fun linksWithNothingPrivateAreLeftAlone() {
        assertEquals("http://h/stream/live.m3u8", ReportLinks.hide("http://h/stream/live.m3u8"))
    }
}
