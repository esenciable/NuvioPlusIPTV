package com.nuvio.tv.livetv.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsBroadcastRulesTest {

    @Test
    fun parsesAFileOfLeaguesToChannelNames() {
        val parsed = parseBroadcastRules("""{"soccer/eng.1": ["Sky Sports", "TNT Sports"], "basketball/nba": []}""")
        assertEquals(listOf("Sky Sports", "TNT Sports"), parsed["soccer/eng.1"])
        // An empty list for a league means nothing to say about it, not "no channels ever".
        assertTrue("basketball/nba" !in parsed)
    }

    @Test
    fun yourFileOverridesOnlyTheLeaguesItNames() {
        val merged = mergeBroadcastRules(mapOf("soccer/eng.1" to listOf("My Own Sports Channel")))
        assertEquals(listOf("My Own Sports Channel"), merged["soccer/eng.1"])
        // Every other built-in league survives untouched.
        assertEquals(DEFAULT_BROADCAST_RULES["mma/ufc"], merged["mma/ufc"])
    }

    @Test
    fun serieAAndLigue1PointAtTheirCurrentUkHolders() {
        // DAZN shows every Serie A match in the UK; TNT Sports shares a few.
        assertEquals(listOf("DAZN", "TNT Sports"), DEFAULT_BROADCAST_RULES["soccer/ita.1"])
        // Ligue 1 has no UK TV channel (TNT's deal ended): the league's own Ligue 1+ service.
        assertEquals(listOf("Ligue 1+", "beIN Sports"), DEFAULT_BROADCAST_RULES["soccer/fra.1"])
        assertTrue("TNT Sports" !in DEFAULT_BROADCAST_RULES["soccer/fra.1"].orEmpty())
    }
}
