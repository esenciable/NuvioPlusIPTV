package com.nuvio.tv.ext.vod.domain

/**
 * One esencialvod catalog source: a NATIVE, built-in catalog of one scraped site — not an addon
 * and not a scraper plugin — the catalog-side mirror of
 * [com.nuvio.tv.ext.livetv.domain.NativeVodSource] (which stays the stream seam).
 *
 * Every operation answers [EsencialVodResult], never throws: one dead site must never break the
 * catalog screen, the same way one dead stream source never breaks the stream screen. The
 * parsers behind each implementation are pure String-in/model-out functions so the JVM unit
 * tests can pin them without network.
 */
interface EsencialVodCatalog {

    /** Stable machine id of the source, e.g. `"cinemitas"` (used as cache/settings key). */
    val id: String

    /** The display name the catalog UI shows, e.g. `"Cinemitas"`. */
    val name: String

    /**
     * Whether this build carries a usable source. `false` means the catalog is ABSENT: it is
     * skipped entirely — never a failed call, never a crash (the same disabled-config contract
     * the native VOD stream sources keep). The esencialvod sites are public HTML, so sources
     * are normally always configured; the field keeps the seam uniform.
     */
    val isConfigured: Boolean

    /** The kinds this catalog actually serves; the UI hides unsupported kinds instead of 404ing. */
    val supportedKinds: Set<EsencialVodKind>

    /**
     * Browses one page of the catalog's main listing for [kind]. Pages are 1-based. The
     * implementation decides what "the main listing" means for its site (Cinemitas: `/movies/`
     * pagination; a sitemap-shard site: its own shard order).
     */
    suspend fun browse(kind: EsencialVodKind, page: Int): EsencialVodResult<EsencialVodPage>

    /** Searches the catalog by title. Pages are 1-based. */
    suspend fun search(query: String, kind: EsencialVodKind?, page: Int): EsencialVodResult<EsencialVodPage>

    /** Loads the full title page of one [id] (the card's own catalog id). */
    suspend fun detail(id: String, kind: EsencialVodKind): EsencialVodResult<EsencialVodDetail>
}
