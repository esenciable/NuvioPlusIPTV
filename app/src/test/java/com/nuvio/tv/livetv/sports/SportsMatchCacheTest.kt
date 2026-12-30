package com.nuvio.tv.livetv.sports

import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsMatchCacheTest {
    private val minute = 60_000L
    private val now = 1_800_000_000_000L

    private fun game(
        id: String,
        startMs: Long = now + 10 * 60 * minute,
        state: GameState = GameState.PRE,
        broadcasts: List<String> = emptyList()
    ) = SportsEvent(id, "soccer/eng.1", startMs, true, state, "A v B", null, null, null, null, broadcasts = broadcasts)

    private val oneMatch: List<ChannelMatch> = listOf(mockk(relaxed = true))

    @Test
    fun newGamesNeedMatching() {
        val cache = SportsMatchCache()
        val games = listOf(game("1"), game("2"))
        assertEquals(games, cache.needsMatching(games, now))
    }

    @Test
    fun matchedGamesAreNotMatchedAgainWhenNothingChanged() {
        val cache = SportsMatchCache()
        val g = game("1")
        cache.store(g, oneMatch, now)
        assertTrue(cache.needsMatching(listOf(g), now + 5 * minute).isEmpty())
        assertEquals(mapOf("1" to oneMatch), cache.matches(listOf(g)))
    }

    @Test
    fun aChangedGameIsMatchedAgain() {
        val cache = SportsMatchCache()
        cache.store(game("1"), oneMatch, now)
        assertEquals(1, cache.needsMatching(listOf(game("1", broadcasts = listOf("Sky Sports"))), now).size)
        assertEquals(1, cache.needsMatching(listOf(game("1", startMs = now + 20 * 60 * minute)), now).size)
        assertEquals(1, cache.needsMatching(listOf(game("1", state = GameState.LIVE)), now).size)
    }

    @Test
    fun gamesOnNowAreCheckedAgainAfterFifteenMinutes() {
        val cache = SportsMatchCache()
        val g = game("1", startMs = now + 30 * minute)
        cache.store(g, oneMatch, now)
        assertTrue(cache.needsMatching(listOf(g), now + 14 * minute).isEmpty())
        assertEquals(1, cache.needsMatching(listOf(g), now + 16 * minute).size)
    }

    @Test
    fun laterGamesAreCheckedAgainAfterThreeHours() {
        val cache = SportsMatchCache()
        val g = game("1", startMs = now + 30 * 60 * minute)
        cache.store(g, oneMatch, now)
        assertTrue(cache.needsMatching(listOf(g), now + 170 * minute).isEmpty())
        assertEquals(1, cache.needsMatching(listOf(g), now + 190 * minute).size)
    }

    @Test
    fun changingTheContextEmptiesTheCache() {
        val cache = SportsMatchCache()
        val g = game("1")
        cache.context(1)
        cache.store(g, oneMatch, now)
        cache.context(1)
        assertEquals(1, cache.size)
        cache.context(2)
        assertEquals(0, cache.size)
        assertEquals(1, cache.needsMatching(listOf(g), now).size)
    }

    @Test
    fun gamesWithNoChannelAreRememberedButLeftOutOfTheResult() {
        val cache = SportsMatchCache()
        val g = game("1")
        cache.store(g, emptyList(), now)
        assertTrue(cache.needsMatching(listOf(g), now).isEmpty())
        assertTrue(cache.matches(listOf(g)).isEmpty())
    }

    @Test
    fun gamesNoLongerListedAreForgotten() {
        val cache = SportsMatchCache()
        cache.store(game("1"), oneMatch, now)
        cache.store(game("2"), oneMatch, now)
        cache.keepOnly(listOf(game("2")))
        assertEquals(1, cache.size)
    }
}
