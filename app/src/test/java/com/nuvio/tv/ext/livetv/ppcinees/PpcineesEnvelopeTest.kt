package com.nuvio.tv.ext.livetv.ppcinees

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El sobre de las respuestas, probado contra cuerpos que produjo el SERVIDOR: base64 de
 * AES-128-CBC/PKCS5(`0123456789123456`, `2015030120123456`) sobre el JSON.
 *
 * Un round trip hecho por el cliente sólo probaría que el cliente está de acuerdo consigo mismo,
 * que es exactamente el bug que este test existe para atrapar (un IV o un padding equivocados
 * también hacen round trip).
 */
class PpcineesEnvelopeTest {

    @Test
    fun `decrypts the captured info_new body into its json`() {
        val json = PpcineesEnvelope.decrypt(PpcineesFixtures.INFO_NEW_BODY)

        assertTrue("the plaintext is the JSON object itself", json.trimStart().startsWith("{"))
        assertTrue("the server's code survives decryption", json.contains("\"code\": 10000"))
        assertTrue("the catalogue data survives decryption", json.contains("Camino hacia el terror"))
    }

    @Test
    fun `the decrypted info_new exposes the vod_url and the p2p flag`() {
        val json = PpcineesEnvelope.decrypt(PpcineesFixtures.INFO_NEW_BODY)
        val info = PpcineesParser.parseInfo(json)

        assertEquals("Camino hacia el terror", info?.name)
        assertEquals(listOf(PpcineesFixtures.INFO_NEW_URL), info?.sources?.map { it.url })
        assertEquals(listOf(true), info?.sources?.map { it.isP2p })
    }

    @Test
    fun `decrypts the captured search body`() {
        val json = PpcineesEnvelope.decrypt(PpcineesFixtures.SEARCH_RESULT_BODY)

        assertTrue("the server's code survives decryption", json.contains("\"code\": 10000"))
        assertEquals(3, PpcineesParser.parseSearch(json).size)
    }

    @Test
    fun `tolerates the whitespace and padding the wire sometimes carries`() {
        // The server bodies arrive on one line, but a body read as a chunked response can carry
        // line breaks; base64 padding is sometimes stripped. Both must still decrypt.
        val body = PpcineesFixtures.INFO_NEW_BODY
        val withBreaks = body.chunked(60).joinToString("\n")
        assertEquals(PpcineesEnvelope.decrypt(body), PpcineesEnvelope.decrypt(withBreaks))
        assertEquals(PpcineesEnvelope.decrypt(body), PpcineesEnvelope.decrypt(body.trimEnd('=')))
    }

    @Test
    fun `rejects a body that is not a whole number of AES blocks`() {
        // 3 bytes of ciphertext can never be AES-128: failing loudly beats returning garbage
        // that a parser would then read as an empty catalogue.
        assertThrows(IllegalArgumentException::class.java) { PpcineesEnvelope.decrypt("QUJD") }
    }

    @Test
    fun `rejects an empty body`() {
        assertThrows(IllegalArgumentException::class.java) { PpcineesEnvelope.decrypt("") }
    }
}
