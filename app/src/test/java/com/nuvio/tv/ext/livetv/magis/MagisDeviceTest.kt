package com.nuvio.tv.ext.livetv.magis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.nuvio.tv.ext.livetv.platform.AndroidMagisCryptoPort

/** The device fingerprint is pure: no Android APIs, so it can be tested on the JVM. */
class MagisDeviceTest {
    private val device = MagisDevice(AndroidMagisCryptoPort)


    @Test
    fun `the fingerprint carries the emulator's fixed identity fields`() {
        val fp = device.hardwareFingerprint()
        assertEquals("ranchu", fp["hardware"])
        assertEquals("goldfish_arm64", fp["board"])
        assertEquals("google", fp["brand"])
        assertEquals("Google", fp["manufacturer"])
        assertEquals("arm64-v8a", fp["cpuAbi"])
        assertEquals("emu64a", fp["device"])
    }

    @Test
    fun `two invocations of one device return the SAME fingerprint`() {
        // The web creates the fingerprint ONCE per session and spreads that same dict into
        // `v3/snToken` and `v8/active`; a fingerprint that drifts between the mint and the
        // activation describes two devices and the portal rejects the handshake.
        assertEquals(device.hardwareFingerprint(), device.hardwareFingerprint())
    }

    @Test
    fun `two devices do not share a fingerprint`() {
        val a = device.hardwareFingerprint()
        val b = MagisDevice(AndroidMagisCryptoPort).hardwareFingerprint()
        // One device per install: the portal hands out one device per fingerprint.
        assertNotEquals(a["androidId"], b["androidId"])
        assertNotEquals(a["serialNumber"], b["serialNumber"])
        assertNotEquals(a["wifiMac"], b["wifiMac"])
        assertNotEquals(a["etheMac"], b["etheMac"])
        assertNotEquals(a["gatewayMac"], b["gatewayMac"])
    }

    @Test
    fun `the fingerprint carries exactly the fields the web client sends`() {
        // Verbatim key list of `createDeviceFingerprint()` in
        // apps/nuvio-tv-web/js/core/magis/magisSession.js.
        assertEquals(WEB_FINGERPRINT_FIELDS, device.hardwareFingerprint().keys.sorted())
    }

    @Test
    fun `random fields are well-formed and as long as the web's`() {
        val fp = device.hardwareFingerprint()
        // The web: androidId = randomHex(8), cpuId = randomHex(16), serialNumber = randomHex(16).
        mapOf("androidId" to 8, "cpuId" to 16, "serialNumber" to 16).forEach { (key, length) ->
            val value = fp[key] as String
            assertEquals("field $key length", length, value.length)
            assertTrue("field $key is hex", value.all { it in "0123456789abcdef" })
        }
        listOf("wifiMac", "etheMac", "gatewayMac").forEach { key ->
            val value = fp[key] as String
            val parts = value.split(":")
            assertEquals("field $key has 6 octets", 6, parts.size)
            parts.forEach { octet ->
                assertEquals("octet length in $key", 2, octet.length)
                assertTrue("octet is hex in $key", octet.all { it in "0123456789abcdef" })
            }
        }
    }

    @Test
    fun `the fixed MAC is the one the original app sends`() {
        assertEquals("02:00:00:00:00:00", MagisDevice.FIXED_MAC)
    }

    @Test
    fun `the sn seed is md5 of snToken plus the salt, lowercase`() {
        // Vector computed externally: md5("someTestToken" + SNTOKEN_SALT).
        assertEquals(
            "f0eaea3b1d90bb24d28e492feab5c93a",
            device.snFromSnToken("someTestToken"),
        )
        // The portal's own sn always wins over the derived one.
        assertEquals(
            "fromportal",
            device.snFromSnToken("someTestToken", portalSn = "  fromportal\n"),
        )
    }

    @Test
    fun `the sn depends on the snToken only, never on the fingerprint`() {
        // The derivation is md5(snToken + salt): every other field of the handshake is carried
        // along but cannot move the `sn`, which is what makes it stable per device.
        val snToken = "someTestToken"
        val derived = device.snFromSnToken(snToken)
        val other = MagisDevice(AndroidMagisCryptoPort)
        assertNotEquals(device.hardwareFingerprint()["serialNumber"], other.hardwareFingerprint()["serialNumber"])
        assertEquals(derived, other.snFromSnToken(snToken))
        assertNotEquals(derived, device.snFromSnToken("otherTestToken"))
    }

    internal companion object {
        /** Verbatim from the web client's `createDeviceFingerprint()`. */
        val WEB_FINGERPRINT_FIELDS = listOf(
            "androidId", "board", "brand", "cpuAbi", "cpuId", "device", "diskInfo",
            "display", "etheMac", "fingerprint", "gatewayMac", "hardware", "host",
            "manufacturer", "ramSize", "romSize", "serialNumber", "tags", "verId",
            "wifiMac",
        ).sorted()
    }
}
