package com.nuvio.tv.ext.vod.sites

import com.nuvio.tv.ext.vod.domain.EsencialVodCard
import com.nuvio.tv.ext.vod.domain.EsencialVodCatalog
import com.nuvio.tv.ext.vod.domain.EsencialVodDetail
import com.nuvio.tv.ext.vod.domain.EsencialVodEpisode
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodPage
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.seriesmetro.SeriesmetroParsers
import kotlinx.coroutines.CancellationException

/**
 * www3.seriesmetro.net as an [EsencialVodCatalog]: `/serie/page/N/` and `/pelicula/page/N/`
 * listings (18 cards per page), plain `?s=` search, detail pages WITH the episode list of the
 * rendered season. Season/episode numbers of the episode label (`1x1`) are parsed where the
 * theme shows them; a label the parser cannot read keeps null season/episode rather than a
 * wrong guess.
 *
 * Failure contract: every call answers a typed [EsencialVodResult], never throws — except
 * CancellationException, which always rethrows.
 */
class SeriesmetroCatalog(
    override val id: String,
    override val name: String,
    private val baseUrl: String,
    private val http: EsencialVodHttp,
) : EsencialVodCatalog {

    override val supportedKinds: Set<EsencialVodKind> =
        setOf(EsencialVodKind.MOVIE, EsencialVodKind.SERIES)
    override val isConfigured: Boolean get() = true

    override suspend fun browse(kind: EsencialVodKind, page: Int): EsencialVodResult<EsencialVodPage> {
        val segment = segment(kind)
        val path = if (page == 1) "/$segment/" else "/$segment/page/$page/"
        return fetch("$baseUrl$path").map { response ->
            val cards = SeriesmetroParsers.parseItems(response.body).map { it.toCard() }
            EsencialVodPage(
                cards = cards,
                hasMore = SeriesmetroParsers.parsePagination(response.body)?.let { page < it }
                    ?: cards.isNotEmpty(),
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
            val cards = SeriesmetroParsers.parseItems(response.body).map { it.toCard() }
            val filtered = cards.filter { kind == null || it.kind == kind }
            EsencialVodPage(cards = filtered, hasMore = false, pageNumber = page)
        }
    }

    override suspend fun detail(id: String, kind: EsencialVodKind): EsencialVodResult<EsencialVodDetail> =
        fetch("$baseUrl/${segment(kind)}/$id/").map { response ->
            SeriesmetroParsers.parseDetail(response.body, response.finalUrl).toDetail()
        }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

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
        fun segment(kind: EsencialVodKind): String = when (kind) {
            EsencialVodKind.MOVIE -> "pelicula"
            EsencialVodKind.SERIES -> "serie"
        }
    }
}

/** `1x3` → (season 1, episode 3); anything else answers (null, null), never a guess. */
internal fun episodeLabelToSeasonEpisode(label: String?): Pair<Int?, Int?> {
    val match = label?.let { Regex("(\\d+)x(\\d+)").find(it) } ?: return null to null
    return match.groupValues[1].toIntOrNull() to match.groupValues[2].toIntOrNull()
}

internal fun com.nuvio.tv.ext.vod.seriesmetro.SeriesmetroItem.toCard(): EsencialVodCard =
    EsencialVodCard(
        id = url.trimEnd('/').substringAfterLast('/'),
        title = title.orEmpty(),
        posterUrl = poster,
        kind = when (kind) {
            "series" -> EsencialVodKind.SERIES
            "peliculas" -> EsencialVodKind.MOVIE
            else -> EsencialVodKind.MOVIE
        },
        year = year?.toIntOrNull(),
    )

internal fun com.nuvio.tv.ext.vod.seriesmetro.SeriesmetroDetail.toDetail(): EsencialVodDetail =
    EsencialVodDetail(
        card = EsencialVodCard(
            id = url?.trimEnd('/')?.substringAfterLast('/') ?: title.orEmpty(),
            title = title.orEmpty(),
            posterUrl = poster,
            kind = when (kind) {
                "series" -> EsencialVodKind.SERIES
                else -> EsencialVodKind.MOVIE
            },
            year = year?.toIntOrNull(),
        ),
        synopsis = synopsis,
        genres = genres,
        rating = rating,
        episodes = episodes.map { episode ->
            val (season, number) = episodeLabelToSeasonEpisode(episode.number)
            EsencialVodEpisode(
                season = season ?: 0,
                episode = number ?: 0,
                title = episode.title,
                id = episode.url?.trimEnd('/')?.substringAfterLast('/'),
            )
        },
    )
