package com.nuvio.tv.ext.vod.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.ext.vod.data.EsencialVodCatalogs
import com.nuvio.tv.ext.vod.domain.EsencialVodDetail
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The detail state machine: the full title page of one card from ONE catalog, with every
 * failure (dead site, unknown catalog id, missing route arg) answered as a calm retryable
 * state — never a crash.
 */
data class EsencialVodDetailUiState(
    val loading: Boolean = false,
    val detail: EsencialVodDetail? = null,
    val failed: Boolean = false,
)

/**
 * The ViewModel behind the esencialvod detail screen. The route carries the card's catalog id,
 * the card's own id and its kind — exactly what [EsencialVodCatalogs.detail] needs.
 */
@HiltViewModel
class EsencialVodDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val catalogs: EsencialVodCatalogs,
) : ViewModel() {

    private val catalogId: String = savedStateHandle.get<String>(ARG_CATALOG_ID).orEmpty()
    private val itemId: String = savedStateHandle.get<String>(ARG_ITEM_ID).orEmpty()
    private val kind: EsencialVodKind =
        if (savedStateHandle.get<String>(ARG_ITEM_KIND) == KIND_SERIES) {
            EsencialVodKind.SERIES
        } else {
            EsencialVodKind.MOVIE
        }

    private val _uiState = MutableStateFlow(EsencialVodDetailUiState())
    val uiState: StateFlow<EsencialVodDetailUiState> = _uiState.asStateFlow()

    /** Loads the title page once per navigation; [retry] re-runs the same round. */
    fun load() {
        if (_uiState.value.loading) return
        _uiState.value = EsencialVodDetailUiState(loading = true)
        viewModelScope.launch {
            val result = catalogs.detail(catalogId, itemId, kind)
            _uiState.value = when (result) {
                is com.nuvio.tv.ext.vod.domain.EsencialVodResult.Ok ->
                    EsencialVodDetailUiState(detail = result.data)
                else ->
                    // A typed failure, an unknown catalog id, or a missing route arg:
                    // a calm retryable error, never a crash.
                    EsencialVodDetailUiState(failed = true)
            }
        }
    }

    fun retry() {
        load()
    }

    companion object {
        /** Route argument names, shared with [com.nuvio.tv.ui.navigation.Screen.EsencialVodDetail]. */
        const val ARG_CATALOG_ID = "catalogId"
        const val ARG_ITEM_ID = "itemId"
        const val ARG_ITEM_KIND = "itemKind"
        const val KIND_SERIES = "series"
    }
}
