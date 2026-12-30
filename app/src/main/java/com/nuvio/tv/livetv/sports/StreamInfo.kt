package com.nuvio.tv.livetv.sports

import kotlin.math.roundToInt

/** What a stream says about itself: its picture size and frame rate (0 = not stated). */
data class StreamInfo(val width: Int, val height: Int, val fps: Float) {
    /** "1080p · 50fps", "720p", or "50fps" when only the rate is known. */
    val label: String
        get() = listOfNotNull(
            height.takeIf { it > 0 }?.let { "${it}p" },
            fps.takeIf { it in 10f..240f }?.let { "${it.roundToInt()}fps" }
        ).joinToString(" · ")

    val known: Boolean get() = label.isNotEmpty()
}

/**
 * Reads an HLS master playlist (the one that lists the stream's quality levels) and returns the
 * best level's size and frame rate. A playlist that lists no levels (most live streams are a
 * single level) or isn't a playlist gives null. Only what the provider states; nothing is
 * decoded or measured from the video.
 */
fun parseHlsMaster(text: String): StreamInfo? {
    if (!text.trimStart().startsWith("#EXTM3U")) return null
    var best: StreamInfo? = null
    for (line in text.lineSequence()) {
        if (!line.startsWith("#EXT-X-STREAM-INF:")) continue
        val attrs = line.substringAfter(':')
        val res = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE).find(attrs)
        val w = res?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val h = res?.groupValues?.get(2)?.toIntOrNull() ?: 0
        val fps = Regex("""FRAME-RATE=([\d.]+)""", RegexOption.IGNORE_CASE).find(attrs)
            ?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        if (h <= 0 && fps <= 0f) continue
        val cur = StreamInfo(w, h, fps)
        val b = best
        if (b == null || cur.height > b.height || (cur.height == b.height && cur.fps > b.fps)) best = cur
    }
    return best
}
