package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.sports.League
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsSettings
import com.nuvio.tv.livetv.sports.SportsViewModel
import com.nuvio.tv.livetv.ui.LiveDialog
import com.nuvio.tv.livetv.ui.LiveFocusRow
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.livetv.ui.MenuItem
import com.nuvio.tv.livetv.ui.focusedTextColor
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

private val REMIND_TIMES = listOf(0, 5, 10, 15, 30, 60)

private val LANGUAGES = listOf(
    "" to "No preference", "en" to "English", "de" to "German", "fr" to "French", "es" to "Spanish",
    "it" to "Italian", "nl" to "Dutch", "pt" to "Portuguese", "tr" to "Turkish", "ar" to "Arabic", "pl" to "Polish"
)

private fun languageLabel(code: String): String = LANGUAGES.firstOrNull { it.first == code }?.second ?: "No preference"

private fun remindLabel(m: Int): String = if (m <= 0) "When it starts" else "$m minutes before"

/** Sports, in Nuvio's settings (next to Live TV). */
@Composable
fun SportsSettingsContent(
    onOpenTeams: () -> Unit = {},
    initialFocusRequester: FocusRequester? = null,
    viewModel: SportsViewModel = hiltViewModel()
) {
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val f by viewModel.follows.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<String?>(null) }
    fun update(t: (SportsSettings) -> SportsSettings) = viewModel.repo.updateSettings(t)
    val region = SportsCatalog.regionOf(s)
    val shownCount = SportsCatalog.leagues.count { SportsCatalog.shown(it, s) }
    val fixes = s.networkChannels.size + s.eventChannels.size + s.blocked.size

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        SettingsDetailHeader(
            title = "Sports",
            subtitle = "Scores and schedules, and which of your channels show each game"
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            item(key = "teams") {
                SettingsGroupCard(title = "Your Teams") {
                    val names = (f.teams.map { it.name } + f.pins.mapNotNull { SportsCatalog.league(it)?.name } + f.words.map { "\"$it\"" })
                    SettingsActionRow(
                        title = "Teams and Leagues I Follow",
                        subtitle = if (names.isEmpty()) "Nothing yet. Follow teams and leagues to see them on My Sports."
                        else names.take(6).joinToString(", ") + if (names.size > 6) " and ${names.size - 6} more" else "",
                        value = if (names.isEmpty()) null else names.size.toString(),
                        leadingIcon = Icons.Default.Star,
                        onClick = onOpenTeams,
                        modifier = if (initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester) else Modifier
                    )
                    SettingsActionRow(
                        title = "Arrange My Sports",
                        subtitle = "The order of your teams' and leagues' rows on My Sports",
                        leadingIcon = Icons.Default.Tune,
                        onClick = { com.nuvio.tv.livetv.sports.SportsLaunch.openArrange(); onOpenTeams() }
                    )
                    SettingsActionRow(
                        title = "Your Region",
                        subtitle = "All Events shows your region's leagues, plus anything you follow",
                        value = SportsCatalog.regionName(region) + if (s.region.isBlank()) " (this TV)" else "",
                        leadingIcon = Icons.Default.Public,
                        onClick = { dialog = "region" }
                    )
                    SettingsToggleRow(
                        "Show Sports in the Side Menu",
                        "Off: the Sports page, reminders and scores on the info bar are all switched off",
                        s.showInSidebar,
                        { update { it.copy(showInSidebar = !it.showInSidebar) } }
                    )
                }
            }
            item(key = "watching") {
                SettingsGroupCard(title = "Watching") {
                    SettingsToggleRow(
                        "Hide Scores",
                        "For when you're watching on catch-up or later. Games show who's playing and when, but not the score",
                        s.hideScores,
                        { update { it.copy(hideScores = !it.hideScores) } }
                    )
                    SettingsToggleRow(
                        "Score on the Info Bar",
                        "Shows the live score on Live TV's info bar while you watch a game",
                        s.scoreOnInfoBar,
                        { update { it.copy(scoreOnInfoBar = !it.scoreOnInfoBar) } }
                    )
                    SettingsToggleRow(
                        "Classic Match Cards",
                        "Match lists use the cards with full team colour bands. Off: the time in team colours on the left, and the channel underneath. My Sports rows always use the colour bands",
                        s.classicSmallCards,
                        { update { it.copy(classicSmallCards = !it.classicSmallCards) } }
                    )
                    SettingsToggleRow(
                        "Video Window in Sports",
                        "Games play in a window on the Sports page while you browse. Off: games open full screen, and the page uses the whole width",
                        s.videoWindow,
                        { update { it.copy(videoWindow = !it.videoWindow) } }
                    )
                    SettingsToggleRow(
                        "Only Games on My Channels",
                        "Leaves out games none of your channels show. Games of teams you follow always show",
                        s.onlyOnMyChannels,
                        { update { it.copy(onlyOnMyChannels = !it.onlyOnMyChannels) } }
                    )
                    SettingsActionRow(
                        title = "Preferred Language",
                        subtitle = "Channels that look like they're in this language are listed first for each game. Others stay in the list",
                        value = languageLabel(s.language),
                        leadingIcon = Icons.Default.Notifications,
                        onClick = { dialog = "language" }
                    )
                    SettingsToggleRow(
                        "Best Channel First",
                        "Puts 4K and FHD channels at the top of each game's list, then the rest",
                        s.bestChannelFirst,
                        { update { it.copy(bestChannelFirst = !it.bestChannelFirst) } }
                    )
                }
            }
            item(key = "reminders") {
                SettingsGroupCard(title = "Reminders") {
                    SettingsToggleRow(
                        "Remind Me About My Teams",
                        "A message before your teams play, with a button to watch. Games you set a reminder on are always reminded",
                        s.remindMyTeams,
                        { update { it.copy(remindMyTeams = !it.remindMyTeams) } }
                    )
                    SettingsActionRow(
                        title = "How Early",
                        subtitle = "When the reminder comes up",
                        value = remindLabel(s.remindMinutes),
                        leadingIcon = Icons.Default.Notifications,
                        onClick = { dialog = "remind" }
                    )
                    SettingsToggleRow(
                        "Switch to the Game Automatically",
                        "When a reminder goes off, Nuvio switches to the game a minute before it starts (with 10 seconds to cancel). Only while Nuvio is open. Each game's own choice on its page comes first",
                        s.autoSwitch,
                        { update { it.copy(autoSwitch = !it.autoSwitch) } }
                    )
                    SettingsToggleRow(
                        "Scoring Alerts for My Teams",
                        "A small card in the corner when one of your teams scores, wherever you are in the app",
                        s.scoringAlerts,
                        { update { it.copy(scoringAlerts = !it.scoringAlerts) } }
                    )
                }
            }
            item(key = "channels") {
                SettingsGroupCard(title = "Channels") {
                    SettingsActionRow(
                        title = "Find Channels Again",
                        subtitle = "Looks through your channels and guide for today's games now",
                        leadingIcon = Icons.Default.Refresh,
                        onClick = { viewModel.repo.refreshNow(); LiveTvNotice.show("Updating Sports…") }
                    )
                    SettingsActionRow(
                        title = "Channel Rules",
                        subtitle = "Your own file of \"usually shown on\" channels, for when nothing else can find one",
                        value = if (s.broadcastRulesUrl.isBlank()) "Built-in only" else "Your file",
                        leadingIcon = Icons.Default.LiveTv,
                        onClick = { dialog = "rules" }
                    )
                    SettingsActionRow(
                        title = "Forget My Channel Fixes",
                        subtitle = "Channels you picked (or took off) with Fix Channel, including the ones used for whole networks",
                        value = if (fixes == 0) "None" else fixes.toString(),
                        leadingIcon = Icons.Default.LiveTv,
                        enabled = fixes > 0,
                        onClick = { dialog = "clear" }
                    )
                }
            }
            item(key = "about") {
                Text(
                    text = "Scores, schedules, team logos and colors come from ESPN's free public feed. " +
                        "Some event dates come from sporting-events.org, and the wrestling schedule and logos from TheSportsDB. " +
                        "Darts, snooker, rugby and other sports they don't cover are found in your own TV guide.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextTertiary,
                    modifier = Modifier.padding(start = NuvioTheme.spacing.lg, end = NuvioTheme.spacing.lg)
                )
            }
        }
    }

    val close: () -> Unit = { dialog = null }
    when (dialog) {
        "region" -> SettingsSingleChoiceDialog(
            title = "Your region",
            options = listOf(SettingsPickerOption("", "Same as this TV (${SportsCatalog.regionName(SportsCatalog.deviceRegion())})")) +
                SportsCatalog.regions.map { SettingsPickerOption(it.first, it.second) },
            selectedValue = s.region,
            onOptionSelected = { v -> update { it.copy(region = v) }; close() },
            onDismiss = close
        )
        "language" -> SettingsSingleChoiceDialog(
            title = "Preferred language",
            options = LANGUAGES.map { SettingsPickerOption(it.first, it.second) },
            selectedValue = s.language,
            onOptionSelected = { v -> update { it.copy(language = v) }; close() },
            onDismiss = close
        )
        "remind" -> SettingsSingleChoiceDialog(
            title = "Remind me",
            options = REMIND_TIMES.map { SettingsPickerOption(it, remindLabel(it)) },
            selectedValue = s.remindMinutes,
            onOptionSelected = { v -> update { it.copy(remindMinutes = v) }; close() },
            onDismiss = close
        )
        "leagues" -> LeaguesDialog(s, onToggle = { l -> update { cur -> toggleShown(l, cur) } }, onDismiss = close)
        "rules" -> com.nuvio.tv.livetv.ui.TextInputDialog(
            title = "Channel rules file (optional)",
            initial = s.broadcastRulesUrl,
            hint = "https://…/channel-rules.json",
            confirmLabel = "Save",
            onDismiss = close,
            onConfirm = { v -> update { it.copy(broadcastRulesUrl = v.trim()) }; close() }
        )
        "clear" -> {
            val first = remember { FocusRequester() }
            LiveDialog(onDismiss = close, width = 480.dp) {
                LiveText("Forget your channel fixes?", size = 20.sp, weight = FontWeight.Bold)
                LiveText(
                    "Sports goes back to finding channels by itself. Your teams and settings stay.",
                    color = NuvioTheme.colors.TextSecondary, size = 13.sp, maxLines = 3
                )
                Spacer(Modifier.height(12.dp))
                MenuItem("Forget Them", Modifier.focusRequester(first)) { viewModel.repo.clearFixes(); close() }
                MenuItem("Cancel") { close() }
            }
            LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
        }
    }
}

/** Shown leagues: in-region ones are taken off by id; ones from elsewhere are added with "+id". */
private fun toggleShown(l: League, s: SportsSettings): SportsSettings {
    val inRegion = SportsCatalog.regionOf(s) in l.regions
    val shown = SportsCatalog.shown(l, s)
    val set = s.hiddenLeagues.toMutableSet()
    if (shown) {
        set.remove("+${l.id}")
        if (inRegion) set.add(l.id)
    } else {
        set.remove(l.id)
        if (!inRegion) set.add("+${l.id}")
    }
    return s.copy(hiddenLeagues = set)
}

@Composable
private fun LeaguesDialog(s: SportsSettings, onToggle: (League) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    val leagues = remember(s.region) { SportsCatalog.ordered(s) }
    LiveDialog(onDismiss = onDismiss, width = 620.dp) {
        LiveText("Leagues on the Sports page", size = 20.sp, weight = FontWeight.Bold)
        LiveText(
            "OK turns one on or off. Leagues you follow a team in always show.",
            color = NuvioTheme.colors.TextSecondary, size = 13.sp
        )
        Spacer(Modifier.height(10.dp))
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(leagues, key = { it.id }) { l ->
                val on = SportsCatalog.shown(l, s)
                LiveFocusRow(
                    modifier = (if (l == leagues.first()) Modifier.focusRequester(first) else Modifier).fillMaxWidth(),
                    onClick = { onToggle(l) }
                ) { focused ->
                    LiveText(if (on) "✓" else " ", color = focusedTextColor(focused), size = 16.sp, weight = FontWeight.Bold)
                    LiveText("${l.sport.icon}  ${l.name}", color = focusedTextColor(focused), size = 15.sp, modifier = Modifier.weight(1f))
                    LiveText(
                        if (l.guideOnly) "From your guide" else l.sport.label,
                        color = if (focused) focusedTextColor(true) else NuvioTheme.colors.TextSecondary, size = 12.sp
                    )
                }
            }
        }
    }
    LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
}
