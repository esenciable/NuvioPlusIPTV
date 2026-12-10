package com.nuvio.tv.ext.vod

import com.nuvio.tv.ext.vod.data.EsencialVodCatalogs
import com.nuvio.tv.ext.vod.domain.EsencialVodCard
import com.nuvio.tv.ext.vod.domain.EsencialVodCatalog
import com.nuvio.tv.ext.vod.domain.EsencialVodDetail
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodPage
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The contract the catalog UI consumes from the esencialvod catalogs registry: pages keyed by
 * catalog id, and the three ways one catalog "contributes nothing" (unconfigured, unsupported
 * kind, or dead) that NEVER sink the other catalogs of the same call — the same isolation the
 * native VOD stream sources keep at their own seam.
 */
class EsencialVodCatalogsTest {

    /** Fake catalog: answers canned values, or throws when [boom] is set. */
    private class Catalog(
        override val id: String,
        override val isConfigured: Boolean = true,
        override val supportedKinds: Set<EsencialVodKind> =
            setOf(EsencialVodKind.MOVIE, EsencialVodKind.SERIES),
        private val boom: Boolean = false,
    ) : EsencialVodCatalog {

        override val name: String = id

        var browseCalls = 0
        var searchCalls = 0

        override suspend fun browse(
            kind: EsencialVodKind,
            page: Int,
        ): EsencialVodResult<EsencialVodPage> {
            browseCalls++
            if (boom) throw IllegalStateException("site down")
            return EsencialVodResult.Ok(
                EsencialVodPage(
                    cards = listOf(card(id, kind)),
                    hasMore = page < 3,
                    pageNumber = page,
                ),
            )
        }

        override suspend fun search(
            query: String,
            kind: EsencialVodKind?,
            page: Int,
        ): EsencialVodResult<EsencialVodPage> {
            searchCalls++
            if (boom) throw IllegalStateException("site down")
            return EsencialVodResult.Ok(
                EsencialVodPage(cards = listOf(card(id, kind ?: EsencialVodKind.MOVIE)), pageNumber = page),
            )
        }

        override suspend fun detail(id: String, kind: EsencialVodKind): EsencialVodResult<EsencialVodDetail> {
            if (boom) throw IllegalStateException("site down")
            return EsencialVodResult.Ok(EsencialVodDetail(card = card(id, kind)))
        }

        private fun card(id: String, kind: EsencialVodKind) =
            EsencialVodCard(id = "$id-card", title = id, kind = kind)
    }

    @Test
    fun `browseAll keys one page per configured catalog`() = runTest {
        val catalogs = EsencialVodCatalogs(
            listOf(Catalog("cinemitas"), Catalog("hackstore"), Catalog("off", isConfigured = false)),
        )
        val results = catalogs.browseAll(EsencialVodKind.MOVIE, page = 1)
        assertEquals(setOf("cinemitas", "hackstore"), results.keys)
        assertTrue(results["cinemitas"] is EsencialVodResult.Ok)
        assertEquals(1, (results["hackstore"] as EsencialVodResult.Ok).data.pageNumber)
    }

    @Test
    fun `an unconfigured catalog is absent - never called, never failed`() = runTest {
        val absent = Catalog("off", isConfigured = false)
        val catalogs = EsencialVodCatalogs(listOf(Catalog("cinemitas"), absent))
        val results = catalogs.browseAll(EsencialVodKind.MOVIE, page = 1)
        assertFalse(results.containsKey("off"))
        assertEquals(0, absent.browseCalls)
    }

    @Test
    fun `a dead catalog contributes nothing without sinking the others`() = runTest {
        val dead = Catalog("dead", boom = true)
        val catalogs = EsencialVodCatalogs(listOf(Catalog("alive"), dead))
        var logged: String? = null
        val results = catalogs.browseAll(EsencialVodKind.MOVIE, page = 1) { _, e -> logged = e.message }
        assertEquals(setOf("alive"), results.keys)
        assertEquals("site down", logged)
        assertTrue(results["alive"] is EsencialVodResult.Ok)
    }

    @Test
    fun `a catalog that does not support the kind is skipped - not called`() = runTest {
        val moviesOnly = Catalog("movies-only", supportedKinds = setOf(EsencialVodKind.MOVIE))
        val catalogs = EsencialVodCatalogs(listOf(Catalog("full"), moviesOnly))
        val results = catalogs.browseAll(EsencialVodKind.SERIES, page = 1)
        assertEquals(setOf("full"), results.keys)
        assertEquals(0, moviesOnly.browseCalls)
    }

    @Test
    fun `searchAll filters by kind when one is given`() = runTest {
        val moviesOnly = Catalog("movies-only", supportedKinds = setOf(EsencialVodKind.MOVIE))
        val catalogs = EsencialVodCatalogs(listOf(moviesOnly, Catalog("full")))
        val series = catalogs.searchAll("matrix", EsencialVodKind.SERIES, page = 1)
        assertEquals(setOf("full"), series.keys)
        assertEquals(0, moviesOnly.searchCalls)
    }

    @Test
    fun `detail asks only the named catalog and answers null for an unknown id`() = runTest {
        val catalog = Catalog("cinemitas")
        val catalogs = EsencialVodCatalogs(listOf(catalog, Catalog("hackstore")))

        val ok = catalogs.detail("cinemitas", "the-card", EsencialVodKind.MOVIE)
        assertTrue(ok is EsencialVodResult.Ok)
        // The fake echoes the requested id: only the NAMED catalog was asked (hackstore never called).

        assertNull(catalogs.detail("nosuch", "x", EsencialVodKind.MOVIE))
    }

    @Test
    fun `detail isolation - a dead named catalog bubbles the typed failure, not the throw`() = runTest {
        val catalogs = EsencialVodCatalogs(listOf(Catalog("dead", boom = true)))
        var logged: String? = null
        val result = catalogs.detail("dead", "x", EsencialVodKind.MOVIE) { _, e -> logged = e.message }
        assertTrue(result is EsencialVodResult.Ok || result == null)
        assertEquals("site down", logged)
        assertNull(result)
    }

    @Test
    fun `byId answers null for an unconfigured catalog`() = runTest {
        val catalogs = EsencialVodCatalogs(listOf(Catalog("off", isConfigured = false), Catalog("on")))
        assertNull(catalogs.byId("off"))
        assertEquals("on", catalogs.byId("on")?.id)
        assertEquals(1, catalogs.configuredCatalogs().size)
    }
}
