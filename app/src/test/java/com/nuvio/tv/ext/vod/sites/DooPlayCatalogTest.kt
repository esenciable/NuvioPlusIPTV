package com.nuvio.tv.ext.vod.sites

import com.nuvio.tv.ext.vod.doooplay.DooPlayParsersTest
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.net.EsencialVodHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * The DooPlay catalog contract, against a fake HTTP edge (the same fixtures the parser tests
 * pin): listing → cards, search with the base64 nonce (including the expired-nonce refresh
 * retry the verified Python client keeps), typed failures on 404/WAF/transport, and no throw
 * ever crossing the seam.
 */
class DooPlayCatalogTest {

    /** Fake edge: replies scripted in order; records every requested URL. */
    private class FakeHttp(vararg replies: Pair<String, EsencialVodHttpResponse>) : EsencialVodHttp {
        private val queue = replies.toMutableList()
        val requested = mutableListOf<String>()

        override suspend fun get(url: String, headers: Map<String, String>): EsencialVodHttpResponse {
            requested += url
            if (queue.isEmpty()) throw IOException("no reply scripted for $url")
            val (pattern, response) = queue.removeFirst()
            if (pattern.isNotEmpty() && !url.contains(pattern)) {
                throw IOException("expected URL containing '$pattern', got $url")
            }
            return response
        }
    }

    private fun page(body: String, finalUrl: String = "https://cinemitas.org/x/") =
        EsencialVodHttpResponse(code = 200, body = body, finalUrl = finalUrl)

    private val listingBody = """
        <article class="item"><a href="https://cinemitas.org/movies/matrix/">
        <img src="https://img/p.jpg" /></a><div class="data"><h3 class="title">Matrix</h3>
        <span>1999</span></div><span class="item_type">Película</span></article>
        <div class="pagination"><span>Página 1 de 243</span></div>
    """.trimIndent()

    private fun searchPayload() =
        """{"20569":{"title":"Matrix","url":"https://cinemitas.org/movies/matrix/","img":"https://img/p.jpg","extra":{"date":"1999","imdb":"8.7"}},"21000":{"title":"Breaking Bad","url":"https://cinemitas.org/tvshows/breaking-bad/","img":"","extra":{"date":"2008"}}}"""

    private fun catalog(http: EsencialVodHttp) = DooPlayCatalog(
        id = "cinemitas",
        name = "Cinemitas",
        baseUrl = "https://cinemitas.org",
        http = http,
    )

    private val ajaxSource =
        "var dtGonza={\"api\":\"https://cinemitas.org/wp-json/dooplay/search/\",\"nonce\":\"4d92ddbe60\"};"

    private fun ajaxPage() = page(
        "<script src=\"data:text/javascript;base64," +
            java.util.Base64.getEncoder().encodeToString(ajaxSource.toByteArray()) +
            "\" defer></script>",
    )

    @Test
    fun `browse answers cards and pagination`() = runTest {
        val http = FakeHttp("" to page(listingBody))
        val result = catalog(http).browse(EsencialVodKind.MOVIE, page = 1)
        val data = (result as EsencialVodResult.Ok).data
        assertEquals(1, data.cards.size)
        assertEquals("matrix", data.cards[0].id)
        assertEquals("Matrix", data.cards[0].title)
        assertEquals(1999, data.cards[0].year)
        assertTrue(data.hasMore)
        assertEquals(1, data.pageNumber)
        assertEquals("https://cinemitas.org/movies/", http.requested.single())
    }

    @Test
    fun `browse page 2 hits the page path`() = runTest {
        val http = FakeHttp("" to page(listingBody))
        catalog(http).browse(EsencialVodKind.MOVIE, page = 2)
        assertEquals("https://cinemitas.org/movies/page/2/", http.requested.single())
    }

    @Test
    fun `browse series uses the tvshows path`() = runTest {
        val http = FakeHttp("" to page(listingBody))
        catalog(http).browse(EsencialVodKind.SERIES, page = 1)
        assertEquals("https://cinemitas.org/tvshows/", http.requested.single())
    }

    @Test
    fun `browse 404 answers HttpError - never a throw`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(code = 404, body = ""))
        val result = catalog(http).browse(EsencialVodKind.MOVIE, page = 1)
        assertTrue(result is EsencialVodResult.HttpError && result.code == 404)
    }

    @Test
    fun `browse transport failure answers NetworkError - never a throw`() = runTest {
        val http = FakeHttp()
        val result = catalog(http).browse(EsencialVodKind.MOVIE, page = 1)
        assertTrue(result is EsencialVodResult.NetworkError)
    }

    @Test
    fun `detail parses the title page`() = runTest {
        val http = FakeHttp("" to page(DooPlayParsersTest.DETAIL, "https://cinemitas.org/movies/matrix/"))
        val result = catalog(http).detail("matrix", EsencialVodKind.MOVIE)
        val data = (result as EsencialVodResult.Ok).data
        assertEquals("Matrix", data.card.title)
        assertEquals("matrix", data.card.id)
        assertEquals(listOf("Acción", "Crimen"), data.genres)
    }

    @Test
    fun `search decodes the nonce from the listing page and calls the endpoint`() = runTest {
        val http = FakeHttp(
            "" to ajaxPage(),
            "dooplay/search" to page(searchPayload()),
        )
        val result = catalog(http).search("matrix", kind = null, page = 1)
        val data = (result as EsencialVodResult.Ok).data
        // JSONObject.keys() does not preserve document order: compare as a set.
        assertEquals(setOf("matrix", "breaking-bad"), data.cards.map { it.id }.toSet())
        assertEquals(EsencialVodKind.SERIES, data.cards.first { it.id == "breaking-bad" }.kind)
        assertTrue(http.requested[1].contains("keyword=matrix&nonce=4d92ddbe60"))
    }

    @Test
    fun `search filters by kind when one is given`() = runTest {
        val http = FakeHttp(
            "" to ajaxPage(),
            "dooplay/search" to page(searchPayload()),
        )
        val result = catalog(http).search("x", kind = EsencialVodKind.SERIES, page = 1)
        assertEquals(1, (result as EsencialVodResult.Ok).data.cards.size)
    }

    @Test
    fun `expired nonce is refreshed and retried once`() = runTest {
        val http = FakeHttp(
            "" to ajaxPage(),
            "dooplay/search" to page("""{"error":"no_verify_nonce"}"""),
            "" to ajaxPage(),
            "dooplay/search" to page(searchPayload()),
        )
        val result = catalog(http).search("matrix", kind = null, page = 1)
        assertEquals(2, (result as EsencialVodResult.Ok).data.cards.size)
        assertEquals(4, http.requested.size)
    }

    @Test
    fun `persistent nonce error answers empty instead of looping`() = runTest {        val http = FakeHttp(
            "" to ajaxPage(),
            "dooplay/search" to page("""{"error":"no_verify_nonce"}"""),
            "" to ajaxPage(),
            "dooplay/search" to page("""{"error":"no_verify_nonce"}"""),
        )
        val result = catalog(http).search("matrix", kind = null, page = 1)
        assertEquals(0, (result as EsencialVodResult.Ok).data.cards.size)
        assertEquals(4, http.requested.size)
    }

    @Test
    fun `empty query answers an empty page without any call`() = runTest {
        val http = FakeHttp()
        val result = catalog(http).search("   ", kind = null, page = 1)
        assertEquals(0, (result as EsencialVodResult.Ok).data.cards.size)
        assertEquals(0, http.requested.size)
    }

    @Test
    fun `slugOf takes the last path segment`() {
        assertEquals("matrix", DooPlayCatalog.slugOf("https://cinemitas.org/movies/matrix/"))
        assertEquals("breaking-bad", DooPlayCatalog.slugOf("https://cinemitas.org/tvshows/breaking-bad/"))
        assertEquals(null, DooPlayCatalog.slugOf(""))
    }
}
