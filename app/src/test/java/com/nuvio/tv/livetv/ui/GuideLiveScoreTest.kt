package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.sports.ChannelMatch
import com.nuvio.tv.livetv.sports.GameState
import com.nuvio.tv.livetv.sports.Side
import com.nuvio.tv.livetv.sports.SportsEvent
import com.nuvio.tv.livetv.sports.TeamInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuideLiveScoreTest {

    private val listing = EpgProgram(startMs = 1_000_000L, stopMs = 9_000_000L, title = "Live football")
    private val channel = LiveChannel(
        key = "c1", sourceId = "s", sourceName = "S", name = "Sports 1", tvgId = null, tvgName = null,
        logo = null, groupId = "g", group = "G", number = 1, url = "http://example.test/1"
    )

    private fun side(name: String, home: Boolean) = Side(
        team = TeamInfo("l", name, name, name, name, null, null, null, null),
        score = "1", record = null, winner = false, home = home
    )

    private fun game(id: String, state: GameState = GameState.LIVE) = SportsEvent(
        id = id, leagueId = "l", startMs = 1_000_000L, hasTime = true, state = state, title = id,
        subtitle = null, status = "10'", away = side("Away", false), home = side("Home", true)
    )

    private fun match(score: Int = 90, program: EpgProgram? = listing) =
        ChannelMatch(channel, score, "guide", program, null, false)

    private fun pick(events: List<SportsEvent>, matches: Map<String, List<ChannelMatch>>) =
        liveGameFor("c1", listing, 2_000_000L, events, matches)?.id

    @Test
    fun showsTheOneSureLiveGame() {
        assertEquals("a", pick(listOf(game("a")), mapOf("a" to listOf(match()))))
    }

    @Test
    fun showsNothingWhenUnsureOrAmbiguous() {
        assertNull(pick(listOf(game("a")), mapOf("a" to listOf(match(score = 60)))))
        assertNull(pick(listOf(game("a")), mapOf("a" to listOf(match(program = null)))))
        assertNull(pick(listOf(game("a", GameState.PRE)), mapOf("a" to listOf(match()))))
        assertNull(pick(listOf(game("a"), game("b")), mapOf("a" to listOf(match()), "b" to listOf(match()))))
    }
}
