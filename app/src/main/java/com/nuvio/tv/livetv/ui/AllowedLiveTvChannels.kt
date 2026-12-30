package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.model.ChannelSort
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.parental.ParentalControls
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The guide's own visibility rule (hidden channels, hidden groups, and parental-locked groups,
 * including custom groups), applied without building the guide's full [com.nuvio.tv.livetv.model.ChannelGroup]
 * list — multiview's channel picker needs the filtered, sorted list only, not the group metadata.
 *
 * Delegates to the real [buildUi] (the same function the guide itself calls) rather than
 * reimplementing its visibility rule a second time, so the two can't drift apart.
 */
internal fun allowedLiveTvChannels(
    channels: List<LiveChannel>,
    user: LiveUserState,
    settings: LiveTvSettings,
): List<LiveChannel> = buildUi(channels, user, settings, null, "", true).allVisibleChannels

/** The parts of [LiveUserState] and [LiveTvSettings] [allowedLiveTvChannels] actually reads. */
private data class AllowedChannelsInputs(
    val channels: List<LiveChannel>,
    val hiddenChannels: Set<String>,
    val hiddenGroups: Set<String>,
    val lockedGroups: Set<String>,
    val customGroups: List<com.nuvio.tv.livetv.model.CustomGroup>,
    val parentalPin: String,
    val lockAdultContent: Boolean,
    val channelSort: ChannelSort,
    val unlocked: Set<String>,
)

/**
 * A reactive [allowedLiveTvChannels], re-filtering only when a field it actually reads changes —
 * an unrelated settings or playback-state write (last channel, audio track, clock format…) emits
 * nothing new, even across a large channel list.
 */
internal fun allowedLiveTvChannelsFlow(
    channels: Flow<List<LiveChannel>>,
    user: Flow<LiveUserState>,
    settings: Flow<LiveTvSettings>,
) = kotlinx.coroutines.flow.combine(channels, user, settings, ParentalControls.unlocked) { c, u, s, unlocked ->
    AllowedChannelsInputs(c, u.hiddenChannels, u.hiddenGroups, u.lockedGroups, u.customGroups, s.parentalPin, s.lockAdultContent, s.channelSort, unlocked)
}.distinctUntilChanged().map { inputs ->
    allowedLiveTvChannels(
        inputs.channels,
        LiveUserState(hiddenChannels = inputs.hiddenChannels, hiddenGroups = inputs.hiddenGroups, lockedGroups = inputs.lockedGroups, customGroups = inputs.customGroups),
        LiveTvSettings(parentalPin = inputs.parentalPin, lockAdultContent = inputs.lockAdultContent, channelSort = inputs.channelSort),
    )
}
