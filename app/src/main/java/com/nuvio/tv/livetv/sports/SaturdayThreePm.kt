package com.nuvio.tv.livetv.sports

import java.util.Calendar
import java.util.TimeZone

/**
 * Premier League games kicking off at 3pm on a Saturday have no live UK TV listing, so neither the
 * guide nor the usual Sky Sports / TNT Sports rule finds them a channel. For those games only, the
 * English-language channels that do carry the league (or sometimes show it) are offered as
 * POSSIBLE matches, like any other rule guess. They never become CONFIRMED.
 */
internal object SaturdayThreePm {
    const val LEAGUE_ID = "soccer/eng.1"

    /** UK first, then the English-language feeds elsewhere. Matched by channel name like every rule. */
    val ENGLISH_NETWORKS = listOf(
        "Sky Sports Premier League",
        "Premier Sports",
        "USA Network",
        "NBC",
        "Peacock",
        "CNBC"
    )

    private val LONDON: TimeZone = TimeZone.getTimeZone("Europe/London")

    /** A Saturday kickoff between 2:45pm and 3:15pm UK time. */
    fun applies(leagueId: String, startMs: Long, zone: TimeZone = LONDON): Boolean {
        if (leagueId != LEAGUE_ID) return false
        val c = Calendar.getInstance(zone).apply { timeInMillis = startMs }
        if (c.get(Calendar.DAY_OF_WEEK) != Calendar.SATURDAY) return false
        val minutes = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return minutes in (14 * 60 + 45)..(15 * 60 + 15)
    }

    fun extraNetworks(leagueId: String, startMs: Long, zone: TimeZone = LONDON): List<String> =
        if (applies(leagueId, startMs, zone)) ENGLISH_NETWORKS else emptyList()
}
