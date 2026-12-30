package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.LiveChannel
import org.json.JSONObject

/*
 * The data behind the Tables and League Networks tabs. Plain functions, so they can be tested.
 */

/** [zoneColor]: ESPN's own color for this row's qualification zone (promotion, Europe, relegation…), when it gives one. */
internal data class TableLine(val position: Int, val team: String, val values: List<String>, val zoneColor: String? = null, val zoneNote: String? = null, val teamId: String = "")

internal data class LeagueTable(val name: String, val columns: List<String>, val lines: List<TableLine>)

private val TABLE_COLUMNS = listOf(
    "gamesPlayed" to "P", "wins" to "W", "ties" to "D", "losses" to "L", "otLosses" to "OTL",
    "winPercent" to "PCT", "pointDifferential" to "GD", "points" to "PTS"
)

/** ESPN's standings answer: one table, or one per group or conference. */
internal fun parseTables(raw: String): List<LeagueTable> {
    val out = ArrayList<LeagueTable>()
    fun walk(node: JSONObject) {
        val entries = node.optJSONObject("standings")?.optJSONArray("entries")
        if (entries != null && entries.length() > 0) {
            val rows = (0 until entries.length()).mapNotNull { i ->
                val entry = entries.optJSONObject(i) ?: return@mapNotNull null
                val team = entry.optJSONObject("team")?.optString("displayName").orEmpty()
                if (team.isBlank()) return@mapNotNull null
                val teamId = entry.optJSONObject("team")?.optString("id").orEmpty()
                val stats = HashMap<String, String>()
                val list = entry.optJSONArray("stats")
                for (j in 0 until (list?.length() ?: 0)) {
                    val s = list!!.optJSONObject(j) ?: continue
                    stats[s.optString("name")] = s.optString("displayValue")
                }
                // Promotion/Europe/relegation colour, straight from ESPN rather than guessed
                // thresholds (slot counts differ by league, season and group size).
                val note = entry.optJSONArray("note")?.optJSONObject(0)
                val zoneColor = note?.optString("color")?.takeIf { it.isNotBlank() }
                val zoneNote = note?.optString("description")?.takeIf { it.isNotBlank() }
                Triple(team, stats, Triple(zoneColor, zoneNote, teamId))
            }
            val columns = TABLE_COLUMNS.filter { (key, _) -> rows.any { !it.second[key].isNullOrBlank() } }
            val ranked = rows.sortedBy { it.second["rank"]?.toIntOrNull()?.takeIf { r -> r > 0 } ?: Int.MAX_VALUE }
            out += LeagueTable(
                name = node.optString("name"),
                columns = columns.map { it.second },
                lines = ranked.mapIndexed { i, (team, stats, zone) ->
                    TableLine(i + 1, team, columns.map { stats[it.first].orEmpty() }, zone.first, zone.second, zone.third)
                }
            )
        }
        val children = node.optJSONArray("children")
        for (i in 0 until (children?.length() ?: 0)) children!!.optJSONObject(i)?.let { walk(it) }
    }
    walk(JSONObject(raw))
    return out
}

/**
 * A team's last [count] finished games as W, D or L, oldest first (the newest is on the right,
 * like a league table's form column). Games without a score (postponed, abandoned) are skipped.
 */
internal fun formOf(events: List<SportsEvent>, teamId: String, count: Int = 5): List<Char> =
    events.asSequence()
        .filter { it.state == GameState.POST && it.hasScore }
        .mapNotNull { ev ->
            val mine = ev.sides.firstOrNull { it.team.id == teamId } ?: return@mapNotNull null
            val theirs = ev.sides.firstOrNull { it !== mine } ?: return@mapNotNull null
            ev.startMs to when {
                mine.winner -> 'W'
                theirs.winner -> 'L'
                else -> 'D'
            }
        }
        .sortedByDescending { it.first }
        .take(count)
        .map { it.second }
        .toList()
        .reversed()

/** A league's or broadcaster's own channel, and the names playlists give it. */
internal data class SportsNetwork(val region: String, val name: String, val aliases: List<String> = emptyList())

internal val SPORTS_NETWORKS = listOf(
    SportsNetwork("United Kingdom", "Sky Sports Main Event"),
    SportsNetwork("United Kingdom", "Sky Sports Premier League", listOf("sky sports pl", "sky sport premier league")),
    SportsNetwork("United Kingdom", "Sky Sports Football"),
    SportsNetwork("United Kingdom", "Sky Sports F1"),
    SportsNetwork("United Kingdom", "Sky Sports Cricket"),
    SportsNetwork("United Kingdom", "Sky Sports Golf"),
    SportsNetwork("United Kingdom", "TNT Sports 1"),
    SportsNetwork("United Kingdom", "TNT Sports 2"),
    SportsNetwork("United Kingdom", "Premier Sports 1"),
    SportsNetwork("United Kingdom", "MUTV"),
    SportsNetwork("United Kingdom", "LFCTV", listOf("lfc tv")),
    SportsNetwork("Europe", "Canal+ Sport", listOf("canal plus sport")),
    SportsNetwork("Europe", "Sky Sport Bundesliga"),
    SportsNetwork("Europe", "Movistar LaLiga", listOf("movistar la liga", "m laliga")),
    SportsNetwork("Europe", "Sky Sport Calcio"),
    SportsNetwork("United States", "NFL Network"),
    SportsNetwork("United States", "NBA TV"),
    SportsNetwork("United States", "MLB Network"),
    SportsNetwork("United States", "NHL Network")
)

private val NOT_WORD = Regex("[^a-z0-9+]+")

internal fun plainName(name: String): String = " " + name.lowercase().replace(NOT_WORD, " ").trim() + " "

private fun qualityRank(plain: String): Int = when {
    " 4k " in plain || " uhd " in plain -> 0
    " fhd " in plain || " 1080p " in plain -> 1
    " hd " in plain -> 2
    " sd " in plain -> 4
    else -> 3
}

/** Your channels carrying each network, best picture first. [channels] is read once. */
internal fun networkChannels(networks: List<SportsNetwork>, channels: List<LiveChannel>): Map<String, List<LiveChannel>> {
    val named = channels.map { it to plainName(it.name) }
    return networks.associate { n ->
        val wanted = (listOf(n.name) + n.aliases).map { plainName(it) }
        n.name to named.filter { (_, plain) -> wanted.any { it in plain } }
            .sortedBy { qualityRank(it.second) }
            .map { it.first }
            .take(20)
    }
}
