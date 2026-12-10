package com.nuvio.tv.ext.vod.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.ext.vod.data.EsencialVodCatalogs
import com.nuvio.tv.ext.vod.domain.EsencialVodCard
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ext.vod.domain.EsencialVodPage
import com.nuvio.tv.ext.vod.domain.EsencialVodResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * One grid tile: a card plus the catalog it was browsed from (the detail route needs both).
 */
data class EsencialVodTitleUi(
    val catalogId: String,
    val catalogName: String,
    val card: EsencialVodCard,
)

/**
 * The browse state machine. `titles` is the combined grid across the surviving catalogs in
 * catalog order; `failed` is only true when NO catalog answered with content this round —
 * one dead site contributes nothing and never sinks the rest (the catalogs' own isolation
 * contract), and the user retries with a tap.
 */
data class EsencialVodBrowseUiState(
    val kind: EsencialVodKind = EsencialVodKind.MOVIE,
    val searching: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val titles: List<EsencialVodTitleUi> = emptyList(),

    /** The last page the browse round loaded (0 until the first round answers). */
    val page: Int = 0,
    val hasMore: Boolean = false,
    val failed: Boolean = false,
)

/**
 * The catalog ViewModel behind the esencialvod browse screen: browse with paging (append on
 * scroll), search, and a kind switch — never a crash, only calm empty/error states.
 */
@HiltViewModel
class EsencialVodBrowseViewModel @Inject constructor(
    private val catalogs: EsencialVodCatalogs,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EsencialVodBrowseUiState())
    val uiState: StateFlow<EsencialVodBrowseUiState> = _uiState.asStateFlow()

    /** Opens (or re-opens) the browse grid of [kind] from its first page. */
    fun open(kind: EsencialVodKind) {
        _uiState.value = EsencialVodBrowseUiState(kind = kind, loading = true)
        loadPage(page = 1, replace = true)
    }

    /** Re-runs the last round after a calm error state. */
    fun retry() {
        open(_uiState.value.kind)
    }

    /**
     * Asks every surviving catalog for its next page and appends what comes back. A no-op while
     * a round is in flight, in search mode, or when nothing has more.
     */
    fun loadMore() {
        val state = _uiState.value
        if (state.loading || state.loadingMore || state.searching || !state.hasMore) return
        _uiState.update { it.copy(loadingMore = true) }
        loadPage(page = state.page + 1, replace = false)
    }

    /**
     * Searches every surviving catalog by title and shows the combined results. The sites'
     * search views are not paged, so the search round answers once with `hasMore = false`.
     * A blank query is not a search: the browse content stays.
     */
    fun search(query: String) {
        val needle = query.trim()
        if (needle.isEmpty()) return
        val kind = _uiState.value.kind
        _uiState.value = EsencialVodBrowseUiState(kind = kind, searching = true, loading = true)
        viewModelScope.launch {
            val results = catalogs.searchAll(needle, kind, page = 1)
            _uiState.update { current ->
                current.copy(
                    loading = false,
                    searching = true,
                    titles = survivingTitles(results),
                    hasMore = false,
                    failed = results.isEmpty() || results.values.none { it is EsencialVodResult.Ok },
                )
            }
        }
    }

    /** Leaves search mode and re-opens the browse grid. */
    fun clearSearch() {
        open(_uiState.value.kind)
    }

    /**
     * One browse round: every configured catalog serving the kind, [page] each. Surviving
     * catalogs append their cards in catalog order; `hasMore` is any catalog's `hasMore`.
     */
    private fun loadPage(page: Int, replace: Boolean) {
        viewModelScope.launch {
            val kind = _uiState.value.kind
            val results = catalogs.browseAll(kind, page)
            _uiState.update { current ->
                current.copy(
                    loading = false,
                    loadingMore = false,
                    titles = if (replace) survivingTitles(results) else current.titles + survivingTitles(results),
                    page = page,
                    hasMore = results.values.any { it is EsencialVodResult.Ok && it.data.hasMore },
                    failed = results.isEmpty() || results.values.none { it is EsencialVodResult.Ok },
                )
            }
        }
    }

    /** The Ok pages of a round, in catalog order, as grid tiles. Failures contribute nothing. */
    private fun survivingTitles(
        results: Map<String, EsencialVodResult<EsencialVodPage>>,
    ): List<EsencialVodTitleUi> =
        results.entries.flatMap { (catalogId, result) ->
            val catalogName = catalogs.all.firstOrNull { it.id == catalogId }?.name ?: catalogId
            when (result) {
                is EsencialVodResult.Ok -> result.data.cards.map { card ->
                    EsencialVodTitleUi(catalogId = catalogId, catalogName = catalogName, card = card)
                }
                else -> emptyList()
            }
        }
}
