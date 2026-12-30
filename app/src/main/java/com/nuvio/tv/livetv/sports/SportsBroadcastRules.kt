package com.nuvio.tv.livetv.sports

import org.json.JSONObject

/*
 * Which channels usually show a competition. Used alongside any broadcaster the ESPN feed names
 * (often the American one). A guess, not a guide listing, so it ranks below guide and
 * channel-name matches and is always a POSSIBLE, never a CONFIRMED.
 *
 * Built-in defaults cover the common UK cases. You can replace or add to them without a new
 * build: put a JSON file somewhere (your own GitHub works well) shaped like
 *   {"soccer/eng.1": ["Sky Sports", "TNT Sports"], "basketball/nba": ["Sky Sports"]}
 * and set its address in Sports settings, under "Channel rules". Your file's leagues override
 * the built-in ones for the same id; every other built-in league is kept.
 */

internal fun parseBroadcastRules(raw: String): Map<String, List<String>> {
    val obj = JSONObject(raw)
    val out = HashMap<String, List<String>>()
    obj.keys().forEach { id ->
        val arr = obj.optJSONArray(id) ?: return@forEach
        val names = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        if (names.isNotEmpty()) out[id] = names
    }
    return out
}

/** [remote]'s leagues replace the matching default; every other default league is kept. */
internal fun mergeBroadcastRules(remote: Map<String, List<String>>): Map<String, List<String>> =
    DEFAULT_BROADCAST_RULES + remote

internal val DEFAULT_BROADCAST_RULES: Map<String, List<String>> = mapOf(
    // ---- Football (soccer): United Kingdom
    "soccer/eng.1" to listOf("Sky Sports", "TNT Sports"),
    "soccer/eng.2" to listOf("Sky Sports"),
    "soccer/eng.3" to listOf("Sky Sports"),
    "soccer/eng.4" to listOf("Sky Sports"),
    "soccer/eng.fa" to listOf("ITV", "TNT Sports"),
    "soccer/eng.league_cup" to listOf("Sky Sports"),
    "soccer/sco.1" to listOf("Sky Sports"),
    "soccer/eng.w.1" to listOf("Sky Sports"),
    "soccer/uefa.champions" to listOf("TNT Sports"),
    "soccer/uefa.europa" to listOf("TNT Sports"),
    "soccer/uefa.europa.conf" to listOf("TNT Sports"),
    "soccer/esp.1" to listOf("Premier Sports", "LaLiga TV"),
    // Serie A, UK: DAZN shows every match (most exclusively); TNT Sports shares a few.
    "soccer/ita.1" to listOf("DAZN", "TNT Sports"),
    "soccer/ger.1" to listOf("Sky Sports"),
    // Ligue 1, UK: no TV channel; the league's own Ligue 1+ service shows every match. TNT's deal ended.
    "soccer/fra.1" to listOf("Ligue 1+", "beIN Sports"),
    // ---- US sports, as usually shown in the UK
    "football/nfl" to listOf("Sky Sports", "ITV", "NFL Network"),
    "basketball/nba" to listOf("Sky Sports"),
    "hockey/nhl" to listOf("Premier Sports"),
    "baseball/mlb" to listOf("Premier Sports"),
    // ---- Other sports
    "mma/ufc" to listOf("TNT Sports"),
    "golf/pga" to listOf("Sky Sports"),
    "tennis/atp" to listOf("Sky Sports", "TNT Sports"),
    "racing/f1" to listOf("Sky Sports")
)
