package com.nuvio.tv.livetv.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.livetv.ui.SearchResultsRow
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Sports in Nuvio's search: type a team, a league or a name and see its live, upcoming and
 * latest games. OK opens the game's page on the Sports screen.
 */

private const val DAY_MS = 24L * 60 * 60 * 1000

/**
 * The games in [known] that match [query] (every word must appear in the title, a team's name or
 * short name, or the league's name): live games first, then what's next, then a few latest
 * results. Only games from two days back to two weeks ahead. Plain function, so it can be tested.
 */
internal fun searchSportsEvents(known: List<SportsEvent>, query: String, now: Long, limit: Int = 16): List<SportsEvent> {
    val words = SportsCatalog.norm(query).trim().split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return emptyList()
    val hits = known.asSequence()
        .filter { it.startMs in (now - 2 * DAY_MS)..(now + 14 * DAY_MS) && it.state != GameState.OFF }
        .filter { ev ->
            val league = SportsCatalog.league(ev.leagueId)
            val hay = SportsCatalog.norm(
                listOf(ev.title, league?.name.orEmpty(), league?.short.orEmpty()).plus(
                    ev.sides.flatMap { listOf(it.team.name, it.team.fullName, it.team.abbr) }
                ).joinToString(" ")
            )
            words.all { it in hay }
        }
        .distinctBy { it.id }
        .toList()
    val live = hits.filter { it.state == GameState.LIVE }.sortedBy { it.startMs }
    val next = hits.filter { it.state == GameState.PRE }.sortedBy { it.startMs }
    val done = hits.filter { it.state == GameState.POST }.sortedByDescending { it.startMs }.take(4)
    return (live + next + done).take(limit)
}

class SportsSearchResults(
    val events: List<SportsEvent>,
    val use24h: Boolean,
    val open: (SportsEvent) -> Unit
)

/**
 * Sports matches for Nuvio's search. [onOpenSports] is called after the game is chosen, to go to
 * the Sports screen (which then shows that game).
 */
@Composable
fun rememberSportsSearchResults(
    query: String,
    enabled: Boolean,
    onOpenSports: () -> Unit
): SportsSearchResults {
    if (!enabled || query.trim().length < 2) return remember { SportsSearchResults(emptyList(), false) {} }
    return rememberSportsSearchResultsEnabled(query, onOpenSports)
}

@Composable
private fun rememberSportsSearchResultsEnabled(
    query: String,
    onOpenSports: () -> Unit,
    viewModel: SportsViewModel = hiltViewModel()
): SportsSearchResults {
    val known by viewModel.known.collectAsStateWithLifecycle()
    val use24h by viewModel.use24h.collectAsStateWithLifecycle()
    // Search once typing pauses, and off the main thread.
    val events by produceState(initialValue = emptyList<SportsEvent>(), query.trim(), known) {
        delay(250)
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            searchSportsEvents(known, query, System.currentTimeMillis())
        }
    }
    return SportsSearchResults(events, use24h) { ev ->
        SportsLaunch.openEvent(ev.id)
        onOpenSports()
    }
}

/** The Sports row in search, drawn like the Live TV and On Demand rows around it. */
@Composable
fun SportsSearchRow(
    results: SportsSearchResults,
    modifier: Modifier = Modifier,
    entryFocusRequester: FocusRequester? = null,
    upFocusRequester: FocusRequester? = null
) {
    if (results.events.isEmpty()) return
    SearchResultsRow(title = "Sports", modifier = modifier) {
        itemsIndexed(results.events, key = { _, e -> e.id }) { index, ev ->
            SportsSearchCard(
                ev, results.use24h,
                modifier = Modifier
                    .then(if (index == 0 && entryFocusRequester != null) Modifier.focusRequester(entryFocusRequester) else Modifier)
                    .focusProperties { if (upFocusRequester != null) up = upFocusRequester },
                onClick = { results.open(ev) }
            )
        }
    }
}

@Composable
private fun SportsSearchCard(ev: SportsEvent, use24h: Boolean, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val league = SportsCatalog.league(ev.leagueId)
    val sides = ev.sides
    val headline = if (sides.size == 2 && league != null) ev.ordered(league.sport).joinToString(" v ") { it.team.name } else ev.title
    val detail = when (ev.state) {
        GameState.LIVE -> listOfNotNull("LIVE", ev.status, scoreLine(ev)).joinToString(" · ")
        GameState.POST -> listOfNotNull(scoreLine(ev), ev.status ?: "Final").joinToString(" · ")
        else -> startText(ev, use24h)
    }
    Column(
        modifier
            .width(260.dp)
            .background(SportsLook.Card, SportsLook.Shape)
            .border(if (focused) 2.dp else 1.dp, if (focused) SportsLook.Flash else SportsLook.Border, SportsLook.Shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        LiveText(league?.name.orEmpty(), color = SportsLook.Dim, size = 11.sp, weight = FontWeight.Bold)
        LiveText(headline, color = androidx.compose.ui.graphics.Color.White, size = 15.sp, weight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
        LiveText(
            detail,
            color = if (ev.state == GameState.LIVE) SportsLook.Live else SportsLook.Dim,
            size = 12.sp,
            weight = if (ev.state == GameState.LIVE) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

private fun scoreLine(ev: SportsEvent): String? {
    val league = SportsCatalog.league(ev.leagueId) ?: return null
    if (!ev.hasScore) return null
    return ev.ordered(league.sport).joinToString("-") { it.score.orEmpty() }
}

private fun startText(ev: SportsEvent, use24h: Boolean): String {
    val day = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(ev.startMs))
    if (!ev.hasTime) return day
    val time = SimpleDateFormat(if (use24h) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date(ev.startMs))
    return "$day · $time"
}
