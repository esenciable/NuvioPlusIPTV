package com.nuvio.tv.ext.vod.hackstore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline parser tests for hackstore.is, ported from the verified Python fixtures of
 * `webapi/hackstore-api/tests/test_parsers.py`. No network.
 */
class HackstoreParsersTest {

    companion object {
        val LISTING = """
            <div class="poster">
              <a href="https://hackstore.is/peliculas/la-odisea-2026/">
                <img class="lazy" src="data:image/svg+xml" data-src="https://image.tmdb.org/t/p/w300/sRx.jpg"
                     alt="La Odisea (2026)" height="160" width="108">
              </a>
              <div class="audios paddos"><div class="audio">2026</div></div>
            </div>
            <div class="movie-thumbnail">
              <a href="https://hackstore.is/series/wistoria-2024/">
                <img data-src="https://image.tmdb.org/t/p/w300/wis.jpg" alt="Wistoria (2024)">
              </a>
            </div>
            <a href="https://hackstore.is/animes/cyberpunk-edgerunners-2022/">
              <img data-src="https://image.tmdb.org/t/p/w300/cyb.jpg" alt="Cyberpunk: Edgerunners (2022)">
            </a>
        """.trimIndent()

        val DETAIL = """
            <h1>La Odisea (2026)</h1>
            <img data-src="https://image.tmdb.org/t/p/w300/sRx.jpg" alt="La Odisea (2026)">
            <div class="watch-text">
              <p class="wp-block-paragraph">Odiseo, el legendario rey de Ítaca, emprende un largo viaje.</p>
            </div>
            <p class="meta"><strong>Información:</strong>
              Título Latino: <strong>La Odisea (2026)</strong><br>
              Genero: <a href="https://hackstore.is/genero/accion/" rel="tag">Acción</a>,<a
                href="https://hackstore.is/genero/fantasia/" rel="tag">Fantasía</a><br>
              País: United States<br>
              Duración: 2horas 53minutos<br>
              Año: 2026<br>
              Director: Christopher Nolan,Nilo Otero,<br>
              Elenco: Matt Damon,Tom Holland,Anne Hathaway,<br>
              Servidores Online: <br>
              Servidores Descarga: Bittorrent,Mega, (en 1 Link)
            </p>
        """.trimIndent()

        val ANIME = """
            <h1>Descargar Anime Cyberpunk: Edgerunners (2022)</h1>
            <meta property="og:description" content="Un joven talentoso e impulsivo intenta ser mercenario.">
            <span id="ggenre"> generos:
              <a href="https://hackstore.is/genero/animacion/" rel="tag">Animación</a>,
              <a href="https://hackstore.is/genero/crimen/" rel="tag">Crimen</a>
            </span></div>
            <sub> Titulo original: Cyberpunk: Edgerunners</sub>
        """.trimIndent()

        val SITEMAP = """
            <?xml version="1.0" encoding="UTF-8"?>
            <sitemapindex>
              <sitemap><loc><![CDATA[https://hackstore.is/movies-sitemap.xml]]></loc></sitemap>
              <sitemap><loc><![CDATA[https://hackstore.is/post-sitemap.xml]]></loc></sitemap>
            </sitemapindex>
        """.trimIndent()
    }

    // ------------------------------------------------------------------
    // Items
    // ------------------------------------------------------------------

    @Test
    fun `all three kinds are read`() {
        val items = HackstoreParsers.parseItems(LISTING)
        assertEquals(listOf("peliculas", "series", "animes"), items.map { it.kind })
    }

    @Test
    fun `title and year are split from the alt text`() {
        val first = HackstoreParsers.parseItems(LISTING)[0]
        assertEquals("La Odisea", first.title)
        assertEquals("2026", first.year)
    }

    @Test
    fun `lazy poster is preferred over placeholder`() {
        val first = HackstoreParsers.parseItems(LISTING)[0]
        assertTrue(first.poster!!.endsWith("sRx.jpg"))
    }

    @Test
    fun `duplicate links are collapsed`() {
        assertEquals(3, HackstoreParsers.parseItems(LISTING + LISTING).size)
    }

    @Test
    fun `links without media are ignored`() {
        assertEquals(0, HackstoreParsers.parseItems("<a href=\"https://hackstore.is/peliculas/x/\">x</a>").size)
    }

    // ------------------------------------------------------------------
    // Detail
    // ------------------------------------------------------------------

    @Test
    fun `heading is split into title and year`() {
        val item = HackstoreParsers.parseDetail(DETAIL, "https://hackstore.is/peliculas/la-odisea-2026/")
        assertEquals("La Odisea", item.title)
        assertEquals("2026", item.year)
        assertEquals("peliculas", item.kind)
    }

    @Test
    fun `original title loses the year`() {
        val item = HackstoreParsers.parseDetail(DETAIL, "https://hackstore.is/peliculas/la-odisea-2026/")
        assertEquals("La Odisea", item.originalTitle)
    }

    @Test
    fun `synopsis is the plot paragraph`() {
        val item = HackstoreParsers.parseDetail(DETAIL, "https://hackstore.is/peliculas/la-odisea-2026/")
        assertTrue(item.synopsis!!.contains("rey de Ítaca"))
        assertTrue(!item.synopsis!!.contains("Información"))
    }

    @Test
    fun `metadata fields`() {
        val item = HackstoreParsers.parseDetail(DETAIL, "https://hackstore.is/peliculas/la-odisea-2026/")
        assertEquals("United States", item.country)
        assertEquals("2horas 53minutos", item.runtime)
        assertEquals(listOf("Acción", "Fantasía"), item.genres)
    }

    @Test
    fun `credits are split on commas`() {
        val item = HackstoreParsers.parseDetail(DETAIL, "https://hackstore.is/peliculas/la-odisea-2026/")
        assertEquals(listOf("Christopher Nolan", "Nilo Otero"), item.directors)
        assertEquals(listOf("Matt Damon", "Tom Holland", "Anne Hathaway"), item.cast)
    }

    @Test
    fun `download servers drop the trailing noise`() {
        val item = HackstoreParsers.parseDetail(DETAIL, "https://hackstore.is/peliculas/la-odisea-2026/")
        assertEquals(listOf("Bittorrent", "Mega"), item.downloadServers.take(3))
        assertEquals(0, item.onlineServers.size)
    }

    @Test
    fun `missing labels do not raise`() {
        val item = HackstoreParsers.parseDetail("<h1>Sin datos</h1>")
        assertEquals("Sin datos", item.title)
        assertEquals(0, item.cast.size)
    }

    // ------------------------------------------------------------------
    // Anime (legacy layout)
    // ------------------------------------------------------------------

    @Test
    fun `download prefix and year are stripped from the heading`() {
        val item = HackstoreParsers.parseDetail(ANIME, "https://hackstore.is/animes/cyberpunk-edgerunners-2022/")
        assertEquals("Cyberpunk: Edgerunners", item.title)
        assertEquals("2022", item.year)
    }

    @Test
    fun `genres come from the ggenre block`() {
        val item = HackstoreParsers.parseDetail(ANIME, "https://hackstore.is/animes/cyberpunk-edgerunners-2022/")
        assertEquals(listOf("Animación", "Crimen"), item.genres)
    }

    @Test
    fun `original title comes from the sub line`() {
        val item = HackstoreParsers.parseDetail(ANIME, "https://hackstore.is/animes/cyberpunk-edgerunners-2022/")
        assertEquals("Cyberpunk: Edgerunners", item.originalTitle)
    }

    @Test
    fun `synopsis falls back to the page metadata`() {
        val item = HackstoreParsers.parseDetail(ANIME, "https://hackstore.is/animes/cyberpunk-edgerunners-2022/")
        assertTrue(item.synopsis!!.contains("mercenario"))
    }

    // ------------------------------------------------------------------
    // Sitemaps (CDATA)
    // ------------------------------------------------------------------

    @Test
    fun `cdata locs are unwrapped`() {
        assertEquals(
            listOf("https://hackstore.is/movies-sitemap.xml", "https://hackstore.is/post-sitemap.xml"),
            HackstoreParsers.parseSitemapLocs(SITEMAP),
        )
    }

    @Test
    fun `plain locs still work`() {
        val xml = "<urlset><url><loc>https://x/peliculas/a/</loc></url></urlset>"
        assertEquals(listOf("https://x/peliculas/a/"), HackstoreParsers.parseSitemapLocs(xml))
    }

    // ------------------------------------------------------------------
    // Pagination + helpers
    // ------------------------------------------------------------------

    @Test
    fun `total from the widget`() {
        assertEquals(325, HackstoreParsers.parsePagination("<span>Página 1 de 325</span>"))
    }

    @Test
    fun `fallback to highest link`() {
        assertEquals(7, HackstoreParsers.parsePagination("<a href=\"/peliculas/page/7/\">7</a>"))
    }

    @Test
    fun `no pagination`() {
        assertNull(HackstoreParsers.parsePagination("<html></html>"))
    }

    @Test
    fun `people split drops trailing comma and duplicates`() {
        assertEquals(
            listOf("Keanu Reeves", "Carrie-Anne Moss"),
            HackstoreParsers.splitPeople("Keanu Reeves,Carrie-Anne Moss,Keanu Reeves,"),
        )
    }

    @Test
    fun `people split drops parenthetical noise`() {
        assertEquals(listOf("Bittorrent", "Mega"), HackstoreParsers.splitPeople("Bittorrent,Mega, (en 1 Link)"))
    }

    @Test
    fun `people split handles y`() {
        assertEquals(
            listOf("Christopher Nolan", "Nilo Otero"),
            HackstoreParsers.splitPeople("Christopher Nolan y Nilo Otero"),
        )
    }

    @Test
    fun `people split empty`() {
        assertEquals(0, HackstoreParsers.splitPeople(null).size)
        assertEquals(0, HackstoreParsers.splitPeople("").size)
    }

    @Test
    fun `slugify`() {
        assertEquals("titulo-latino", HackstoreParsers.slugify("Título Latino"))
        assertEquals("genero", HackstoreParsers.slugify("Género"))
    }
}
