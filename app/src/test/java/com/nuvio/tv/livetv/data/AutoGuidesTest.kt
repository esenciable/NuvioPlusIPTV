package com.nuvio.tv.livetv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoGuidesTest {

    @Test
    fun theUkIsAlwaysIncluded() {
        assertEquals(listOf("uk"), AutoGuides.countries(emptyMap()))
    }

    @Test
    fun strayAndUnknownCountriesAreLeftOut() {
        assertEquals(listOf("uk", "de", "it"), AutoGuides.countries(mapOf("it" to 40, "de" to 12, "fr" to 2, "xx" to 90, "uk" to 300)))
    }

    @Test
    fun onlyTheBiggestFewAreFetched() {
        val many = listOf("de", "it", "fr", "es", "nl", "be", "pt", "pl", "se", "no", "dk", "fi", "au").mapIndexed { i, c -> c to 100 - i }.toMap()
        assertEquals(12, AutoGuides.countries(many).size)
    }

    @Test
    fun linksPointAtTheCountryFile() {
        assertEquals("https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz", AutoGuides.url("us"))
        assertEquals("us", ChannelNameCleaner.countryOfGuide(AutoGuides.url("us")!!))
    }
}
