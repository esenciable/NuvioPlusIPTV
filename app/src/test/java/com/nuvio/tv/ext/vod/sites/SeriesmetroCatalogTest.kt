package com.nuvio.tv.ext.vod.sites

import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.net.EsencialVodHttpResponse
import com.nuvio.tv.ext.vod.seriesmetro.SeriesmetroParsersTest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The seriesmetro catalog contract, against a fake HTTP edge: `/serie/` + `/pelicula/` pages,
 * `?s=` search, typed failures, and the episode list a series detail carries.
 */
class SeriesmetroCatalogTest {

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

    private val listing = SeriesmetroParsersTest.LISTING + """
        <a href="https://www3.seriesmetro.net/serie/page/294/">294</a>
    """.trimIndent()

    private fun catalog(http: EsencialVodHttp) = SeriesmetroCatalog(
        id = "seriesmetro",
        name = "SeriesMetro",
        baseUrl = "https://www3.seriesmetro.net",
        http = http,
    )

    @Test
    fun `browse series hits the serie path`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(200, listing))
        val result = catalog(http).browse(EsencialVodKind.SERIES, page = 1)
        val data = (result as EsencialVodResult.Ok).data
        assertEquals(2, data.cards.size)
        assertEquals("casi-hermanos", data.cards[0].id)
        assertTrue(data.hasMore)
        assertEquals("https://www3.seriesmetro.net/serie/", http.requested.single())
    }

    @Test
    fun `browse movies keeps the pelicula path and page numbering`() = runTest {
        val http = FakeHttp(
            "" to EsencialVodHttpResponse(200, listing),
            "" to EsencialVodHttpResponse(200, listing),
        )
        catalog(http).browse(EsencialVodKind.MOVIE, page = 1)
        catalog(http).browse(EsencialVodKind.MOVIE, page = 2)
        assertEquals("https://www3.seriesmetro.net/pelicula/", http.requested[0])
        assertEquals("https://www3.seriesmetro.net/pelicula/page/2/", http.requested[1])
    }

    @Test
    fun `browse 404 answers HttpError - never a throw`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(404, ""))
        assertTrue(catalog(http).browse(EsencialVodKind.SERIES, page = 1) is EsencialVodResult.HttpError)
    }

    @Test
    fun `transport failure answers NetworkError - never a throw`() = runTest {
        assertTrue(catalog(FakeHttp()).browse(EsencialVodKind.SERIES, page = 1) is EsencialVodResult.NetworkError)
    }

    @Test
    fun `search renders through s= and filters by kind`() = runTest {
        val http = FakeHttp(
            "" to EsencialVodHttpResponse(200, listing),
            "" to EsencialVodHttpResponse(200, listing),
        )
        val all = catalog(http).search("hermanos", kind = null, page = 1)
        assertEquals(2, (all as EsencialVodResult.Ok).data.cards.size)
        assertEquals("https://www3.seriesmetro.net/?s=hermanos", http.requested[0])

        val series = catalog(http).search("hermanos", kind = EsencialVodKind.SERIES, page = 1)
        assertEquals(1, (series as EsencialVodResult.Ok).data.cards.size)
    }

    @Test
    fun `empty query answers an empty page without any call`() = runTest {
        val http = FakeHttp()
        val result = catalog(http).search("  ", kind = null, page = 1)
        assertEquals(0, (result as EsencialVodResult.Ok).data.cards.size)
        assertEquals(0, http.requested.size)
    }

    @Test
    fun `series detail carries the episode list with season and episode numbers`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(200, SeriesmetroParsersTest.DETAIL_SERIE))
        val result = catalog(http).detail("casi-hermanos", EsencialVodKind.SERIES)
        val data = (result as EsencialVodResult.Ok).data
        assertEquals("Casi hermanos", data.card.title)
        assertEquals(EsencialVodKind.SERIES, data.card.kind)
        assertEquals(1, data.episodes.size)
        assertEquals(1, data.episodes[0].season)
        assertEquals(1, data.episodes[0].episode)
        assertEquals("casi-hermanos-temporada-1-capitulo-1", data.episodes[0].id)
    }

    @Test
    fun `movie detail carries no episodes`() = runTest {
        val http = FakeHttp("" to EsencialVodHttpResponse(200, SeriesmetroParsersTest.DETAIL_PELI))
        val result = catalog(http).detail("la-invitacion-2026", EsencialVodKind.MOVIE)
        val data = (result as EsencialVodResult.Ok).data
        assertEquals(EsencialVodKind.MOVIE, data.card.kind)
        assertEquals(0, data.episodes.size)
    }

    @Test
    fun `episode label parsing`() {
        assertEquals(2 to 14, episodeLabelToSeasonEpisode("2x14"))
        assertEquals(null to null, episodeLabelToSeasonEpisode("Capítulo 7"))
        assertEquals(null to null, episodeLabelToSeasonEpisode(null))
    }
}
