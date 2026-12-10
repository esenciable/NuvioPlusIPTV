package com.nuvio.tv.ext.vod.sites

import com.nuvio.tv.ext.vod.domain.EsencialVodCard
import com.nuvio.tv.ext.vod.domain.EsencialVodCatalog
import com.nuvio.tv.ext.vod.domain.EsencialVodDetail
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodPage
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import com.nuvio.tv.ext.vod.hackstore.HackstoreParsers
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import kotlinx.coroutines.CancellationException

/**
 * hackstore.is as an [EsencialVodCatalog] (WordPress + AIOSEO, not DooPlay): `/peliculas/`,
 * `/series/`, `/animes/` listings, plain `?s=` search (no nonce), detail pages with the
 * "Información:" metadata block. The anime kind maps to the catalog's SERIES kind.
 *
 * Failure contract: every call answers a typed [EsencialVodResult], never throws — except
 * CancellationException, which always rethrows.
 */
class HackstoreCatalog(
    override val id: String,
    override val name: String,
    private val baseUrl: String,
    private val http: EsencialVodHttp,
) : EsencialVodCatalog {

    override val supportedKinds: Set<EsencialVodKind> =
        setOf(EsencialVodKind.MOVIE, EsencialVodKind.SERIES)
    override val isConfigured: Boolean get() = true

    override suspend fun browse(kind: EsencialVodKind, page: Int): EsencialVodResult<EsencialVodPage> =
        browsePath(kindPath(kind), kind, page)

    override suspend fun search(
        query: String,
        kind: EsencialVodKind?,
        page: Int,
    ): EsencialVodResult<EsencialVodPage> {
        val needle = query.trim()
        if (needle.isEmpty()) {
            return EsencialVodResult.Ok(EsencialVodPage(cards = emptyList(), pageNumber = page))
        }
        val encoded = java.net.URLEncoder.encode(needle, "UTF-8")
        return fetch("$baseUrl/?s=$encoded").map { response ->
            val cards = HackstoreParsers.parseItems(response.body).map { it.toCard() }
            val filtered = cards.filter { kind == null || it.kind == kind }
            // The site's search view is not paged: everything on page 1, no more pages.
            EsencialVodPage(cards = filtered, hasMore = false, pageNumber = page)
        }
    }

    override suspend fun detail(id: String, kind: EsencialVodKind): EsencialVodResult<EsencialVodDetail> =
        fetch("$baseUrl/${kindPath(kind)}/$id/").map { response ->
            HackstoreParsers.parseDetail(response.body, response.finalUrl, baseUrl).toDetail()
        }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    private suspend fun browsePath(
        pathKind: String,
        kind: EsencialVodKind,
        page: Int,
    ): EsencialVodResult<EsencialVodPage> = fetch(
        if (page == 1) "$baseUrl/$pathKind/" else "$baseUrl/$pathKind/page/$page/",
    ).map { response ->
        val cards = HackstoreParsers.parseItems(response.body).map { it.toCard() }
        EsencialVodPage(
            cards = cards,
            hasMore = HackstoreParsers.parsePagination(response.body)?.let { page < it } ?: cards.isNotEmpty(),
            pageNumber = page,
        )
    }

    private suspend fun fetch(url: String): EsencialVodResult<com.nuvio.tv.ext.vod.net.EsencialVodHttpResponse> =
        try {
            val response = http.get(url)
            if (response.code == 200) {
                EsencialVodResult.Ok(response)
            } else {
                EsencialVodResult.HttpError(response.code)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EsencialVodResult.NetworkError(e)
        }

    internal companion object {
        /** The site path serving a catalog kind (animes ride the SERIES kind). */
        fun kindPath(kind: EsencialVodKind): String = when (kind) {
            EsencialVodKind.MOVIE -> "peliculas"
            EsencialVodKind.SERIES -> "series"
        }

        /** The catalog kind of a site kind path (animes ride the SERIES kind). */
        fun kindOf(pathKind: String): EsencialVodKind = when (pathKind) {
            "peliculas" -> EsencialVodKind.MOVIE
            else -> EsencialVodKind.SERIES
        }
    }
}

internal fun com.nuvio.tv.ext.vod.hackstore.HackstoreItem.toCard(): EsencialVodCard =
    EsencialVodCard(
        id = url.trimEnd('/').substringAfterLast('/'),
        title = title.orEmpty(),
        posterUrl = poster,
        kind = HackstoreCatalog.kindOf(kind),
        year = year?.toIntOrNull(),
    )

internal fun com.nuvio.tv.ext.vod.hackstore.HackstoreDetail.toDetail(): EsencialVodDetail =
    EsencialVodDetail(
        card = EsencialVodCard(
            id = url?.trimEnd('/')?.substringAfterLast('/') ?: title.orEmpty(),
            title = title.orEmpty(),
            posterUrl = poster,
            kind = kind?.let { HackstoreCatalog.kindOf(it) } ?: EsencialVodKind.MOVIE,
            year = year?.toIntOrNull(),
        ),
        synopsis = synopsis,
        genres = genres,
        episodes = emptyList(),
    )
