package com.nuvio.tv.ext.livetv.ppcinees

import com.nuvio.tv.ext.livetv.domain.NativeVodSource
import com.nuvio.tv.ext.livetv.domain.NativeVodStream
import com.nuvio.tv.ext.livetv.magis.MagisTitleLookup

/**
 * El catálogo PPCinees como UNA entrada de la lista de fuentes nativas de VOD
 * ([com.nuvio.tv.ext.livetv.data.NativeVodSources]) — el espejo VOD de `MagisVodSource`.
 *
 * Flujo por título: TMDB (el port [MagisTitleLookup], que en esta app resuelve con el stack de TMDB
 * del fork) → la búsqueda `kw` del portal, el título localizado primero y el original como
 * fallback → `vod/info_new` → su `vod_url` (un master HLS).
 *
 * PELÍCULAS: el `vod_collection` del `info_new` tiene una sola entrada, la del film.
 *
 * SERIES: el portal publica CADA TEMPORADA como una entrada propia del buscador, con nombre
 * `"<Serie> - Temporada N"`, y el `vod_collection` de esa entrada es su lista de episodios. Por eso
 * el flujo es: buscar el nombre de la serie, quedarse con la entrada cuya temporada anunciada es la
 * pedida ([ppcineesSelectSeasonItem]), pedir SU `info_new` y elegir el episodio por su número
 * ([ppcineesSelectEpisode]). Un episodio que la temporada no tiene contesta vacío: nunca el 1,
 * nunca otra temporada.
 *
 * El master se entrega al player SIN FIRMA a propósito: la compuerta del CDN (S3) se aplica por
 * request en el player ([com.nuvio.tv.ext.livetv.player.PpcineesCdnDataSourceFactory]), porque los
 * segmentos del playlist son relativos y sin firmar y sólo la app puede reescribirlos mientras se
 * abren. Lo único que viaja con el stream es el `User-Agent` que el CDN exige también en el master.
 */
internal class PpcineesVodSource(
    /** El lookup TMDB del fork, o `null` en un build que no lo trae (la fuente entonces no existe). */
    private val lookup: MagisTitleLookup?,
    /** El cliente del portal, o `null`: la fuente queda ausente, nunca "fallando". */
    private val client: PpcineesVodClient?,
    override val name: String = SOURCE_NAME,
    /** Sumidero de fallos, una línea por intento fallido (tests lo capturan; producción va a logcat). */
    private val logFailure: (String) -> Unit = { PpcineesLog.warn(it) },
) : NativeVodSource {

    override val isConfigured: Boolean
        get() = client != null && lookup != null

    override suspend fun resolve(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
    ): List<NativeVodStream> {
        // Movies and series are the catalogue this source serves: anything else (a channel key, a
        // sports event) is not a DramaGo title.
        val isSeries = type.equals("tv", ignoreCase = true) || type.equals("series", ignoreCase = true)
        if (!isSeries && !type.equals("movie", ignoreCase = true)) return emptyList()
        // A series asked without its season AND episode has no episode to pick: answering the first
        // one would be the bug this source refuses to have.
        if (isSeries && (season == null || episode == null)) return emptyList()
        // Only catalogue ids can map to a `vod_id`: asking the portal for a live key or a sports
        // event only costs a call.
        if (!isCatalogId(videoId)) return emptyList()
        val vodClient = client ?: return emptyList()
        val titleLookup = lookup ?: return emptyList()

        val info = try {
            // A series is a TMDB `tv` entry and a movie a `movie` one: the same id does not mean
            // the same title in the two catalogues.
            titleLookup.lookup(videoId, isSeries = isSeries)
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            logFailure("tmdb lookup failed: ${error::class.simpleName} [videoId=$videoId]")
            null
        } ?: return emptyList()

        val titles = listOf(info.title, info.originalTitle)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (titles.isEmpty()) return emptyList()

        // The localized title first (the portal is a Spanish catalogue), the original as fallback:
        // a search that finds nothing costs one call, and a wrong pick is worse than no stream.
        val playable = when {
            !isSeries -> resolveMovie(vodClient, titles, info.year)
            // Unreachable past the guard above; kept so the two parameters are non-null here.
            season == null || episode == null -> return emptyList()
            else -> resolveEpisode(
                vodClient,
                titles = titles,
                season = season,
                episode = episode,
                seriesYear = info.year,
                videoId = videoId,
            )
        } ?: return emptyList()

        // Host and last path segment only: the URL is public catalogue data, but a full URL in the
        // log is what makes a "which CDN failed" question unanswerable.
        PpcineesLog.debug(
            "streams: vod=${playable.vodId} host=${playable.entry.url.substringAfter("://").substringBefore('/')} " +
                "path=…${playable.entry.url.substringBefore('?').takeLast(20)} p2p=${playable.entry.isP2p}",
        )
        return listOf(playable.toStream())
    }

    /** El film: el primer título que dé un ítem exacto, y la primera entrada de su `info_new`. */
    private suspend fun resolveMovie(
        vodClient: PpcineesVodClient,
        titles: List<String>,
        year: Int?,
    ): Playable? {
        var match: PpcineesVodItem? = null
        for (title in titles) {
            match = vodClient.search(title, year)
            if (match != null) break
        }
        val vodId = match?.id ?: return null
        val entry = vodClient.resolve(vodId)?.sources?.firstOrNull()
        if (entry == null) {
            logFailure("info_new gave no playable url [vodId=$vodId]")
            return null
        }
        return Playable(vodId, entry)
    }

    /** La temporada pedida y, dentro de ella, el episodio pedido — nunca otro. */
    private suspend fun resolveEpisode(
        vodClient: PpcineesVodClient,
        titles: List<String>,
        season: Int,
        episode: Int,
        seriesYear: Int?,
        videoId: String,
    ): Playable? {
        var seasonItem: PpcineesVodItem? = null
        for (title in titles) {
            val candidates = vodClient.searchAll(title)
            seasonItem = ppcineesSelectSeasonItem(candidates, listOf(title), season, seriesYear)
            if (seasonItem != null) break
        }
        val vodId = seasonItem?.id
        if (vodId == null) {
            // Not a failure of the portal: the catalogue simply has no entry for this season.
            PpcineesLog.debug("episode: season $season not listed [videoId=$videoId]")
            return null
        }
        val entries = vodClient.resolve(vodId)?.sources.orEmpty()
        val entry = ppcineesSelectEpisode(entries, episode)
        if (entry == null) {
            PpcineesLog.debug("episode: season $season has ${entries.size} episode(s), no $episode [vodId=$vodId]")
            return null
        }
        return Playable(vodId, entry)
    }

    /** El `vod_id` que se resolvió y la entrada reproducible que salió de su `info_new`. */
    private data class Playable(val vodId: String, val entry: PpcineesVodEntry) {
        fun toStream(): NativeVodStream = NativeVodStream(
            url = entry.url,
            // The CDN wants this agent on the playlist AND on every segment; the player's
            // rewriter sets it per request, and this covers the first open of the playlist.
            headers = mapOf("User-Agent" to PpcineesCdn.USER_AGENT),
        )
    }

    /**
     * Sólo los ids de catálogo mapean a un `vod_id`: ids numéricos de TMDB, los que vienen con
     * prefijo `tmdb:` e IMDb `tt…`. Una clave nativa de live o un evento deportivo no es un título
     * de DramaGo.
     */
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
        /** El nombre del grupo que las fuentes de DramaGo llevan en la pantalla de streams. */
        const val SOURCE_NAME = "EsencialVOD"
    }
}
