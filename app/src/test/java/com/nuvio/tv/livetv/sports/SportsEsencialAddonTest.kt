package com.nuvio.tv.livetv.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Our sports addon's contract: the feed, the stream list and the game match. All pure — the shape
 * of the addon's answers, not a live fetch.
 */
class SportsEsencialAddonTest {

    private fun event(
        id: String = "rb_1",
        title: String = "Boca Juniors vs River Plate",
        teams: List<String> = listOf("Boca Juniors", "River Plate"),
        kickoffMs: Long = 1_700_000_000_000L,
    ) = SportsEsencialAddon.Event(id = id, title = title, teams = teams, kickoffMs = kickoffMs, live = true)

    // ---------------------------------------------------------------- the stream list

    @Test fun `every entry is a row, labelled by the provider it resolved on`() {
        val raw = """
            {"streams":[
              {"url":"https://a.example/1","name":"Esencial Sport","resolution":"Fan LAT","title":"x · Fan LAT"},
              {"url":"https://a.example/2","name":"Esencial Sport","resolution":"TyR","title":"x · TyR"},
              {"url":"https://a.example/3","name":"Esencial Sport","resolution":"Sport PT","title":"x · Sport PT"}
            ]}
        """.trimIndent()

        val streams = SportsEsencialAddon.parseStreams(raw)

        assertEquals(3, streams.size)
        assertEquals(
            listOf("Esencial Sport · Fan LAT", "Esencial Sport · TyR", "Esencial Sport · Sport PT"),
            streams.map { it.label },
        )
        // The provider is in the label because `name` is the SAME for all three: using it collapsed
        // three different links into one indistinguishable row.
        assertEquals(3, streams.map { it.label }.distinct().size)
    }

    @Test fun `a stream without a url is dropped and a broken document answers nothing`() {
        assertEquals(
            1,
            SportsEsencialAddon.parseStreams("""{"streams":[{"name":"x"},{"url":"https://a/1"}]}""").size,
        )
        assertTrue(SportsEsencialAddon.parseStreams("not json").isEmpty())
        assertTrue(SportsEsencialAddon.parseStreams("""{"other":[]}""").isEmpty())
    }

    @Test fun `rows carry the addon as their source, with one key per link`() {
        val streams = listOf(
            SportsEsencialAddon.Stream("Esencial Sport · Fan LAT", "https://a.example/1"),
            SportsEsencialAddon.Stream("Esencial Sport · TyR", "https://a.example/2"),
        )

        val rows = SportsEsencialAddon.rowsFor("rb_1", streams)

        assertEquals(2, rows.size)
        assertEquals(SportsEsencialAddon.SOURCE_ID, rows[0].channel.sourceId)
        assertEquals("Deportes", rows[0].channel.group)
        assertEquals("https://a.example/2", rows[1].channel.url)
        assertNotEquals(rows[0].channel.key, rows[1].channel.key)
    }

    @Test fun `with the add-on installed the rows carry the add-on's own identity`() {
        // The player, freshSource and permitsAddon only recognise a sports stream by the identity
        // an installed add-on produces: sourceId "addon:sports" and a key under its prefix.
        val baseUrl = "https://esencialsport.attendanceos.app/manifest.json"
        val rows = SportsEsencialAddon.rowsFor(
            eventId = "rb_1",
            streams = listOf(SportsEsencialAddon.Stream("Esencial Sport · TyR", "https://a.example/1")),
            addonBaseUrl = baseUrl,
            addonName = "Esencial Sport",
        )

        assertEquals(1, rows.size)
        assertEquals(SportsAddonSource.SOURCE_ID, rows[0].channel.sourceId)
        assertEquals(
            "addon:" + Integer.toHexString(baseUrl.hashCode()) + ":rb_1:0",
            rows[0].channel.key,
        )
        assertEquals(0, rows[0].channel.number)
    }

    @Test fun `without one, the link still lists under our own source`() {
        val rows = SportsEsencialAddon.rowsFor(
            eventId = "rb_1",
            streams = listOf(SportsEsencialAddon.Stream("Esencial Sport", "https://a.example/1")),
        )

        assertEquals(SportsEsencialAddon.SOURCE_ID, rows[0].channel.sourceId)
        assertEquals("esencial-sport:rb_1:0", rows[0].channel.key)
    }

    // ---------------------------------------------------------------- the feed

    @Test fun `the feed is read from events and from matches`() {
        val text = """
            {"events":[{"id":"rb_1","title":"A vs B","teams":[{"name":"A"},{"name":"B"}],
                        "kickoffMs":"1700000000000","live":"true"}]}
        """.trimIndent()

        val events = SportsEsencialAddon.parseEvents(text)

        assertEquals(1, events.size)
        assertEquals("rb_1", events[0].id)
        assertEquals(listOf("A", "B"), events[0].teams)
        assertEquals(1_700_000_000_000L, events[0].kickoffMs)
        assertTrue(events[0].live)
        assertEquals(1, SportsEsencialAddon.parseEvents("""{"matches":[{"id":"rb_9"}]}""").size)
    }

    @Test fun `the feed's own types are read - kickoffMs as a number, live as a boolean`() {
        // The shape the addon actually serves (verified against production): numbers and booleans,
        // NOT strings, and no `title` at all — the teams carry the names the matcher needs.
        val text = """
            {"events":[{"id":"rb_2282741_10","matchId":2282741,"leagueName":"AFL Women",
                        "kickoffMs":1795769100000,"live":true,
                        "teams":[{"side":1,"name":"North Melbourne W"},
                                 {"side":2,"name":"Melbourne Demons W"}]}]}
        """.trimIndent()

        val events = SportsEsencialAddon.parseEvents(text)

        assertEquals(1, events.size)
        assertEquals(1_795_769_100_000L, events[0].kickoffMs)
        assertTrue(events[0].live)
        assertEquals(listOf("North Melbourne W", "Melbourne Demons W"), events[0].teams)
    }

    @Test fun `a game with no title at all still matches on both team names`() {
        // Same kickoff as the feed: the tolerance is six hours, and this is not a tolerance test.
        val game = game("rb_2282741_10", "North Melbourne W", "Melbourne Demons W", kickoffMs = 1_795_769_100_000L)
        val feed = SportsEsencialAddon.parseEvents(
            """{"events":[{"id":"other","kickoffMs":1795769100000,"live":true,
                "teams":[{"name":"North Melbourne W"},{"name":"Melbourne Demons W"}]}]}""",
        )

        assertEquals("other", SportsEsencialAddon.match(game, feed)?.id)
    }

    // ---------------------------------------------------------------- matching a game

    @Test fun `the same id wins over anything else`() {
        val game = game("rb_1", "Boca", "River")
        val feed = listOf(event(id = "rb_1", title = "unrelated text", teams = listOf("X", "Y")))

        assertEquals("rb_1", SportsEsencialAddon.match(game, feed)?.id)
    }

    @Test fun `both team names are needed, so one shared word is not a match`() {
        val game = game("rb_1", "Boca Juniors", "River Plate")
        val oneTeamOnly = listOf(event(id = "other", title = "Boca Juniors vs Someone", teams = listOf("Boca Juniors")))

        assertNull(SportsEsencialAddon.match(game, oneTeamOnly))
    }

    @Test fun `a game far from the feed's kickoff is another game`() {
        val game = game("rb_1", "Boca Juniors", "River Plate")
        val tooFar = listOf(event(id = "z", kickoffMs = 1_700_000_000_000L + 12 * 60 * 60 * 1000L))

        assertNull(SportsEsencialAddon.match(game, tooFar))
    }

    private fun game(id: String, home: String, away: String, kickoffMs: Long = 1_700_000_000_000L) = SportsEvent(
        id = id,
        leagueId = "l",
        startMs = kickoffMs,
        hasTime = true,
        state = GameState.LIVE,
        title = "$home vs $away",
        subtitle = null,
        status = null,
        away = side(away),
        home = side(home),
    )

    private fun side(name: String) = Side(
        team = TeamInfo(
            leagueId = "l",
            id = name,
            name = name,
            fullName = name,
            abbr = name.take(3).uppercase(),
            location = null,
            color = null,
            altColor = null,
            logo = null,
        ),
        score = null,
        record = null,
        winner = false,
        home = true,
    )
}
