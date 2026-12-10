package com.nuvio.tv.ext.vod.doooplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline parser tests for the DooPlay markup, ported from the verified Python fixtures of
 * `webapi/cinemitas-api/tests/test_parsers.py` — every fixture is a trimmed copy of the real
 * markup, so a site redesign that breaks a selector fails here in milliseconds instead of
 * halfway through a crawl. No network, no Android.
 */
class DooPlayParsersTest {

    companion object {
        val CARD = """
            <article class="item" id="post-20569"><div class="image">
            <a href="https://cinemitas.org/movies/el-estafador-de-tinder/">
            <img src="https://image.tmdb.org/t/p/w780/iiq2.jpg" alt="El estafador" /></a>
            <a href="https://cinemitas.org/movies/el-estafador-de-tinder/"><div class="data">
            <h3 class="title">El estafador de Tinder</h3><span>2022</span></div></a>
            <span class="item_type">Película</span></div></article>
        """.trimIndent()

        val DETAIL = """
            <div class="sheader"><div class="poster">
            <img itemprop="image" src="https://image.tmdb.org/t/p/w185/e9n.jpg" alt="Matrix"></div>
            <div class="data"><h1>Matrix</h1><div class="extra">
            <span class='tagline'>La realidad no es lo que parece.</span>
            <span class='date' itemprop='dateCreated'>Mar. 31, 1999</span>
            <span class='country'>United States</span>
            <span itemprop='duration' class='runtime'>136 Min.</span></div></div></div>
            <div class="starstruck-wrap" itemprop="aggregateRating">
            <span itemprop="ratingValue">9.3</span><span itemprop="ratingCount">18</span></div>
            <div id="info" class="sbox"><h2>Sinopsis</h2>
            <div itemprop="description" class="wp-content">
            <h3><em>Ver Matrix / The Matrix (1999) Pelicula completa online</em></h3>
            <p>Un hacker informático descubre la verdadera naturaleza de su realidad.</p>
            </div></div>
            <div class="sbox"><div class="sgeneros">
            <a href="https://cinemitas.org/genre/accion/" rel="tag">Acción</a>
            <a href="https://cinemitas.org/genre/cuevana3/" rel="tag">Cuevana3</a>
            <a href="https://cinemitas.org/genre/crimen/" rel="tag">Crimen</a>
            </div></div>
            <div id="cast" class="sbox"><h2>Director</h2><div class="persons">
            <div class="person" itemprop="director" itemscope itemtype="http://schema.org/Person">
            <meta itemprop="name" content="Lilly Wachowski">
            <div class="data"><div class="name"><a href="https://cinemitas.org/director/lilly-w/">Lilly Wachowski</a></div>
            <div class="caracter">Director</div></div></div></div></div>
            <div id="cast2" class="sbox"><h2>Reparto</h2><div class="persons">
            <div class="person" itemprop="actor" itemscope itemtype="http://schema.org/Person">
            <meta itemprop="name" content="Keanu Reeves">
            <div class="data"><div class="name"><a href="https://cinemitas.org/cast/keanu/">Keanu Reeves</a></div>
            <div class="caracter">Thomas A. Anderson / Neo</div></div></div>
            <div class="person" itemprop="actor" itemscope itemtype="http://schema.org/Person">
            <meta itemprop="name" content="Carrie-Anne Moss">
            <div class="data"><div class="name"><a href="https://cinemitas.org/cast/cam/">Carrie-Anne Moss</a></div>
            <div class="caracter">Trinity</div></div></div></div></div>
        """.trimIndent()

        val TVSHOW_SYNOPSIS = """
            <div class="sbox"><h2>Creador</h2><div class="persons">
            <div class="person" itemscope itemtype="http://schema.org/Person">
            <meta itemprop="name" content="Vince Gilligan">
            <div class="data"><div class="name"><a href="/creator/vg/">Vince Gilligan</a></div>
            <div class="caracter">Creador</div></div></div></div></div>
            <div class="sbox"><h2>Sinopsis</h2><div class="wp-content">
            <h3><em>Ver Breaking Bad / Breaking Bad (2008) Serie completa</em></h3>
            <p>Un profesor de química se convierte en fabricante de metanfetamina.</p>
            </div></div>
        """.trimIndent()

        private fun dataScript(payload: String): String {
            val blob = java.util.Base64.getEncoder().encodeToString(payload.toByteArray())
            return "<script src=\"data:text/javascript;base64,$blob\" defer></script>"
        }
    }

    // ------------------------------------------------------------------
    // Cards
    // ------------------------------------------------------------------

    @Test
    fun `card fields`() {
        val items = DooPlayParsers.parseCards(CARD)
        assertEquals(1, items.size)
        val card = items[0]
        assertEquals("El estafador de Tinder", card.title)
        assertEquals("2022", card.year)
        assertEquals("Película", card.typeLabel)
        assertEquals("https://cinemitas.org/movies/el-estafador-de-tinder/", card.url)
        assertTrue(card.poster!!.endsWith("iiq2.jpg"))
    }

    @Test
    fun `non item articles are ignored`() {
        assertEquals(0, DooPlayParsers.parseCards("<article class=\"slider\"></article>").size)
    }

    // ------------------------------------------------------------------
    // Detail
    // ------------------------------------------------------------------

    @Test
    fun `core metadata`() {
        val item = DooPlayParsers.parseDetail(DETAIL, "https://cinemitas.org/movies/matrix/")
        assertEquals("Matrix", item.title)
        assertEquals("1999", item.year)
        assertEquals("United States", item.country)
        assertEquals("136 Min.", item.runtime)
        assertEquals("La realidad no es lo que parece.", item.tagline)
    }

    @Test
    fun `rating is numeric`() {
        val item = DooPlayParsers.parseDetail(DETAIL)
        assertEquals(9.3, item.rating!!, 0.001)
        assertEquals("18", item.ratingCount)
    }

    @Test
    fun `synopsis is the plot paragraph not the seo byline`() {
        val item = DooPlayParsers.parseDetail(DETAIL)
        assertTrue(item.synopsis!!.contains("hacker informático"))
        assertFalse(item.synopsis!!.contains("Pelicula completa"))
    }

    @Test
    fun `genres drop brand tags but keep real ones`() {
        val item = DooPlayParsers.parseDetail(DETAIL)
        assertEquals(listOf("Acción", "Crimen"), item.genres)
        assertTrue(item.tags.contains("Cuevana3"))
    }

    @Test
    fun `credits carry the character`() {
        val item = DooPlayParsers.parseDetail(DETAIL)
        assertEquals(
            listOf(DooPlayPerson("Lilly Wachowski", "Director")),
            item.directors,
        )
        assertEquals(2, item.cast.size)
        assertEquals("Keanu Reeves", item.cast[0].name)
        assertEquals("Thomas A. Anderson / Neo", item.cast[0].character)
    }

    @Test
    fun `tvshow synopsis and creator`() {
        val item = DooPlayParsers.parseDetail(TVSHOW_SYNOPSIS)
        assertTrue(item.synopsis!!.contains("metanfetamina"))
        assertEquals(
            listOf(DooPlayPerson("Vince Gilligan", "Creador")),
            item.creators,
        )
        assertEquals(0, item.cast.size)
    }

    // ------------------------------------------------------------------
    // Pagination
    // ------------------------------------------------------------------

    @Test
    fun `total pages from the widget`() {
        val html = "<div class=\"pagination\"><span>Página 2 de 243</span></div>"
        assertEquals(243, DooPlayParsers.parsePagination(html))
    }

    @Test
    fun `falls back to the highest linked page`() {
        val html = "<a href=\"https://cinemitas.org/movies/page/3/\">3</a>"
        assertEquals(3, DooPlayParsers.parsePagination(html))
    }

    @Test
    fun `no pagination`() {
        assertNull(DooPlayParsers.parsePagination("<html></html>"))
    }

    // ------------------------------------------------------------------
    // AJAX config (the base64 nonce)
    // ------------------------------------------------------------------

    @Test
    fun `nonce is decoded from the base64 data script`() {
        val source =
            "var dtGonza={\"api\":\"https://cinemitas.org/wp-json/dooplay/search/\"," +
                "\"nonce\":\"4d92ddbe60\",\"strings\":{\"a\":\"b\"}};"
        val config = DooPlayParsers.extractAjaxConfig("<html>${dataScript(source)}</html>")
        assertEquals("4d92ddbe60", config!!.nonce)
        assertEquals("https://cinemitas.org/wp-json/dooplay/search/", config.api)
    }

    @Test
    fun `unrelated data script is skipped`() {
        val html = dataScript("var ss_l18n={\"nonce\":\"facc53f2c0\"}")
        assertNull(DooPlayParsers.extractAjaxConfig(html))
    }

    @Test
    fun `truncated payload does not raise`() {
        assertNull(
            DooPlayParsers.extractAjaxConfig(
                "<script src=\"data:text/javascript;base64,!!!!\"></script>",
            ),
        )
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    @Test
    fun `sitemap locs`() {
        val xml = "<urlset><url><loc> https://x/movies/a/ </loc></url></urlset>"
        assertEquals(listOf("https://x/movies/a/"), DooPlayParsers.parseSitemapLocs(xml))
    }

    @Test
    fun `brand and genre are told apart`() {
        val rows = DooPlayParsers.tagInventory(DETAIL)
        val kinds = rows.associate { it.slug to it.brand }
        assertTrue(kinds["cuevana3"]!!)
        assertFalse(kinds["crimen"]!!)
    }

    @Test
    fun `unknown brand shows up as genre for review`() {
        val html = "<a href=\"https://cinemitas.org/genre/nueva-marca/\" rel=\"tag\">Nueva Marca</a>"
        assertFalse(DooPlayParsers.tagInventory(html)[0].brand)
    }
}
