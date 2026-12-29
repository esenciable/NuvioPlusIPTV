package com.nuvio.tv.livetv.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Colours of the modern guide (the flat dark look of the mockup). */
internal object GuideLook {
    val Page = Color(0xFF0B0E14)
    val Card = Color(0xFF151A24)
    val CardBorder = Color(0xFF222A38)
    val Airing = Color(0xFFFFFFFF)
    val AiringText = Color(0xFF0E121A)
    val AiringSub = Color(0xFF4A5162)
    val AiringBar = Color(0xFF7AB2FF)
    val Muted = Color(0xFF9AA4B8)
    val Number = Color(0xFF8791A6)
    val PillBorder = Color(0xFF3A4560)
    val PillText = Color(0xFFB8C4DC)
    val ChipBorder = Color(0xFF2A3345)
    val NowCard = Color(0xFF1B2A44)
    val NowCardBorder = Color(0xFF2F4A78)
}

private val QUALITY_WORDS = listOf("UHD", "4K", "FHD", "HD", "SD")

/**
 * A channel name and the picture-quality word it ends with ("UK| SKY SPORTS+ FHD" gives the name
 * and "FHD"), so the guide can show the word as a small pill after the name instead of in it.
 * Only a word at the very end counts; a name that is nothing but the word is left alone.
 */
internal fun splitQualityTag(name: String): Pair<String, String?> {
    val trimmed = name.trim()
    for (q in QUALITY_WORDS) {
        if (trimmed.length > q.length + 1 && trimmed.endsWith(" $q", ignoreCase = true)) {
            return trimmed.dropLast(q.length + 1).trimEnd() to q
        }
    }
    return trimmed to null
}

/** The small outlined quality pill (FHD, 4K…) after a channel's name. */
@Composable
internal fun QualityPill(text: String, modifier: Modifier = Modifier) {
    LiveText(
        text,
        modifier = modifier
            .border(1.dp, GuideLook.PillBorder, RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        color = GuideLook.PillText,
        size = 10.sp,
        weight = FontWeight.ExtraBold
    )
}
