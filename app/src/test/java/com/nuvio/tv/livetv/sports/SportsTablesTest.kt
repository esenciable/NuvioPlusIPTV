package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.LiveChannel
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class SportsTablesTest {

    private fun entry(team: String, rank: Int, points: Int) =
        """{"team":{"displayName":"$team"},"stats":[
           {"name":"rank","displayValue":"$rank"},{"name":"points","displayValue":"$points"},{"name":"wins","displayValue":"3"}]}"""

    @Test
    fun tableIsReadInRankOrder() {
        val raw = """{"name":"League","children":[{"name":"Premier League","standings":{"entries":[
            ${entry("Second", 2, 20)},${entry("First", 1, 30)}]}}]}"""
        val table = parseTables(raw).single()
        assertEquals("Premier League", table.name)
        assertEquals(listOf("W", "PTS"), table.columns)
        assertEquals(listOf("First", "Second"), table.lines.map { it.team })
        assertEquals(listOf("3", "30"), table.lines.first().values)
    }

    private fun channel(name: String): LiveChannel = mockk<LiveChannel>().also { every { it.name } returns name }

    @Test
    fun networksAreFoundByNameBestPictureFirst() {
        val channels = listOf("UK: TNT Sports 1 SD", "UK: TNT Sports 10", "UK | TNT SPORTS 1 FHD").map { channel(it) }
        val found = networkChannels(listOf(SportsNetwork("United Kingdom", "TNT Sports 1")), channels)
        assertEquals(listOf("UK | TNT SPORTS 1 FHD", "UK: TNT Sports 1 SD"), found.getValue("TNT Sports 1").map { it.name })
    }
}

class FormTest {
    private fun team(id: String) = TeamInfo("l", id, id, id, id, null, null, null, null)

    private fun game(start: Long, mine: String, myScore: Int, other: String, otherScore: Int, state: GameState = GameState.POST) = SportsEvent(
        id = "$start", leagueId = "l", startMs = start, hasTime = true, state = state, title = "", subtitle = null, status = null,
        away = Side(team(other), otherScore.toString(), null, otherScore > myScore, false),
        home = Side(team(mine), myScore.toString(), null, myScore > otherScore, true)
    )

    @Test
    fun lastFiveFinishedGamesOldestFirst() {
        val games = listOf(
            game(1, "a", 2, "b", 0), game(2, "a", 1, "b", 1), game(3, "a", 0, "b", 3),
            game(4, "a", 4, "b", 1), game(5, "a", 2, "b", 1), game(6, "a", 0, "b", 1),
            game(7, "a", 0, "b", 0, GameState.PRE)
        )
        assertEquals(listOf('D', 'L', 'W', 'W', 'L'), formOf(games, "a"))
    }

    @Test
    fun theTeamOnTheOtherSideIsReadToo() {
        assertEquals(listOf('W'), formOf(listOf(game(1, "a", 0, "b", 2)), "b"))
    }

    @Test
    fun otherTeamsGamesAreIgnored() {
        assertEquals(emptyList<Char>(), formOf(listOf(game(1, "a", 2, "b", 0)), "c"))
    }
}

class SportsSearchTest {
    private fun team(id: String, name: String) = TeamInfo("eng.1", id, name, name, name.take(3).uppercase(), null, null, null, null)

    private fun game(id: String, start: Long, home: String, away: String, state: GameState) = SportsEvent(
        id = id, leagueId = "eng.1", startMs = start, hasTime = true, state = state, title = "$away at $home", subtitle = null, status = null,
        away = Side(team("a$id", away), if (state == GameState.PRE) null else "1", null, false, false),
        home = Side(team("h$id", home), if (state == GameState.PRE) null else "1", null, false, true)
    )

    private val now = 10L * 24 * 60 * 60 * 1000
    private val hour = 60L * 60 * 1000

    @Test
    fun liveFirstThenNextThenResults() {
        val games = listOf(
            game("done", now - 5 * hour, "Arsenal", "Chelsea", GameState.POST),
            game("later", now + 30 * hour, "Fulham", "Arsenal", GameState.PRE),
            game("live", now - hour, "Arsenal", "Spurs", GameState.LIVE),
            game("other", now + hour, "Everton", "Wolves", GameState.PRE)
        )
        assertEquals(listOf("live", "later", "done"), searchSportsEvents(games, "arsenal", now).map { it.id })
    }

    @Test
    fun everyWordMustMatchAndPrefixesCount() {
        val games = listOf(game("g", now + hour, "Arsenal", "Chelsea", GameState.PRE))
        assertEquals(listOf("g"), searchSportsEvents(games, "arse chel", now).map { it.id })
        assertEquals(emptyList<String>(), searchSportsEvents(games, "arsenal spurs", now).map { it.id })
    }

    @Test
    fun oldAndFarAwayGamesAreLeftOut() {
        val games = listOf(
            game("old", now - 3 * 24 * hour, "Arsenal", "Chelsea", GameState.POST),
            game("far", now + 15 * 24 * hour, "Arsenal", "Chelsea", GameState.PRE)
        )
        assertEquals(emptyList<String>(), searchSportsEvents(games, "arsenal", now).map { it.id })
    }
}
