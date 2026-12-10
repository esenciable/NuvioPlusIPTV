package com.nuvio.tv.ext.vod.sites

import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.net.EsencialVodHttpResponse
import com.nuvio.tv.ext.vod.torofilm.TorofilmParsersTest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The torofilm (pelisforte) catalog contract, against a fake HTTP edge: genre listing pages
 * with NO trailing slash, `?s=` search, typed failures.
 */
class TorofilmCatalogTest {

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
            return response.copy(finalUrl = url)
        }
    }

    private val listing = TorofilmParsersTest.LISTING + TorofilmParsersTest.PAGER

    private fun catalog(http: EsencialVodHttp) = TorofilmCatalog(
        id = "pelisforte",
        name = "PelisForte",
        baseUrl = "https://www2.pelisforte.se",
        http = http,
    )

    @Test
    fun `browse movies walks the default genre without trailing slash`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(200, listing))
        val result = catalog(http).browse(EsencialVodKind.MOVIE, page = 1)
        val data = (result as EsencialVodResult.Ok).data
        assertEquals(2, data.cards.size)
        assertEquals("la-odisea-2026-1794173400", data.cards[0].id)
        assertTrue(data.hasMore)
        assertEquals("https://www2.pelisforte.se/peliculas/accion-p01", http.requested.single())
    }

    @Test
    fun `browse page 2 keeps the genre`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(200, listing))
        catalog(http).browse(EsencialVodKind.MOVIE, page = 2)
        assertEquals(
            "https://www2.pelisforte.se/peliculas/accion-p01/page/2",
            http.requested.single(),
        )
    }

    @Test
    fun `browse 404 answers HttpError - never a throw`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(404, ""))
        assertTrue(catalog(http).browse(EsencialVodKind.MOVIE, page = 1) is EsencialVodResult.HttpError)
    }

    @Test
    fun `transport failure answers NetworkError - never a throw`() = runTest {
        assertTrue(catalog(FakeHttp()).browse(EsencialVodKind.MOVIE, page = 1) is EsencialVodResult.NetworkError)
    }

    @Test
    fun `search renders through s= and filters by kind`() = runTest {
        val http = FakeHttp(
            "" to EsencialVodHttpResponse(200, listing),
            "" to EsencialVodHttpResponse(200, listing),
        )
        val all = catalog(http).search("odisea", kind = null, page = 1)
        assertEquals(2, (all as EsencialVodResult.Ok).data.cards.size)
        assertEquals("https://www2.pelisforte.se/?s=odisea", http.requested[0])

        val movies = catalog(http).search("odisea", kind = EsencialVodKind.MOVIE, page = 1)
        assertEquals(1, (movies as EsencialVodResult.Ok).data.cards.size)
    }

    @Test
    fun `empty query answers an empty page without any call`() = runTest {
        val http = FakeHttp()
        val result = catalog(http).search("  ", kind = null, page = 1)
        assertEquals(0, (result as EsencialVodResult.Ok).data.cards.size)
        assertEquals(0, http.requested.size)
    }

    @Test
    fun `detail parses the title page`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(200, TorofilmParsersTest.DETAIL))
        val result = catalog(http).detail("la-ciencia-del-sueno", EsencialVodKind.MOVIE)
        val data = (result as EsencialVodResult.Ok).data
        assertEquals("La ciencia del sueño", data.card.title)
        assertEquals("la-ciencia-del-sueno", data.card.id)
        assertEquals(listOf("Comedia", "Drama", "Fantasía"), data.genres)
        assertEquals("https://www2.pelisforte.se/pelicula/la-ciencia-del-sueno", http.requested.single())
    }
}
