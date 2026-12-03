package com.nuvio.tv.ext.livetv.ppcinees

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DramaGo como UNA entrada de la lista de fuentes nativas de VOD (`NativeVodSource`), con el
 * mismo contrato que `MagisVodSource`: un fallo contesta lista vacía y nunca una excepción, así que
 * una fuente muerta no puede romper la pantalla de streams.
 *
 * Sólo PELÍCULAS: el portal contesta un `vod_collection` por título y las series llevan ahí sus
 * episodios (una forma capturada para una película, no para un episodio). Pedir una serie con un
 * número de episodio podría terminar reproduciendo el episodio 1 — y nada le gana a eso, así que
 * se contesta vacío.
 */
class PpcineesVodSourceTest {

    private class FakeTitleLookup(
        private val info: com.nuvio.tv.ext.livetv.magis.MagisTitleInfo? = com.nuvio.tv.ext.livetv.magis.MagisTitleInfo(
            title = "Camino hacia el terror",
            originalTitle = "Wrong Turn",
            year = 2003,
        ),
    ) : com.nuvio.tv.ext.livetv.magis.MagisTitleLookup {
        val lookups = mutableListOf<String>()

        override suspend fun lookup(id: String, isSeries: Boolean): com.nuvio.tv.ext.livetv.magis.MagisTitleInfo? {
            lookups += id
            return info
        }
    }

    private class FakeTransport(
        private val answers: Map<String, String> = mapOf(
            "/api/public/init" to INIT_JSON,
            "/api/search/result" to PpcineesFixtures.SEARCH_RESULT_BODY,
            "/api/vod/info_new" to PpcineesFixtures.INFO_NEW_BODY,
        ),
    ) {
        data class Call(val url: String, val body: String)

        val calls = mutableListOf<Call>()

        suspend fun send(url: String, headers: Map<String, String>, body: String): String {
            calls += Call(url, body)
            return answers.entries.firstOrNull { url.endsWith(it.key) }?.value ?: error("sin respuesta para $url")
        }
    }

    private fun client(transport: FakeTransport) = PpcineesVodClient(
        send = transport::send,
        decrypt = DECODE,
        nowMs = { 1796240724291L },
        deviceId = { "5e4b9bf89adc7600" },
    )

    @Test
    fun `the group is called DramaGo and it is configured without credentials`() {
        val source = PpcineesVodSource(
            lookup = FakeTitleLookup(),
            client = client(FakeTransport()),
        )

        assertEquals("DramaGo", source.name)
        assertTrue(source.isConfigured)
    }

    @Test
    fun `a movie resolves into one stream the CDN will accept`() = runTest {
        val transport = FakeTransport()
        val source = PpcineesVodSource(lookup = FakeTitleLookup(), client = client(transport))

        val streams = source.resolve(type = "movie", videoId = "9358", season = null, episode = null)

        assertEquals(1, streams.size)
        assertEquals(PpcineesFixtures.INFO_NEW_URL, streams.single().url)
        // The CDN rejects anything but this agent, and the source carries it so the playlist's own
        // first request travels with it (the per-segment signature is the player's rewriter).
        assertEquals("Mozi", streams.single().headers["User-Agent"])
        // The localized title is searched first and it matches, so the original is not asked for
        // (ONE search for a title the portal has).
        assertEquals(
            listOf("kw=Camino+hacia+el+terror&pn=1"),
            transport.calls.filter { it.url.endsWith("/api/search/result") }.map { it.body },
        )
    }

    @Test
    fun `a series is not a DramaGo title and resolves to nothing`() = runTest {
        val transport = FakeTransport()
        val source = PpcineesVodSource(lookup = FakeTitleLookup(), client = client(transport))

        assertTrue(source.resolve("tv", "1399", season = 1, episode = 1).isEmpty())
        assertTrue(source.resolve("series", "1399", season = 1, episode = 1).isEmpty())
        assertTrue("a series costs no portal call", transport.calls.isEmpty())
    }

    @Test
    fun `an id that is not a catalogue id costs no call`() = runTest {
        val transport = FakeTransport()
        val lookup = FakeTitleLookup()
        val source = PpcineesVodSource(lookup = lookup, client = client(transport))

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
        val source = PpcineesVodSource(
            lookup = FakeTitleLookup(
                com.nuvio.tv.ext.livetv.magis.MagisTitleInfo("El orfanato", "The Orphanage", 2007),
            ),
            client = client(transport),
        )

        assertTrue(source.resolve("movie", "6537", season = null, episode = null).isEmpty())
        assertTrue(
            "nothing to resolve means no info_new call",
            transport.calls.none { it.url.endsWith("/api/vod/info_new") },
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
