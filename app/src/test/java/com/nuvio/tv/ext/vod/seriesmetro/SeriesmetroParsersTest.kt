package com.nuvio.tv.ext.vod.seriesmetro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline parser tests for seriesmetro, ported from the verified Python fixtures of
 * `webapi/seriesmetro-api/tests/test_parsers.py`. No network.
 */
class SeriesmetroParsersTest {

    companion object {
        val LISTING = """
            <li id="post-39819" class="post-39819 series type-series status-publish hentry category-comedia">
              <article class="post dfx fcl movies">
                <header class="entry-header">
                  <h2 class="entry-title">Casi hermanos</h2>
                  <div class="entry-meta"><span class="vote"><span>TMDB</span> 7</span></div>
                </header>
                <div class="post-thumbnail"><figure>
                  <img src="//image.tmdb.org/t/p/w185/ser.jpg" alt="Image ">
                </figure></div>
                <a href="https://www3.seriesmetro.net/serie/casi-hermanos/" class="lnk-blk"></a>
              </article>
            </li>
            <li id="post-39784" class="post-39784 movies type-movies status-publish hentry category-comedia">
              <article class="post dfx fcl movies">
                <header class="entry-header">
                  <h2 class="entry-title">La invitación (2026)</h2>
                  <div class="entry-meta"><span class="vote"><span>TMDB</span> 7.5</span></div>
                </header>
                <div class="post-thumbnail"><figure>
                  <img src="//image.tmdb.org/t/p/w185/pel.jpg" alt="Image ">
                </figure></div>
                <a href="https://www3.seriesmetro.net/pelicula/la-invitacion-2026/" class="lnk-blk"></a>
              </article>
            </li>
        """.trimIndent()

        val DETAIL_SERIE = """
            <header class="entry-header">
              <h1 class="entry-title">Casi hermanos</h1>
              <div class="entry-meta">
                <span class="genres"><a href="https://www3.seriesmetro.net/category/comedia/">Comedia</a></span>
                <span class="tag fa-tag"></span>
                <span class="year fa-calendar far">2026</span>
                <span class="seasons"><span>1</span> Temporadas</span>
              </div>
            </header>
            <div class="description">
              <p>Brothers<br /> Los actores de Hollywood, Matthew McConaughey y Woody Harrelson,
              han sido los mejores amigos por años.</p>
            </div>
            <footer><div class="vote-cn">
              <span class="vote fa-star"><span class="num">6.705</span><span>TMDB</span></span>
            </div></footer>
            <ul id="episode_by_temp" class="post-lst rw">
              <li><article class="post dfx fcl episodes fa-play-circle lg">
                <div class="post-thumbnail"><figure><img src="//image.tmdb.org/t/p/w185/ep.jpg" alt="Image "></figure></div>
                <header class="entry-header">
                  <span class="num-epi">1x1</span>
                  <h2 class="entry-title">Casi hermanos Temporada 1 Capítulo 1</h2>
                </header>
                <a href="https://www3.seriesmetro.net/capitulo/casi-hermanos-temporada-1-capitulo-1/"></a>
              </article></li>
            </ul>
        """.trimIndent()

        val DETAIL_PELI = """
            <h1 class="entry-title">La invitación (2026)</h1>
            <div class="entry-meta">
              <span class="genres"><a href="https://www3.seriesmetro.net/category/comedia/">Comedia</a></span>
              <span class="year fa-calendar far">2026</span>
            </div>
            <div class="description"><p>The Invite<br /> El matrimonio de Joe y Angela pende de un hilo.</p></div>
            <div class="vote-cn"><span class="vote fa-star"><span class="num">7.5</span><span>TMDB</span></span></div>
        """.trimIndent()

        val GENRE_MENU_TRAP = """
            <ul class="menu"><li><a href="https://www3.seriesmetro.net/category/accion/">Acción</a></li>
            <li><a href="https://www3.seriesmetro.net/category/terror/">Terror</a></li></ul>
        """.trimIndent()
    }

    @Test
    fun `series and movie kinds`() {
        val items = SeriesmetroParsers.parseItems(LISTING)
        assertEquals(listOf("series", "peliculas"), items.map { it.kind })
    }

    @Test
    fun `movies class means peliculas`() {
        assertEquals("peliculas", SeriesmetroParsers.kindFromClasses("post-1 movies type-movies hentry"))
        assertEquals("series", SeriesmetroParsers.kindFromClasses("post-2 series type-series hentry"))
        assertNull(SeriesmetroParsers.kindFromClasses("post-3 page hentry"))
    }

    @Test
    fun `year is split out of the title`() {
        val movie = SeriesmetroParsers.parseItems(LISTING)[1]
        assertEquals("La invitación", movie.title)
        assertEquals("2026", movie.year)
    }

    @Test
    fun `ratings and protocol relative posters`() {
        val items = SeriesmetroParsers.parseItems(LISTING)
        assertEquals(7.0, items[0].rating!!, 0.001)
        assertTrue(items[0].poster!!.startsWith("https://image.tmdb.org"))
    }

    @Test
    fun `duplicates are collapsed`() {
        assertEquals(2, SeriesmetroParsers.parseItems(LISTING + LISTING).size)
    }

    @Test
    fun `heading year rating and seasons`() {
        val serie = SeriesmetroParsers.parseDetail(DETAIL_SERIE, "https://www3.seriesmetro.net/serie/casi-hermanos/")
        assertEquals("Casi hermanos", serie.title)
        assertEquals("2026", serie.year)
        assertEquals(6.705, serie.rating!!, 0.001)
        assertEquals(1, serie.seasons)
        assertEquals("series", serie.kind)
    }

    @Test
    fun `original title comes from the first line`() {
        val serie = SeriesmetroParsers.parseDetail(DETAIL_SERIE, "https://www3.seriesmetro.net/serie/casi-hermanos/")
        assertEquals("Brothers", serie.originalTitle)
        assertTrue(serie.synopsis!!.startsWith("Los actores de Hollywood"))
    }

    @Test
    fun `genres come from entry meta not the page menu`() {
        val item = SeriesmetroParsers.parseDetail(
            GENRE_MENU_TRAP + DETAIL_SERIE,
            "https://www3.seriesmetro.net/serie/casi-hermanos/",
        )
        assertEquals(listOf("Comedia"), item.genres)
    }

    @Test
    fun `movie heading carries the year`() {
        val item = SeriesmetroParsers.parseDetail(DETAIL_PELI, "https://www3.seriesmetro.net/pelicula/la-invitacion-2026/")
        assertEquals("La invitación", item.title)
        assertEquals("2026", item.year)
        assertEquals("The Invite", item.originalTitle)
        assertEquals("peliculas", item.kind)
    }

    @Test
    fun `description without br keeps the whole synopsis`() {
        val html = "<h1 class=\"entry-title\">X</h1><div class=\"description\"><p>Solo una línea.</p></div>"
        val item = SeriesmetroParsers.parseDetail(html)
        assertNull(item.originalTitle)
        assertEquals("Solo una línea.", item.synopsis)
    }

    @Test
    fun `episode number title and url`() {
        val episodes = SeriesmetroParsers.parseEpisodes(DETAIL_SERIE)
        assertEquals(1, episodes.size)
        assertEquals("1x1", episodes[0].number)
        assertTrue(episodes[0].title!!.contains("Capítulo 1"))
        assertTrue(episodes[0].url!!.endsWith("/capitulo/casi-hermanos-temporada-1-capitulo-1/"))
    }

    @Test
    fun `page without episodes`() {
        assertEquals(0, SeriesmetroParsers.parseEpisodes("<html></html>").size)
    }

    @Test
    fun `cdata and plain locs`() {
        val xml = (
            "<sitemap><loc><![CDATA[https://x/series-sitemap.xml]]></loc></sitemap>" +
                "<urlset><url><loc>https://x/serie/a/</loc></url></urlset>"
            )
        assertEquals(
            listOf("https://x/series-sitemap.xml", "https://x/serie/a/"),
            SeriesmetroParsers.parseSitemapLocs(xml),
        )
    }

    @Test
    fun `pagination uses the highest linked page`() {
        assertEquals(294, SeriesmetroParsers.parsePagination("<a href=\"/serie/page/294/\">294</a>"))
        assertNull(SeriesmetroParsers.parsePagination("<html></html>"))
    }

    @Test
    fun `zero rating means no rating`() {
        assertNull(SeriesmetroParsers.rating("0"))
        assertNull(SeriesmetroParsers.rating(null))
        assertEquals(6.705, SeriesmetroParsers.rating("6.705")!!, 0.001)
    }

    @Test
    fun `slugify`() {
        assertEquals("titulo-latino", SeriesmetroParsers.slugify("Título Latino"))
    }
}
