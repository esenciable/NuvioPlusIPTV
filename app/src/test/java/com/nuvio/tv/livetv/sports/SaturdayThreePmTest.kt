package com.nuvio.tv.livetv.sports

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SaturdayThreePmTest {
    private val london = TimeZone.getTimeZone("Europe/London")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(london).apply {
            clear(); set(year, month - 1, day, hour, minute, 0)
        }.timeInMillis

    @Test
    fun saturdayThreePmPremierLeagueApplies() {
        // Saturday 12 December 2026
        assertTrue(SaturdayThreePm.applies("soccer/eng.1", at(2026, 12, 12, 15, 0)))
        assertTrue(SaturdayThreePm.applies("soccer/eng.1", at(2026, 12, 12, 14, 45)))
        assertTrue(SaturdayThreePm.applies("soccer/eng.1", at(2026, 12, 12, 15, 15)))
    }

    @Test
    fun otherKickoffTimesDoNot() {
        assertFalse(SaturdayThreePm.applies("soccer/eng.1", at(2026, 12, 12, 12, 30)))
        assertFalse(SaturdayThreePm.applies("soccer/eng.1", at(2026, 12, 12, 17, 30)))
        assertFalse(SaturdayThreePm.applies("soccer/eng.1", at(2026, 12, 12, 15, 30)))
    }

    @Test
    fun otherDaysDoNot() {
        // Sunday 13 December, Monday 14 December
        assertFalse(SaturdayThreePm.applies("soccer/eng.1", at(2026, 12, 13, 15, 0)))
        assertFalse(SaturdayThreePm.applies("soccer/eng.1", at(2026, 12, 14, 15, 0)))
    }

    @Test
    fun otherLeaguesDoNot() {
        assertFalse(SaturdayThreePm.applies("soccer/eng.2", at(2026, 12, 12, 15, 0)))
        assertFalse(SaturdayThreePm.applies("soccer/esp.1", at(2026, 12, 12, 15, 0)))
    }

    @Test
    fun summerTimeIsUkLocalTime() {
        // Saturday 15 August 2026, 3pm British Summer Time is 14:00 UTC
        assertTrue(SaturdayThreePm.applies("soccer/eng.1", at(2026, 8, 15, 15, 0)))
    }

    @Test
    fun extrasAreEnglishLanguageNetworksOnlyAtThreePm() {
        val extras = SaturdayThreePm.extraNetworks("soccer/eng.1", at(2026, 12, 12, 15, 0))
        assertTrue("Premier Sports" in extras)
        assertTrue("USA Network" in extras)
        assertEquals(emptyList<String>(), SaturdayThreePm.extraNetworks("soccer/eng.1", at(2026, 12, 12, 17, 30)))
    }
}
