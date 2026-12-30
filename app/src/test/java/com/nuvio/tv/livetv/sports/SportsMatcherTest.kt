package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.data.EpgDatabase
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a fixture is matched to the playlist's own channels, as it behaves today. */
class SportsMatcherTest {

    private val minute = 60_000L
    private val kickoff = 1_796_670_000_000L
    private val leagueId = "soccer/eng.1"

    private fun channel(key: String, name: String) = LiveChannel(
        key = key, sourceId = "s", sourceName = "Playlist", name = name, tvgId = null, tvgName = null,
        logo = null, groupId = "g", group = "Sports", number = 1, url = "http://example.invalid/$key"
    )

    private fun side(name: String, abbr: String, home: Boolean) = Side(
        team = TeamInfo(
            leagueId = leagueId, id = name.lowercase(), name = name, fullName = name, abbr = abbr,
            location = null, color = null, altColor = null, logo = null
        ),
        score = null, record = null, winner = false, home = home
    )

    private val game = SportsEvent(
        id = "game", leagueId = leagueId, startMs = kickoff, hasTime = true, state = GameState.PRE,
        title = "Arsenal v Chelsea", subtitle = null, status = null,
        away = side("Chelsea", "CHE", home = false), home = side("Arsenal", "ARS", home = true)
    )

    private fun show(title: String) = EpgProgram(startMs = kickoff - 15 * minute, stopMs = kickoff + 120 * minute, title = title)

    private fun matches(
        channels: List<LiveChannel>,
        guide: List<Pair<String, EpgProgram>> = emptyList(),
        settings: SportsSettings = SportsSettings()
    ): List<ChannelMatch>? {
        val db = mockk<EpgDatabase>()
        every { db.findByWords(any(), any(), any(), any(), any(), any()) } returns guide
        val input = SportsMatcher.Input(
            events = listOf(game), channels = channels, quality = emptyMap(),
            shiftMs = 0L, settings = settings, now = kickoff - 30 * minute
        )
        return SportsMatcher(db).match(input).matches[game.id]
    }

    private val main = channel("main", "Sports Main HD")
    private val extra = channel("extra", "Sports Extra HD")

    @Test
    fun guideNamingBothTeamsIsSure() {
        val found = matches(listOf(main), listOf("main" to show("Arsenal v Chelsea"))).orEmpty()
        assertEquals(listOf("main"), found.map { it.channel.key })
        assertEquals(100, found.single().score)
        assertTrue(found.single().sure)
        assertEquals("Guide: Arsenal v Chelsea", found.single().how)
    }

    @Test
    fun oneTeamAndTheLeagueIsOnlyAMaybe() {
        val found = matches(listOf(main), listOf("main" to show("Premier League: Arsenal"))).orEmpty()
        assertEquals(58, found.single().score)
        assertFalse(found.single().sure)
    }

    @Test
    fun replaysAreIgnored() {
        assertNull(matches(listOf(main), listOf("main" to show("Replay: Arsenal v Chelsea"))))
    }

    @Test
    fun aDifferentGameIsIgnored() {
        assertNull(matches(listOf(main), listOf("main" to show("Liverpool v Everton"))))
    }

    @Test
    fun channelNamedAfterTheGameMatchesWithoutAGuide() {
        val event = channel("event", "Event 1: Arsenal vs Chelsea")
        val found = matches(listOf(main, event)).orEmpty()
        assertEquals(listOf("event"), found.map { it.channel.key })
        assertEquals("Channel name", found.single().how)
    }

    private fun byRules(event: SportsEvent, channelName: String): List<ChannelMatch> {
        val db = mockk<EpgDatabase>()
        every { db.findByWords(any(), any(), any(), any(), any(), any()) } returns emptyList()
        every { db.range(any(), any(), any(), any(), any()) } returns emptyMap()
        val input = SportsMatcher.Input(
            events = listOf(event), channels = listOf(channel("tnt", channelName)), quality = emptyMap(),
            shiftMs = 0L, settings = SportsSettings(), now = kickoff - 30 * minute,
            broadcastRules = mapOf(leagueId to listOf("TNT Sports"))
        )
        return SportsMatcher(db).match(input).matches[event.id].orEmpty()
    }

    @Test
    fun usualChannelIsOfferedWithoutAGuide() {
        val found = byRules(game, "UK: TNT Sport 1 FHD")
        assertEquals("Usually on TNT Sports", found.single().how)
        assertFalse(found.single().sure)
    }

    @Test
    fun anAmericanBroadcasterDoesNotHideYourUsualChannel() {
        val found = byRules(game.copy(broadcasts = listOf("Paramount+")), "UK: TNT Sports 1")
        assertEquals(listOf("tnt"), found.map { it.channel.key })
    }

    @Test
    fun yourOwnPickComesFirst() {
        val settings = SportsSettings(eventChannels = mapOf(game.id to "extra|$kickoff"))
        val found = matches(listOf(main, extra), listOf("main" to show("Arsenal v Chelsea")), settings).orEmpty()
        assertEquals(listOf("extra", "main"), found.map { it.channel.key })
        assertEquals("Your pick", found.first().how)
    }

    @Test
    fun channelYouRuledOutStaysOut() {
        val settings = SportsSettings(blocked = setOf("${game.id}|main"))
        val found = matches(listOf(main), listOf("main" to show("Arsenal v Chelsea")), settings)
        assertTrue(found.isNullOrEmpty())
    }
}
