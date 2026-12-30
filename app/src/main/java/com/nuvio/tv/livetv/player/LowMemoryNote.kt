package com.nuvio.tv.livetv.player

/**
 * The line the start-up report gets when Android asks apps to give memory back while a channel is
 * playing. It only records; it never changes the buffer. So when a stall happens on a Firestick, the
 * report shows whether memory was short at that moment and how big the buffer was.
 */
object LowMemoryNote {
    /** Android's trim levels by number (ComponentCallbacks2.TRIM_MEMORY_*), in plain words. */
    fun levelName(level: Int): String = when {
        level >= 80 -> "COMPLETE (app is next to be closed)"
        level >= 60 -> "MODERATE"
        level >= 40 -> "BACKGROUND"
        level >= 20 -> "UI_HIDDEN"
        level >= 15 -> "RUNNING_CRITICAL"
        level >= 10 -> "RUNNING_LOW"
        level >= 5 -> "RUNNING_MODERATE"
        else -> "level $level"
    }

    /** Warnings that fire when the app just went to the background say nothing about playback. */
    fun worthNoting(level: Int): Boolean = level != 20

    /** The same level twice within [REPEAT_MS] is one event for our purposes. */
    fun isRepeat(level: Int, lastLevel: Int, nowMs: Long, lastAtMs: Long): Boolean =
        level == lastLevel && nowMs - lastAtMs < REPEAT_MS

    fun describe(
        level: Int,
        bufferCapMb: Int,
        bufferedSeconds: Long?,
        usedMb: Long,
        maxMb: Long,
        channel: String?
    ): String {
        val buffered = bufferedSeconds?.let { "${it}s buffered" } ?: "buffered time unknown"
        val on = channel?.takeIf { it.isNotBlank() }?.let { " on $it" } ?: ""
        return "Low memory warning ${levelName(level)}$on: buffer cap $bufferCapMb MB, $buffered, " +
            "app memory $usedMb of $maxMb MB"
    }

    const val REPEAT_MS = 5_000L
}
