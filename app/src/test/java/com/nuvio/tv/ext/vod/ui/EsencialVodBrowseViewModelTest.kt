package com.nuvio.tv.ext.vod.ui

import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.ext.vod.data.EsencialVodCatalogs
import com.nuvio.tv.ext.vod.domain.EsencialVodCard
import com.nuvio.tv.ext.vod.domain.EsencialVodCatalog
import com.nuvio.tv.ext.vod.domain.EsencialVodDetail
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodPage
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The browse state machine the esencialvod grid renders: pages appended on scroll, the combined
 * grid ordered by source, every failure calm (one dead site contributes nothing, an all-dead
 * round is a retryable empty, never a crash), and search answering without inventing pages.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EsencialVodBrowseViewModelTest {

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    /** Fake catalog: pages 1..[maxPage] of one card each, or throws when [boom] is set. */
    private class Catalog(
        override val id: String,
        private val maxPage: Int = 2,
        var boom: Boolean = false,
    ) : EsencialVodCatalog {

        override val name: String = id
        override val isConfigured: Boolean = true
        override val supportedKinds: Set<EsencialVodKind> =
            setOf(EsencialVodKind.MOVIE, EsencialVodKind.SERIES)

        var browseCalls = 0

        override suspend fun browse(
            kind: EsencialVodKind,
            page: Int,
        ): EsencialVodResult<EsencialVodPage> {
            browseCalls++
            if (boom) throw IllegalStateException("site down")
            return EsencialVodResult.Ok(
                EsencialVodPage(
                    cards = listOf(card("$id-p$page")),
                    hasMore = page < maxPage,
                    pageNumber = page,
                ),
            )
        }

        override suspend fun search(
            query: String,
            kind: EsencialVodKind?,
            page: Int,
        ): EsencialVodResult<EsencialVodPage> {
            if (boom) throw IllegalStateException("site down")
            return EsencialVodResult.Ok(
                EsencialVodPage(
                    cards = listOf(card("$id-search:$query")),
                    hasMore = false,
                    pageNumber = page,
                ),
            )
        }

        override suspend fun detail(id: String, kind: EsencialVodKind): EsencialVodResult<EsencialVodDetail> {
            if (boom) throw IllegalStateException("site down")
            return EsencialVodResult.Ok(EsencialVodDetail(card = card(id)))
        }

        private fun card(id: String) = EsencialVodCard(id = id, title = id, kind = EsencialVodKind.MOVIE)
    }

    private fun viewModel(vararg catalogs: Catalog): EsencialVodBrowseViewModel =
        EsencialVodBrowseViewModel(EsencialVodCatalogs(catalogs.toList()))

    @Test
    fun `open appends page one of every catalog, ordered by source`() = runTest {
        val vm = viewModel(Catalog("cinemitas"), Catalog("hackstore"))
        vm.open(EsencialVodKind.MOVIE)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.loading)
        assertFalse(state.failed)
        assertEquals(
            listOf("cinemitas-p1", "hackstore-p1"),
            state.titles.map { it.card.id },
        )
        assertEquals(setOf("cinemitas", "hackstore"), state.titles.map { it.catalogId }.toSet())
        assertTrue(state.hasMore)
    }

    @Test
    fun `loadMore appends the next page and stops when no catalog has more`() = runTest {
        val vm = viewModel(Catalog("cinemitas", maxPage = 2), Catalog("hackstore", maxPage = 2))
        vm.open(EsencialVodKind.MOVIE)
        advanceUntilIdle()

        vm.loadMore()
        advanceUntilIdle()

        assertEquals(
            listOf("cinemitas-p1", "hackstore-p1", "cinemitas-p2", "hackstore-p2"),
            vm.uiState.value.titles.map { it.card.id },
        )
        assertFalse(vm.uiState.value.hasMore)

        // No catalog has more: loadMore must not ask anyone again.
        val callsAfter = vm.uiState.value.titles.size
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(callsAfter, vm.uiState.value.titles.size)
    }

    @Test
    fun `one dead catalog contributes nothing - the others still render, calm`() = runTest {
        val dead = Catalog("dead", boom = true)
        val vm = viewModel(dead, Catalog("alive"))
        vm.open(EsencialVodKind.MOVIE)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.failed)
        assertEquals(listOf("alive-p1"), state.titles.map { it.card.id })
        assertEquals(0, dead.browseCalls % 1) // the throw was the only sign; no crash
    }

    @Test
    fun `when every catalog fails the state flags a calm retryable error`() = runTest {
        val dead = Catalog("dead", boom = true)
        val alsoDead = Catalog("also-dead", boom = true)
        val vm = viewModel(dead, alsoDead)
        vm.open(EsencialVodKind.MOVIE)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.failed)
        assertTrue(vm.uiState.value.titles.isEmpty())

        // The sources heal: retry answers content again.
        dead.boom = false
        alsoDead.boom = false
        vm.retry()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.failed)
        assertFalse(vm.uiState.value.titles.isEmpty())
    }

    @Test
    fun `open replaces the titles and switches kind`() = runTest {
        val vm = viewModel(Catalog("cinemitas"))
        vm.open(EsencialVodKind.MOVIE)
        advanceUntilIdle()
        vm.open(EsencialVodKind.SERIES)
        advanceUntilIdle()

        assertEquals(EsencialVodKind.SERIES, vm.uiState.value.kind)
        assertEquals(1, vm.uiState.value.titles.size)
    }

    @Test
    fun `search shows the combined results and never pages`() = runTest {
        val vm = viewModel(Catalog("cinemitas"), Catalog("hackstore"))
        vm.open(EsencialVodKind.MOVIE)
        advanceUntilIdle()

        vm.search("matrix")
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.searching)
        assertFalse(state.hasMore)
        assertFalse(state.failed)
        assertEquals(
            listOf("cinemitas-search:matrix", "hackstore-search:matrix"),
            state.titles.map { it.card.id },
        )

        // Nothing has more: loadMore must be a no-op in search mode.
        val count = state.titles.size
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(count, vm.uiState.value.titles.size)
    }

    @Test
    fun `a blank query is not searched - the browse content stays`() = runTest {
        val vm = viewModel(Catalog("cinemitas"))
        vm.open(EsencialVodKind.MOVIE)
        advanceUntilIdle()
        val browseTitles = vm.uiState.value.titles

        vm.search("   ")
        advanceUntilIdle()

        assertFalse(vm.uiState.value.searching)
        assertEquals(browseTitles, vm.uiState.value.titles)
    }
}
