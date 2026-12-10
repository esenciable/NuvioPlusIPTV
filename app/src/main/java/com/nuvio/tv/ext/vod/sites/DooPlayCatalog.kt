package com.nuvio.tv.ext.vod.sites

import com.nuvio.tv.ext.vod.doooplay.DooPlayAjaxConfig
import com.nuvio.tv.ext.vod.doooplay.DooPlayParsers
import com.nuvio.tv.ext.vod.domain.EsencialVodCard
import com.nuvio.tv.ext.vod.domain.EsencialVodCatalog
import com.nuvio.tv.ext.vod.domain.EsencialVodDetail
import com.nuvio.tv.ext.vod.domain.EsencialVodEpisode
import com.nuvio.tv.ext.vod.doooplay.DooPlayDetail
import com.nuvio.tv.ext.vod.doooplay.DooPlayCard
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodPage
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.net.EsencialVodHttpResponse
import kotlinx.coroutines.CancellationException

/**
 * One DooPlay-family catalog site (cinemitas.org today; hackstore/pelisforte/seriesmetro later,
 * they share the theme) as an [EsencialVodCatalog].
 *
 * The surface is exactly the one the verified Python client uses:
 *   * `/movies/` + `/movies/page/N/` (and `/tvshows/`) for listings,
 *   * the detail HTML page for metadata,
 *   * `dooplay/search` with the theme's AJAX nonce decoded from the base64 data script.
 *
 * Failure contract: every call answers a typed [EsencialVodResult], never throws — except
 * CancellationException, which always rethrows (the caller is going away).
 */
class DooPlayCatalog(
    override val id: String,
    override val name: String,
    private val baseUrl: String,
    private val http: EsencialVodHttp,

    /** Movies listing path, e.g. `/movies/`. */
    private val moviesPath: String = "/movies/",

    /** Series listing path, e.g. `/tvshows/` (some DooPlay sites use `/series/`). */
    private val tvShowsPath: String = "/tvshows/",
) : EsencialVodCatalog {

    override val supportedKinds: Set<EsencialVodKind> =
        setOf(EsencialVodKind.MOVIE, EsencialVodKind.SERIES)
    override val isConfigured: Boolean get() = true

    /** The theme's AJAX config, read once per process and re-read when a nonce expires. */
    @Volatile
    private var ajaxConfig: DooPlayAjaxConfig? = null

    // ------------------------------------------------------------------
    // EsencialVodCatalog
    // ------------------------------------------------------------------

    override suspend fun browse(kind: EsencialVodKind, page: Int): EsencialVodResult<EsencialVodPage> {
        if (kind != EsencialVodKind.MOVIE && kind != EsencialVodKind.SERIES) {
            return EsencialVodResult.ParseError("unsupported kind $kind")
        }
        val path = if (kind == EsencialVodKind.MOVIE) moviesPath else tvShowsPath
        val paged = if (page > 1) "${path.trimEnd('/')}/page/$page/" else path
        return fetch(paged).map { response ->
            val cards = DooPlayParsers.parseCards(response.body)
            EsencialVodPage(
                cards = cards.map { it.toCard(kind) },
                hasMore = DooPlayParsers.parsePagination(response.body)?.let { page < it } ?: cards.isNotEmpty(),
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
        val search = searchApi(needle)
        val pageCards = when (search) {
            is EsencialVodResult.Ok -> search.data
            else -> emptyList()
        }
        // The endpoint is not paged: answer everything on page 1 and stop paging there.
        val filtered = pageCards.filter { kind == null || it.kind == kind }
        return EsencialVodResult.Ok(
            EsencialVodPage(cards = filtered, hasMore = false, pageNumber = page),
        )
    }

    override suspend fun detail(id: String, kind: EsencialVodKind): EsencialVodResult<EsencialVodDetail> {
        val path = if (kind == EsencialVodKind.SERIES) tvShowsPath else moviesPath
        return fetch("${path.trimEnd('/')}/$id/").map { response ->
            val parsed = DooPlayParsers.parseDetail(response.body, response.finalUrl)
            parsed.toDetail(kind)
        }
    }

    // ------------------------------------------------------------------
    // Search API (dooplay/search + base64 nonce)
    // ------------------------------------------------------------------

    /**
     * Calls the theme's own search endpoint. A `no_verify_nonce` answer means the nonce expired:
     * the config is re-read from a fresh page and the call is retried exactly once — a persistent
     * nonce error answers empty instead of looping (the verified Python behavior).
     */
    private suspend fun searchApi(query: String): EsencialVodResult<List<EsencialVodCard>> {
        for (attempt in 0..1) {
            val read = readAjaxConfig()
            val config = ajaxConfig ?: when (read) {
                is EsencialVodResult.Ok -> read.data
                is EsencialVodResult.NetworkError -> return read
                is EsencialVodResult.HttpError -> return read
                is EsencialVodResult.ParseError -> return read
            } ?: return EsencialVodResult.ParseError("the page no longer exposes the theme AJAX config")
            val separator = if ("?" in config.api) "&" else "?"
            val url = "${config.api}$separator${"keyword=$query&nonce=${config.nonce}".encodeQuery()}"
            val response = http.get(url)
            when {
                response.code != 200 -> return EsencialVodResult.HttpError(response.code)
                response.body.contains("no_verify_nonce") && attempt == 0 -> {
                    ajaxConfig = null // nonce expired: re-read it once
                    continue
                }
                else -> {
                    ajaxConfig = config
                    return EsencialVodResult.Ok(parseSearchJson(response.body))
                }
            }
        }
        return EsencialVodResult.Ok(emptyList())
    }

    private suspend fun readAjaxConfig(): EsencialVodResult<DooPlayAjaxConfig?> =
        fetch(moviesPath).map { response -> DooPlayParsers.extractAjaxConfig(response.body) }

    /**
     * The dooplay search answer: `{ "<post id>": {"title":…, "url":…, "img":…, "extra":{"date":…}}, … }`.
     * Parsed with android's org.json (available in every unit-test JVM via the robolectric-free
     * org.json module the app already ships) — the shape is not our contract to re-parse by hand.
     */
    internal fun parseSearchJson(body: String): List<EsencialVodCard> = try {
        val root = org.json.JSONObject(body)
        val out = mutableListOf<EsencialVodCard>()
        for (key in root.keys()) {
            val item = root.optJSONObject(key) ?: continue
            val extra = item.optJSONObject("extra")
            val url = item.optString("url").ifEmpty { null } ?: continue
            val kind = if (url.contains("/tvshows/") || url.contains("/series/")) {
                EsencialVodKind.SERIES
            } else {
                EsencialVodKind.MOVIE
            }
            out += EsencialVodCard(
                id = slugOf(url) ?: key,
                title = item.optString("title").ifEmpty { null } ?: continue,
                posterUrl = item.optString("img").ifEmpty { null },
                kind = kind,
                year = extra?.optString("date")?.toIntOrNull(),
            )
        }
        out
    } catch (_: Exception) {
        // A body that is not the expected JSON is an empty search, not a crash.
        emptyList()
    }

    // ------------------------------------------------------------------
    // Transport helpers
    // ------------------------------------------------------------------

    private suspend fun fetch(pathOrUrl: String): EsencialVodResult<EsencialVodHttpResponse> {
        val url = if (pathOrUrl.startsWith("http")) pathOrUrl else "$baseUrl$pathOrUrl"
        return try {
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
    }

    internal companion object {
        /** The catalog id of a detail URL is its last path segment (the WordPress slug). */
        fun slugOf(url: String): String? =
            url.trimEnd('/').takeIf { it.isNotEmpty() }?.substringAfterLast('/')?.ifEmpty { null }

        private fun String.encodeQuery(): String =
            split('&').joinToString("&") { pair ->
                val key = pair.substringBefore('=')
                val value = pair.substringAfter('=', "")
                java.net.URLEncoder.encode(key, "UTF-8") + "=" + java.net.URLEncoder.encode(value, "UTF-8")
            }
    }
}

/**
 * DooPlay parsers → esencialvod models.
 */
internal fun DooPlayCard.toCard(kind: EsencialVodKind): EsencialVodCard = EsencialVodCard(
    id = DooPlayCatalog.slugOf(url) ?: url,
    title = title.orEmpty(),
    posterUrl = poster,
    kind = kind,
    year = year?.toIntOrNull(),
)

internal fun DooPlayDetail.toDetail(kind: EsencialVodKind): EsencialVodDetail = EsencialVodDetail(
    card = EsencialVodCard(
        id = DooPlayCatalog.slugOf(url.orEmpty()) ?: id ?: title.orEmpty(),
        title = title.orEmpty(),
        posterUrl = poster,
        kind = kind,
        year = year?.toIntOrNull(),
    ),
    synopsis = synopsis?.takeIf { it.isNotEmpty() },
    genres = genres,
    rating = rating,
    // The DooPlay theme lists episodes per season on the tvshow page; the season/episode pairs
    // arrive with the player resolution (T7). Until then a series detail carries no episodes
    // rather than a wrong list.
    episodes = emptyList<EsencialVodEpisode>(),
)
