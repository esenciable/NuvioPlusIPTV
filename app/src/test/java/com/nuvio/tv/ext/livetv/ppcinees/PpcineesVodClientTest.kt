package com.nuvio.tv.ext.livetv.ppcinees

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * El lado wire (S2/S5), manejado por los cuerpos capturados a través de un transporte inyectado:
 * sin socket, sin token, sin portal vivo.
 *
 * Lo que estos tests fijan es la FORMA de las tres llamadas — `init` antes de la primera llamada,
 * `kw`+`pn` sólo en la búsqueda (un `type_pid` ahí vacía la respuesta), el cuerpo de
 * `vod/info_new` cuya `sign` un device real tiene que pasar, y el traspaso de
 * `sys_conf.api_url2` que mueve toda llamada posterior al host que publica el init.
 */
class PpcineesVodClientTest {

    @Test
    fun `search sends only kw and pn and picks the item by year`() = runTest {
        val transport = FakeTransport(
            mapOf(
                "/api/public/init" to INIT_JSON,
                "/api/search/result" to PpcineesFixtures.SEARCH_RESULT_BODY,
            ),
        )

        val item = client(transport).search("Camino hacia el terror", 2003)

        assertEquals(PpcineesFixtures.SEARCH_RESULT_ID, item?.id)
        val search = transport.calls.single { it.url.endsWith("/api/search/result") }
        assertEquals("${PpcineesProtocol.BASE_URL}/api/search/result", search.url)
        // S2: `type_pid` breaks the search (it answers zero items), so it must NEVER be sent.
        assertEquals("kw=Camino+hacia+el+terror&pn=1", search.body)
        assertEquals(DEVICE_ID, search.headers["device_id"])
        assertEquals(NOW_MS.toString(), search.headers["cur_time"])
        assertEquals(PpcineesProtocol.headerSign(DEVICE_ID, NOW_MS.toString()), search.headers["sign"])
        assertEquals("the token init answered travels on every call", TOKEN, search.headers["token"])
        assertEquals(
            "the portal reads a form, not JSON",
            PpcineesProtocol.FORM_CONTENT_TYPE,
            search.headers["Content-Type"],
        )
    }

    @Test
    fun `resolve signs info_new the way the device does`() = runTest {
        val transport = FakeTransport(
            mapOf(
                "/api/public/init" to INIT_JSON,
                "/api/vod/info_new" to PpcineesFixtures.INFO_NEW_BODY,
            ),
        )

        val info = client(transport).resolve(PpcineesFixtures.SEARCH_RESULT_ID)

        assertEquals(PpcineesFixtures.INFO_NEW_URL, info?.sources?.single()?.url)
        val call = transport.calls.single { it.url.endsWith("/api/vod/info_new") }
        assertEquals("${PpcineesProtocol.BASE_URL}/api/vod/info_new", call.url)
        assertEquals(
            "vod_id=${PpcineesFixtures.SEARCH_RESULT_ID}" +
                "&cur_time=$NOW_MS" +
                "&audio_type=0" +
                "&sign=${PpcineesProtocol.vodSign(DEVICE_ID, PpcineesFixtures.SEARCH_RESULT_ID, NOW_MS.toString())}",
            call.body,
        )
        // The sign is over the SAME cur_time the body carries, or the portal answers `system err-or`.
        assertEquals(NOW_MS.toString(), call.headers["cur_time"])
    }

    @Test
    fun `init publishes the base url every later call uses`() = runTest {
        val transport = FakeTransport(
            mapOf(
                "/api/public/init" to INIT_JSON_WITH_CDN_BASE,
                "/api/search/result" to PpcineesFixtures.SEARCH_RESULT_BODY,
            ),
        )

        client(transport).search("Camino hacia el terror", 2003)

        assertEquals(
            "the handshake is what asks where to call next, so it goes to the baked base",
            "${PpcineesProtocol.BASE_URL}/api/public/init",
            transport.calls.first().url,
        )
        assertEquals(
            "sys_conf.api_url2 replaces the baked base",
            "https://surfclick.vd7au6.com/api/search/result",
            transport.calls.last().url,
        )
    }

    @Test
    fun `searchAll answers every candidate so the caller can pick a season`() = runTest {
        // A series is one entry per season, so the caller needs the whole answer, not one pick.
        val transport = FakeTransport(
            mapOf(
                "/api/public/init" to INIT_JSON,
                "/api/search/result" to PpcineesFixtures.TULSA_KING_SEARCH_BODY,
            ),
        )

        val items = client(transport).searchAll("Tulsa King")

        assertEquals(
            listOf("900000001", "900000002", PpcineesFixtures.TULSA_KING_SEASON_ID),
            items.map { it.id },
        )
        assertEquals("kw=Tulsa+King&pn=1", transport.calls.single { it.url.endsWith("/api/search/result") }.body)
    }

    @Test
    fun `search answers null when every candidate is a near-match`() = runTest {
        // `kw=Obsesión` for the 2026 film: the portal only answers other titles (including one of
        // the SAME year), and picking any of them is the bug.
        val transport = FakeTransport(
            mapOf(
                "/api/public/init" to INIT_JSON,
                "/api/search/result" to PpcineesFixtures.OBSESION_SEARCH_BODY,
            ),
        )

        assertNull(client(transport).search("Obsesión", 2026))
    }

    @Test
    fun `a search with no reasonable match resolves to nothing`() = runTest {
        val transport = FakeTransport(
            mapOf(
                "/api/public/init" to INIT_JSON,
                "/api/search/result" to PpcineesFixtures.SEARCH_RESULT_BODY,
            ),
        )

        assertNull(client(transport).search("Interestelar", 2014))
    }

    @Test
    fun `a failing transport is a missing answer, never a crash`() = runTest {
        var attempts = 0
        val client = PpcineesVodClient(
            send = { _, _, _ ->
                attempts++
                throw IllegalStateException("sin red")
            },
            decrypt = DECODE,
            nowMs = { NOW_MS },
            deviceId = { DEVICE_ID },
        )

        assertNull(client.search("Camino hacia el terror", 2003))
        assertNull(client.resolve(PpcineesFixtures.SEARCH_RESULT_ID))
        // The init is attempted once per client, not once per call: a dead portal is not hammered.
        assertEquals(1, attempts)
    }

    @Test
    fun `a search the published base cannot answer retries once on the baked base`() = runTest {
        // El portal publica api_url2, pero ese host puede contestar `error1` en search
        // (surfclick.vd7au6.com, dic 2026) mientras el base horneado sirve todo el flujo.
        val searchOn = mutableMapOf<String, Int>()
        val client = PpcineesVodClient(
            send = { url, _, _ ->
                val host = url.substringAfter("https://").substringBefore('/')
                if (url.endsWith("/api/search/result")) searchOn[host] = (searchOn[host] ?: 0) + 1
                when {
                    url.endsWith("/api/public/init") -> INIT_JSON_WITH_CDN_BASE
                    host == "surfclick.vd7au6.com" -> "error1"
                    else -> PpcineesFixtures.SEARCH_RESULT_BODY
                }
            },
            decrypt = DECODE,
            nowMs = { NOW_MS },
            deviceId = { DEVICE_ID },
        )

        val item = client.search("Camino hacia el terror", 2003)

        assertEquals(PpcineesFixtures.SEARCH_RESULT_ID, item?.id)
        assertEquals(
            "one retry on the baked base, not a loop",
            1,
            searchOn[PpcineesProtocol.BASE_URL.substringAfter("https://").substringBefore('/')],
        )
    }

    private fun client(transport: FakeTransport) = PpcineesVodClient(
        send = transport::send,
        decrypt = DECODE,
        nowMs = { NOW_MS },
        deviceId = { DEVICE_ID },
    )

    /**
     * The transport seam: a `Map` of path suffix → body, plus the exact requests made. It answers
     * the captured bodies verbatim and the init with a plaintext answer, which [DECODE] passes
     * through (the init body cannot be re-encrypted here: this client only decrypts).
     */
    private class FakeTransport(private val answers: Map<String, String>) {
        data class Call(val url: String, val headers: Map<String, String>, val body: String)

        val calls = mutableListOf<Call>()

        suspend fun send(url: String, headers: Map<String, String>, body: String): String {
            calls += Call(url, headers, body)
            val match = answers.entries.firstOrNull { url.endsWith(it.key) } ?: error("sin respuesta para $url")
            return match.value
        }
    }

    private companion object {
        const val DEVICE_ID = "5e4b9bf89adc7600"
        const val NOW_MS = 1796240724291L
        const val TOKEN = "tok-1"

        const val INIT_JSON =
            """{"code":10000,"message":"exito","result":{"user_info":{"token":"tok-1"},"sys_conf":{"api_url2":""}}}"""

        const val INIT_JSON_WITH_CDN_BASE =
            """{"code":10000,"message":"exito","result":{"user_info":{"token":"tok-1"},"sys_conf":{"api_url2":"https://surfclick.vd7au6.com"}}}"""

        /** Plain text passes through; everything else is the real envelope (the captured bodies). */
        val DECODE: (String) -> String = { body -> if (body.startsWith("{")) body else PpcineesEnvelope.decrypt(body) }
    }
}
