package com.nuvio.tv.ext.vod.seriesmetro

/** One listing/search card. */
data class SeriesmetroItem(
    val url: String,
    /** The site's own kind: `series` | `peliculas` (theme classes; movies are "movies"). */
    val kind: String? = null,
    val title: String? = null,
    val year: String? = null,
    val rating: Double? = null,
    val poster: String? = null,
)

/** One episode of the season rendered on a series detail page. */
data class SeriesmetroEpisode(
    /** The theme's episode label, e.g. `1x1`. */
    val number: String? = null,
    val title: String? = null,
    val url: String? = null,
)

/** One full detail page. */
data class SeriesmetroDetail(
    val url: String? = null,
    val kind: String? = null,
    val title: String? = null,
    val year: String? = null,
    val originalTitle: String? = null,
    val rating: Double? = null,
    val genres: List<String> = emptyList(),

    /** Season count when the page shows it. */
    val seasons: Int? = null,
    val synopsis: String? = null,
    val episodes: List<SeriesmetroEpisode> = emptyList(),
    val poster: String? = null,
)
