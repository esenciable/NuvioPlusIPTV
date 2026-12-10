package com.nuvio.tv.ext.vod.sites

import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import com.nuvio.tv.ext.vod.hackstore.HackstoreParsersTest
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.net.EsencialVodHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Hackstore catalog contract, against a fake HTTP edge: listing pages, `?s=` search without
 * any nonce, typed failures on non-200, and kind mapping (animes ride SERIES).
 */
class HackstoreCatalogTest {

    private class FakeHttp(vararg replies: Pair<String, EsencialVodHttpResponse>) : EsencialVodHttp {
        private val queue = replies.toMutableList()
        val requested = mutableListOf<String>()

        override suspend fun get(url: String, headers: Map<String, String>): EsencialVodHttpResponse {
            requested += url
            if (queue.isEmpty()) throw java.io.IOException("no reply scripted for $url")
            val (pattern, response) = queue.removeFirst()
            if (pattern.isNotEmpty() && !url.contains(pattern)) {
                throw java.io.IOException("expected URL containing '$pattern', got $url")
            }
            return response
        }
    }

    private val listing = HackstoreParsersTest.LISTING + """
        <span>Página 1 de 325</span>
    """.trimIndent()

    private fun catalog(http: EsencialVodHttp) = HackstoreCatalog(
        id = "hackstore",
        name = "HackStore",
        baseUrl = "https://hackstore.is",
        http = http,
    )

    @Test
    fun `browse movies hits the peliculas path`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(200, listing))
        val result = catalog(http).browse(EsencialVodKind.MOVIE, page = 1)
        val data = (result as EsencialVodResult.Ok).data
        assertEquals(3, data.cards.size)
        assertEquals("la-odisea-2026", data.cards[0].id)
        assertEquals("La Odisea", data.cards[0].title)
        assertTrue(data.hasMore)
        assertEquals("https://hackstore.is/peliculas/", http.requested.single())
    }

    @Test
    fun `browse page 2 and series paths`() = runTest {
        val http = FakeHttp(
            "" to EsencialVodHttpResponse(200, listing),
            "" to EsencialVodHttpResponse(200, listing),
        )
        catalog(http).browse(EsencialVodKind.MOVIE, page = 2)
        catalog(http).browse(EsencialVodKind.SERIES, page = 1)
        assertEquals("https://hackstore.is/peliculas/page/2/", http.requested[0])
        assertEquals("https://hackstore.is/series/", http.requested[1])
    }

    @Test
    fun `browse 404 answers HttpError - never a throw`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(404, ""))
        val result = catalog(http).browse(EsencialVodKind.MOVIE, page = 1)
        assertTrue(result is EsencialVodResult.HttpError)
    }

    @Test
    fun `transport failure answers NetworkError - never a throw`() = runTest {
        val result = catalog(FakeHttp()).browse(EsencialVodKind.MOVIE, page = 1)
        assertTrue(result is EsencialVodResult.NetworkError)
    }

    @Test
    fun `search renders through s= with encoded query`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(200, HackstoreParsersTest.LISTING))
        val result = catalog(http).search("la odisea", kind = null, page = 1)
        val data = (result as EsencialVodResult.Ok).data
        assertEquals(3, data.cards.size)
        assertEquals("la-odisea-2026", data.cards[0].id)
        assertTrue(!data.hasMore)
        assertEquals("https://hackstore.is/?s=la+odisea", http.requested.single())
    }

    @Test
    fun `search filters by kind`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(200, HackstoreParsersTest.LISTING))
        val result = catalog(http).search("x", kind = EsencialVodKind.MOVIE, page = 1)
        assertEquals(1, (result as EsencialVodResult.Ok).data.cards.size)
    }

    @Test
    fun `empty query answers an empty page without any call`() = runTest {
        val http = FakeHttp()
        val result = catalog(http).search("  ", kind = null, page = 1)
        assertEquals(0, (result as EsencialVodResult.Ok).data.cards.size)
        assertEquals(0, http.requested.size)
    }

    @Test
    fun `detail parses the info block`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(200, HackstoreParsersTest.DETAIL))
        val result = catalog(http).detail("la-odisea-2026", EsencialVodKind.MOVIE)
        val data = (result as EsencialVodResult.Ok).data
        assertEquals("La Odisea", data.card.title)
        assertEquals(listOf("Acción", "Fantasía"), data.genres)
    }

    @Test
    fun `kind mapping - animes ride SERIES`() {
        assertEquals(EsencialVodKind.MOVIE, HackstoreCatalog.kindOf("peliculas"))
        assertEquals(EsencialVodKind.SERIES, HackstoreCatalog.kindOf("series"))
        assertEquals(EsencialVodKind.SERIES, HackstoreCatalog.kindOf("animes"))
    }
}
