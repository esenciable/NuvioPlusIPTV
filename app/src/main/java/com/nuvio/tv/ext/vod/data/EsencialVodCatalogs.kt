package com.nuvio.tv.ext.vod.data

import com.nuvio.tv.ext.vod.domain.EsencialVodCatalog
import com.nuvio.tv.ext.vod.domain.EsencialVodDetail
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodPage
import com.nuvio.tv.ext.vod.domain.EsencialVodResult

/**
 * The list of esencialvod catalogs, injected as ONE dependency the catalog UI iterates without
 * naming any of them — the catalog-path mirror of
 * [com.nuvio.tv.ext.livetv.data.NativeVodSources].
 *
 * The same disabled-config and failure-isolation contracts are carried here: [configuredCatalogs]
 * drops every unconfigured catalog entirely (absent, never failed), and the resolve helpers
 * isolate each catalog's failure to that catalog — a dead site contributes nothing rather than
 * sinking the others.
 */
class EsencialVodCatalogs(private val entries: List<EsencialVodCatalog>) {

    /** Every catalog, in injection order (the order the UI tabs render in). */
    val all: List<EsencialVodCatalog> get() = entries.toList()

    /** The catalogs with a usable configuration; an unconfigured catalog is ABSENT, never failed. */
    fun configuredCatalogs(): List<EsencialVodCatalog> = entries.filter { it.isConfigured }

    /** The configured catalog by [id], or null — the UI never assumes an id exists. */
    fun byId(id: String): EsencialVodCatalog? = configuredCatalogs().firstOrNull { it.id == id }

    /**
     * Aggregated browse: asks every CONFIGURED catalog serving [kind] and keeps each catalog's
     * page keyed by its id. A catalog that fails (or doesn't support the kind) simply misses from
     * the result — the caller renders the surviving pages, never an all-or-nothing error.
     */
    suspend fun browseAll(
        kind: EsencialVodKind,
        page: Int,
        onError: (EsencialVodCatalog, Throwable) -> Unit = { _, _ -> },
    ): Map<String, EsencialVodResult<EsencialVodPage>> {
        val results = mutableMapOf<String, EsencialVodResult<EsencialVodPage>>()
        for (catalog in configuredCatalogs()) {
            if (kind !in catalog.supportedKinds) continue
            val result = runCatalog(catalog, onError) { it.browse(kind, page) }
            if (result != null) results[catalog.id] = result
        }
        return results
    }

    /**
     * Aggregated search across every configured catalog; same contract as [browseAll]. `kind`
     * filters which catalogs participate (`null` = every kind each catalog supports).
     */
    suspend fun searchAll(
        query: String,
        kind: EsencialVodKind?,
        page: Int,
        onError: (EsencialVodCatalog, Throwable) -> Unit = { _, _ -> },
    ): Map<String, EsencialVodResult<EsencialVodPage>> {
        val results = mutableMapOf<String, EsencialVodResult<EsencialVodPage>>()
        for (catalog in configuredCatalogs()) {
            if (kind != null && kind !in catalog.supportedKinds) continue
            val result = runCatalog(catalog, onError) { it.search(query, kind, page) }
            if (result != null) results[catalog.id] = result
        }
        return results
    }

    /**
     * Detail of one title by CATALOG id (the [EsencialVodCard.id] the card was browsed from):
     * only the named catalog is asked. Failures bubble as the typed result, never an exception.
     */
    suspend fun detail(
        catalogId: String,
        id: String,
        kind: EsencialVodKind,
        onError: (EsencialVodCatalog, Throwable) -> Unit = { _, _ -> },
    ): EsencialVodResult<EsencialVodDetail>? {
        val catalog = byId(catalogId) ?: return null
        return runCatalog(catalog, onError) { it.detail(id, kind) }
    }

    /**
     * Runs one call behind the isolation catch: CancellationException always rethrows (the
     * caller is going away — the same carve-out NativeVodSources keeps), every other failure is
     * handed to [onError] and answered `null` (this catalog contributes nothing this turn).
     */
    private suspend fun <T : EsencialVodResult<*>> runCatalog(
        catalog: EsencialVodCatalog,
        onError: (EsencialVodCatalog, Throwable) -> Unit,
        call: suspend (EsencialVodCatalog) -> T,
    ): T? = try {
        call(catalog)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(catalog, e)
        null
    }
}
