package com.nuvio.tv.ext.livetv.ppcinees

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two signs and the CDN token are the whole protocol: every value below was observed on the
 * wire (the header sign in the app's own request, the vod sign from the native proxy's oracle
 * pairs, the CDN token from the SDK's outbound bytes) — see
 * `odd/scratch/ppcinees-frida/ALGORITHM.md` y `NOTES.md`. Un cambio acá significa "el portal
 * contesta `system err-or`" o "el CDN contesta 403", nunca un bug visible en pantalla, así que
 * estos vectores son el test de aceptación.
 *
 * Los mismos vectores viajan desde `apps/nuvio-mobile` (implementación KMP ya verde): el port a la
 * app de TV tiene que producir byte a byte lo mismo.
 */
class PpcineesProtocolTest {

    @Test
    fun `header sign reproduces the value the app sent`() {
        // Captured from a real app run: cur_time 1796240724291, device 5e4b9bf89adc7600.
        assertEquals(
            "8B1210409581AB1CD10ECB0232F5398B",
            PpcineesProtocol.headerSign(DEVICE_ID, "1796240724291"),
        )
    }

    @Test
    fun `vod sign reproduces the first oracle pair`() {
        assertEquals(
            "50D9679D8B2A36ADCB4CD4F3B8775C77",
            PpcineesProtocol.vodSign(DEVICE_ID, VOD_ID, "1796239933398"),
        )
    }

    @Test
    fun `vod sign reproduces the second oracle pair one millisecond later`() {
        // One digit of the timestamp changes the digest: the sign is not cached per title.
        assertEquals(
            "DB2F06453EF571CFCB7A5F8D7D62FC59",
            PpcineesProtocol.vodSign(DEVICE_ID, VOD_ID, "1796239933399"),
        )
    }

    @Test
    fun `vod sign keeps the timestamp as text`() {
        // The native code consumes cur_time as a string: a leading zero is part of the input.
        assertEquals(
            "D061ADD2930988835E3521FAE965F80D",
            PpcineesProtocol.vodSign(DEVICE_ID, VOD_ID, "01796239933398"),
        )
    }

    @Test
    fun `cdn token reproduces the captured segment request`() {
        // Full line from the SDK trace: GET /vod/…/0010.ts?wsSecret=…&wsTime=6b107cac
        assertEquals(
            "wsSecret=1b7e7b48ddcae2e80e0f45c7881e9b8f&wsTime=6b107cac",
            PpcineesProtocol.cdnToken("/vod/1/2026/09/21/e3fcc321252d/0010.ts", 0x6b107cacL),
        )
    }

    @Test
    fun `cdn token reproduces a second captured segment request`() {
        // A different path AND a different second: wsTime is the hex of unix seconds, lowercase.
        assertEquals(
            "wsSecret=da0110d2da24328893fa0724ccf0135a&wsTime=6b107cc6",
            PpcineesProtocol.cdnToken("/vod/1/2026/09/21/e3fcc321252d/0025.ts", 0x6b107cc6L),
        )
    }

    @Test
    fun `every request carries the header set the portal validates`() {
        // S2, verbatim: the calls succeed with exactly this set and the sign inside it.
        val headers = PpcineesProtocol.headers(deviceId = DEVICE_ID, curTime = "1796240724291", token = "tok")

        assertEquals("movievn", headers["app_id"])
        assertEquals("com.movievn.cinevi", headers["package_name"])
        assertEquals("40000", headers["version"])
        assertEquals("2", headers["sys_platform"])
        assertEquals(DEVICE_ID, headers["device_id"])
        // androidid is the same value as device_id (the protocol ties them).
        assertEquals(DEVICE_ID, headers["androidid"])
        assertEquals("movievn_sh_1000", headers["channel_code"])
        assertEquals("1796240724291", headers["cur_time"])
        assertEquals("tok", headers["token"])
        assertEquals("0", headers["is_vvv"])
        assertEquals("es", headers["is_language"])
        assertEquals("0", headers["is_display"])
        assertEquals("es", headers["app_language"])
        assertEquals("0", headers["en_al"])
        assertEquals("application/x-www-form-urlencoded", headers["Content-Type"])
        assertEquals(PpcineesProtocol.headerSign(DEVICE_ID, "1796240724291"), headers["sign"])
    }

    @Test
    fun `the fixed headers do not carry a token before init`() {
        val headers = PpcineesProtocol.headers(DEVICE_ID, "1796240724291")
        assertEquals("token starts empty until init answers one", "", headers["token"])
        // app_id, package_name, version, sys_platform, mob_mfr, mobmodel, sysrelease, device_id,
        // channel_code, androidid, cur_time, token, sign, is_vvv, is_language, is_display,
        // app_language, en_al, Content-Type.
        assertEquals("the S2 set, nothing extra", 19, headers.size)
    }

    @Test
    fun `mob and release headers are present but are device facts`() {
        val headers = PpcineesProtocol.headers(DEVICE_ID, "1796240724291")
        listOf("mob_mfr", "mobmodel", "sysrelease").forEach { key ->
            assertTrue("header $key must not be blank", headers[key]?.isNotBlank() == true)
        }
    }

    private companion object {
        const val DEVICE_ID = "5e4b9bf89adc7600"
        const val VOD_ID = "843444357"
    }
}
