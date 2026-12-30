package com.nuvio.tv.livetv.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.livetv.model.GuideHealth
import com.nuvio.tv.livetv.model.GuideHealthStore
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** The guide in plain words: how many channels have one, which guides help, and what is missing. */
@Composable
fun GuideHealthDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { GuideHealthStore.ensureLoaded(context.filesDir) }
    val health by GuideHealthStore.state.collectAsStateWithLifecycle()
    LiveDialog(onDismiss = onDismiss, width = 860.dp) {
        LiveText("Guide health", size = 20.sp, weight = FontWeight.Bold)
        val h = health
        if (h == null) {
            LiveText(
                "Nothing yet. Open Live TV and run Update Everything Now (or update the playlist), then come back.",
                color = NuvioTheme.colors.TextSecondary, size = 14.sp, maxLines = 3
            )
        } else {
            LiveText(
                "As of " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(h.at)) +
                    ". ▲ ▼ to scroll.",
                color = NuvioTheme.colors.TextSecondary, size = 13.sp
            )
            Spacer(Modifier.height(8.dp))
            val scope = rememberCoroutineScope()
            val state = rememberLazyListState()
            val focus = remember { FocusRequester() }
            var focused by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { delay(60); runCatching { focus.requestFocus() } }
            LazyColumn(
                state = state,
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier
                    .heightIn(max = 380.dp)
                    .border(
                        if (focused) 2.dp else 1.dp,
                        if (focused) NuvioTheme.colors.FocusRing else Color.Transparent,
                        RoundedCornerShape(8.dp)
                    )
                    .padding(8.dp)
                    .focusRequester(focus)
                    .onFocusChanged { focused = it.isFocused }
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionUp -> {
                                if (!state.canScrollBackward) return@onPreviewKeyEvent false
                                scope.launch { state.scrollBy(-240f) }; true
                            }
                            Key.DirectionDown -> {
                                if (!state.canScrollForward) return@onPreviewKeyEvent false
                                scope.launch { state.scrollBy(240f) }; true
                            }
                            else -> false
                        }
                    }
                    .focusable()
            ) {
                item {
                    LiveText(
                        "${h.covered} of ${h.total} channels have a guide (${h.percent}%)",
                        size = 18.sp, weight = FontWeight.SemiBold
                    )
                }
                item { Spacer(Modifier.height(6.dp)); LiveText("Your guides", size = 14.sp, weight = FontWeight.Bold) }
                if (h.guides.isEmpty()) item { LiveText("No guide files were read.", size = 13.sp, color = NuvioTheme.colors.TextSecondary) }
                h.guides.forEach { g ->
                    item {
                        val tag = if (g.yours) "Yours: " else ""
                        val verdict = when {
                            g.channels == 0 -> "empty"
                            g.withListings == 0 -> "has channels but no programmes in the window"
                            g.used == 0 -> "${g.withListings} with programmes, none of your channels match"
                            else -> "${g.used} of your channels use it"
                        }
                        LiveText("$tag${g.name}: ${g.channels} channels, $verdict", size = 13.sp, maxLines = 3)
                    }
                }
                if (h.groups.isNotEmpty()) {
                    item { Spacer(Modifier.height(6.dp)); LiveText("Groups with the least guide", size = 14.sp, weight = FontWeight.Bold) }
                    h.groups.forEach { g ->
                        item { LiveText("${g.name}: ${g.covered} of ${g.total}", size = 13.sp) }
                    }
                }
                if (h.missingSports.isNotEmpty()) {
                    item { Spacer(Modifier.height(6.dp)); LiveText("Sports channels with no guide", size = 14.sp, weight = FontWeight.Bold) }
                    h.missingSports.forEach { n -> item { LiveText(n, size = 13.sp, maxLines = 2) } }
                    item {
                        LiveText(
                            "If a channel you watch is here, add a guide that lists it under TV Guides (EPG). " +
                                "Event slots and numbered PPV channels usually have no guide anywhere.",
                            size = 12.sp, color = NuvioTheme.colors.TextSecondary, maxLines = 4
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        MenuItem("Close", onClick = onDismiss)
    }
}
