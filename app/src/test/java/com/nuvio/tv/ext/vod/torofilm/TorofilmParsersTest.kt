package com.nuvio.tv.ext.vod.torofilm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline parser tests for the torofilm markup, ported from the verified Python fixtures of
 * `webapi/pelisforte-api/tests/test_parsers.py`. No network.
 */
class TorofilmParsersTest {

    companion object {
        val LISTING = """
            <article class="post-1 movies type-movies category-accion-p01 calidad-1080p has-post-thumbnail">
              <header class="entry-header">
                <h2 class="entry-title">La Odisea</h2>
                <div class="entry-meta"><span class="vote"><span>TMDB</span> 8</span></div>
              </header>
              <div class="post-thumbnail"><figure>
                <img loading="lazy" src="https://www2.pelisforte.se/wp-content/uploads/2026/11/a-100x150.jpg">
              </figure></div>
              <a href="https://www2.pelisforte.se/pelicula/la-odisea-2026-1794173400" class="lnk-blk"></a>
            </article>
            <article class="post-2 series type-series category-drama calidad-720p">
              <header class="entry-header"><h2 class="entry-title">The Society</h2>
                <div class="entry-meta"><span class="vote"><span>TMDB</span> 7.5</span></div></header>
              <a href="https://www2.pelisforte.se/serie/the-society-2019-123" class="lnk-blk"></a>
            </article>
        """.trimIndent()

        val DETAIL = """
            <h1 class="entry-title">La ciencia del sueño</h1>
            <div class="entry-meta">
              <span class="genres"><a href="https://www2.pelisforte.se/peliculas/comedia">Comedia</a>,
                <a href="https://www2.pelisforte.se/peliculas/drama">Drama</a>,
                <a href="https://www2.pelisforte.se/peliculas/fantasia-p01">Fantasía</a></span>
              <span class="duration fa-clock far">1h 45m</span>
              <span class="year fa-calendar far">2006</span>
            </div>
            <div class="description"><p>Stephane, un joven diseñador mexicano, es cautivo de sus sueños.</p></div>
            <ul class="cast-lst dfx fwp">
              <li><span>Director</span><p><a href="/director/michel-gondry">Michel Gondry</a></p></li>
              <li><span>Actores</span><p><a href="/cast/alain-chabat">Alain Chabat</a>,
                <a href="/cast/gael-garcia">Gael García</a></p></li>
            </ul>
        """.trimIndent()

        val MENU_TRAP = """
            <ul class="sub-menu">
              <li><a href="https://www2.pelisforte.se/peliculas/accion-p01">Acción</a></li>
              <li><a href="https://www2.pelisforte.se/peliculas/terror">Terror</a></li>
            </ul>
        """.trimIndent()

        val PAGER = "<a class=\"page-link\" href=\"https://x/peliculas/accion-p01/page/40\">40</a>"
    }

    @Test
    fun `movie and series`() {
        val items = TorofilmParsers.parseItems(LISTING)
        assertEquals(listOf("pelicula", "serie"), items.map { it.kind })
    }

    @Test
    fun `title rating and poster`() {
        val first = TorofilmParsers.parseItems(LISTING)[0]
        assertEquals("La Odisea", first.title)
        assertEquals(8.0, first.rating!!, 0.001)
        assertTrue(first.poster!!.endsWith("a-100x150.jpg"))
    }

    @Test
    fun `quality comes from the article classes`() {
        val items = TorofilmParsers.parseItems(LISTING)
        assertEquals("1080p", items[0].quality)
        assertEquals("720p", items[1].quality)
    }

    @Test
    fun `duplicates are collapsed`() {
        assertEquals(2, TorofilmParsers.parseItems(LISTING + LISTING).size)
    }

    @Test
    fun `articles without a detail link are skipped`() {
        assertEquals(0, TorofilmParsers.parseItems("<article class=\"post-x movies\"></article>").size)
    }

    @Test
    fun `highest linked page`() {
        assertEquals(40, TorofilmParsers.parsePagination(PAGER))
    }

    @Test
    fun `none without pager`() {
        assertNull(TorofilmParsers.parsePagination("<html></html>"))
    }

    @Test
    fun `core fields`() {
        val item = TorofilmParsers.parseDetail(DETAIL, "https://www2.pelisforte.se/pelicula/la-ciencia-del-sueno")
        assertEquals("La ciencia del sueño", item.title)
        assertEquals("2006", item.year)
        assertEquals("pelicula", item.kind)
        assertTrue(item.synopsis!!.contains("cautivo de sus sueños"))
    }

    @Test
    fun `genres come from the genres span only`() {
        val item = TorofilmParsers.parseDetail(MENU_TRAP + DETAIL, "https://www2.pelisforte.se/pelicula/x")
        assertEquals(listOf("Comedia", "Drama", "Fantasía"), item.genres)
    }

    @Test
    fun `directors and cast`() {
        val item = TorofilmParsers.parseDetail(DETAIL, "https://www2.pelisforte.se/pelicula/x")
        assertEquals(listOf("Michel Gondry"), item.directors)
        assertEquals(listOf("Alain Chabat", "Gael García"), item.cast)
    }

    @Test
    fun `missing data is null`() {
        val empty = TorofilmParsers.parseDetail("<h1>X</h1>")
        assertNull(empty.year)
        assertNull(empty.synopsis)
        assertEquals(0, empty.cast.size)
    }

    @Test
    fun `plain and cdata locs`() {
        val xml = (
            "<sitemap><loc><![CDATA[https://x/movies-sitemap.xml]]></loc></sitemap>" +
                "<urlset><url><loc>https://x/pelicula/a</loc></url></urlset>"
            )
        assertEquals(
            listOf("https://x/movies-sitemap.xml", "https://x/pelicula/a"),
            TorofilmParsers.parseSitemapLocs(xml),
        )
    }

    @Test
    fun `title year splits and keeps`() {
        assertEquals("La Odisea" to "2024", TorofilmParsers.titleYear("La Odisea (2024)"))
        assertEquals("La Odisea" to null, TorofilmParsers.titleYear("La Odisea"))
        assertEquals("" to null, TorofilmParsers.titleYear(null))
    }
}
