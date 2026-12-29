package com.nuvio.tv.livetv.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsFollowsMergeTest {
    private fun follows(leagues: Set<String> = emptySet(), pins: List<String> = emptyList(), words: List<String> = emptyList()) =
        SportsFollows(leagues = leagues, pins = pins, words = words)

    @Test
    fun anEmptyCopyFromAnotherTvDoesNotWipeYourLeagues() {
        val mine = follows(leagues = setOf("soccer/eng.1", "soccer/uefa.champions"), pins = listOf("soccer/eng.1"))
        val merged = SportsFollows.merged(base = mine, local = mine, remote = SportsFollows())
        assertEquals(mine.leagues, merged.leagues)
        assertEquals(mine.pins, merged.pins)
    }

    @Test
    fun leaguesFollowedOnTheOtherTvAreAddedToYours() {
        val merged = SportsFollows.merged(
            base = follows(leagues = setOf("a")),
            local = follows(leagues = setOf("a")),
            remote = follows(leagues = setOf("a", "b"))
        )
        assertEquals(setOf("a", "b"), merged.leagues)
    }

    @Test
    fun aLeagueYouUnfollowedHereStaysGoneEvenIfTheOtherCopyStillHasIt() {
        val merged = SportsFollows.merged(
            base = follows(leagues = setOf("a", "b")),
            local = follows(leagues = setOf("a")),
            remote = follows(leagues = setOf("a", "b"))
        )
        assertEquals(setOf("a"), merged.leagues)
    }

    @Test
    fun withoutAnEarlierSyncNothingIsDropped() {
        val merged = SportsFollows.merged(
            base = null,
            local = follows(leagues = setOf("a"), words = listOf("Luke Littler")),
            remote = follows(leagues = setOf("b"), words = listOf("luke littler"))
        )
        assertEquals(setOf("a", "b"), merged.leagues)
        assertEquals(1, merged.words.size)
    }

    @Test
    fun aPinnedLeagueIsNotAlsoUnpinned() {
        val merged = SportsFollows.merged(
            base = null,
            local = SportsFollows(unpinned = setOf("a")),
            remote = SportsFollows(pins = listOf("a"))
        )
        assertTrue("a" in merged.pins)
        assertFalse("a" in merged.unpinned)
    }
}

class SportsUsualChannelTest {
    @Test
    fun theLatestChannelForALeagueReplacesTheOldOne() {
        val s = SportsSettings().withUsual("soccer/eng.1", "a").withUsual("soccer/eng.1", "b")
        assertEquals("b", s.usualChannels["soccer/eng.1"])
        assertEquals(1, s.usualChannels.size)
    }

    @Test
    fun onlyTheNewestEightyLeaguesAreKept() {
        var s = SportsSettings()
        for (i in 1..90) s = s.withUsual("league$i", "ch$i")
        assertEquals(80, s.usualChannels.size)
        assertEquals(null, s.usualChannels["league1"])
        assertEquals("ch90", s.usualChannels["league90"])
    }
}
