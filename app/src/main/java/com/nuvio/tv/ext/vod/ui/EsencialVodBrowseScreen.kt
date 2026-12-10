@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ext.vod.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ext.vod.domain.EsencialVodKind
import com.nuvio.tv.ui.components.EmptyScreenState
import com.nuvio.tv.ui.components.ErrorState
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.PosterCardDefaults
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.dpadRepeatThrottle
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The esencialvod browse screen: a kind switch, a local search field, and the combined grid of
 * the four sources' posters with paging on scroll. Look and spacing follow
 * [com.nuvio.tv.ui.screens.CatalogSeeAllScreen]; the cards follow the app's own poster idiom.
 *
 * Display strings are in-code (the string resources live outside this task's edit surfaces).
 */
@Composable
fun EsencialVodBrowseScreen(
    viewModel: EsencialVodBrowseViewModel = hiltViewModel(),
    onOpenTitle: (catalogId: String, itemId: String, kind: EsencialVodKind) -> Unit,
    onBackPress: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    BackHandler { onBackPress() }

    // First entry: open the movie grid; every later round answers through the ViewModel.
    LaunchedEffect(Unit) {
        if (uiState.titles.isEmpty() && !uiState.loading) viewModel.open(uiState.kind)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = NuvioTheme.spacing.xl),
    ) {
        Text(
            text = "Esencial VOD",
            style = MaterialTheme.typography.headlineLarge,
            color = NuvioTheme.colors.TextPrimary,
            modifier = Modifier.padding(horizontal = NuvioTheme.spacing.xxxl),
        )

        Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = NuvioTheme.spacing.xxxl),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KindToggle(
                label = "Movies",
                selected = uiState.kind == EsencialVodKind.MOVIE,
                onClick = { if (uiState.kind != EsencialVodKind.MOVIE) viewModel.open(EsencialVodKind.MOVIE) },
            )
            KindToggle(
                label = "Series",
                selected = uiState.kind == EsencialVodKind.SERIES,
                onClick = { if (uiState.kind != EsencialVodKind.SERIES) viewModel.open(EsencialVodKind.SERIES) },
            )
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
            SearchField(
                onSearch = viewModel::search,
                onClear = viewModel::clearSearch,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))

        when {
            uiState.loading && uiState.titles.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    LoadingIndicator()
                }
            }
            uiState.failed && uiState.titles.isEmpty() -> {
                ErrorState(
                    message = "The sources didn't answer right now.",
                    onRetry = viewModel::retry,
                )
            }
            uiState.titles.isEmpty() -> {
                EmptyScreenState(
                    title = "Nothing here right now",
                    subtitle = if (uiState.searching) "No title matched that search." else "This source round came back empty.",
                    icon = Icons.Default.GridView,
                )
            }
            else -> {
                TitleGrid(
                    uiState = uiState,
                    onOpenTitle = onOpenTitle,
                    onLoadMore = viewModel::loadMore,
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun KindToggle(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.colors(
            containerColor = if (selected) NuvioTheme.colors.FocusBackground else NuvioTheme.colors.BackgroundCard,
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContainerColor = NuvioTheme.colors.FocusBackground,
            focusedContentColor = NuvioTheme.colors.Primary,
        ),
        shape = ButtonDefaults.shape(RoundedCornerShape(NuvioTheme.radii.md)),
    ) {
        Text(text = label)
    }
}

@Composable
private fun SearchField(
    onSearch: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf("") }
    OutlinedTextField(
        value = query,
        onValueChange = { value ->
            query = value
            if (value.isBlank()) onClear()
        },
        modifier = modifier,
        keyboardOptions = KeyboardOptions.Default.copy(
            imeAction = ImeAction.Done,
            autoCorrectEnabled = false,
        ),
        keyboardActions = KeyboardActions(
            onDone = {
                onSearch(query)
                keyboardController?.hide()
            },
        ),
        singleLine = true,
        shape = RoundedCornerShape(NuvioTheme.radii.md),
        leadingIcon = {
            androidx.compose.material3.Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
            )
        },
        placeholder = {
            Text(
                text = "Search esencialvod",
                color = NuvioTheme.colors.TextTertiary,
            )
        },
        textStyle = androidx.compose.ui.text.TextStyle(
            textDirection = TextDirection.Content,
        ),
        colors = TextFieldDefaults.colors(
            focusedTextColor = NuvioTheme.colors.TextPrimary,
            unfocusedTextColor = NuvioTheme.colors.TextPrimary,
            cursorColor = NuvioTheme.colors.Primary,
            focusedContainerColor = NuvioTheme.colors.BackgroundCard,
            unfocusedContainerColor = NuvioTheme.colors.BackgroundCard,
        ),
    )
}

@Composable
private fun TitleGrid(
    uiState: EsencialVodBrowseUiState,
    onOpenTitle: (catalogId: String, itemId: String, kind: EsencialVodKind) -> Unit,
    onLoadMore: () -> Unit,
) {
    val gridState = rememberLazyGridState()
    val posterCardStyle = PosterCardDefaults.Style

    // Load the next page when the scroll approaches the bottom — the same trigger
    // CatalogSeeAllScreen uses for its catalog rows.
    LaunchedEffect(gridState, uiState.hasMore, uiState.titles.size) {
        snapshotFlow {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = gridState.layoutInfo.totalItemsCount
            lastVisible to total
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                if (total > 0 && lastVisible >= total - 10) {
                    if (uiState.hasMore && !uiState.loadingMore) onLoadMore()
                }
            }
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = posterCardStyle.width),
        modifier = Modifier.dpadRepeatThrottle(),
        contentPadding = PaddingValues(
            start = NuvioTheme.spacing.xxxl,
            end = NuvioTheme.spacing.xl,
            top = NuvioTheme.spacing.md,
            bottom = NuvioTheme.spacing.xxl,
        ),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
    ) {
        items(
            items = uiState.titles,
            key = { title -> "${title.catalogId}:${title.card.id}:${title.card.kind}" },
        ) { title ->
            EsencialVodPosterCard(
                title = title,
                posterCardStyle = posterCardStyle,
                onClick = {
                    onOpenTitle(title.catalogId, title.card.id, title.card.kind)
                },
            )
        }

        if (uiState.loadingMore) {
            item(key = "loading_more") {
                Box(
                    modifier = Modifier
                        .width(posterCardStyle.width)
                        .height(posterCardStyle.height),
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingIndicator()
                }
            }
        }
    }
}
