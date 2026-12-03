package com.nuvio.tv.ext.livetv.ppcinees

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * TMDB → `vod_id`, contra la respuesta de búsqueda capturada. El buscador `kw` del portal es
 * difuso a propósito: pedir "Camino hacia el terror" contesta también las secuelas, y todas
 * CUBREN el título pedido completo, así que el score de cobertura solo felizmente pondría
 * "parte 3". La compuerta de año y la preferencia por título exacto son lo que mantienen al
 * usuario en la película que eligió — "mejor nada que otra película".
 */
class PpcineesVodSelectionTest {

    private val captured: List<PpcineesVodItem> by lazy {
        PpcineesParser.parseSearch(PpcineesEnvelope.decrypt(PpcineesFixtures.SEARCH_RESULT_BODY))
    }

    @Test
    fun `the requested year picks the film out of its sequels`() {
        // 2003 vs the sequels' 2007 and 2009: all three cover "Camino hacia el terror" 3/3.
        val item = ppcineesSelectItem(captured, listOf(PpcineesFixtures.SEARCH_RESULT_NAME), 2003)

        assertEquals(PpcineesFixtures.SEARCH_RESULT_ID, item?.id)
        assertEquals("2003", item?.year)
    }

    @Test
    fun `a year only the sequel has picks the sequel`() {
        val item = ppcineesSelectItem(captured, listOf(PpcineesFixtures.SEARCH_RESULT_NAME), 2009)

        assertEquals("2030712594", item?.id)
        assertEquals("2009", item?.year)
    }

    @Test
    fun `without a year the exact title still beats the sequels`() {
        // TMDB does not always answer a release date; an exact normalized title match is then the
        // only evidence that separates the film from "… 2: Final mortal".
        val item = ppcineesSelectItem(captured, listOf(PpcineesFixtures.SEARCH_RESULT_NAME), year = null)

        assertEquals(PpcineesFixtures.SEARCH_RESULT_ID, item?.id)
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
    fun `nothing reasonable means nothing`() {
        assertEquals(emptyList<PpcineesVodItem>(), captured.filter { it.name.contains("Interestelar", ignoreCase = true) })
        assertNull(ppcineesSelectItem(captured, listOf("Interestelar"), 2014))
        assertNull(ppcineesSelectItem(captured, listOf("El orfanato"), 2007))
        // An empty pool, an empty title or a title of only short words never picks anything.
        assertNull(ppcineesSelectItem(emptyList(), listOf("Dune"), 2021))
        assertNull(ppcineesSelectItem(captured, listOf("   "), 2003))
        assertNull(ppcineesSelectItem(captured, listOf("x 12"), 2003))
    }

    @Test
    fun `accents and punctuation do not stop a match`() {
        val items = listOf(
            PpcineesVodItem(id = "7", name = "Amelie", year = "2001", pic = ""),
            PpcineesVodItem(id = "8", name = "Los otros (2001)", year = "2001", pic = ""),
        )

        assertEquals("7", ppcineesSelectItem(items, listOf("Amélie"), 2001)?.id)
        assertEquals("8", ppcineesSelectItem(items, listOf("Los otros"), 2001)?.id)
    }

    @Test
    fun `an unknown year on the candidate does not reject it`() {
        // The gate only fires on evidence: a portal entry with no `vod_year` is still playable.
        val items = listOf(PpcineesVodItem(id = "9", name = "Camino hacia el terror", year = "", pic = ""))

        assertEquals("9", ppcineesSelectItem(items, listOf("Camino hacia el terror"), 2003)?.id)
    }
}
