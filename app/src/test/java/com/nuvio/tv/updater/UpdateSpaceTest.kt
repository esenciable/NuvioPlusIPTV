package com.nuvio.tv.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSpaceTest {

    private val megabyte = 1_000L * 1_000L

    /**
     * An update needs the download, the copy the installer session stages and the installed copy,
     * which on the shipped splits is about three times the downloaded file.
     */
    @Test
    fun requiredToInstall_isThreeTimesTheDownloadedApk() {
        val apkBytes = 92_725_869L

        assertEquals(278_177_607L, UpdateSpace.requiredToInstall(apkBytes))
    }

    @Test
    fun requiredToDownload_isTheDownloadedFileItself() {
        assertEquals(92_725_869L, UpdateSpace.requiredToDownload(92_725_869L))
    }

    @Test
    fun hasRoom_requiresTheWholeAmountAndAcceptsTheExactFreeSpace() {
        val required = UpdateSpace.requiredToInstall(10L)

        assertFalse(UpdateSpace.hasRoom(freeBytes = required - 1, requiredBytes = required))
        assertTrue(UpdateSpace.hasRoom(freeBytes = required, requiredBytes = required))
        assertTrue(UpdateSpace.hasRoom(freeBytes = required + 1, requiredBytes = required))
    }

    @Test
    fun megabytes_roundsUpInTheDecimalUnitTheDeviceShows() {
        assertEquals(0L, UpdateSpace.megabytes(0L))
        assertEquals(1L, UpdateSpace.megabytes(1L))
        assertEquals(1L, UpdateSpace.megabytes(megabyte))
        assertEquals(2L, UpdateSpace.megabytes(megabyte + 1))
        assertEquals(93L, UpdateSpace.megabytes(92_725_869L))
    }
}
