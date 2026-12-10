package com.nuvio.tv.ext.vod.hackstore

/** One listing/search entry, collected by its detail link. */
data class HackstoreItem(
    val url: String,
    /** The site's own kind: `peliculas` | `series` | `animes`. */
    val kind: String,
    val title: String? = null,
    val year: String? = null,
    val poster: String? = null,
)

/** One full detail page. */
data class HackstoreDetail(
    val url: String? = null,
    val kind: String? = null,
    val title: String? = null,
    val year: String? = null,
    val originalTitle: String? = null,
    val country: String? = null,
    val runtime: String? = null,
    val genres: List<String> = emptyList(),
    val directors: List<String> = emptyList(),
    val cast: List<String> = emptyList(),

    /** The embedded-stream server names the page advertises (useful diagnostics for T7). */
    val onlineServers: List<String> = emptyList(),
    val downloadServers: List<String> = emptyList(),
    val synopsis: String? = null,
    val poster: String? = null,
)
