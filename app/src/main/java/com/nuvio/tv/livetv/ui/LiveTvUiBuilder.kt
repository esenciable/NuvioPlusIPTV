package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.model.ChannelGroup
import com.nuvio.tv.livetv.model.ChannelSort
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState

/** The parts of the saved user state that [buildUi] reads; keep in step with it. */
internal fun sameForLiveTvLists(a: LiveUserState, b: LiveUserState): Boolean =
    a.favorites == b.favorites && a.recent == b.recent &&
        a.hiddenChannels == b.hiddenChannels && a.hiddenGroups == b.hiddenGroups &&
        a.lockedGroups == b.lockedGroups && a.customGroups == b.customGroups &&
        a.channelOrder == b.channelOrder && a.groupOrder == b.groupOrder &&
        a.channelCopies == b.channelCopies

/**
 * The guide's groups, selected group, and channel list for one screen (the guide itself, or
 * Multiview's channel picker) — same visibility, order, and locking rules either way.
 *
 * Moved out of [LiveTvViewModel] (where it was a private member) so Multiview's picker can call
 * the exact function the guide uses, instead of a second copy that could drift from it. The body
 * is unchanged from there — it never read anything but its own parameters, so the move changes
 * nothing about how the guide behaves.
 */
internal fun buildUi(
    channels: List<LiveChannel>,
    user: LiveUserState,
    s: LiveTvSettings,
    groupIdRaw: String?,
    query: String,
    hasSrc: Boolean,
    /**
     * Home row: the asked-for group or nothing. Favorites / Recently watched work even when
     * hidden from the guide's group list, and a group that's gone shows no channels instead
     * of falling back to All channels (thousands of cards on the home screen).
     */
    exactGroup: Boolean = false
): LiveTvUiState {
    val shown = channels.filter { it.key !in user.hiddenChannels && it.groupId !in user.hiddenGroups }
    // Parental controls: channels in locked groups stay out of every list until unlocked.
    val lockedIds = HashSet<String>()
    shown.distinctBy { it.groupId }.forEach { c ->
        if (com.nuvio.tv.livetv.parental.ParentalControls.isLocked(c.groupId, c.group, s, user.lockedGroups)) lockedIds += c.groupId
    }
    user.customGroups.forEach { g ->
        if (com.nuvio.tv.livetv.parental.ParentalControls.isLocked(g.id, g.name, s, user.lockedGroups)) lockedIds += g.id
    }
    val visible = shown.filter { it.groupId !in lockedIds }
    val byKey = visible.associateBy { it.key }
    val favorites = user.favorites.mapNotNull { byKey[it] }
    val recent = user.recent.mapNotNull { byKey[it] }

    fun sorted(list: List<LiveChannel>): List<LiveChannel> = when (s.channelSort) {
        ChannelSort.PLAYLIST -> list
        ChannelSort.NUMBER -> list.sortedBy { it.number }
        ChannelSort.NAME -> list.sortedBy { it.name.lowercase() }
    }

    /** Your order from "Reorder channels" wins; channels you haven't placed follow as sorted. */
    fun ordered(groupId: String, list: List<LiveChannel>): List<LiveChannel> {
        val order = user.channelOrder[groupId] ?: return sorted(list)
        val byKeyHere = list.associateBy { it.key }
        val placed = order.mapNotNull { byKeyHere[it] }
        val placedKeys = placed.mapTo(HashSet()) { it.key }
        return placed + sorted(list.filter { it.key !in placedKeys })
    }

    /** A playlist group's own channels plus channels copied into it. */
    fun groupChannels(groupId: String): List<LiveChannel> {
        val own = visible.filter { it.groupId == groupId }
        val ownKeys = own.mapTo(HashSet()) { it.key }
        val copies = user.channelCopies[groupId].orEmpty().mapNotNull { byKey[it] }.filter { it.key !in ownKeys }
        return own + copies
    }

    val groups = mutableListOf<ChannelGroup>()
    groups += ChannelGroup(ChannelGroup.SEARCH, "Search", 0, special = true)
    if (s.showFavoritesGroup) groups += ChannelGroup(ChannelGroup.FAVORITES, "Favorites", favorites.size, special = true)
    if (s.showRecentGroup) groups += ChannelGroup(ChannelGroup.RECENT, "Recently watched", recent.size, special = true)
    if (s.showAllChannelsGroup) groups += ChannelGroup(ChannelGroup.ALL, "All channels", visible.size, special = true)

    // Your own groups first, then the playlist's groups, then the saved order on top.
    val regular = mutableListOf<ChannelGroup>()
    val custom = user.customGroups
        .filter { it.id !in user.hiddenGroups }
        .map { g -> ChannelGroup(g.id, g.name, g.channelKeys.count { it in byKey }, locked = g.id in lockedIds) }
    regular += custom
    val playlistGroups = LinkedHashMap<String, Pair<String, Int>>()
    shown.forEach { c ->
        val cur = playlistGroups[c.groupId]
        playlistGroups[c.groupId] = (cur?.first ?: c.group) to ((cur?.second ?: 0) + 1)
    }
    val groupSource = HashMap<String, String>()
    shown.forEach { c -> groupSource.putIfAbsent(c.groupId, c.sourceId) }
    playlistGroups.forEach { (id, v) ->
        val copied = user.channelCopies[id].orEmpty().count { k -> byKey[k]?.let { it.groupId != id } == true }
        regular += ChannelGroup(id, v.first, v.second + copied, sourceId = groupSource[id], locked = id in lockedIds)
    }
    val orderIndex = user.groupOrder.withIndex().associate { (i, id) -> id to i }
    // Playlists in their own order (your own groups first), for keeping each playlist's
    // groups together when sorting by name.
    val playlistIndex = HashMap<String, Int>().also { m -> shown.forEach { c -> m.putIfAbsent(c.sourceId, m.size) } }
    val orderedRegular = when (s.groupSort) {
        // As the playlist lists them (your own groups first).
        "playlist" -> regular
        // A–Z, kept per playlist when playlist headings are on.
        "name" -> regular.sortedWith(
            compareBy<ChannelGroup>(
                { g -> if (g.sourceId == null) -1 else if (s.groupPlaylistHeadings) playlistIndex[g.sourceId] ?: Int.MAX_VALUE else 0 },
                { g -> g.title.lowercase() }
            )
        )
        // Your order (Reorder groups), playlist order for anything not moved.
        else -> regular.withIndex()
            .sortedWith(compareBy<IndexedValue<ChannelGroup>>({ orderIndex[it.value.id] ?: Int.MAX_VALUE }, { it.index }))
            .map { it.value }
    }
    groups += orderedRegular

    val defaultGroupId = when {
        s.showAllChannelsGroup -> ChannelGroup.ALL
        orderedRegular.isNotEmpty() -> orderedRegular.first().id
        s.showFavoritesGroup -> ChannelGroup.FAVORITES
        else -> ChannelGroup.ALL
    }
    val groupId = if (exactGroup) groupIdRaw ?: "" else groupIdRaw?.takeIf { id -> groups.any { it.id == id } } ?: defaultGroupId
    val rawList = when {
        groupId == ChannelGroup.ALL && s.showAllChannelsGroup -> ordered(ChannelGroup.ALL, visible)
        // "Playlist order" keeps your own order here; Number / Name sort these too.
        groupId == ChannelGroup.FAVORITES -> sorted(favorites)
        groupId == ChannelGroup.RECENT -> recent
        groupId == ChannelGroup.SEARCH -> {
            val q = query.trim()
            if (q.isEmpty()) emptyList() else sorted(visible.filter {
                it.name.contains(q, ignoreCase = true) || it.number.toString() == q
            })
        }
        groupId in lockedIds -> emptyList()
        groupId.startsWith(ChannelGroup.CUSTOM_PREFIX) ->
            sorted(user.customGroups.firstOrNull { it.id == groupId }?.channelKeys?.mapNotNull { byKey[it] }.orEmpty())
        else -> ordered(groupId, groupChannels(groupId)).distinctBy { it.key }
    }
    // TiviMate's number override: 1, 2, 3… in the order the group shows them.
    val list = if (s.sequentialNumbers && groupId != ChannelGroup.SEARCH) {
        rawList.mapIndexed { i, c -> c.copy(number = i + 1) }
    } else rawList
    return LiveTvUiState(
        groups = groups,
        selectedGroupId = groupId,
        channels = list,
        allVisibleChannels = sorted(visible),
        hasSources = hasSrc,
        searchQuery = query,
        orderableGroupIds = orderedRegular.map { it.id },
        customGroups = custom,
        defaultGroupId = defaultGroupId
    )
}
