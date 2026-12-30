package com.nuvio.tv.livetv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.sports.ChannelMatch
import com.nuvio.tv.livetv.sports.EventSource
import com.nuvio.tv.livetv.sports.GameState
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsEvent
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

/** What the guide's info panel shows for a match that's on the highlighted channel. */
internal data class GuideScore(val title: String, val status: String?)

/**
 * The live game the highlighted show is carrying, or null unless it's certain: the game is in
 * play, the channel is a sure match for it through this same listing, and no other game is.
 * A wrong score would be worse than none.
 */
internal fun liveGameFor(
    channelKey: String,
    listing: EpgProgram?,
    now: Long,
    events: List<SportsEvent>,
    matches: Map<String, List<ChannelMatch>>
): SportsEvent? {
    if (listing == null || now < listing.startMs || now >= listing.stopMs) return null
    return events.filter { ev ->
        ev.state == GameState.LIVE && ev.source == EventSource.ESPN && ev.sides.size == 2 &&
            matches[ev.id].orEmpty().any { m ->
                val p = m.program
                m.channel.key == channelKey && m.sure && p != null &&
                    kotlin.math.abs(p.startMs - listing.startMs) < 5 * 60_000L
            }
    }.singleOrNull()
}

@Composable
internal fun rememberGuideScore(
    viewModel: LiveTvViewModel,
    channel: LiveChannel?,
    listing: EpgProgram?,
    now: Long
): GuideScore? {
    val events by viewModel.sportsEvents.collectAsStateWithLifecycle()
    val matches by viewModel.sportsMatches.collectAsStateWithLifecycle()
    val settings by viewModel.sportsSettings.collectAsStateWithLifecycle()
    val game = channel?.let { liveGameFor(it.key, listing, now, events, matches) }
    val shown = game != null
    // Keep the score fresh while it's on screen. The pause stops a quick scroll past a match
    // from starting a round of score updates.
    LaunchedEffect(shown) {
        if (!shown) return@LaunchedEffect
        delay(1_500)
        viewModel.setSportsViewing(true)
        try {
            awaitCancellation()
        } finally {
            viewModel.setSportsViewing(false)
        }
    }
    if (game == null) return null
    val sport = SportsCatalog.league(game.leagueId)?.sport
    val sides = if (sport != null) game.ordered(sport) else listOfNotNull(game.home, game.away)
    val first = sides[0]
    val second = sides[1]
    val title = if (!settings.hideScores && game.hasScore) {
        "${first.team.name}  ${first.score} : ${second.score}  ${second.team.name}"
    } else {
        "${first.team.name}  v  ${second.team.name}"
    }
    return GuideScore(title, game.status.takeIf { !settings.hideScores })
}
