package com.nuvio.tv.ext.vod.ui

import androidx.lifecycle.SavedStateHandle
import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.ext.vod.data.EsencialVodCatalogs
import com.nuvio.tv.ext.vod.domain.EsencialVodCard
import com.nuvio.tv.ext.vod.domain.EsencialVodCatalog
import com.nuvio.tv.ext.vod.domain.EsencialVodDetail
import com.nuvio.tv.ext.vod.domain.EsencialVodEpisode
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodPage
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The detail state machine the esencialvod title page renders: the full card (poster, year,
 * genres, synopsis, episodes for series) with every failure answered as a calm retryable state,
 * never a crash.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EsencialVodDetailViewModelTest {

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    /** Fake catalog: canned detail, or throws when [boom] is set. */
    private class Catalog(
        override val id: String,
        var boom: Boolean = false,
        private val detail: EsencialVodDetail? = null,
    ) : EsencialVodCatalog {

        override val name: String = id
        override val isConfigured: Boolean = true
        override val supportedKinds: Set<EsencialVodKind> =
            setOf(EsencialVodKind.MOVIE, EsencialVodKind.SERIES)

        override suspend fun browse(
            kind: EsencialVodKind,
            page: Int,
        ): EsencialVodResult<EsencialVodPage> = EsencialVodResult.Ok(EsencialVodPage(emptyList(), pageNumber = page))

        override suspend fun search(
            query: String,
            kind: EsencialVodKind?,
            page: Int,
        ): EsencialVodResult<EsencialVodPage> = EsencialVodResult.Ok(EsencialVodPage(emptyList(), pageNumber = page))

        override suspend fun detail(id: String, kind: EsencialVodKind): EsencialVodResult<EsencialVodDetail> {
            if (boom) throw IllegalStateException("site down")
            val canned = detail ?: EsencialVodDetail(card = EsencialVodCard(id = id, title = id, kind = kind))
            return EsencialVodResult.Ok(canned)
        }
    }

    private fun savedState(catalogId: String = "cinemitas", itemId: String = "the-title", kind: String = "movie") =
        SavedStateHandle(
            mapOf(
                EsencialVodDetailViewModel.ARG_CATALOG_ID to catalogId,
                EsencialVodDetailViewModel.ARG_ITEM_ID to itemId,
                EsencialVodDetailViewModel.ARG_ITEM_KIND to kind,
            ),
        )

    @Test
    fun `load renders the title with its episodes`() = runTest {
        val canned = EsencialVodDetail(
            card = EsencialVodCard(id = "the-title", title = "The Title", kind = EsencialVodKind.SERIES, year = 2019),
            synopsis = "a synopsis",
            genres = listOf("Drama"),
            episodes = listOf(EsencialVodEpisode(season = 1, episode = 1, title = "Pilot")),
        )
        val vm = EsencialVodDetailViewModel(savedState(), EsencialVodCatalogs(listOf(Catalog("cinemitas", detail = canned))))
        vm.load()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.loading)
        assertFalse(state.failed)
        assertEquals("The Title", state.detail?.card?.title)
        assertEquals(2019, state.detail?.card?.year)
        assertEquals(listOf("Drama"), state.detail?.genres)
        assertEquals("a synopsis", state.detail?.synopsis)
        assertEquals(listOf(EsencialVodEpisode(season = 1, episode = 1, title = "Pilot")), state.detail?.episodes)
    }

    @Test
    fun `a dead catalog is a calm retryable error, never a crash`() = runTest {
        val catalog = Catalog("cinemitas", boom = true)
        val vm = EsencialVodDetailViewModel(savedState(), EsencialVodCatalogs(listOf(catalog)))
        vm.load()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.failed)
        assertNull(vm.uiState.value.detail)

        // The site heals: retry answers the title again.
        catalog.boom = false
        vm.retry()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.failed)
        assertEquals("the-title", vm.uiState.value.detail?.card?.title)
    }

    @Test
    fun `an unknown catalog id is a calm error too`() = runTest {
        val vm = EsencialVodDetailViewModel(
            savedState(catalogId = "nosuch"),
            EsencialVodCatalogs(listOf(Catalog("cinemitas"))),
        )
        vm.load()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.failed)
        assertNull(vm.uiState.value.detail)
    }

    @Test
    fun `a missing route id is a calm error, not a crash`() = runTest {
        val vm = EsencialVodDetailViewModel(
            SavedStateHandle(emptyMap()),
            EsencialVodCatalogs(listOf(Catalog("cinemitas"))),
        )
        vm.load()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.failed)
    }

    @Test
    fun `the kind string parses the series kind`() = runTest {
        val vm = EsencialVodDetailViewModel(
            savedState(kind = "series"),
            EsencialVodCatalogs(listOf(Catalog("cinemitas"))),
        )
        vm.load()
        advanceUntilIdle()

        assertEquals(EsencialVodKind.SERIES, vm.uiState.value.detail?.card?.kind)
    }
}
