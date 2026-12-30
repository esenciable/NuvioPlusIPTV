package com.nuvio.tv.livetv.sports

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A network's color when it has no channel logo to show yet — stable per name, not random. */
private val NETWORK_PALETTE = listOf(
    0xFF2563EB, 0xFF059669, 0xFFDC2626, 0xFF7C3AED, 0xFFD97706, 0xFF0891B2, 0xFFBE185D, 0xFF4D7C0F
).map { Color(it) }

private fun networkColor(name: String): Color =
    NETWORK_PALETTE[kotlin.math.abs(name.hashCode()) % NETWORK_PALETTE.size]

/** The network's mark: a matched channel's own logo, or an initials tile in a color stable to its name. */
@Composable
private fun NetworkMark(network: SportsNetwork, channel: LiveChannel?, size: Dp) {
    val logo = channel?.logo
    if (logo != null) {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size * 0.22f)).background(Color.White.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center
        ) { AsyncImage(model = logo, contentDescription = network.name, contentScale = ContentScale.Fit, modifier = Modifier.size(size * 0.82f)) }
    } else {
        val initials = network.name.split(" ").filter { it.isNotBlank() }.take(2).map { it.first().uppercaseChar() }.joinToString("")
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size * 0.22f)).background(networkColor(network.name))
                .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(size * 0.22f)),
            contentAlignment = Alignment.Center
        ) { LiveText(initials.ifBlank { "TV" }, color = Color.White, size = (size.value * 0.3f).sp, weight = FontWeight.Black) }
    }
}

/*
 * The Competitions, League Networks and Tables tabs.
 */

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabCard(
    title: String,
    line: String,
    accent: Color,
    modifier: Modifier = Modifier,
    mark: (@Composable () -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .height(76.dp)
            .sportsFrame(focused, false, accent, radius = 14.dp, background = accent.copy(alpha = 0.16f).compositeOver(SportsLook.Card))
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(4.dp).height(44.dp).clip(RoundedCornerShape(2.dp)).background(accent))
        Spacer(Modifier.width(10.dp))
        if (mark != null) {
            mark()
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            LiveText(title, color = Color.White, size = 14.sp, weight = FontWeight.Black, maxLines = 2)
            LiveText(line, color = SportsLook.Dim, size = 11.sp, maxLines = 1)
        }
    }
}

/** Every competition on for your region: OK opens its fixtures, hold OK follows it. */
@Composable
internal fun CompetitionsPage(
    leagues: List<League>,
    events: List<SportsEvent>,
    follows: SportsFollows,
    now: Long,
    use24h: Boolean,
    first: FocusRequester,
    modifier: Modifier,
    onOpen: (League) -> Unit,
    onFollow: (League) -> Unit
) {
    val byLeague = remember(events) { events.groupBy { it.leagueId } }
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = modifier,
        contentPadding = PaddingValues(6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(leagues, key = { it.id }) { league ->
            val games = byLeague[league.id].orEmpty()
            val live = games.count { it.state == GameState.LIVE }
            val next = games.filter { it.state == GameState.PRE && it.startMs >= now }.minByOrNull { it.startMs }
            val status = when {
                live > 0 -> "$live live now"
                next != null -> "Next: " + dayWord(next.startMs, now) + if (next.hasTime) " " + clock(next.startMs, use24h) else ""
                else -> "No games coming up"
            }
            TabCard(
                title = (if (league.id in follows.leagues) "★ " else "") + league.name,
                line = status,
                accent = SportsLook.CompsTeal,
                modifier = if (league.id == leagues.firstOrNull()?.id) Modifier.focusRequester(first) else Modifier,
                mark = { LeagueMark(league, 30.dp) },
                onLongClick = { onFollow(league) },
                onClick = { onOpen(league) }
            )
        }
    }
}

/** League and sport channels, found by name in your playlists. */
@Composable
internal fun NetworksPage(
    channels: List<LiveChannel>,
    first: FocusRequester,
    modifier: Modifier,
    requesterFor: (String) -> FocusRequester,
    onPlay: (SportsNetwork, LiveChannel) -> Unit
) {
    val found by produceState<Map<String, List<LiveChannel>>?>(null, channels) {
        value = withContext(Dispatchers.Default) { networkChannels(SPORTS_NETWORKS, channels) }
    }
    var choosing by remember { mutableStateOf<SportsNetwork?>(null) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = modifier,
        contentPadding = PaddingValues(6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SPORTS_NETWORKS.groupBy { it.region }.forEach { (region, networks) ->
            item(key = region, span = { GridItemSpan(maxLineSpan) }) { SectionHeader(region.uppercase(), color = SportsLook.NetsBlue) }
            items(networks, key = { it.name }) { network ->
                val mine = found?.get(network.name).orEmpty()
                TabCard(
                    title = network.name,
                    line = when {
                        found == null -> "Looking through your channels…"
                        mine.isEmpty() -> "Not found in your playlist"
                        mine.size == 1 -> mine.first().name
                        else -> "${mine.size} channels"
                    },
                    accent = SportsLook.NetsBlue,
                    modifier = (if (network == SPORTS_NETWORKS.first()) Modifier.focusRequester(first) else Modifier)
                        .focusRequester(requesterFor(NETWORK_RETURN + network.name)),
                    mark = { NetworkMark(network, mine.firstOrNull(), 30.dp) },
                    onClick = {
                        when {
                            mine.size == 1 -> onPlay(network, mine.first())
                            mine.size > 1 -> choosing = network
                        }
                    }
                )
            }
        }
    }
    choosing?.let { network ->
        val options = found?.get(network.name).orEmpty()
        val top = remember(network) { FocusRequester() }
        SportsDialog(onDismiss = { choosing = null }, width = 520.dp) {
            LiveText(network.name, size = 18.sp, weight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.heightIn(max = 300.dp)) {
                items(options, key = { it.key }) { channel ->
                    SportsMenuRow(
                        channel.name,
                        if (channel.key == options.firstOrNull()?.key) Modifier.focusRequester(top) else Modifier,
                        detail = channel.sourceName
                    ) {
                        choosing = null
                        onPlay(network, channel)
                    }
                }
            }
        }
        LaunchedEffect(network) { delay(80); runCatching { top.requestFocus() } }
    }
}

/** League tables. */
@Composable
internal fun TablesPage(
    leagues: List<League>,
    first: FocusRequester,
    modifier: Modifier,
    loadForm: suspend (League, String) -> List<Char>,
    load: suspend (League) -> List<LeagueTable>?
) {
    var picked by remember { mutableStateOf<String?>(null) }
    val league = leagues.firstOrNull { it.id == picked } ?: leagues.firstOrNull()
    // The pair says which league the answer is for; null tables: it couldn't be fetched.
    val answer by produceState<Pair<String, List<LeagueTable>?>?>(null, league?.id) {
        val l = league ?: return@produceState
        value = l.id to load(l)
    }
    Column(modifier) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(4.dp)) {
            items(leagues, key = { it.id }) { l ->
                FilterIcon(
                    l.sport.icon, l.name, selected = l.id == league?.id,
                    modifier = if (l.id == leagues.firstOrNull()?.id) Modifier.focusRequester(first) else Modifier,
                    withLabel = true
                ) { picked = l.id }
            }
        }
        val current = answer?.takeIf { it.first == league?.id }
        val tables = current?.second
        when {
            league == null -> LiveText("No leagues to show.", color = SportsLook.Dim, size = 12.sp)
            current == null -> LiveText("Loading the table…", color = SportsLook.Dim, size = 12.sp)
            tables == null -> LiveText("Couldn't get this table. Try again later.", color = SportsLook.Dim, size = 12.sp)
            tables.isEmpty() -> LiveText("No table for this competition.", color = SportsLook.Dim, size = 12.sp)
            else -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)) {
                tables.forEach { table ->
                    item { TableHeading(table) }
                    items(table.lines) { line -> TableRowLine(line, league) { loadForm(league, it) } }
                }
            }
        }
    }
}

@Composable
private fun TableHeading(table: LeagueTable) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        LiveText(table.name, color = SportsLook.TablesViolet, size = 11.sp, weight = FontWeight.Black, modifier = Modifier.weight(1f))
        table.columns.forEach { LiveText(it, color = SportsLook.TablesViolet, size = 11.sp, weight = FontWeight.Black, modifier = Modifier.width(52.dp), align = TextAlign.End) }
    }
}

/** ESPN's zone color ("027b30", no '#') as a Compose [Color], or null if there isn't one or it won't parse. */
private fun zoneColor(hex: String?): Color? {
    val h = hex?.trim()?.removePrefix("#") ?: return null
    if (h.length != 6 || !h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
    return runCatching { Color(0xFF000000 or h.toLong(16)) }.getOrNull()
}

/** Highlightable, so the remote can scroll the table. */
@Composable
private fun TableRowLine(line: TableLine, league: League, loadForm: suspend (String) -> List<Char>) {
    var focused by remember { mutableStateOf(false) }
    val zone = remember(line.zoneColor) { zoneColor(line.zoneColor) }
    // Loaded only for rows on screen, since a lazy list composes just the visible ones.
    val form by produceState<List<Char>>(emptyList(), line.teamId, league.id) {
        if (line.teamId.isNotEmpty()) value = loadForm(line.teamId)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(if (focused) Color.White.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(6.dp))
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // The promotion/Europe/relegation stripe real tables show — ESPN's own color for this
        // row's zone (blank gap for an unzoned row, so columns still line up).
        Box(
            Modifier
                .width(4.dp).height(18.dp).clip(RoundedCornerShape(2.dp))
                .background(zone ?: Color.Transparent)
        )
        Spacer(Modifier.width(8.dp))
        LiveText("${line.position}", color = SportsLook.Dim, size = 13.sp, modifier = Modifier.width(26.dp))
        LiveText(line.team, color = Color.White, size = 13.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
        FormDots(form)
        line.values.forEach { LiveText(it, color = Color.White, size = 13.sp, modifier = Modifier.width(52.dp), align = TextAlign.End) }
    }
}

/** The last results, oldest to newest: green win, grey draw, red loss. Always five slots wide so rows line up. */
@Composable
private fun FormDots(form: List<Char>) {
    Row(Modifier.width(76.dp).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(5) { i ->
            val result = form.getOrNull(form.size - 5 + i)
            val color = when (result) {
                'W' -> Color(0xFF2ECC71)
                'D' -> Color(0xFF8A93A6)
                'L' -> Color(0xFFE5484D)
                else -> Color.White.copy(alpha = 0.08f)
            }
            Box(Modifier.size(8.dp).background(color, CircleShape))
        }
    }
}
