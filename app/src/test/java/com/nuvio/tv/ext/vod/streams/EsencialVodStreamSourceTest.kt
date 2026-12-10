package com.nuvio.tv.ext.vod.streams

import com.nuvio.tv.ext.livetv.magis.MagisTitleInfo
import com.nuvio.tv.ext.livetv.magis.MagisTitleLookup
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.net.EsencialVodHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * The native esencialvod stream source against a fake HTTP edge and a fake title lookup: the
 * movie and series-episode happy paths, the S4 typed-failure contract (dead network, missing
 * title, unresolvable embeds → empty list + one log line, never a throw), the trailer option
 * skipped and the latino/quality/server ranking order.
 */
class EsencialVodStreamSourceTest {

    /** Fake edge: per-URL-fragment scripted GET replies, per-nume scripted POST replies. */
    private class FakeHttp : EsencialVodHttp {
        val getReplies = mutableListOf<Pair<String, String?>>()
        val requestedGets = mutableListOf<String>()
        val requestedPosts = mutableListOf<Pair<String, String>>()
        val postReplies = mutableMapOf<String, String>() // nume → embed_url

        override suspend fun get(url: String, headers: Map<String, String>): EsencialVodHttpResponse {
            requestedGets += url
            for ((pattern, body) in getReplies) {
                if (url.contains(pattern)) {
                    return body?.let { EsencialVodHttpResponse(200, it, url) }
                        ?: throw IOException("dead for $url")
                }
            }
            throw IOException("no reply scripted for $url")
        }

        override suspend fun post(
            url: String,
            formBody: String,
            headers: Map<String, String>,
        ): EsencialVodHttpResponse {
            requestedPosts += url to formBody
            val nume = formBody.substringAfter("nume=").substringBefore('&')
            val embed = postReplies[nume] ?: throw IOException("no post reply for nume=$nume")
            return EsencialVodHttpResponse(200, """{"embed_url":"$embed"}""", url)
        }
    }

    private class FakeLookup(var info: MagisTitleInfo?) : MagisTitleLookup {
        override suspend fun lookup(id: String, isSeries: Boolean): MagisTitleInfo? = info
    }

    private val logs = mutableListOf<String>()

    private fun source(
        http: FakeHttp,
        lookup: MagisTitleLookup = FakeLookup(MagisTitleInfo("Duna", "Dune", 2021)),
    ) = EsencialVodStreamSource(
        lookup = lookup,
        http = http,
        logFailure = { logs += it },
    )

    /** A real DooPlay player list, trimmed. */
    private fun playerPage(vararg options: Pair<String, String>) = buildString {
        append("<ul id=\"playeroptions\">")
        for ((nume, label) in options) {
            append(
                "<li id='player-option-$nume' class='dooplay_player_option' data-type='movie' " +
                    "data-post='16960' data-nume='$nume'><span class=\"title\">$label</span></li>",
            )
        }
        append("</ul>")
    }

    // ------------------------------------------------------------------
    // Movie happy path
    // ------------------------------------------------------------------

    @Test
    fun `movie resolve answers the direct stream with its headers`() = runTest {
        val http = FakeHttp()
        http.getReplies += "cinemitas.org/movies/duna/" to
            playerPage("1" to "Latino") // final page of the first slug
        http.postReplies["1"] = "https://goodstream.one/e/xyz"
        http.getReplies += "goodstream.one/e/xyz" to
            "file: \"https://goodstream.one/play/_,x,.urlset/index.m3u8\";"

        val source = source(http)
        val streams = source.resolve("movie", "tmdb:43863", season = null, episode = null)

        assertEquals(listOf("https://goodstream.one/play/_,x,.urlset/index.m3u8"), streams.map { it.url })
        val headers = streams.single().headers
        assertEquals(EsencialVodEmbedResolver.BROWSER_UA, headers["User-Agent"])
        assertEquals("https://goodstream.one/e/xyz", headers["Referer"])
        assertTrue(headers.containsKey("Origin"))
        // The admin-ajax call went out with the theme's endpoint, the detail referer and the XHR marker.
        val (postUrl, postBody) = http.requestedPosts.single()
        assertEquals("https://cinemitas.org/wp-admin/admin-ajax.php", postUrl)
        assertTrue(postBody.contains("action=doo_player_ajax") && postBody.contains("nume=1"))
        assertEquals("Esencial VOD", source.name)
        assertTrue(source.isConfigured)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun `the title's year slug variant is tried when the bare slug misses`() = runTest {
        val http = FakeHttp()
        http.getReplies += "cinemitas.org/movies/dune/" to playerPage("1" to "Latino")
        http.postReplies["1"] = "https://goodstream.one/e/xyz"
        http.getReplies += "goodstream.one/e/xyz" to
            "file: \"https://goodstream.one/play/_,x,.urlset/index.m3u8\";"

        val streams = source(http).resolve("movie", "43863", season = null, episode = null)

        assertEquals(1, streams.size)
        // The bare slug (of both titles) was tried first, then the original-title slug that hit.
        assertTrue(http.requestedGets.contains("https://cinemitas.org/movies/duna/"))
        assertTrue(http.requestedGets.contains("https://cinemitas.org/movies/dune/"))
        assertFalse(http.requestedGets.contains("https://cinemitas.org/movies/dune-2021/"))
    }

    // ------------------------------------------------------------------
    // Series happy path + ranking
    // ------------------------------------------------------------------

    @Test
    fun `series episode resolves through the episodes page and ranks latino-quality-server`() = runTest {
        val http = FakeHttp()
        http.getReplies += "cinemitas.org/tvshows/duna/" to
            playerPage("9" to "Temporada") // the show page with its season player
        http.getReplies += "cinemitas.org/episodes/duna-1x2/" to
            playerPage(
                "1" to "Latino",   // goodstream 1080p, reliable
                "2" to "Latino",   // uqload 720p, other tier
                "3" to "Castellano", // dropped by the owner language filter
            )
        http.postReplies["1"] = "https://goodstream.one/e/hi"
        http.postReplies["2"] = "https://uqload.io/e/lo"
        http.postReplies["3"] = "https://goodstream.one/e/cast"
        http.getReplies += "goodstream.one/e/hi" to
            "file: \"https://goodstream.one/play/_,x,.urlset/index.m3u8\";"
        http.getReplies += "uqload.io/e/lo" to "var sources: ['https://uqload.io/dl-720p.mp4']"
        http.getReplies += "goodstream.one/e/cast" to
            "file: \"https://goodstream.one/play/_,x,.urlset/index.m3u8\";"

        val streams = source(http).resolve("tv", "tmdb:43863", season = 1, episode = 2)

        // Latino first, quality desc, reliable server first; Castellano filtered out entirely.
        assertEquals(
            listOf(
                "https://goodstream.one/play/_,x,.urlset/index.m3u8",
                "https://uqload.io/dl-720p.mp4",
            ),
            streams.map { it.url },
        )
        // The episode URL carries show slug, season and episode exactly.
        assertTrue(http.requestedGets.contains("https://cinemitas.org/episodes/duna-1x2/"))
        // The Castellano option was resolved (its embed was requested) but never surfaced.
        assertEquals(3, http.requestedPosts.size)
    }

    // ------------------------------------------------------------------
    // Trailer skip
    // ------------------------------------------------------------------

    @Test
    fun `the trailer pseudo option never reaches the player endpoint`() = runTest {
        val http = FakeHttp()
        http.getReplies += "cinemitas.org/movies/duna/" to
            "<ul id=\"playeroptions\">" +
            "<li class=\"dooplay_player_option\" data-type=\"movie\" data-post=\"1\" data-nume=\"trailer\">" +
            "<span>Trailer</span></li>" +
            "<li class='dooplay_player_option' data-type='movie' data-post='1' data-nume='1'><span>Latino</span></li>" +
            "</ul>"
        http.postReplies["1"] = "https://goodstream.one/e/xyz"
        http.getReplies += "goodstream.one/e/xyz" to
            "file: \"https://goodstream.one/play/_,x,.urlset/index.m3u8\";"

        val streams = source(http).resolve("movie", "43863", season = null, episode = null)

        assertEquals(1, streams.size)
        assertEquals(1, http.requestedPosts.size)
        assertFalse(http.requestedPosts.single().second.contains("trailer"))
    }

    // ------------------------------------------------------------------
    // The S4 typed-failure contract
    // ------------------------------------------------------------------

    @Test
    fun `a dead network answers empty with one log line - never a throw`() = runTest {
        val http = FakeHttp() // nothing scripted: every page fetch throws IOException
        val streams = source(http).resolve("movie", "43863", season = null, episode = null)
        assertTrue(streams.isEmpty())
        assertEquals(1, logs.size)
    }

    @Test
    fun `a title the catalogue does not list answers empty with one log line`() = runTest {
        val http = FakeHttp()
        http.getReplies += "cinemitas.org/movies/" to "<html>no players here</html>"
        val streams = source(http).resolve("movie", "999999999", season = null, episode = null)
        assertTrue(streams.isEmpty())
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("no movie page with players"))
    }

    @Test
    fun `unresolvable embeds are skipped and answer empty with one log line`() = runTest {
        val http = FakeHttp()
        http.getReplies += "cinemitas.org/movies/duna/" to playerPage("1" to "Latino")
        http.postReplies["1"] = "https://host.example/e/xyz"
        http.getReplies += "host.example/e/xyz" to "nothing resolvable in this page"

        val streams = source(http).resolve("movie", "43863", season = null, episode = null)

        assertTrue(streams.isEmpty())
        assertEquals(1, http.requestedPosts.size)
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("sin resultado"))
    }

    @Test
    fun `non-catalog ids and unsupported types answer empty without any request`() = runTest {
        val http = FakeHttp()
        val source = source(http)
        assertTrue(source.resolve("movie", "livetv-channel-7", season = null, episode = null).isEmpty())
        assertTrue(source.resolve("sport", "43863", season = null, episode = null).isEmpty())
        assertTrue(source.resolve("tv", "43863", season = null, episode = null).isEmpty())
        assertTrue(http.requestedGets.isEmpty() && http.requestedPosts.isEmpty())
        assertTrue(logs.isEmpty())
    }

    @Test
    fun `a build without the title lookup is absent, never failing`() = runTest {
        val http = FakeHttp()
        val source = EsencialVodStreamSource(
            lookup = null,
            http = http,
            logFailure = { logs += it },
        )
        assertFalse(source.isConfigured)
        assertTrue(source.resolve("movie", "43863", season = null, episode = null).isEmpty())
        assertTrue(http.requestedGets.isEmpty())
    }
}
