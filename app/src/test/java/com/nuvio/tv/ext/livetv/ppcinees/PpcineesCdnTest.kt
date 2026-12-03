package com.nuvio.tv.ext.livetv.ppcinees

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La segunda compuerta (S3): toda request de media al CDN de PPCinees contesta 403 si no lleva
 * `?wsSecret=<md5>&wsTime=<hex(unix_seconds)>` y `User-Agent: Mozi`, y el master entrega sus
 * segmentos RELATIVOS y sin firma, así que la app tiene que firmar cada request cuando el player
 * la hace. Esta es la reescritura pura de URL que el `ResolvingDataSource` de Android llama por
 * cada `open`.
 *
 * Los vectores fijos son las dos requests capturadas de los bytes salientes del SDK
 * (`odd/scratch/ppcinees-frida/ALGORITHM.md` §3); la fórmula en sí la fija
 * [PpcineesProtocolTest], así que lo que se prueba acá es la cirugía de URL alrededor.
 */
class PpcineesCdnTest {

    @Test
    fun `signs a segment that already carries a query`() {
        // The real segment line from the master: `0000.ts?sz=1616612&m8=…` — its existing query has
        // to survive and the token has to be APPENDED with `&`, never `?`.
        assertEquals(
            "$SEGMENT?sz=1&m8=2&wsSecret=1b7e7b48ddcae2e80e0f45c7881e9b8f&wsTime=6b107cac",
            PpcineesCdn.signedUrl("$SEGMENT?sz=1&m8=2", CAPTURED_SECOND),
        )
    }

    @Test
    fun `signs a segment that carries no query`() {
        assertEquals(
            "$SEGMENT?wsSecret=1b7e7b48ddcae2e80e0f45c7881e9b8f&wsTime=6b107cac",
            PpcineesCdn.signedUrl(SEGMENT, CAPTURED_SECOND),
        )
    }

    @Test
    fun `signs the master playlist with the path the server sees`() {
        // "The playlist itself is signed the same way": the token is over the pathname only, so the
        // master gets the same treatment as a segment or a key.
        val master = "http://79d0c.j5t2n.com/vod/1/2024/03/06/67287d7daf3d/index5.m3u8"
        val path = "/vod/1/2024/03/06/67287d7daf3d/index5.m3u8"

        assertEquals(
            "$master?${PpcineesProtocol.cdnToken(path, CAPTURED_SECOND)}",
            PpcineesCdn.signedUrl(master, CAPTURED_SECOND),
        )
    }

    @Test
    fun `a url on another host is left exactly as it was`() {
        // Foreign hosts must not gain params: an addon URL with a signed querystring of its own
        // would be rejected the moment a stray `wsTime` showed up in it.
        assertEquals(FOREIGN, PpcineesCdn.signedUrl(FOREIGN, CAPTURED_SECOND))
        // The portal's API host is NOT the CDN: only media on the CDN hosts is gated.
        assertEquals(
            "https://movievn.z3azky.com/api/search/result",
            PpcineesCdn.signedUrl("https://movievn.z3azky.com/api/search/result", CAPTURED_SECOND),
        )
    }

    @Test
    fun `anything that is not http is left exactly as it was`() {
        listOf("file:///sdcard/pelicula.mkv", "data:text/plain,hola", "no-es-una-url", "").forEach { url ->
            assertEquals(url, PpcineesCdn.signedUrl(url, CAPTURED_SECOND))
            assertFalse("$url is not a CDN url", PpcineesCdn.isCdnUrl(url))
        }
    }

    @Test
    fun `the same second signs to the same bytes`() {
        // ExoPlayer opens the same spec more than once (seek, retry, buffered re-open); a rewrite
        // that stacked a second pair of params would grow the URL on every attempt.
        val once = PpcineesCdn.signedUrl("$SEGMENT?sz=1", CAPTURED_SECOND)

        assertEquals(once, PpcineesCdn.signedUrl(once, CAPTURED_SECOND))
    }

    @Test
    fun `a stale token is replaced, never stacked`() {
        // A second pass one second later has to answer a token the CDN accepts — the fresh one.
        val stale = PpcineesCdn.signedUrl(SEGMENT, CAPTURED_SECOND - 1)
        val fresh = PpcineesCdn.signedUrl(stale, CAPTURED_SECOND)

        assertEquals(
            "$SEGMENT?wsSecret=1b7e7b48ddcae2e80e0f45c7881e9b8f&wsTime=6b107cac",
            fresh,
        )
        assertEquals("exactly one token pair", 1, Regex("wsSecret=").findAll(fresh).count())
        assertEquals("exactly one token pair", 1, Regex("wsTime=").findAll(fresh).count())
    }

    @Test
    fun `recognises the cdn hosts the portal answers with`() {
        assertTrue(PpcineesCdn.isCdnUrl(SEGMENT))
        assertTrue(PpcineesCdn.isCdnUrl("https://79d0c.j5t2n.com/img/vod_pic/20231102/c17177919bf4.jpg"))
        assertTrue(PpcineesCdn.isCdnUrl("http://k7x2a.j5t2n.com/vod/9/2025/01/01/aa/index5.m3u8"))
        assertFalse(PpcineesCdn.isCdnUrl(FOREIGN))
        // A lookalike suffix is a different host, not a subdomain of the CDN.
        assertFalse(PpcineesCdn.isCdnUrl("http://79d0c.j5t2n.com.evil.example/vod/a/0000.ts"))
    }

    private companion object {
        /** `wsTime` of the captured segment request: unix seconds 0x6b107cac. */
        const val CAPTURED_SECOND = 0x6b107cacL

        const val SEGMENT = "http://79d0c.j5t2n.com/vod/1/2026/09/21/e3fcc321252d/0010.ts"

        const val FOREIGN = "https://cdn.example.com/vod/1/a/0000.ts?sz=1&m8=2"
    }
}
