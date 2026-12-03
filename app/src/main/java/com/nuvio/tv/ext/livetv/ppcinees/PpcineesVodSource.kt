package com.nuvio.tv.ext.livetv.ppcinees

import com.nuvio.tv.ext.livetv.domain.NativeVodSource
import com.nuvio.tv.ext.livetv.domain.NativeVodStream
import com.nuvio.tv.ext.livetv.magis.MagisTitleLookup

/**
 * El catálogo PPCinees / DramaGo como UNA entrada de la lista de fuentes nativas de VOD
 * ([com.nuvio.tv.ext.livetv.data.NativeVodSources]) — el espejo VOD de `MagisVodSource`.
 *
 * Flujo por título: TMDB (el port [MagisTitleLookup], que en esta app resuelve con el stack de TMDB
 * del fork) → la búsqueda `kw` del portal, el título localizado primero y el original como
 * fallback → `vod/info_new` → su `vod_url` (un master HLS).
 *
 * El master se entrega al player SIN FIRMA a propósito: la compuerta del CDN (S3) se aplica por
 * request en el player ([com.nuvio.tv.ext.livetv.player.PpcineesCdnDataSourceFactory]), porque los
 * segmentos del playlist son relativos y sin firmar y sólo la app puede reescribirlos mientras se
 * abren. Lo único que viaja con el stream es el `User-Agent` que el CDN exige también en el master.
 *
 * Sólo PELÍCULAS, por ahora: el `info_new` del portal contesta una entrada de `vod_collection` por
 * título y las series llevan ahí sus episodios, una forma capturada para una película pero no para
 * un pedido de episodio. Una serie pedida con número de episodio podría entonces reproducir el
 * episodio 1 — y nada le gana a eso, así que contesta vacío.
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
        // Movies only: a series would play the wrong episode, and an empty group is honest.
        if (!type.equals("movie", ignoreCase = true)) return emptyList()
        // Only catalogue ids can map to a `vod_id`: asking the portal for a live key or a sports
        // event only costs a call.
        if (!isCatalogId(videoId)) return emptyList()
        val vodClient = client ?: return emptyList()
        val titleLookup = lookup ?: return emptyList()

        val info = try {
            titleLookup.lookup(videoId, isSeries = false)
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
        var match: PpcineesVodItem? = null
        for (title in titles) {
            match = vodClient.search(title, info.year)
            if (match != null) break
        }
        val vodId = match?.id ?: return emptyList()

        val resolved = vodClient.resolve(vodId)
        val source = resolved?.sources?.firstOrNull()
        if (source == null) {
            logFailure("info_new gave no playable url [vodId=$vodId]")
            return emptyList()
        }
        // Host and last path segment only: the URL is public catalogue data, but a full URL in the
        // log is what makes a "which CDN failed" question unanswerable.
        PpcineesLog.debug(
            "streams: vod=$vodId host=${source.url.substringAfter("://").substringBefore('/')} " +
                "path=…${source.url.substringBefore('?').takeLast(20)} p2p=${source.isP2p}",
        )
        return listOf(
            NativeVodStream(
                url = source.url,
                // The CDN wants this agent on the playlist AND on every segment; the player's
                // rewriter sets it per request, and this covers the first open of the playlist.
                headers = mapOf("User-Agent" to PpcineesCdn.USER_AGENT),
            ),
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
        const val SOURCE_NAME = "DramaGo"
    }
}
