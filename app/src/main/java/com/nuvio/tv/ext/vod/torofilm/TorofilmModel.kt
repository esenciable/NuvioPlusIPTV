package com.nuvio.tv.ext.vod.torofilm

/** One listing/search card. */
data class TorofilmItem(
    val url: String,
    val slug: String,
    /** The site's own kind: `pelicula` | `serie`. */
    val kind: String,
    val title: String? = null,
    val rating: Double? = null,
    val poster: String? = null,

    /** The article's `calidad-*` class, e.g. `1080p`. */
    val quality: String? = null,
)

/** One full detail page. */
data class TorofilmDetail(
    val url: String? = null,
    val kind: String? = null,
    val title: String? = null,
    val year: String? = null,
    val genres: List<String> = emptyList(),
    val directors: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    val synopsis: String? = null,
    val poster: String? = null,
)
