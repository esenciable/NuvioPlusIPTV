package com.nuvio.tv.ext.vod.domain

/**
 * The models one esencialvod catalog source answers with. A "card" is the list-entry shape every
 * catalog hands out while browsing or searching (what the grid renders); a "detail" is the full
 * title page (what the detail screen renders); an "episode" is one series episode inside a
 * detail.
 *
 * The ids are the CATALOG's own ids (slugs of the scraped sites), never TMDB or IMDb ids — the
 * catalog layer speaks its own identity and the stream layer translates later, the same way the
 * native VOD sources speak TMDB/IMDb ids at their own seam.
 */
enum class EsencialVodKind {
    /** A single-timeline title: one player, no season/episode split. */
    MOVIE,

    /** A season/episode title: the detail carries the episode list. */
    SERIES,
}

/** One list entry: enough to render a grid tile and open the detail page. */
data class EsencialVodCard(
    /** The catalog's own stable id (site slug); the key every later call uses. */
    val id: String,
    val title: String,
    val posterUrl: String? = null,
    val kind: EsencialVodKind,

    /** Release year when the listing shows one; `null` when it doesn't. */
    val year: Int? = null,
)

/** The full title page of one card. */
data class EsencialVodDetail(
    val card: EsencialVodCard,
    val synopsis: String? = null,

    /** Genres as the catalog labels them, empty when the page carries none. */
    val genres: List<String> = emptyList(),

    /** IMDb-style rating as a 0..10 value, `null` when the page shows none. */
    val rating: Double? = null,

    /** Series only: the episode list, ordered by season then episode. */
    val episodes: List<EsencialVodEpisode> = emptyList(),
)

/** One episode of a [SERIES] detail. */
data class EsencialVodEpisode(
    val season: Int,
    val episode: Int,
    val title: String? = null,

    /** The catalog's own id of THIS episode when the site gives episodes separate ids. */
    val id: String? = null,
)

/** One page of a paged listing (browse or search). */
data class EsencialVodPage(
    val cards: List<EsencialVodCard>,

    /** Whether the caller may ask for [pageNumber] + 1. */
    val hasMore: Boolean = false,
    val pageNumber: Int,
)
