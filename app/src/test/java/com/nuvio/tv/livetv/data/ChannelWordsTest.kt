package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.data.ChannelNameCleaner.clean
import com.nuvio.tv.livetv.data.ChannelNameCleaner.cleanId
import com.nuvio.tv.livetv.data.ChannelNameCleaner.sameWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelWordsTest {

    @Test fun wordOrderAndPluralDontMatter() {
        assertTrue(sameWords(clean("UK: Sky Sports Main Event"), cleanId("Main.Event.Sky.Sport.uk")))
        assertTrue(sameWords(clean("BBC News"), clean("News BBC")))
        assertEquals(clean("Sports TNT 1").tokens, clean("TNT Sport 1").tokens)
    }

    @Test fun differentChannelsStayApart() {
        assertFalse(sameWords(clean("Sky Sports 1"), clean("Sky Sports 2")))
        assertFalse(sameWords(clean("ITV2 +1"), clean("ITV2")))
        assertFalse(sameWords(clean("ITV2"), clean("ITV2 +1")))
        assertFalse(sameWords(clean("Eurosport"), clean("Eurosport")))
    }

    @Test fun countriesMustStillAgree() {
        assertFalse(sameWords(clean("DE | Sky Sport 1"), cleanId("Sport.Sky.1.uk")))
        assertTrue(sameWords(clean("DE | Sky Sport 1"), cleanId("Sport.Sky.1.de")))
        assertFalse(sameWords(clean("Sky Sport 1"), cleanId("Sport.Sky.1.de")))
    }

    @Test fun groupTagWithBracketCountryIsDropped() {
        assertTrue(sameWords(clean("UCL| TNT SPORTS 1 HD [UK]"), cleanId("TNT.Sports.1.HD.uk")))
        assertEquals("uk", clean("UCL| TNT SPORTS 1 HD [UK]").country)
        // No bracket country: an unknown tag stays part of the name.
        assertFalse(sameWords(clean("UCL| TNT SPORTS 1 HD"), cleanId("TNT.Sports.1.HD.uk")))
        assertFalse(sameWords(clean("UCL| TNT SPORTS 1 HD [UK]"), cleanId("TNT.Sports.1.HD.de")))
    }

    @Test fun abbreviatedSkyGuideIdsAreSpelledOut() {
        assertTrue(sameWords(clean("UK| SKY SPORTS PREMIER LEAGUE FHD"), cleanId("SkySp.PL.HD.uk")))
        assertTrue(sameWords(clean("UK| SKY SPORTS MAIN EVENT FHD"), cleanId("SkySpMainEvHD.uk")))
        assertTrue(sameWords(clean("UK| SKY SPORTS FOOTBALL FHD"), cleanId("SkySp.Fball.HD.uk")))
        assertTrue(sameWords(clean("UK| SKY SPORTS BOX OFFICE"), cleanId("SkySpBoxOff.uk")))
        assertFalse(sameWords(clean("UK| SKY SPORTS PREMIER LEAGUE FHD"), cleanId("SkySp.Fball.HD.uk")))
    }

    @Test
    fun trailingUkIsDroppedWhenTheCountryIsBritish() {
        val ch = ChannelNameCleaner.clean("UK| RACING TV UK HEVC FHD")
        val guide = ChannelNameCleaner.clean("Racing TV")
        assertTrue(ChannelNameCleaner.same(ch, guide))
        // No country given: the word stays, so "Something UK" isn't quietly changed.
        assertEquals("somethinguk", ChannelNameCleaner.clean("Something UK Extra".replace(" Extra", "")).key)
    }

    @Test
    fun tagBarCanBeAnyBarGlyph() {
        val guide = ChannelNameCleaner.clean("TNT Sports 1")
        for (bar in listOf("|", "\u2502", "\u2503", "\u00A6")) {
            val ch = ChannelNameCleaner.clean("UCL$bar TNT SPORTS 1 HD [UK]")
            assertTrue("bar $bar", ChannelNameCleaner.same(ch, guide))
        }
    }

    @Test
    fun providerTyposAreFixed() {
        val ch = ChannelNameCleaner.clean("UK| SKY SPORTS PREMIER LEAUGE 50FPS")
        val guide = ChannelNameCleaner.clean("Sky Sports Premier League")
        assertTrue(ChannelNameCleaner.same(ch, guide))
    }

    @Test
    fun lfcAloneIsLfcTv() {
        val ch = ChannelNameCleaner.clean("UK| LFC HEVC FHD")
        val guide = ChannelNameCleaner.clean("LFC TV HD")
        assertTrue(ChannelNameCleaner.same(ch, guide))
    }

    @Test
    fun otherChannelsWithLfcInTheNameAreNotChanged() {
        val ch = ChannelNameCleaner.clean("UK| LFC Women")
        val guide = ChannelNameCleaner.clean("LFC TV HD")
        assertFalse(ChannelNameCleaner.same(ch, guide))
    }
}
