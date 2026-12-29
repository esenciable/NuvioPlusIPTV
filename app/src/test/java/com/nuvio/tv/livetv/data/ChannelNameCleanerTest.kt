package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.data.ChannelNameCleaner.clean
import com.nuvio.tv.livetv.data.ChannelNameCleaner.cleanId
import com.nuvio.tv.livetv.data.ChannelNameCleaner.same
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelNameCleanerTest {

    @Test
    fun providerDecorationsAreRemoved() {
        listOf("UK| TNT SPORTS 1 ᴴᴰ ★", "|UK| TNT Sports 1 FHD", "[UK] TNT Sports 1 (Backup)", "VIP | UK - TNT SPORTS 1 4K", "UK TNT Sports 1 50fps")
            .forEach { assertEquals(it, "tntsports1", clean(it).key); assertEquals(it, "uk", clean(it).country) }
    }

    @Test
    fun ordinaryNamesKeepTheirFirstWord() {
        assertEquals("tntsports1", clean("TNT Sports 1").key)
        assertNull(clean("TNT Sports 1").country)
        assertNull(clean("It Crowd").country)
    }

    @Test
    fun countriesMustAgree() {
        assertTrue(same(clean("DE - SKY SPORT 1 FHD"), cleanId("Sky.Sport.1.de")))
        assertFalse(same(clean("DE - SKY SPORT 1"), cleanId("Sky.Sports.1.uk")))
        assertFalse(same(clean("Sky Sport 1"), cleanId("Sky.Sport.1.de")))
        assertFalse(same(clean("Sky Sport 1"), cleanId("Sky.Sports.1.uk")))
    }

    @Test
    fun sportAndSportsMatchWithinOneCountry() {
        assertTrue(same(clean("UK: TNT Sport 1"), cleanId("TNT.Sports.1.uk")))
    }

    @Test
    fun differentChannelNumbersStayApart() {
        assertFalse(same(clean("UK: TNT Sports 1"), cleanId("TNT.Sports.2.uk")))
    }

    @Test
    fun countriesWrittenInFullAreRead() {
        assertEquals("fr", clean("FRANCE | beIN Sports 1").country)
        assertEquals("nl", clean("NETHERLANDS: Ziggo Sport 1").country)
        assertEquals("us", clean("United States - ESPN").country)
        assertNull(clean("France 24").country)
        assertEquals("france24", clean("France 24").key)
    }

    @Test
    fun aServerNameInFrontOfAGroupIsSkipped() {
        assertEquals("nl", clean("[line.example.net] NL \u2503 SPORT").country)
        assertEquals("uk", clean("[UK] TNT Sports 1").country)
    }

    @Test
    fun aTrailingChannelIsOptionalOnlyForLongerNames() {
        assertTrue(same(clean("DE \u2503 AUTO MOTOR SPORT CHANNEL HD"), cleanId("Auto.Motor.Sport.de")))
        assertEquals("disneychannel", clean("Disney Channel").key)
    }

    @Test
    fun guideFileNamesGiveACountry() {
        assertEquals("de", ChannelNameCleaner.countryOfGuide("https://example.invalid/epg_ripper_DE1.xml.gz"))
    }
}
