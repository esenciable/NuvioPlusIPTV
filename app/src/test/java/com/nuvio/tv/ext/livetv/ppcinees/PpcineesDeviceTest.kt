package com.nuvio.tv.ext.livetv.ppcinees

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * `device_id` son dieciséis caracteres hex y tiene que ser el MISMO device entre arranques: el
 * portal acuña el usuario anónimo contra ese id, así que un id nuevo por arranque significa un
 * usuario nuevo, un token nuevo y un handshake nuevo (más lento) antes de cada play. Mismo
 * contrato que el `sn` de la sesión Magis: el valor se persiste por lambdas que la plataforma
 * instala; hasta que eso pasa — y en los tests — vive en memoria, que es olvidadiza pero nunca
 * equivocada.
 */
class PpcineesDeviceTest {

    @Before
    fun forgetTheProcessId() {
        // Its own process identity: each test proves what a FRESH process does, not what the
        // previous test left in the object's memory.
        PpcineesDevice.resetForTests()
        PpcineesDevice.installPersistence(load = { null }, save = { })
    }

    @Test
    fun `mints sixteen lowercase hex characters`() {
        assertEquals("9f9f9f9f9f9f9f9f", PpcineesDevice.newDeviceId { ByteArray(8) { 0x9f.toByte() } })
        assertEquals("0001020304050607", PpcineesDevice.newDeviceId { ByteArray(8) { i -> i.toByte() } })
    }

    @Test
    fun `a minted id is accepted by the validator and a wrong shape is not`() {
        assertTrue(PpcineesDevice.isDeviceId("5e4b9bf89adc7600"))
        assertFalse("15 chars is not a device id", PpcineesDevice.isDeviceId("5e4b9bf89adc760"))
        assertFalse("17 chars is not a device id", PpcineesDevice.isDeviceId("5e4b9bf89adc76000"))
        assertFalse("the app sends it lowercase", PpcineesDevice.isDeviceId("5E4B9BF89ADC7600"))
        assertFalse(PpcineesDevice.isDeviceId("zzzzzzzzzzzzzzzz"))
        assertFalse(PpcineesDevice.isDeviceId(null))
    }

    @Test
    fun `reuses the persisted id instead of minting a new one`() {
        var stored: String? = "5e4b9bf89adc7600"
        PpcineesDevice.installPersistence(load = { stored }, save = { stored = it })

        assertEquals("5e4b9bf89adc7600", PpcineesDevice.deviceId())
        assertEquals("5e4b9bf89adc7600", PpcineesDevice.deviceId())
        assertEquals("5e4b9bf89adc7600", stored)
    }

    @Test
    fun `mints once and persists when nothing is stored yet`() {
        var stored: String? = null
        PpcineesDevice.installPersistence(load = { stored }, save = { stored = it })

        val first = PpcineesDevice.deviceId()

        assertTrue(PpcineesDevice.isDeviceId(first))
        assertEquals("the minted id is what the next launch reads back", first, stored)
        assertEquals(first, PpcineesDevice.deviceId())
    }

    @Test
    fun `replaces a persisted value that is not a device id`() {
        // A truncated or corrupted preference must not travel to the portal: it answers
        // `system err-or` and the user sees an empty catalogue.
        var stored: String? = "no-es-un-device"
        PpcineesDevice.installPersistence(load = { stored }, save = { stored = it })

        val id = PpcineesDevice.deviceId()

        assertTrue(PpcineesDevice.isDeviceId(id))
        assertEquals(id, stored)
    }

    @Test
    fun `installing a store after an id was minted must not switch identity mid process`() {
        // The handshake (init) mints the token against the id in use; if the platform installs the
        // persistent store AFTER that first read, the id that already answered must survive and be
        // recorded — the token and the signature can never ride two identities.
        PpcineesDevice.installPersistence(load = { null }, save = { })
        val minted = PpcineesDevice.deviceId()

        val saved = mutableListOf<String>()
        PpcineesDevice.installPersistence(load = { "5e4b9bf89adc7600" }, save = { saved += it })

        assertEquals("the id in use must not change mid-process", minted, PpcineesDevice.deviceId())
        assertEquals("the store must record the identity that was already used", listOf(minted), saved)
    }

    @Test
    fun `the header sign over a minted id is well formed`() {
        PpcineesDevice.installPersistence(load = { null }, save = { })

        val sign = PpcineesProtocol.headerSign(PpcineesDevice.deviceId(), "1796240724291")

        assertEquals(32, sign.length)
        assertTrue(sign.all { it in "0123456789ABCDEF" })
    }
}
