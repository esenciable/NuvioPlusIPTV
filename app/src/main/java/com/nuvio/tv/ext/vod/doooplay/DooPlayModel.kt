package com.nuvio.tv.ext.vod.doooplay

/** One listing-page card, as DooPlay renders it. */
data class DooPlayCard(
    /** The detail URL of the title; its last segment (slug) is the catalog id. */
    val url: String,
    val title: String? = null,
    val year: String? = null,
    val poster: String? = null,

    /** The card's own type label ("Película", "Serie"). */
    val typeLabel: String? = null,
    val rating: String? = null,
)

/** One full title page. */
data class DooPlayDetail(
    val id: String? = null,
    val url: String? = null,
    val title: String? = null,
    val originalTitle: String? = null,
    val year: String? = null,
    val tagline: String? = null,
    val releaseDate: String? = null,
    val country: String? = null,
    val runtime: String? = null,
    val rating: Double? = null,
    val ratingCount: String? = null,
    val poster: String? = null,
    val synopsis: String? = null,

    /** EVERY /genre/ label, brand keywords included (drift visibility). */
    val tags: List<String> = emptyList(),

    /** [tags] minus the streaming-brand keywords — what the UI shows as genres. */
    val genres: List<String> = emptyList(),
    val cast: List<DooPlayPerson> = emptyList(),
    val directors: List<DooPlayPerson> = emptyList(),
    val creators: List<DooPlayPerson> = emptyList(),
)

/** One credit: the role lives in the list the person appears in. */
data class DooPlayPerson(
    val name: String,
    val character: String? = null,
)

/** One /genre/ link classified brand keyword or real genre (the drift guard row). */
data class DooPlayTag(
    val slug: String,
    val label: String,
    val brand: Boolean,
)
