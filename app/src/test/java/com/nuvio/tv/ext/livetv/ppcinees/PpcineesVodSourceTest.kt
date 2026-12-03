package com.nuvio.tv.ext.livetv.ppcinees

import com.nuvio.tv.ext.livetv.magis.MagisTitleInfo
import com.nuvio.tv.ext.livetv.magis.MagisTitleLookup
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * EsencialVOD como UNA entrada de la lista de fuentes nativas de VOD (`NativeVodSource`), con el
 * mismo contrato que `MagisVodSource`: un fallo contesta lista vacía y nunca una excepción, así que
 * una fuente muerta no puede romper la pantalla de streams.
 *
 * Dos bugs del dueño, con los cuerpos capturados como fixture:
 *
 *  - PELÍCULA equivocada: `tt37287335` (Obsesión 2026) reproducía otra cosa porque la búsqueda
 *    localizada contesta parecidos y la selección los aceptaba. Ahora el título exacto + año exacto
 *    deciden, el original se prueba después del localizado y, si ninguno es el film, la fuente
 *    contesta vacío.
 *  - SERIES ausentes: la fuente exigía `type == "movie"`. Ahora `tv`/`series` con temporada y
 *    episodio buscan la entrada "<Serie> - Temporada N", piden su `info_new` y eligen el episodio
 *    por su número; un episodio que no existe contesta vacío (nunca el 1, nunca otra temporada).
 */
class PpcineesVodSourceTest {

    private class FakeTitleLookup(
        private val info: MagisTitleInfo? = MagisTitleInfo(
            title = "Camino hacia el terror",
            originalTitle = "Wrong Turn",
            year = 2003,
        ),
    ) : MagisTitleLookup {
        /** Every lookup as `id to isSeries`, so a test can prove a series is asked as a series. */
        val lookups = mutableListOf<Pair<String, Boolean>>()

        override suspend fun lookup(id: String, isSeries: Boolean): MagisTitleInfo? {
            lookups += id to isSeries
            return info
        }
    }

    /**
     * El transporte: una respuesta por sufijo de path (la forma de siempre) o, cuando el test lo
     * necesita, una respuesta por CUERPO — es lo único que distingue `kw=Obsesión` de `kw=Obsession`
     * o de `vod_id=…` en la misma ruta.
     */
    private class FakeTransport(
        private val answers: Map<String, String> = mapOf(
            "/api/public/init" to INIT_JSON,
            "/api/search/result" to PpcineesFixtures.SEARCH_RESULT_BODY,
            "/api/vod/info_new" to PpcineesFixtures.INFO_NEW_BODY,
        ),
        private val byBody: (String) -> String? = { null },
    ) {
        data class Call(val url: String, val body: String)

        val calls = mutableListOf<Call>()

        suspend fun send(url: String, headers: Map<String, String>, body: String): String {
            calls += Call(url, body)
            return byBody(body)
                ?: answers.entries.firstOrNull { url.endsWith(it.key) }?.value
                ?: error("sin respuesta para $url")
        }

        fun searchBodies(): List<String> =
            calls.filter { it.url.endsWith("/api/search/result") }.map { it.body }

        fun infoBodies(): List<String> =
            calls.filter { it.url.endsWith("/api/vod/info_new") }.map { it.body }
    }

    private fun client(transport: FakeTransport) = PpcineesVodClient(
        send = transport::send,
        decrypt = DECODE,
        nowMs = { 1796240724291L },
        deviceId = { "5e4b9bf89adc7600" },
    )

    private fun source(
        transport: FakeTransport,
        lookup: FakeTitleLookup = FakeTitleLookup(),
    ) = PpcineesVodSource(lookup = lookup, client = client(transport))

    @Test
    fun `the group is called EsencialVOD and it is configured without credentials`() {
        val source = PpcineesVodSource(
            lookup = FakeTitleLookup(),
            client = client(FakeTransport()),
        )

        assertEquals("EsencialVOD", source.name)
        assertTrue(source.isConfigured)
    }

    // ---------------------------------------------------------------- película (comportamiento previo)

    @Test
    fun `a movie resolves into one stream the CDN will accept`() = runTest {
        val transport = FakeTransport()

        val streams = source(transport).resolve(type = "movie", videoId = "9358", season = null, episode = null)

        assertEquals(1, streams.size)
        assertEquals(PpcineesFixtures.INFO_NEW_URL, streams.single().url)
        // The CDN rejects anything but this agent, and the source carries it so the playlist's own
        // first request travels with it (the per-segment signature is the player's rewriter).
        assertEquals("Mozi", streams.single().headers["User-Agent"])
        // The localized title is searched first and it matches, so the original is not asked for
        // (ONE search for a title the portal has).
        assertEquals(listOf("kw=Camino+hacia+el+terror&pn=1"), transport.searchBodies())
        assertEquals(
            listOf("vod_id=${PpcineesFixtures.SEARCH_RESULT_ID}"),
            transport.infoBodies().map { it.substringBefore('&') },
        )
    }

    @Test
    fun `the real Obsession case resolves to the film the original title names`() = runTest {
        // tt37287335 = Obsesión (2026). The localized keyword answers near-matches only, so the
        // original one is what finds the film; asking info_new for 1546596398 is the whole fix.
        val transport = FakeTransport(
            answers = mapOf("/api/public/init" to INIT_JSON),
            byBody = { body ->
                when {
                    body.startsWith("kw=Obsession") -> PpcineesFixtures.OBSESSION_SEARCH_BODY
                    body.startsWith("kw=Obsesi") -> PpcineesFixtures.OBSESION_SEARCH_BODY
                    body.startsWith("vod_id=") -> PpcineesFixtures.INFO_NEW_BODY
                    else -> null
                }
            },
        )
        val lookup = FakeTitleLookup(MagisTitleInfo("Obsesión", "Obsession", 2026))

        val streams = source(transport, lookup)
            .resolve(type = "movie", videoId = "tt37287335", season = null, episode = null)

        assertEquals(1, streams.size)
        // The localized pass comes back empty and the original one goes out, in that order.
        assertEquals(
            listOf("kw=Obsesi%C3%B3n&pn=1", "kw=Obsession&pn=1"),
            transport.searchBodies(),
        )
        // …and the id it resolves is the film's, not "Prohibida Obsesión - Temporada 1" (2026).
        assertEquals(
            listOf("vod_id=${PpcineesFixtures.OBSESSION_ID}"),
            transport.infoBodies().map { it.substringBefore('&') },
        )
        assertEquals(listOf("tt37287335" to false), lookup.lookups)
    }

    @Test
    fun `the localized title wins when the portal has it`() = runTest {
        // Both titles exist, so the localized search answers and the original one is never asked
        // (a wrong pick is worse than one extra call, but an unnecessary one is still a call).
        val transport = FakeTransport(
            answers = mapOf("/api/public/init" to INIT_JSON),
            byBody = { body ->
                when {
                    body.startsWith("kw=Obsesi%C3%B3n") -> PpcineesFixtures.OBSESION_SEARCH_BODY
                    body.startsWith("vod_id=") -> PpcineesFixtures.INFO_NEW_BODY
                    else -> null
                }
            },
        )

        val streams = source(transport, FakeTitleLookup(MagisTitleInfo("Obsesión", "Obsession", 2023)))
            .resolve(type = "movie", videoId = "12345", season = null, episode = null)

        assertEquals(1, streams.size)
        assertEquals(listOf("kw=Obsesi%C3%B3n&pn=1"), transport.searchBodies())
        assertEquals(listOf("vod_id=817643841"), transport.infoBodies().map { it.substringBefore('&') })
    }

    // ---------------------------------------------------------------------------- serie (bug 2)

    @Test
    fun `Tulsa King season 4 episode 7 resolves to that season entry and that episode`() = runTest {
        val transport = seriesTransport()
        val lookup = FakeTitleLookup(MagisTitleInfo("Tulsa King", "Tulsa King", 2022))

        val streams = source(transport, lookup)
            .resolve(type = "tv", videoId = "1399", season = 4, episode = 7)

        assertEquals(1, streams.size)
        assertEquals(PpcineesFixtures.tulsaKingEpisodeUrl(7), streams.single().url)
        assertEquals("Mozi", streams.single().headers["User-Agent"])
        // A series is looked up as a series (TMDB `tv`, not `movie`).
        assertEquals(listOf("1399" to true), lookup.lookups)
        // The season is the one its own name announces (1252273993), not the first entry of the
        // answer ("Tulsa King - Temporada 1") and not the previous one.
        assertEquals(listOf("kw=Tulsa+King&pn=1"), transport.searchBodies())
        assertEquals(
            listOf("vod_id=${PpcineesFixtures.TULSA_KING_SEASON_ID}"),
            transport.infoBodies().map { it.substringBefore('&') },
        )
    }

    @Test
    fun `a series asked as series also resolves`() = runTest {
        val streams = source(seriesTransport(), FakeTitleLookup(MagisTitleInfo("Tulsa King", "Tulsa King", 2022)))
            .resolve(type = "series", videoId = "1399", season = 4, episode = 7)

        assertEquals(PpcineesFixtures.tulsaKingEpisodeUrl(7), streams.single().url)
    }

    @Test
    fun `an episode the season does not have resolves to nothing, never the first one`() = runTest {
        val transport = seriesTransport()

        val streams = source(transport, FakeTitleLookup(MagisTitleInfo("Tulsa King", "Tulsa King", 2022)))
            .resolve(type = "tv", videoId = "1399", season = 4, episode = 99)

        assertTrue(streams.isEmpty())
        // The season WAS found (one info_new call) and the answer simply has no episode 99: the
        // source must not fall back to episode 1.
        assertEquals(
            listOf("vod_id=${PpcineesFixtures.TULSA_KING_SEASON_ID}"),
            transport.infoBodies().map { it.substringBefore('&') },
        )
    }

    @Test
    fun `a season the portal does not list resolves to nothing`() = runTest {
        val transport = seriesTransport()

        val streams = source(transport, FakeTitleLookup(MagisTitleInfo("Tulsa King", "Tulsa King", 2022)))
            .resolve(type = "tv", videoId = "1399", season = 5, episode = 1)

        assertTrue(streams.isEmpty())
        assertTrue("nothing to resolve means no info_new call", transport.infoBodies().isEmpty())
    }

    @Test
    fun `a series without season and episode costs no call`() = runTest {
        val transport = FakeTransport()
        val lookup = FakeTitleLookup()

        val source = source(transport, lookup)

        assertTrue(source.resolve("tv", "1399", season = null, episode = null).isEmpty())
        assertTrue(source.resolve("tv", "1399", season = 4, episode = null).isEmpty())
        assertTrue(source.resolve("tv", "1399", season = null, episode = 7).isEmpty())
        assertTrue("a series with no episode to pick costs no portal call", transport.calls.isEmpty())
        assertTrue("…and no TMDB lookup either", lookup.lookups.isEmpty())
    }

    @Test
    fun `a season entry whose name announces no season is not guessed`() = runTest {
        // The portal sometimes lists a title with no " - Temporada N": with only ONE year per
        // series from TMDB, season 4 cannot be corroborated, so answering nothing is the honest
        // answer (guessing is how another season plays).
        val transport = seriesTransport(
            searchBody = """
                {"code":10000,"message":"exito","result":[
                  {"id":1252273993,"vod_name":"Tulsa King","vod_pic":"","type_pid":2}
                ]}
            """.trimIndent(),
        )

        val streams = source(transport, FakeTitleLookup(MagisTitleInfo("Tulsa King", "Tulsa King", 2022)))
            .resolve(type = "tv", videoId = "1399", season = 4, episode = 7)

        assertTrue(streams.isEmpty())
        assertTrue(transport.infoBodies().isEmpty())
    }

    private fun seriesTransport(
        searchBody: String = PpcineesFixtures.TULSA_KING_SEARCH_BODY,
        infoBody: String = PpcineesFixtures.TULSA_KING_S4_INFO_BODY,
    ) = FakeTransport(
        answers = mapOf("/api/public/init" to INIT_JSON),
        byBody = { body ->
            when {
                body.startsWith("kw=") -> searchBody
                body.startsWith("vod_id=") -> infoBody
                else -> null
            }
        },
    )

    // ------------------------------------------------------------------------ contrato de siempre

    @Test
    fun `an id that is not a catalogue id costs no call`() = runTest {
        val transport = FakeTransport()
        val lookup = FakeTitleLookup()
        val source = source(transport, lookup)

        assertTrue(source.resolve("movie", "live:magis:code1", season = null, episode = null).isEmpty())
        assertTrue(source.resolve("movie", "", season = null, episode = null).isEmpty())
        assertTrue(transport.calls.isEmpty())
        assertTrue(lookup.lookups.isEmpty())
    }

    @Test
    fun `a title the portal does not have resolves to nothing`() = runTest {
        val transport = FakeTransport(
            mapOf(
                "/api/public/init" to INIT_JSON,
                // The portal answers "el orfanato", never the requested title.
                "/api/search/result" to PpcineesFixtures.SEARCH_RESULT_BODY,
            ),
        )
        val source = source(transport, FakeTitleLookup(MagisTitleInfo("El orfanato", "The Orphanage", 2007)))

        assertTrue(source.resolve("movie", "6537", season = null, episode = null).isEmpty())
        assertTrue(
            "nothing to resolve means no info_new call",
            transport.infoBodies().isEmpty(),
        )
    }

    @Test
    fun `a dead portal is an empty list, never a throw`() = runTest {
        val source = PpcineesVodSource(
            lookup = FakeTitleLookup(),
            client = PpcineesVodClient(
                send = { _, _, _ -> throw IllegalStateException("sin red") },
                decrypt = DECODE,
                nowMs = { 1796240724291L },
                deviceId = { "5e4b9bf89adc7600" },
            ),
        )

        assertTrue(source.resolve("movie", "9358", season = null, episode = null).isEmpty())
        assertTrue(source.resolve("tv", "1399", season = 1, episode = 1).isEmpty())
    }

    @Test
    fun `without a client the source is absent, never a failed resolve`() = runTest {
        val source = PpcineesVodSource(lookup = FakeTitleLookup(), client = null)

        assertFalse(source.isConfigured)
        assertTrue(source.resolve("movie", "9358", season = null, episode = null).isEmpty())
    }

    private companion object {
        const val INIT_JSON =
            """{"code":10000,"message":"exito","result":{"user_info":{"token":"tok-1"},"sys_conf":{"api_url2":""}}}"""

        val DECODE: (String) -> String = { body -> if (body.startsWith("{")) body else PpcineesEnvelope.decrypt(body) }
    }
}
