package com.nuvio.tv.livetv.sports

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.livetv.ui.formatClock

/**
 * The small match card: the time or game clock in a block of the two teams' colours on the left,
 * the teams and score beside it, and the competition and channel underneath. The same size as
 * the classic card it replaces: full width in a list.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TimeBlockCard(
    ev: SportsEvent,
    follows: SportsFollows,
    now: Long,
    use24h: Boolean,
    hideScores: Boolean,
    playing: Boolean,
    channel: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    val look = if (sides.size != 2) eventLook(ev, league) else null
    val showScore = ev.hasScore && !hideScores
    Row(
        modifier
            .then(Modifier.fillMaxWidth().height(86.dp))
            .sportsFrame(focused, look?.premium == true, Color(0xFFFFCE54), radius = 12.dp)
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        // The block: home colour on top, away below, darkened so white text reads on any of them.
        Box(Modifier.width(76.dp).fillMaxHeight()) {
            Column(Modifier.fillMaxSize()) {
                val colours = if (look != null) listOf(look.color, look.color) else sides.map { teamColor(it.team) }
                colours.forEachIndexed { i, c ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.35f)))
                    Box(Modifier.fillMaxWidth().weight(1f).background(bandColor(c)))
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)))
            Column(
                Modifier.fillMaxSize().padding(horizontal = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                val time = if (ev.hasTime) formatClock(ev.startMs, use24h) else startLabel(ev, use24h)
                val (top, under) = when (ev.state) {
                    GameState.LIVE -> {
                        val clock = if (showScore) ev.status else null
                        (clock ?: time) to "LIVE"
                    }
                    GameState.POST -> (ev.status?.takeIf { it.length <= 6 } ?: "Final") to dayWord(ev.startMs, now)
                    GameState.OFF -> "OFF" to (ev.status ?: "Postponed")
                    GameState.PRE -> {
                        val soon = ev.hasTime && ev.startMs - now < 6 * 3_600_000L
                        time to if (soon) untilLabel(ev.startMs, now, Long.MAX_VALUE) else dayWord(ev.startMs, now)
                    }
                }
                val long = top.length > 5
                LiveText(top, color = Color.White, size = if (long) 13.sp else 18.sp, weight = FontWeight.Black, maxLines = if (long) 2 else 1, align = TextAlign.Center)
                LiveText(under, color = Color.White, size = 10.sp, weight = FontWeight.Bold, align = TextAlign.Center)
                if (playing) LiveText("\u25B6 PLAYING", color = Color.White, size = 8.sp, weight = FontWeight.Black)
                else if (isRecording(ev)) LiveText("\u25CF REC", color = Color.White, size = 8.sp, weight = FontWeight.Black)
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 11.dp, vertical = 5.dp)) {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                if (look == null) {
                    val lead = if (showScore) sides.maxByOrNull { it.score?.toDoubleOrNull() ?: 0.0 } else null
                    val tied = showScore && sides[0].score == sides[1].score
                    sides.forEach { side ->
                        val dim = showScore && !tied && side != lead
                        Row(Modifier.fillMaxWidth().height(27.dp), verticalAlignment = Alignment.CenterVertically) {
                            TeamLogo(side.team, 22.dp)
                            Spacer(Modifier.width(9.dp))
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                OneLine(side.team.name, Color.White.copy(alpha = if (dim) 0.75f else 1f), 15.sp, FontWeight.ExtraBold, Modifier.weight(1f, fill = false))
                                if (follows.followsTeam(ev.leagueId, side.team.id)) LiveText(" \u2605", color = Color(0xFFF5C400), size = 12.sp)
                            }
                            if (showScore) ScoreLabel(side.score.orEmpty(), dim, 20.sp)
                        }
                    }
                } else {
                    look.label?.let { LiveText(it, color = Color.White.copy(alpha = 0.7f), size = 8.sp, weight = FontWeight.Black) }
                    LiveText(look.headline, color = Color.White, size = 18.sp, weight = FontWeight.Black, marquee = focused)
                }
            }
            OneLine(
                // In a row the card is narrow: the channel matters more than the competition.
                listOfNotNull(league?.name, channel).joinToString("  \u00B7  "),
                Color(0xFFC3C8D4), 10.sp, FontWeight.SemiBold
            )
        }
    }
}
