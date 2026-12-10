@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ext.vod.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.ext.vod.domain.EsencialVodEpisode
import com.nuvio.tv.ui.components.ErrorState
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * The esencialvod detail screen: poster, title, year, rating, genres, synopsis and — for
 * series — the episode list. Spacing and type follow the app's own pages. Playing a title is
 * the stream seam (T7) and is deliberately not here.
 *
 * Display strings are in-code (the string resources live outside this task's edit surfaces).
 */
@Composable
fun EsencialVodDetailScreen(
    viewModel: EsencialVodDetailViewModel = hiltViewModel(),
    onBackPress: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    BackHandler { onBackPress() }

    LaunchedEffect(Unit) {
        viewModel.load()
    }

    when {
        uiState.loading -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
        }
        uiState.failed -> {
            ErrorState(
                message = "This title didn't load right now.",
                onRetry = viewModel::retry,
            )
        }
        else -> {
            val detail = uiState.detail ?: return
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = NuvioTheme.spacing.xl),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = NuvioTheme.spacing.xxxl,
                    end = NuvioTheme.spacing.xxxl,
                    bottom = NuvioTheme.spacing.xxl,
                ),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
            ) {
                item(key = "header") {
                    Header(detail = detail)
                }
                if (detail.card.kind == com.nuvio.tv.ext.vod.domain.EsencialVodKind.SERIES && detail.episodes.isNotEmpty()) {
                    item(key = "episodes_header") {
                        Text(
                            text = "Episodes",
                            style = MaterialTheme.typography.headlineSmall,
                            color = NuvioTheme.colors.TextPrimary,
                        )
                    }
                    items(
                        items = detail.episodes,
                        key = { episode -> "${episode.season}:${episode.episode}" },
                    ) { episode ->
                        EpisodeRow(episode = episode)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(detail: com.nuvio.tv.ext.vod.domain.EsencialVodDetail) {
    Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xl)) {
        val posterUrl = detail.card.posterUrl
        Box(
            modifier = Modifier
                .width(200.dp)
                .height(300.dp)
                .clip(RoundedCornerShape(NuvioTheme.radii.md))
                .background(NuvioTheme.colors.BackgroundCard),
            contentAlignment = Alignment.Center,
        ) {
            if (posterUrl.isNullOrBlank()) {
                Text(
                    text = detail.card.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextSecondary,
                    modifier = Modifier.padding(NuvioTheme.spacing.md),
                )
            } else {
                AsyncImage(
                    model = posterUrl,
                    contentDescription = detail.card.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = detail.card.title,
                style = MaterialTheme.typography.headlineMedium,
                color = NuvioTheme.colors.TextPrimary,
            )
            val facts = buildList {
                detail.card.year?.let { add(it.toString()) }
                detail.rating?.let { add("%.1f".format(it)) }
            }
            if (facts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                Text(
                    text = facts.joinToString("  ·  "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextSecondary,
                )
            }
            if (detail.genres.isNotEmpty()) {
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                Text(
                    text = detail.genres.joinToString("  ·  "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextSecondary,
                )
            }
            detail.synopsis?.let { synopsis ->
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))
                Text(
                    text = synopsis,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun EpisodeRow(episode: EsencialVodEpisode) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = NuvioTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${episode.season}x${"%02d".format(episode.episode)}",
            style = MaterialTheme.typography.labelMedium,
            color = NuvioTheme.colors.TextSecondary,
            modifier = Modifier.width(56.dp),
        )
        Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
        Text(
            text = episode.title ?: "Episode ${episode.episode}",
            style = MaterialTheme.typography.bodyMedium,
            color = NuvioTheme.colors.TextPrimary,
        )
    }
}
