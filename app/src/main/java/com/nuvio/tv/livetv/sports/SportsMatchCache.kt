package com.nuvio.tv.livetv.sports

/**
 * Channels already worked out for each game, so the next matching pass only handles games that are
 * new, changed or stale instead of starting from scratch. Emptied whole whenever [context] changes
 * (your channels, picks, guide time shift, the guide itself).
 */
internal class SportsMatchCache {
    private class Entry(val sig: Int, val list: List<ChannelMatch>, val at: Long)

    private val entries = HashMap<String, Entry>()
    private var contextSig = 0

    /** Call with a fingerprint of everything a match depends on; a different one drops every entry. */
    fun context(sig: Int) {
        if (sig != contextSig) {
            entries.clear()
            contextSig = sig
        }
    }

    /** The games that have to be matched (again): new, changed, or older than their time limit. */
    fun needsMatching(events: List<SportsEvent>, now: Long): List<SportsEvent> = events.filter { ev ->
        val e = entries[ev.id]
        e == null || e.sig != sigOf(ev) || now - e.at > ttl(ev, now)
    }

    fun store(ev: SportsEvent, matches: List<ChannelMatch>, now: Long) {
        entries[ev.id] = Entry(sigOf(ev), matches, now)
    }

    /** Forget games that are no longer in the list. */
    fun keepOnly(events: List<SportsEvent>) {
        val ids = events.mapTo(HashSet()) { it.id }
        entries.keys.retainAll(ids)
    }

    /** Every remembered match for [events] (games with no channel are left out). */
    fun matches(events: List<SportsEvent>): Map<String, List<ChannelMatch>> {
        val out = HashMap<String, List<ChannelMatch>>()
        for (ev in events) entries[ev.id]?.list?.takeIf { it.isNotEmpty() }?.let { out[ev.id] = it }
        return out
    }

    val size: Int get() = entries.size

    internal companion object {
        const val MINUTE = 60_000L

        fun sigOf(ev: SportsEvent): Int =
            listOf(ev.id, ev.leagueId, ev.startMs, ev.state, ev.title, ev.broadcasts, ev.hasTime, ev.source,
                ev.guideHits.map { it.first }).hashCode()

        /** Games on now or soon get looked at again often (the guide fills in late); the rest rarely. */
        fun ttl(ev: SportsEvent, now: Long): Long =
            if (ev.startMs in (now - 3 * 60 * MINUTE)..(now + 3 * 60 * MINUTE)) 15 * MINUTE else 3 * 60 * MINUTE
    }
}
