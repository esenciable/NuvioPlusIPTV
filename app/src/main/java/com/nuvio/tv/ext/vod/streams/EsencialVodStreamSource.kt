package com.nuvio.tv.ext.vod.streams

import android.util.Log
import com.nuvio.tv.ext.livetv.domain.NativeVodSource
import com.nuvio.tv.ext.livetv.domain.NativeVodStream
import com.nuvio.tv.ext.livetv.magis.MagisTitleInfo
import com.nuvio.tv.ext.livetv.magis.MagisTitleLookup
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.net.EsencialVodHttpResponse
import kotlinx.coroutines.CancellationException

/**
 * One candidate the ranking sorts: the direct stream plus the labels it was resolved with.
 */
internal data class EsencialVodCandidate(
    val url: String,
    val headers: Map<String, String>,
    /** The language the player option announced ("Latino", "Castellano", …). */
    val langLabel: String,
    /** The quality label, "Unknown" of the embed already mapped to "HD" upstream. */
    val qualityLabel: String,
)

/**
 * One esencialvod candidate with its three sort keys, inside [EsencialVodStreamSource.rankOwnerOptions].
 */
private data class Ranked(
    val candidate: EsencialVodCandidate,
    val index: Int,
    val langRank: Int,
    val qualityRank: Int,
    val serverTier: Int,
)

/**
 * The esencialvod catalogue as ONE entry of the native VOD source list
 * ([com.nuvio.tv.ext.livetv.data.NativeVodSources]) — the port of the verified cinemitas
 * resolution flow (`plugins/esencial-providers/dist/cinemitas-v5.js`, `getStreams`) onto
 * [NativeVodSource]:
 *
 *   TMDB title lookup (the fork's [MagisTitleLookup]) → slug candidates (normalized title, with
 *   and without year) → the DooPlay detail page (`/movies/<slug>/`, series via `/tvshows/<slug>/`
 *   then `/episodes/<show>-<s>x<e>/`) → its `li.dooplay_player_option` options → the theme's
 *   admin-ajax player endpoint (POST, X-Requested-With) → one embed each → the family embed
 *   resolver → ranked streams.
 *
 * The Magis typed-failure contract (S4) rules the whole flow: a resolution that fails anywhere
 * — dead network, title not listed, page without players, every embed uncrackable — answers an
 * EMPTY list with one log line per failed attempt, never a throw and never a silent vanish.
 */
internal class EsencialVodStreamSource(
    /** El lookup TMDB del fork; `null` en un build que no lo trae (la fuente entonces no existe). */
    private val lookup: MagisTitleLookup?,
    private val http: EsencialVodHttp,
    override val name: String = SOURCE_NAME,
    /** Failure sink, one line per failed attempt (tests capture it; production goes to logcat). */
    private val logFailure: (String) -> Unit = { Log.w(LOG_TAG, it) },
    private val baseUrl: String = DEFAULT_BASE_URL,
) : NativeVodSource {

    private val embedResolver = EsencialVodEmbedResolver(http, logFailure)

    override val isConfigured: Boolean
        get() = lookup != null

    override suspend fun resolve(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
    ): List<NativeVodStream> {
        // Movies and series are the catalogue this source serves: anything else is not a title.
        val isSeries = type.equals("tv", ignoreCase = true) || type.equals("series", ignoreCase = true)
        if (!isSeries && !type.equals("movie", ignoreCase = true)) return emptyList()
        // A series asked without its season AND episode has no episode to pick.
        if (isSeries && (season == null || episode == null)) return emptyList()
        // Only catalogue ids (numeric TMDB / `tmdb:` / IMDb `tt…`) map to a detail page.
        if (!isCatalogId(videoId)) return emptyList()
        val titleLookup = lookup ?: return emptyList()

        val info = try {
            titleLookup.lookup(videoId, isSeries)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logFailure("tmdb lookup failed: ${e::class.java.simpleName} [videoId=$videoId]")
            null
        } ?: return emptyList()

        val slugs = slugCandidates(info)
        val streams = try {
            if (isSeries) {
                // Unreachable past the guard above; the non-null assertions stay local.
                resolveSeries(slugs, season ?: return emptyList(), episode ?: return emptyList())
            } else {
                resolveMovie(slugs)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logFailure("resolve failed: ${e::class.java.simpleName} [videoId=$videoId]")
            emptyList()
        }
        return streams
    }

    // ------------------------------------------------------------------
    // Detail pages
    // ------------------------------------------------------------------

    /** El film: la primera página de detalle que trae players; sus opciones, resueltas. */
    private suspend fun resolveMovie(slugs: List<String>): List<NativeVodStream> {
        for (slug in slugs) {
            val detailUrl = "$baseUrl/movies/$slug/"
            val page = getPage(detailUrl) ?: continue
            if (!page.body.contains(PLAYER_OPTION_MARKER)) continue
            return resolveOptions(page.body, detailUrl)
        }
        logFailure("no movie page with players: slugs=${slugs.joinToString()}")
        return emptyList()
    }

    /**
     * La serie: la página del show da el slug (`/tvshows/<show>/`), y el episodio pedido vive en
     * `/episodes/<show>-<temporada>x<episodio>/` — nunca otro episodio, nunca otra temporada.
     */
    private suspend fun resolveSeries(slugs: List<String>, season: Int, episode: Int): List<NativeVodStream> {
        for (slug in slugs) {
            val detailUrl = "$baseUrl/tvshows/$slug/"
            val page = getPage(detailUrl) ?: continue
            if (!page.body.contains(PLAYER_OPTION_MARKER)) continue
            val showSlug = Regex("/tvshows/([^/]+)/").find(detailUrl)?.groupValues?.get(1)
                ?: continue
            val episodeUrl = "$baseUrl/episodes/$showSlug-${season}x$episode/"
            val episodePage = getPage(episodeUrl) ?: run {
                logFailure("episode page missing: ${episodeUrl.substringAfterLast('/')}")
                return emptyList()
            }
            return resolveOptions(episodePage.body, detailUrl)
        }
        logFailure("no series page with players: slugs=${slugs.joinToString()}")
        return emptyList()
    }

    private suspend fun getPage(url: String): EsencialVodHttpResponse? = try {
        val response = http.get(url, mapOf("User-Agent" to EsencialVodEmbedResolver.BROWSER_UA))
        if (response.code in 200..299) response else null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    // ------------------------------------------------------------------
    // Player options → admin-ajax → embed → stream
    // ------------------------------------------------------------------

    /** Cada opción por el endpoint del tema; los embeds que no se abren se saltan. */
    private suspend fun resolveOptions(pageHtml: String, refererUrl: String): List<NativeVodStream> {
        val candidates = mutableListOf<EsencialVodCandidate>()
        for (option in DooPlayPlayerOptions.parse(pageHtml)) {
            val embedUrl = ajaxEmbedUrl(option, refererUrl) ?: continue
            val embed = embedResolver.resolve(embedUrl) ?: continue
            candidates += EsencialVodCandidate(
                url = embed.url,
                headers = mapOf("User-Agent" to EsencialVodEmbedResolver.BROWSER_UA) + embed.headers,
                langLabel = option.label,
                qualityLabel = if (embed.quality == QUALITY_UNKNOWN) QUALITY_HD else embed.quality,
            )
        }
        return rankOwnerOptions(candidates).map { NativeVodStream(url = it.url, headers = it.headers) }
    }

    /**
     * El POST del tema (`doo_player_ajax`): mismo cuerpo, mismo referer del detalle y misma
     * cabecera XHR que la función verificada; el `embed_url` de la respuesta puede ser URL o un
     * fragmento HTML con `src="…"`.
     */
    private suspend fun ajaxEmbedUrl(option: DooPlayPlayerOption, refererUrl: String): String? {
        val body = "action=doo_player_ajax" +
            "&post=${option.post.encodeQueryComponent()}" +
            "&nume=${option.nume.encodeQueryComponent()}" +
            "&type=${option.type.encodeQueryComponent()}"
        val response = try {
            http.post(
                "$baseUrl/wp-admin/admin-ajax.php",
                body,
                mapOf(
                    "User-Agent" to EsencialVodEmbedResolver.BROWSER_UA,
                    "Referer" to refererUrl,
                    "X-Requested-With" to "XMLHttpRequest",
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logFailure("player ajax failed (nume=${option.nume}): ${e::class.java.simpleName}")
            return null
        }
        if (response.code != 200) {
            logFailure("player ajax ${response.code} (nume=${option.nume})")
            return null
        }
        val embedUrl = try {
            val json = org.json.JSONObject(response.body)
            json.optString("embed_url").trim().takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        } ?: run {
            logFailure("player ajax without embed_url (nume=${option.nume})")
            return null
        }
        val embed = if (embedUrl.startsWith("<")) {
            Regex("src=[\"']([^\"']+)[\"']").find(embedUrl)?.groupValues?.get(1)
        } else {
            embedUrl
        }
        if (embed.isNullOrEmpty() || !embed.startsWith("http")) {
            logFailure("player ajax embed not a URL (nume=${option.nume})")
            return null
        }
        return embed
    }

    private fun String.encodeQueryComponent(): String = java.net.URLEncoder.encode(this, "UTF-8")

    // ------------------------------------------------------------------
    // Slugs (flatSlug)
    // ------------------------------------------------------------------

    /** Título normalizado y el mismo con el año: los cuatro candidatos que la búsqueda usa. */
    internal fun slugCandidates(info: MagisTitleInfo): List<String> {
        val out = mutableListOf<String>()
        for (title in listOf(info.title, info.originalTitle)) {
            if (title.isBlank()) continue
            val bare = flatSlug(title)
            if (bare.isNotEmpty() && !out.contains(bare)) out += bare
            val withYear = info.year?.let { flatSlug(title, it) }
            if (withYear != null && withYear.isNotEmpty() && !out.contains(withYear)) out += withYear
        }
        return out
    }

    private fun flatSlug(title: String, year: Int? = null): String {
        val slug = java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFD)
            .replace(Regex("[\\u0300-\\u036f]"), "")
            .lowercase(java.util.Locale.ROOT)
            .replace(Regex("[^a-z0-9\\s-]"), " ")
            .replace(Regex("\\s+"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')
        return if (year != null) "$slug-$year" else slug
    }

    // ------------------------------------------------------------------
    // Ranking (flatRankStreams + owner options, simplified per the flow's intent:
    // latino first, quality desc, reliable server first)
    // ------------------------------------------------------------------

    /**
     * The owner options of the verified flow: latino (or unlabeled) language first — a
     * Castellano/Subtitulado option loses to the Latino catalogue this source serves — then
     * quality descending, then reliable server first, then page order; dedup by URL and the
     * flow's limit of four.
     *
     * The verified JS additionally drops whole server families at this step; here every
     * candidate already cleared its embed resolution, so the "reliable first" intent rides the
     * ORDER (tier 0 above tier 1), not a filter that would silently vanish resolved streams.
     */
    internal fun rankOwnerOptions(candidates: List<EsencialVodCandidate>): List<EsencialVodCandidate> {
        val seen = mutableSetOf<String>()
        return candidates.withIndex()
            .filter { (_, candidate) -> candidate.url.isNotEmpty() && seen.add(candidate.url) }
            .map { (index, candidate) ->
                Ranked(
                    candidate = candidate,
                    index = index,
                    langRank = langRank(candidate.langLabel),
                    qualityRank = qualityRank(qualityKey(candidate.qualityLabel)),
                    serverTier = serverTier(candidate.url),
                )
            }
            .filter { it.langRank == LANG_LATINO || it.langRank == LANG_UNKNOWN }
            .sortedWith(
                compareBy({ it.langRank }, { it.qualityRank }, { it.serverTier }, { it.index }),
            )
            .take(OWNER_LIMIT)
            .map { it.candidate }
    }

    /** The language rank of the verified flow: latino, español, subtitulado, castellano, other. */
    internal fun langRank(label: String): Int {
        val lowered = label.lowercase(java.util.Locale.ROOT)
        if (lowered.isEmpty()) return LANG_UNKNOWN
        LANG_PATTERNS.forEach { (pattern, rank) -> if (pattern.containsMatchIn(lowered)) return rank }
        return LANG_UNKNOWN
    }

    internal fun qualityKey(quality: String): String {
        val lowered = quality.lowercase(java.util.Locale.ROOT)
        return when {
            lowered == "4k" || lowered.contains("2160") -> "4k"
            lowered.contains("1080") -> "1080"
            lowered.contains("720") -> "720"
            lowered.contains("480") -> "480"
            else -> "unknown"
        }
    }

    internal fun qualityRank(key: String, prefer4k: Boolean = false): Int = when (key) {
        "4k" -> if (prefer4k) -1 else 4
        "1080" -> 0
        "720" -> 1
        "480" -> 2
        else -> 3
    }

    /** The server tier of the verified flow: reliable families above the rest, voe/ok.ru last. */
    internal fun serverTier(url: String): Int {
        val lowered = url.lowercase()
        if (lowered.contains("ok.ru") || lowered.contains("okru")) return 2
        when (EsencialVodEmbedResolver.familyOf(lowered)) {
            EsencialVodEmbedResolver.FAMILY_VOE -> return 2
            EsencialVodEmbedResolver.FAMILY_GOODSTREAM,
            EsencialVodEmbedResolver.FAMILY_STREAMWISH,
            EsencialVodEmbedResolver.FAMILY_VIMEOS,
            EsencialVodEmbedResolver.FAMILY_VIDHIDE,
            -> return 0
        }
        if (lowered.contains("fastream") || lowered.contains("nupload")) return 0
        return 1
    }

    /** Los ids que mapean a una página de detalle: numéricos, `tmdb:`-prefijados, IMDb `tt…`. */
    private fun isCatalogId(videoId: String): Boolean {
        val bare = videoId.trim()
            .removePrefix("tmdb:")
            .removePrefix("TMDB:")
            .substringBefore('/')
            .substringBefore(':')
            .trim()
        return bare.isNotEmpty() && (bare.all(Char::isDigit) || bare.startsWith("tt", ignoreCase = true))
    }

    internal companion object {
        /** The group name the native esencialvod streams wear on the stream screen. */
        const val SOURCE_NAME = "Esencial VOD"

        const val LOG_TAG = "EsencialVod"

        /** The verified cinemitas base (S6: public HTML, no credentials, no keys). */
        const val DEFAULT_BASE_URL = "https://cinemitas.org"

        /** The owner-options limit the verified flow keeps. */
        const val OWNER_LIMIT = 4

        private const val PLAYER_OPTION_MARKER = "dooplay_player_option"
        private const val QUALITY_UNKNOWN = "Unknown"
        private const val QUALITY_HD = "HD"
        private const val LANG_LATINO = 0
        private const val LANG_UNKNOWN = 4

        private val LANG_PATTERNS: List<Pair<Regex, Int>> = listOf(
            Regex("lat|latino|latam") to LANG_LATINO,
            Regex("esp|español") to 1,
            Regex("sub|vose") to 2,
            Regex("cast|castellano") to 3,
        )
    }
}
