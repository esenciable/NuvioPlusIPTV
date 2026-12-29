package com.nuvio.tv.livetv.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamInfoTest {
    private val master = """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720,FRAME-RATE=25.000
        low.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080,FRAME-RATE=50.000
        high.m3u8
    """.trimIndent()

    @Test
    fun theBestLevelIsReported() {
        val info = parseHlsMaster(master)!!
        assertEquals(1080, info.height)
        assertEquals(50f, info.fps, 0.01f)
        assertEquals("1080p · 50fps", info.label)
    }

    @Test
    fun aPlaylistWithNoLevelsGivesNothing() {
        assertNull(parseHlsMaster("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6.0,\nseg1.ts\n"))
    }

    @Test
    fun somethingThatIsNotAPlaylistGivesNothing() {
        assertNull(parseHlsMaster("<html>not found</html>"))
    }

    @Test
    fun aLevelWithOnlyARateStillShowsIt() {
        val info = parseHlsMaster("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,FRAME-RATE=30\nx.m3u8\n")!!
        assertEquals("30fps", info.label)
    }
}
