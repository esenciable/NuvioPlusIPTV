package com.nuvio.tv.ext.vod.streams

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The `li.dooplay_player_option` parser against real DooPlay markup (single quotes, as the
 * theme renders it, and double quotes for the WAF-rewritten variants): complete data triples,
 * the trailer pseudo-option skipped, the language label extracted, and an incomplete `<li>`
 * never reaching the resolver.
 */
class DooPlayPlayerOptionsTest {

    /** The player list of a real cinemitas movie detail page, trimmed. */
    private val moviePlayers = """
        <ul id="playeroptions">
        <li id="player-option-trailer" class="dooplay_player_option" data-type="movie" data-post="16960" data-nume="trailer">
        <span class="title">Trailer</span></li>
        <li id='player-option-1' class='dooplay_player_option' data-type='movie' data-post='16960' data-nume='1'>
        <span class="title">Latino</span></li>
        <li id='player-option-2' class='dooplay_player_option' data-type='movie' data-post='16960' data-nume='2'>
        <span class="title">Castellano</span></li>
        <li id='player-option-3' class='dooplay_player_option' data-type='movie' data-post='16960' data-nume='3'>
        <span class="title">Subtitulado</span></li>
        </ul>
    """.trimIndent()

    @Test
    fun `parses the player options in page order`() {
        val options = DooPlayPlayerOptions.parse(moviePlayers)
        assertEquals(3, options.size)
        assertEquals("1", options[0].nume)
        assertEquals("16960", options[0].post)
        assertEquals("movie", options[0].type)
        assertEquals("Latino", options[0].label)
        assertEquals("2", options[1].nume)
        assertEquals("Castellano", options[1].label)
        assertEquals("3", options[2].nume)
        assertEquals("Subtitulado", options[2].label)
    }

    @Test
    fun `skips the trailer pseudo option`() {
        assertTrue(DooPlayPlayerOptions.parse(moviePlayers).none { it.nume == "trailer" })
    }

    @Test
    fun `an option without its complete data triple is skipped`() {
        val html = "<li class='dooplay_player_option' data-post='1' data-type='movie'><span>x</span></li>" +
            "<li class='dooplay_player_option' data-post='1' data-nume='2' data-type='movie'><span>Latino</span></li>"
        val options = DooPlayPlayerOptions.parse(html)
        assertEquals(1, options.size)
        assertEquals("2", options.single().nume)
    }

    @Test
    fun `an option with no readable label answers the default Latino`() {
        val html = "<li class='dooplay_player_option' data-post='1' data-nume='4' data-type='movie'></li>"
        val option = DooPlayPlayerOptions.parse(html).single()
        assertEquals(DooPlayPlayerOptions.DEFAULT_LABEL, option.label)
    }

    @Test
    fun `html without players answers empty`() {
        assertTrue(DooPlayPlayerOptions.parse("<ul><li class='other'>x</li></ul>").isEmpty())
        assertTrue(DooPlayPlayerOptions.parse("").isEmpty())
    }

    @Test
    fun `labels keep the page text with tags stripped`() {
        val html = "<li class='dooplay_player_option' data-post='1' data-nume='1' data-type='movie'>" +
            "<span class=\"title\">Español</span></li>"
        assertEquals("Español", DooPlayPlayerOptions.parse(html).single().label)
    }
}
