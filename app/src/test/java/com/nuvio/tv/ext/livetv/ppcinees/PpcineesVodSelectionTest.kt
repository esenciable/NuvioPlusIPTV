package com.nuvio.tv.ext.livetv.ppcinees

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * TMDB → `vod_id`, contra las respuestas de búsqueda capturadas.
 *
 * El buscador `kw` del portal es difuso a propósito: pedir "Obsesión" contesta "Prohibida Obsesión
 * - Temporada 1" (del MISMO año) antes que la película, y pedir "Camino hacia el terror" contesta
 * también las secuelas. Por eso la decisión es EXACTA — título normalizado igual, y año igual
 * cuando las dos partes lo traen — y por eso lo que no cumple contesta `null`: mejor nada que otra
 * película. El "parecido" (cobertura de tokens, año ±1) es justo lo que reproducía el film
 * equivocado, así que estos tests también fijan que NO vuelva.
 */
class PpcineesVodSelectionTest {

    private val captured: List<PpcineesVodItem> by lazy {
        PpcineesParser.parseSearch(PpcineesEnvelope.decrypt(PpcineesFixtures.SEARCH_RESULT_BODY))
    }

    private val obsessionLocalized: List<PpcineesVodItem> by lazy {
        PpcineesParser.parseSearch(PpcineesFixtures.OBSESION_SEARCH_BODY)
    }

    private val obsessionOriginal: List<PpcineesVodItem> by lazy {
        PpcineesParser.parseSearch(PpcineesFixtures.OBSESSION_SEARCH_BODY)
    }

    @Test
    fun `the requested year picks the film out of its sequels`() {
        // 2003 vs the sequels' 2007 and 2009: only the film's name IS the requested title.
        val item = ppcineesSelectItem(captured, listOf(PpcineesFixtures.SEARCH_RESULT_NAME), 2003)

        assertEquals(PpcineesFixtures.SEARCH_RESULT_ID, item?.id)
        assertEquals("2003", item?.year)
    }

    @Test
    fun `asking for the sequel year does not silently play the sequel`() {
        // The old coverage score accepted "Camino hacia el terror 2: Final mortal" for "Camino
        // hacia el terror" when the year was the sequel's. A title that is not the requested one
        // is not a match, full stop: the caller then walks the original title and, if that fails
        // too, answers nothing.
        assertNull(ppcineesSelectItem(captured, listOf(PpcineesFixtures.SEARCH_RESULT_NAME), 2009))
    }

    @Test
    fun `without a year the exact title still beats the sequels`() {
        // TMDB does not always answer a release date; an exact normalized title match is then the
        // only evidence that separates the film from "… 2: Final mortal".
        val item = ppcineesSelectItem(captured, listOf(PpcineesFixtures.SEARCH_RESULT_NAME), year = null)

        assertEquals(PpcineesFixtures.SEARCH_RESULT_ID, item?.id)
    }

    @Test
    fun `the real Obsession case - the localized title has no film, only near-matches`() {
        // tt37287335 = Obsesión (2026). `kw=Obsesión` answers "Prohibida Obsesión - Temporada 1"
        // (also 2026!), "Obsesión - Temporada 1" (2023) and "Whiplash. Música y obsesión" (2014).
        // None of them is the film, so the localized pass has to come back empty.
        assertNull(ppcineesSelectItem(obsessionLocalized, listOf("Obsesión"), 2026))
    }

    @Test
    fun `the real Obsession case - the original title finds the film`() {
        // The second pass the bug fix adds: `kw=Obsession` starts with the correct film.
        val item = ppcineesSelectItem(obsessionOriginal, listOf("Obsession"), 2026)

        assertEquals(PpcineesFixtures.OBSESSION_ID, item?.id)
    }

    @Test
    fun `a homonym of another year is rejected`() {
        // "Obsesión - Temporada 1" is 2023 and the requested film 2026: the exact-year gate is what
        // rejects it (the old ±1 drift is gone with the bug).
        val items = listOf(
            PpcineesVodItem(id = "817643841", name = "Obsesión - Temporada 1", year = "2023", pic = ""),
        )

        assertNull(ppcineesSelectItem(items, listOf("Obsesión"), 2026))
        // …and one year alone does not sneak it in either.
        assertNull(ppcineesSelectItem(items, listOf("Obsesión"), 2022))
        assertEquals("817643841", ppcineesSelectItem(items, listOf("Obsesión"), 2023)?.id)
    }

    @Test
    fun `the localized exact title wins over the original`() {
        val items = listOf(
            PpcineesVodItem(id = "original", name = "Obsession", year = "2026", pic = ""),
            PpcineesVodItem(id = "localized", name = "Obsesión", year = "2026", pic = ""),
        )

        assertEquals(
            "localized",
            ppcineesSelectItem(items, listOf("Obsesión", "Obsession"), 2026)?.id,
        )
    }

    @Test
    fun `a season suffix on the candidate does not hide the exact title`() {
        // A portal entry that names its season ("<Serie> - Temporada N") still IS that title.
        val items = listOf(
            PpcineesVodItem(id = "5", name = "Los otros - Temporada 1", year = "2001", pic = ""),
        )

        assertEquals("5", ppcineesSelectItem(items, listOf("Los otros"), 2001)?.id)
        // A different title with that suffix is still a different title.
        val other = listOf(
            PpcineesVodItem(id = "6", name = "Prohibida Obsesión - Temporada 1", year = "2026", pic = ""),
        )
        assertNull(ppcineesSelectItem(other, listOf("Obsesión"), 2026))
    }

    @Test
    fun `an extra word or a bracketed year is not the same title`() {
        // The old coverage score accepted all of these for "Los otros"; none of them is exact.
        val items = listOf(
            PpcineesVodItem(id = "1", name = "Los otros (2001)", year = "2001", pic = ""),
            PpcineesVodItem(id = "2", name = "Los otros 2", year = "2001", pic = ""),
            PpcineesVodItem(id = "3", name = "Los otros: el regreso", year = "2001", pic = ""),
        )

        assertNull(ppcineesSelectItem(items, listOf("Los otros"), 2001))
    }

    @Test
    fun `accents and punctuation do not stop a match`() {
        val items = listOf(
            PpcineesVodItem(id = "7", name = "Amelie", year = "2001", pic = ""),
            PpcineesVodItem(id = "8", name = "Los otros", year = "2001", pic = ""),
        )

        assertEquals("7", ppcineesSelectItem(items, listOf("Amélie"), 2001)?.id)
        assertEquals("8", ppcineesSelectItem(items, listOf("Los. Otros!"), 2001)?.id)
    }

    @Test
    fun `two candidates with the same title are separated by the year`() {
        val items = listOf(
            PpcineesVodItem(id = "1", name = "Dune", year = "1984", pic = ""),
            PpcineesVodItem(id = "2", name = "Dune", year = "2021", pic = ""),
        )

        assertEquals("2", ppcineesSelectItem(items, listOf("Dune"), 2021)?.id)
        assertEquals("1", ppcineesSelectItem(items, listOf("Dune"), 1984)?.id)
        // A year nobody has does not silently become the first candidate.
        assertNull(ppcineesSelectItem(items, listOf("Dune"), 2010))
        // …and with no year at all the portal's own order is kept instead of crashing.
        assertEquals("1", ppcineesSelectItem(items, listOf("Dune"), year = null)?.id)
    }

    @Test
    fun `nothing exact means nothing`() {
        assertEquals(emptyList<PpcineesVodItem>(), captured.filter { it.name.contains("Interestelar", ignoreCase = true) })
        assertNull(ppcineesSelectItem(captured, listOf("Interestelar"), 2014))
        assertNull(ppcineesSelectItem(captured, listOf("El orfanato"), 2007))
        // An empty pool or an empty title never picks anything.
        assertNull(ppcineesSelectItem(emptyList(), listOf("Dune"), 2021))
        assertNull(ppcineesSelectItem(captured, listOf("   "), 2003))
        assertNull(ppcineesSelectItem(captured, listOf(""), 2003))
    }

    @Test
    fun `an unknown year on the candidate does not reject it`() {
        // The gate only fires on evidence: a portal entry with no `vod_year` is still playable.
        val items = listOf(PpcineesVodItem(id = "9", name = "Camino hacia el terror", year = "", pic = ""))

        assertEquals("9", ppcineesSelectItem(items, listOf("Camino hacia el terror"), 2003)?.id)
    }

    // ---------------------------------------------------------------------------- temporada y episodio

    private val tulsaKing: List<PpcineesVodItem> by lazy {
        PpcineesParser.parseSearch(PpcineesFixtures.TULSA_KING_SEARCH_BODY)
    }

    private val tulsaKingSeason4: List<PpcineesVodEntry> by lazy {
        PpcineesParser.parseInfo(PpcineesFixtures.TULSA_KING_S4_INFO_BODY)?.sources.orEmpty()
    }

    @Test
    fun `the season entry is the one whose own name announces that season`() {
        // The answer lists seasons 1, 2 and 4 in the portal's order: only the number in the name
        // says which is which, so the third entry is the one season 4 resolves to.
        val item = ppcineesSelectSeasonItem(tulsaKing, listOf("Tulsa King"), season = 4, seriesYear = 2022)

        assertEquals(PpcineesFixtures.TULSA_KING_SEASON_ID, item?.id)
    }

    @Test
    fun `a season the answer does not announce is not another season`() {
        assertNull(ppcineesSelectSeasonItem(tulsaKing, listOf("Tulsa King"), season = 5, seriesYear = 2022))
        assertNull(ppcineesSelectSeasonItem(tulsaKing, listOf("Tulsa King"), season = 3, seriesYear = 2022))
    }

    @Test
    fun `a season with no number in its name is not guessed`() {
        val items = listOf(PpcineesVodItem(id = "9", name = "Tulsa King", year = "2022", pic = ""))

        // Only season 1 can be corroborated, and only when the entry's year is the year the
        // lookup publishes for the series; any other season has nothing to compare against.
        assertEquals("9", ppcineesSelectSeasonItem(items, listOf("Tulsa King"), season = 1, seriesYear = 2022)?.id)
        assertNull(ppcineesSelectSeasonItem(items, listOf("Tulsa King"), season = 1, seriesYear = 2025))
        assertNull(ppcineesSelectSeasonItem(items, listOf("Tulsa King"), season = 4, seriesYear = 2022))
    }

    @Test
    fun `the episode is the collection entry whose title is its number`() {
        // `title` is the episode number as text, `collection` the same number as an int.
        assertEquals(9, tulsaKingSeason4.size)
        assertEquals(
            PpcineesFixtures.tulsaKingEpisodeUrl(7),
            ppcineesSelectEpisode(tulsaKingSeason4, episode = 7)?.url,
        )
        assertEquals(
            PpcineesFixtures.TULSA_KING_EPISODE_1_URL,
            ppcineesSelectEpisode(tulsaKingSeason4, episode = 1)?.url,
        )
    }

    @Test
    fun `an episode the season does not have is null, never the first one`() {
        assertNull(ppcineesSelectEpisode(tulsaKingSeason4, episode = 99))
        assertNull(ppcineesSelectEpisode(tulsaKingSeason4, episode = 0))
        assertNull(ppcineesSelectEpisode(emptyList(), episode = 1))
    }

    @Test
    fun `collection is the episode number when the title is not one`() {
        val entries = listOf(
            PpcineesVodEntry(url = "http://host/1.m3u8", isP2p = false, title = "", collection = 1),
            PpcineesVodEntry(url = "http://host/7.m3u8", isP2p = false, title = "", collection = 7),
        )

        assertEquals("http://host/7.m3u8", ppcineesSelectEpisode(entries, episode = 7)?.url)
    }
}
