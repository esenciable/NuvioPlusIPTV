package com.nuvio.tv.livetv.multiview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.livetv.data.EpgDatabase
import com.nuvio.tv.livetv.data.LiveTvChannelStore
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.ChannelGroup
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.parental.ParentalControls
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import com.nuvio.tv.livetv.ui.allowedLiveTvChannelsFlow
import com.nuvio.tv.livetv.ui.backupName
import com.nuvio.tv.livetv.ui.buildUi
import com.nuvio.tv.livetv.ui.sameForLiveTvLists
import com.nuvio.tv.livetv.ui.stationNote
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Picker permissions, intelligent-channel-switching ([backupFor]) and a small "on now" lookup from
 * the stored guide for the channels on screen; no guide loading, refresh loop, or single-player owner.
 *
 * Adapted from NuvioSportsPlus's `MultiviewViewModel`: that fork injects `LiveTvPlayerHooks` (which
 * held a precomputed `backupIndex`) and `WatchStatsRepository` (watch-time logging). Neither exists
 * in this app, so [backupFor] builds its own index locally here (the same grouping the single-player
 * guide's own `backupIndex` uses — see `LiveTvViewModel.kt`), and watch-stats logging is dropped
 * rather than stubbed, since it isn't a feature here at all.
 */
@HiltViewModel
class MultiviewViewModel @Inject constructor(
    channelStore: LiveTvChannelStore,
    val playback: LiveTvPlaybackController,
    profileManager: ProfileManager,
    repository: LiveTvRepository,
    private val guideDb: EpgDatabase,
    private val preferences: LiveTvPreferences,
) : ViewModel() {
    init {
        // A restored route may bypass both the guide and the optional Live TV startup preload.
        repository.ensureLoaded()
    }

    val activeProfileId: StateFlow<Int> = profileManager.activeProfileId

    // Keep this small policy snapshot current in the background for safe native resume.
    val allowedChannels: StateFlow<List<LiveChannel>> = allowedLiveTvChannelsFlow(
        channelStore.displayChannels, preferences.userState, preferences.settings,
    ).flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * The guide's chosen backdrop, so Multiview matches the Guide and Sports. The source fork reads
     * this from a `guideBackdrop` setting; this app's `LiveTvSettings` has no such field (no backdrop
     * picker exists in Settings → Live TV here), so it's a fixed "auto" rather than a wired read —
     * same fallback-to-constant pattern as every other setting this port found missing.
     */
    val backdrop: StateFlow<String> = kotlinx.coroutines.flow.MutableStateFlow("auto")

    /** The play bar's darkness ("Bar darkness"), which every panel over the video follows. */
    val panelBackground: StateFlow<String> = preferences.settings.map { it.panelBackground }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "darker")

    /** What the guide's lists are built from; the picker follows the guide's group and channel order. */
    private class PickerInput(val channels: List<LiveChannel>, val user: LiveUserState, val settings: LiveTvSettings)

    private val pickerInput: StateFlow<PickerInput?> = combine(
        channelStore.displayChannels,
        preferences.userState.distinctUntilChanged(::sameForLiveTvLists),
        preferences.settings,
        ParentalControls.unlocked,
    ) { channels, user, settings, _ ->
        // Favorites, Recently Watched and All channels are always offered here, even if hidden in the guide.
        PickerInput(channels, user, settings.copy(showFavoritesGroup = true, showRecentGroup = true, showAllChannelsGroup = true))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * The picker's groups in the guide's order: Favorites and Recently Watched, then your own and the
     * playlists' groups as "Reorder groups" set them (the provider's order for any you haven't placed).
     * Locked and empty groups are left out.
     */
    val pickerGroups: StateFlow<List<MultiviewGroup>> = pickerInput.filterNotNull().map { input ->
        val ui = buildUi(input.channels, input.user, input.settings, null, "", true)
        val allowed = allowedKeys(ui.allVisibleChannels)
        val sourceNames = HashMap<String, String>().also { m -> input.channels.forEach { m.putIfAbsent(it.sourceId, it.sourceName) } }
        ui.groups.asSequence()
            .filter { it.id != ChannelGroup.SEARCH && it.id != ChannelGroup.ALL && !it.locked }
            .map { g ->
                // Your own groups can hold channels from hidden playlist groups, which Multiview can't play.
                val count = if (g.id.startsWith(ChannelGroup.CUSTOM_PREFIX)) {
                    input.user.customGroups.firstOrNull { it.id == g.id }?.channelKeys?.distinct()?.count { it in allowed } ?: 0
                } else g.count
                MultiviewGroup(g.id, g.title, count, g.sourceId, g.sourceId?.let { sourceNames[it] })
            }
            .filter { it.count > 0 }
            .toList()
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** One group's channels (null = All channels) in the guide's order, including "Reorder channels". */
    suspend fun channelsIn(groupId: String?): List<MultiviewChannelOption> = withContext(Dispatchers.Default) {
        val input = pickerInput.value ?: return@withContext emptyList()
        val ui = buildUi(input.channels, input.user, input.settings, groupId ?: ChannelGroup.ALL, "", true, exactGroup = true)
        val allowed = allowedKeys(ui.allVisibleChannels)
        ui.channels.asSequence().filter { it.key in allowed }.distinctBy { it.key }
            .map { MultiviewChannelOption(it.key, it.name, it.number, it.group) }.toList()
    }

    private fun allowedKeys(visible: List<LiveChannel>): Set<String> = visible.mapTo(HashSet(visible.size)) { it.key }

    /**
     * Channels by "backup name" (see [backupName]), worked out off the main thread whenever the
     * list changes — same approach and same grouping the single-player guide uses in
     * `LiveTvViewModel.backupIndex`, so a pane recognizes exactly the channels the guide would offer
     * as a backup. Declared before use, filled in by the collector below.
     */
    @Volatile private var backupIndex: Map<String, List<LiveChannel>>? = null

    init {
        viewModelScope.launch(Dispatchers.Default) {
            channelStore.displayChannels.collect { list -> backupIndex = list.groupBy { backupName(it.name) } }
        }
    }

    /** The Live TV "Backup channel" setting — the same one the single-player guide follows. */
    val autoBackup: StateFlow<Boolean> = preferences.settings.map { it.autoBackupChannel }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /**
     * A copy of [failed] from another playlist (other playlists first), skipping [tried] — the pane
     * equivalent of the single-player guide's `switchToBackup`: same name ignoring quality notes,
     * never another local station, and never a locked group. Called from the pane's own error
     * handler once Task #9 wires Multiview's video windows in; adapted from NuvioSportsPlus's
     * `MultiviewViewModel.backupFor`, dropping only its sports-only "next stream of the same game"
     * branch (handled separately, at the UI layer, once games are wired in — this is the generic,
     * non-sports fallback every pane gets).
     */
    fun backupFor(failed: LiveChannel, tried: Set<String>): LiveChannel? {
        if (!autoBackup.value) return null
        val index = backupIndex ?: return null
        val name = backupName(failed.name)
        if (name.length < 2) return null
        val note = stationNote(failed.name)
        val s = pickerInput.value?.settings ?: return null
        val user = pickerInput.value?.user ?: return null
        return index[name].orEmpty().asSequence()
            .filter { it.key != failed.key && it.key !in tried }
            .filter { c -> val b = stationNote(c.name); note == null || b == null || note == b }
            .filter { !ParentalControls.isLocked(it.groupId, it.group, s, user.lockedGroups) }
            .sortedBy { if (it.sourceId != failed.sourceId) 0 else 1 }
            .firstOrNull()
    }

    val use24HourClock: StateFlow<Boolean> = preferences.settings.map { it.use24HourClock }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * "Keep list open when changing channel": the source fork reads this from an `overlayKeepOpen`
     * setting, which has no equivalent anywhere in this app's `LiveTvSettings` or Settings screen (confirmed
     * by search — this app never offered that toggle). Fixed to `false` (picker closes after a pick,
     * the same behavior the source fork defaults to) rather than inventing a new persisted setting on
     * the core single-player model; add a real toggle later if it's wanted.
     */
    val keepListOpen: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** The Live TV "Auto-reconnect" setting, for panes whose stream drops. */
    val autoReconnect: StateFlow<Boolean> = preferences.settings.map { it.autoReconnect }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** What's on now on each of these channels, read straight from the stored guide (no listings kept). */
    suspend fun nowOn(keys: Collection<String>): Map<String, EpgProgram> = withContext(Dispatchers.IO) {
        if (keys.isEmpty()) return@withContext emptyMap()
        val shift = preferences.settings.first().epgOffsetMinutes * 60_000L
        val now = System.currentTimeMillis()
        val listings = runCatching { guideDb.range(now - shift, now - shift + 60_000L, light = true, channels = keys) }
            .getOrDefault(emptyMap())
        buildMap {
            listings.forEach { (key, list) ->
                list.asSequence()
                    .map { p -> if (shift == 0L) p else p.copy(startMs = p.startMs + shift, stopMs = p.stopMs + shift) }
                    .firstOrNull { it.isLive(now) }
                    ?.let { put(key, it) }
            }
        }
    }
}
