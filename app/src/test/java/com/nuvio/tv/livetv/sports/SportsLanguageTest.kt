package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.LiveChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SportsLanguageTest {
    private fun ch(name: String, group: String = "") = LiveChannel(
        key = name, sourceId = "s", sourceName = "S", name = name, tvgId = null, tvgName = null,
        logo = null, groupId = "g", group = group, number = 1, url = "http://example.test/1"
    )

    private fun match(c: LiveChannel) = ChannelMatch(c, 90, "guide", null, "HD", false)

    @Test
    fun readsTheLanguageFromNameAndGroup() {
        assertEquals("en", SportsMatcher.channelLanguage(ch("UK: Sky Sports Premier League")))
        assertEquals("de", SportsMatcher.channelLanguage(ch("Sky Sport Bundesliga", "DE | Sport")))
        assertNull(SportsMatcher.channelLanguage(ch("Eurosport 1")))
        assertEquals("da", SportsMatcher.channelLanguage(ch("TV3+ 4K", "DK | Sport")))
        assertEquals(0, SportsMatcher.languageRank(ch("TV3+ 4K", "DK | Sport"), "en"))
    }

    @Test
    fun yourLanguageComesFirstAndNothingIsDropped() {
        val list = listOf(match(ch("DE: Sky Sport 1")), match(ch("Eurosport 2")), match(ch("UK: TNT Sports 1")))
        val sorted = SportsMatcher.sortMatches(list, bestFirst = true, language = "en")
        assertEquals(listOf("UK: TNT Sports 1", "Eurosport 2", "DE: Sky Sport 1"), sorted.map { it.channel.name })
    }

    private fun scored(c: LiveChannel, score: Int) = ChannelMatch(c, score, "x", null, "HD", false)

    @Test
    fun anEnglishPossibleComesBeforeAForeignConfirmed() {
        val list = listOf(scored(ch("DE: Sky Sport 1"), 100), scored(ch("Sky Sports Main Event HD"), 55))
        val sorted = SportsMatcher.sortMatches(list, bestFirst = true, language = "en")
        assertEquals("Sky Sports Main Event HD", sorted.first().channel.name)
        val byScore = SportsMatcher.sortMatches(list, bestFirst = false, language = "en")
        assertEquals("Sky Sports Main Event HD", byScore.first().channel.name)
    }

    @Test
    fun yourOwnPickStaysOnTopWhateverTheLanguage() {
        val list = listOf(scored(ch("UK: TNT Sports 1"), 95), scored(ch("DE: Sky Sport 1"), 200))
        assertEquals("DE: Sky Sport 1", SportsMatcher.sortMatches(list, bestFirst = true, language = "en").first().channel.name)
    }

    @Test
    fun untaggedUkSportsBrandsCountAsEnglish() {
        assertEquals("en", SportsMatcher.channelLanguage(ch("Sky Sports Main Event HD")))
        assertEquals("en", SportsMatcher.channelLanguage(ch("TNT Sports 2 4K")))
        assertEquals("de", SportsMatcher.channelLanguage(ch("Sky Sport Bundesliga", "DE | Sport")))
    }

    @Test
    fun otherSportChannelsAreRecognised() {
        assertEquals(true, SportsMatcher.isOtherSportChannel("Sky Sports F1 HD"))
        assertEquals(true, SportsMatcher.isOtherSportChannel("UK: Sky Sports Golf"))
        assertEquals(true, SportsMatcher.isOtherSportChannel("Sky Sports Cricket"))
        assertEquals(false, SportsMatcher.isOtherSportChannel("Sky Sports Premier League"))
        assertEquals(false, SportsMatcher.isOtherSportChannel("Sky Sports Main Event"))
        assertEquals(false, SportsMatcher.isOtherSportChannel("TNT Sports 1"))
    }

    @Test
    fun sportsNewsChannelsAreRecognised() {
        assertEquals(true, SportsMatcher.isNewsChannel("Sky Sports News HD"))
        assertEquals(true, SportsMatcher.isNewsChannel("UK: Sky Sports News"))
        assertEquals(true, SportsMatcher.isNewsChannel("SSN HD"))
        assertEquals(false, SportsMatcher.isNewsChannel("Sky Sports Premier League"))
        assertEquals(false, SportsMatcher.isNewsChannel("Sky News"))
        assertEquals(false, SportsMatcher.isNewsChannel("TNT Sports 1"))
    }
}
