package com.nuvio.tv.ext.vod.sites

import com.nuvio.tv.ext.vod.domain.EsencialVodCard
import com.nuvio.tv.ext.vod.domain.EsencialVodCatalog
import com.nuvio.tv.ext.vod.domain.EsencialVodDetail
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodPage
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.torofilm.TorofilmParsers
import kotlinx.coroutines.CancellationException

/**
 * www2.pelisforte.se (torofilm theme) as an [EsencialVodCatalog]: per-genre listings
 * `/peliculas/<genero>` paginated with `/page/<N>`, plain `?s=` search, detail pages
 * `/pelicula/<slug>` (canonical URLs have NO trailing slash). The default genre is the site's
 * main movie listing; per-genre browse rides a later catalog-UI task.
 *
 * Failure contract: every call answers a typed [EsencialVodResult], never throws — except
 * CancellationException, which always rethrows.
 */
class TorofilmCatalog(
    override val id: String,
    override val name: String,
    private val baseUrl: String,
    private val http: EsencialVodHttp,

    /** The genre segment browse() walks, e.g. `accion-p01`. */
    private val defaultGenre: String = "accion-p01",
) : EsencialVodCatalog {

    override val supportedKinds: Set<EsencialVodKind> =
        setOf(EsencialVodKind.MOVIE, EsencialVodKind.SERIES)
    override val isConfigured: Boolean get() = true

    override suspend fun browse(kind: EsencialVodKind, page: Int): EsencialVodResult<EsencialVodPage> {
        val segment = if (kind == EsencialVodKind.SERIES) SERIES_GENRE else defaultGenre
        val path = if (page == 1) "/peliculas/$segment" else "/peliculas/$segment/page/$page"
        return fetch("$baseUrl$path").map { response ->
            val cards = TorofilmParsers.parseItems(response.body).map { it.toCard() }
            EsencialVodPage(
                cards = cards,
                hasMore = TorofilmParsers.parsePagination(response.body)?.let { page < it } ?: cards.isNotEmpty(),
                pageNumber = page,
            )
        }
    }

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
            val cards = TorofilmParsers.parseItems(response.body).map { it.toCard() }
            val filtered = cards.filter { kind == null || it.kind == kind }
            EsencialVodPage(cards = filtered, hasMore = false, pageNumber = page)
        }
    }

    override suspend fun detail(id: String, kind: EsencialVodKind): EsencialVodResult<EsencialVodDetail> {
        val segment = if (kind == EsencialVodKind.SERIES) "serie" else "pelicula"
        return fetch("$baseUrl/$segment/$id").map { response ->
            TorofilmParsers.parseDetail(response.body, response.finalUrl).toDetail()
        }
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
        /** The site does not link a series listing from the movie genre; keep a stub segment. */
        const val SERIES_GENRE = "series"
    }
}

/** The site's own kind segment of a catalog kind. */
internal fun EsencialVodKind.kindSegment(): String = when (this) {
    EsencialVodKind.MOVIE -> "pelicula"
    EsencialVodKind.SERIES -> "serie"
}

internal fun com.nuvio.tv.ext.vod.torofilm.TorofilmItem.toCard(): EsencialVodCard =
    EsencialVodCard(
        id = slug,
        title = title.orEmpty(),
        posterUrl = poster,
        kind = HackstoreCatalog.kindOf(if (kind == "serie") "series" else "peliculas"),
        year = null,
    )

internal fun com.nuvio.tv.ext.vod.torofilm.TorofilmDetail.toDetail(): EsencialVodDetail =
    EsencialVodDetail(
        card = EsencialVodCard(
            id = slugOf(url) ?: title.orEmpty(),
            title = title.orEmpty(),
            posterUrl = poster,
            kind = kind?.let { HackstoreCatalog.kindOf(if (it == "serie") "series" else "peliculas") }
                ?: EsencialVodKind.MOVIE,
            year = year?.toIntOrNull(),
        ),
        synopsis = synopsis,
        genres = genres,
        episodes = emptyList(),
    )

internal fun slugOf(url: String?): String? =
    url?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.substringAfterLast('/')?.ifEmpty { null }
