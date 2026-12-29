package com.nuvio.tv.livetv.ondemand

import java.text.Normalizer

/**
 * Picks the provider's episode for the one Nuvio asked for. Providers number episodes in their own
 * way (absolute numbers, specials in season 1, a wrong `episode_num`), so the number is the last
 * thing tried, not the first: the episode's name, then the S01E05 written in the file name, then
 * the provider's own numbers. Two different episodes that fit equally are never guessed between.
 */
internal object EpisodeMatch {
    private val fileNumber = Regex("""(?i)(?<![\p{L}\p{N}])S\s*(\d{1,3})[\s._\-]*E\s*(\d{1,4})(?![\p{L}\p{N}])""")
    private val moreEpisodes = Regex("""(?i)^[\s._]*(?:[-+&][\s._]*(?:E\s*)?\d+\b|E\s*\d+\b)""")
    private val numberMarkers = Regex("""(?i)(?<![\p{L}\p{N}])(?:S\s*\d{1,3}[\s._\-]*E\s*\d{1,4}|\d{1,3}x\d{1,4})(?![\p{L}\p{N}])""")
    private val placeholders = setOf("noepisodetitle", "episodetitle", "notitle", "untitled", "unknown", "tba", "tbd", "tobeannounced", "specialepisode")
    private val generic = Regex("""(?:episode|ep|part|chapter|episodio|folge|capitulo|odcinek|aflevering|afl)?\d*""")

    /** The season and episode written in a file or episode name ("Show - S01E05 - Name"), when it names exactly one. */
    fun fileCoordinates(text: String): Pair<Int, Int>? {
        val found = fileNumber.findAll(text).toList()
        if (found.size != 1) return null
        val m = found.single()
        // "S01E05-E06" is two episodes: it can't stand in for one.
        if (moreEpisodes.containsMatchIn(text.substring(m.range.last + 1))) return null
        val s = m.groupValues[1].toIntOrNull() ?: return null
        val e = m.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return s to e
    }

    private fun squash(v: String) = Normalizer.normalize(v, Normalizer.Form.NFKD)
        .lowercase().replace(Regex("""\p{M}"""), "").replace('&', ' ').replace(Regex("""[^\p{L}\p{N}]+"""), "")

    /** An episode's name with the series name and the S01E05 marker taken off, squashed for comparing. */
    fun titleKey(raw: String, series: String): String {
        var t = raw
        val marker = numberMarkers.find(t)
        if (marker != null) t = t.substring(marker.range.last + 1) // "Show - S01E01 - Name" -> " - Name"
        else {
            val words = series.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotBlank() }
            if (words.isNotEmpty()) {
                val prefix = Regex("(?iu)^\\s*" + words.joinToString("[\\s._-]+") { Regex.escape(it) } + """\s*[-:|.]""").find(t)
                if (prefix != null) t = t.substring(prefix.range.last + 1)
            }
        }
        return squash(t)
    }

    /** A name that tells episodes apart: not empty, short, "Episode 5" or a placeholder. */
    fun distinctive(key: String) = key.length >= 3 && key !in placeholders && !generic.matches(key)

    /**
     * The episode to play, or null when none fits or two different ones do. [episodeTitle] is the
     * name Nuvio shows for the episode, when it has one.
     */
    fun pick(episodes: List<VodEpisode>, season: Int, episode: Int, episodeTitle: String?, seriesTitle: String): VodEpisode? {
        if (episodes.isEmpty()) return null
        var pool = episodes
        // 1. The episode's name.
        val wanted = episodeTitle?.let { titleKey(it, seriesTitle) }?.takeIf { distinctive(it) }
        if (wanted != null) {
            val named = episodes.filter { titleKey(it.title, seriesTitle) == wanted }
            if (named.isNotEmpty()) {
                if (named.map { it.season to it.episode }.distinct().size == 1) return named.first()
                // The same name in two places: narrow down with the numbers below, never guess.
                pool = named
            }
        }
        // 2. The S01E05 in the file name beats the provider's own numbering.
        pool.filter { fileCoordinates(it.title) == season to episode }.let { hit ->
            if (hit.isNotEmpty()) return hit.first()
        }
        // 3. The provider's numbers.
        pool.firstOrNull { it.season == season && it.episode == episode }?.let { return it }
        // 4. A show listed as one season (daily shows): the episode number alone.
        if (pool.map { it.season }.distinct().size == 1) return pool.firstOrNull { it.episode == episode }
        return null
    }
}

/** Orders found copies best first: resolution, then an efficient codec, then audio channels, then size. */
internal object SourceRanking {
    data class Key(val resolution: Int, val efficient: Int, val channels: Int, val bytes: Long)

    private val tagResolutions = listOf(
        4320 to Regex("""(?i)(?<![\p{L}\p{N}])(?:8k|4320p)(?![\p{L}\p{N}])"""),
        2160 to Regex("""(?i)(?<![\p{L}\p{N}])(?:4k|uhd|2160p)(?![\p{L}\p{N}])"""),
        1080 to Regex("""(?i)(?<![\p{L}\p{N}])(?:fhd|1080[pi])(?![\p{L}\p{N}])"""),
        720 to Regex("""(?i)(?<![\p{L}\p{N}])(?:hd|720p)(?![\p{L}\p{N}])""")
    )
    private val efficientCodec = Regex("""(?i)(?<![\p{L}\p{N}])(?:hevc|[hx][ ._-]?265|av1|vp9)(?![\p{L}\p{N}])""")

    fun key(tech: VodTech?, vararg tags: String): Key {
        val resolution = when {
            (tech?.height ?: 0) >= 3000 -> 4320
            tech?.quality == "4K" -> 2160
            tech?.quality == "1080p" -> 1080
            tech?.quality == "720p" -> 720
            tech?.quality == "SD" -> 480
            else -> tags.firstNotNullOfOrNull { t -> tagResolutions.firstOrNull { it.second.containsMatchIn(t) }?.first } ?: 0
        }
        val codec = tech?.videoCodec?.takeIf { it.isNotBlank() }
        val efficient = if (codec != null) {
            if (efficientCodec.containsMatchIn(codec)) 1 else 0
        } else if (tags.any { efficientCodec.containsMatchIn(it) }) 1 else 0
        return Key(resolution, efficient, tech?.channels ?: 0, tech?.estimatedBytes ?: 0L)
    }

    private val order = compareByDescending<Key> { it.resolution }
        .thenByDescending { it.efficient }.thenByDescending { it.channels }.thenByDescending { it.bytes }

    /** Stable: copies that tie keep the order they were found in. */
    fun sort(sources: List<OnDemandRepository.OnDemandSource>): List<OnDemandRepository.OnDemandSource> =
        sources.map { it to key(it.tech, it.title, it.label) }.sortedWith(compareBy(order) { it.second }).map { it.first }
}
