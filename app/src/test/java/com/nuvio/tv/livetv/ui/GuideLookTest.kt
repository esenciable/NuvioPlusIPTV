package com.nuvio.tv.livetv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class GuideLookTest {
    @Test
    fun qualityWordAtTheEndBecomesAPill() {
        assertEquals("UK| SKY SPORTS+" to "FHD", splitQualityTag("UK| SKY SPORTS+ FHD"))
        assertEquals("Sky Sports Main Event" to "4K", splitQualityTag("Sky Sports Main Event 4K"))
        assertEquals("BBC One" to "HD", splitQualityTag("BBC One hd"))
    }

    @Test
    fun namesWithoutAQualityWordAreLeftAlone() {
        assertEquals("Sky Sports News" to null, splitQualityTag("Sky Sports News"))
        // The word has to be a word of its own at the end.
        assertEquals("Dubai TV" to null, splitQualityTag("Dubai TV"))
        assertEquals("FHD" to null, splitQualityTag("FHD"))
        assertEquals("SD Sports" to null, splitQualityTag("SD Sports"))
    }
}
