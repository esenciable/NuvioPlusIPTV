package com.nuvio.tv.livetv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LowMemoryNoteTest {
    @Test
    fun levelsGetPlainNames() {
        assertEquals("RUNNING_MODERATE", LowMemoryNote.levelName(5))
        assertEquals("RUNNING_LOW", LowMemoryNote.levelName(10))
        assertEquals("RUNNING_CRITICAL", LowMemoryNote.levelName(15))
        assertTrue(LowMemoryNote.levelName(80).startsWith("COMPLETE"))
    }

    @Test
    fun goingToTheBackgroundIsNotNoted() {
        assertFalse(LowMemoryNote.worthNoting(20))
        assertTrue(LowMemoryNote.worthNoting(15))
    }

    @Test
    fun theSameLevelWithinFiveSecondsIsOneEvent() {
        assertTrue(LowMemoryNote.isRepeat(10, 10, nowMs = 12_000, lastAtMs = 8_000))
        assertFalse(LowMemoryNote.isRepeat(10, 10, nowMs = 14_000, lastAtMs = 8_000))
        assertFalse(LowMemoryNote.isRepeat(15, 10, nowMs = 9_000, lastAtMs = 8_000))
    }

    @Test
    fun theLineShowsLevelBufferAndMemory() {
        val line = LowMemoryNote.describe(15, 48, 22, 180, 256, "Sky Sports Main Event")
        assertEquals(
            "Low memory warning RUNNING_CRITICAL on Sky Sports Main Event: buffer cap 48 MB, 22s buffered, " +
                "app memory 180 of 256 MB",
            line
        )
    }

    @Test
    fun missingDetailsAreLeftOutNotInvented() {
        val line = LowMemoryNote.describe(10, 32, null, 90, 192, null)
        assertTrue(line.contains("buffered time unknown"))
        assertFalse(line.contains(" on "))
    }
}
