package com.nuvio.tv.ext.vod.streams

import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.net.EsencialVodHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * The embed resolvers against a fake HTTP edge with real-player-markup fixtures: goodstream
 * (`file:` slot), streamwish (plain file and the `/dl?op=view&hash=` second step), voe (rot13 +
 * base64 JSON — the fixture below round-trips through the verified JS `flatVoeRot13`), the
 * generic P.A.C.K.E.R. unpacker, the quality-from-url mapping and the never-a-throw contract.
 */
class EsencialVodEmbedResolverTest {

    /** Fake edge: per-URL-fragment scripted replies; records every requested URL. */
    private class FakeHttp : EsencialVodHttp {
        val replies = mutableListOf<Pair<String, () -> String?>>()
        val requested = mutableListOf<String>()

        override suspend fun get(url: String, headers: Map<String, String>): EsencialVodHttpResponse {
            requested += url
            for ((pattern, reply) in replies) {
                if (url.contains(pattern)) {
                    return when (val body = reply()) {
                        null -> EsencialVodHttpResponse(code = 500, body = "", finalUrl = url)
                        else -> EsencialVodHttpResponse(code = 200, body = body, finalUrl = url)
                    }
                }
            }
            throw IOException("no reply scripted for $url")
        }
    }

    private fun FakeHttp.on(pattern: String, body: () -> String?) {
        replies += pattern to body
    }

    private val logs = mutableListOf<String>()

    private fun resolver(http: EsencialVodHttp) = EsencialVodEmbedResolver(
        http = http,
        logFailure = { logs += it },
    )

    private val UA = EsencialVodEmbedResolver.BROWSER_UA

    private fun qualityOf(url: String?) = EsencialVodEmbedResolver.qualityFromUrl(url)

    private fun familyOf(url: String) = EsencialVodEmbedResolver.familyOf(url)

    // ------------------------------------------------------------------
    // goodstream
    // ------------------------------------------------------------------

    @Test
    fun `goodstream reads the file slot and maps the urlset quality`() = runTest {
        val http = FakeHttp()
        http.on("goodstream.one/e/") { "var file: \"https://goodstream.one/play/_,x,.urlset/index.m3u8\";" }
        val stream = resolver(http).resolve("https://goodstream.one/e/abc")!!
        assertEquals("https://goodstream.one/play/_,x,.urlset/index.m3u8", stream.url)
        assertEquals("1080p", stream.quality)
        assertEquals("GoodStream", stream.serverName)
        assertEquals("https://goodstream.one/e/abc", stream.headers["Referer"])
        assertEquals("https://goodstream.one", stream.headers["Origin"])
        assertEquals(UA, stream.headers["User-Agent"])
    }

    // ------------------------------------------------------------------
    // streamwish
    // ------------------------------------------------------------------

    @Test
    fun `streamwish plain file slot`() = runTest {
        val http = FakeHttp()
        http.on("hlswish.com/e/") { "file: 'https://hlswish.com/qa9/_,h,.urlset/master.m3u8'" }
        val stream = resolver(http).resolve("https://hlswish.com/e/f1le")!!
        assertEquals("https://hlswish.com/qa9/_,h,.urlset/master.m3u8", stream.url)
        assertEquals("1080p", stream.quality)
        assertEquals("https://hlswish.com/", stream.headers["Referer"])
        assertEquals(UA, stream.headers["User-Agent"])
    }

    @Test
    fun `streamwish packed page falls to the dl hash step`() = runTest {
        val http = FakeHttp()
        http.on("hlswish.com/e/abc123") {
            "var hash='aabbccddeeff00112233445566778899';nothing else useful"
        }
        http.on("hlswish.com/dl?") {
            """{"status":200,"stream_url":"https://hlswish.com/get/_,x,.urlset/index.m3u8"}"""
        }
        val stream = resolver(http).resolve("https://hlswish.com/e/abc123")!!
        assertEquals("https://hlswish.com/get/_,x,.urlset/index.m3u8", stream.url)
        assertEquals("1080p", stream.quality)
        val dl = http.requested.first { it.contains("/dl?") }
        assertTrue(
            dl.contains("op=view") && dl.contains("file_code=abc123") &&
                dl.contains("hash=aabbccddeeff00112233445566778899") && dl.contains("hls4=1"),
        )
    }

    // ------------------------------------------------------------------
    // voe (rot13 + base64 JSON)
    // ------------------------------------------------------------------

    /**
     * The payload was produced with the inverse of the verified `flatVoeRot13` and verified by
     * running the JS itself: it decodes to `{"source":"https://voeunblk.com/v/ab12cd34ef56/_,n,.urlset/index.m3u8"}`.
     */
    private val voePayload =
        "DQAkGQqLAyO3BRMbo1IjMKZ8EzqiHHgysSykG3L3Fx9cCTkEASknKGADE11gGIqDoRx1GmH8IzI5HKOCqKgjKUuMJ115KGMCrKW9MacIF2qlGJkFoSt1KUkMAzI9GKkb"

    @Test
    fun `voe decodes the rot13 json payload`() = runTest {
        val http = FakeHttp()
        http.on("voe.sx/e/") {
            "<script type=\"application/json\">$voePayload</script>"
        }
        val stream = resolver(http).resolve("https://voe.sx/e/abc")!!
        assertEquals("https://voeunblk.com/v/ab12cd34ef56/_,n,.urlset/index.m3u8", stream.url)
        assertEquals("VOE", stream.serverName)
        assertEquals("https://voe.sx/e/abc", stream.headers["Referer"])
    }

    @Test
    fun `voe falls back to the base64 mp4 slot`() = runTest {
        val b64 = java.util.Base64.getEncoder().encodeToString(
            "https://voeunblk.com/v/x-720p.mp4".toByteArray(Charsets.UTF_8),
        )
        val http = FakeHttp()
        http.on("voe.sx/e/") { "var hls\": \"$b64\";" }
        val stream = resolver(http).resolve("https://voe.sx/e/abc")!!
        assertEquals("https://voeunblk.com/v/x-720p.mp4", stream.url)
        assertEquals("720p", stream.quality)
    }

    // ------------------------------------------------------------------
    // generic P.A.C.K.E.R.
    // ------------------------------------------------------------------

    /** Verified against the JS `flatUnpackHtml`: unpacks to the master.m3u8 URL in quotes. */
    private val packedPage = """
        eval(function(p,a,c,k,e,d){e=function(c){return c};if(!''.replace(/^/,String)){while(c--){d[c]=k[c]||c}k=[function(e){return d[e]}];e=function(){return'\\w+'};c=1};while(c--){if(k[c]){p=p.replace(new RegExp('\\b'+e(c)+'\\b','g'),k[c])}}return p}('play("0","1");',62,2,'https://cdn.example.com/master.m3u8|file'.split('|'),0,{}))
    """.trimIndent()

    @Test
    fun `generic unpacks the packer player`() = runTest {
        val http = FakeHttp()
        http.on("earnvids.com/embed/") { packedPage }
        val stream = resolver(http).resolve("https://earnvids.com/embed/xyz")!!
        assertEquals("https://cdn.example.com/master.m3u8", stream.url)
        assertEquals("Directo", stream.serverName)
        assertEquals("https://earnvids.com/embed/xyz", stream.headers["Referer"])
        assertEquals(UA, stream.headers["User-Agent"])
    }

    @Test
    fun `generic reads the file slot when the player is unpacked`() = runTest {
        val http = FakeHttp()
        http.on("host.example/embed/") { "file: \"https://host.example/live/master.m3u8\"" }
        val stream = resolver(http).resolve("https://host.example/embed/xyz")!!
        assertEquals("https://host.example/live/master.m3u8", stream.url)
    }

    // ------------------------------------------------------------------
    // Other families
    // ------------------------------------------------------------------

    @Test
    fun `uqload reads the sources array`() = runTest {
        val http = FakeHttp()
        http.on("uqload.io/") { "var sources: ['https://uqload.io/dl-720p.mp4']" }
        val stream = resolver(http).resolve("https://uqload.io/e/abc")!!
        assertEquals("https://uqload.io/dl-720p.mp4", stream.url)
        assertEquals("720p", stream.quality)
        assertEquals("https://uqload.com/", stream.headers["Referer"])
    }

    @Test
    fun `zilla builds the player m3u8 url from the 32hex id`() = runTest {
        val stream = resolver(FakeHttp()).resolve("https://zilla-networks.com/play/aabbccddeeff00112233445566778899")!!
        assertEquals("https://player.zilla-networks.com/m3u8/aabbccddeeff00112233445566778899", stream.url)
    }

    @Test
    fun `streamtape rebuilds the robotlink url`() = runTest {
        val http = FakeHttp()
        http.on("streamtape.com/e/") {
            "document.getElementById('robotlink').innerHTML = 'cdn.streamtape.to/part' + ('x/y?url=zzz').substring(4);"
        }
        val stream = resolver(http).resolve("https://streamtape.com/v/abc")!!
        assertEquals("https:cdn.streamtape.to/parturl=zzz", stream.url)
        assertEquals("Streamtape", stream.serverName)
    }

    // ------------------------------------------------------------------
    // Quality mapping and family detection
    // ------------------------------------------------------------------

    @Test
    fun `quality comes from the urlset segment per host family`() {
        assertEquals("1080p", qualityOf("https://goodstream.one/play/_,x,.urlset/index.m3u8"))
        assertEquals("720p", qualityOf("https://goodstream.one/play/_,h,.urlset/index.m3u8"))
        assertEquals("480p", qualityOf("https://vimeos.net/x/_,n,.urlset/index.m3u8"))
        assertEquals("720p", qualityOf("https://hlswish.com/_,n,.urlset/master.m3u8"))
        assertEquals("720p", qualityOf("https://dramiyos.com/x/_,n,.urlset/index.m3u8"))
        // The voe host map only fires for the cloudwindow-route host of the verified flow:
        // any other voe mirror answers the plain-URL fallback.
        assertEquals("Unknown", qualityOf("https://voeunblk.com/v/x/_,n,.urlset/index.m3u8"))
        assertEquals("360p", qualityOf("https://anything.example/video-360p.mp4"))
        assertEquals("Unknown", qualityOf("https://host.example/video.mp4"))
        assertEquals("Unknown", qualityOf(null))
    }

    @Test
    fun `family detection walks the verified host table`() {
        assertEquals("voe", familyOf("https://marissashare.com/e/x"))
        assertEquals("streamwish", familyOf("https://filelions.com/x"))
        assertEquals("vidhide", familyOf("https://minochinos.com/x"))
        assertEquals("uqload", familyOf("https://uqload.io/x"))
        assertEquals("goodstream", familyOf("https://gs.one/x"))
        assertNull(familyOf("https://totally-unknown.example/x"))
    }

    // ------------------------------------------------------------------
    // The never-a-throw contract
    // ------------------------------------------------------------------

    @Test
    fun `an unresolvable embed answers null with one log line`() = runTest {
        val http = FakeHttp()
        http.on("host.example/e/") { "no player data here at all" }
        assertNull(resolver(http).resolve("https://host.example/e/abc"))
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("sin resultado"))
    }

    @Test
    fun `a dead network answers null with one log line - never a throw`() = runTest {
        val http = FakeHttp() // nothing scripted: every get throws IOException
        assertNull(resolver(http).resolve("https://host.example/e/abc"))
        assertEquals(1, logs.size)
        // The transport failure surfaces the same way the verified JS logs it: without a result.
        assertTrue(logs.single().contains("sin resultado"))
    }

    @Test
    fun `blocked embeds answer null without any request`() = runTest {
        val http = FakeHttp()
        assertNull(resolver(http).resolve("https://waaw.to/e/abc"))
        assertTrue(http.requested.isEmpty())
    }
}
