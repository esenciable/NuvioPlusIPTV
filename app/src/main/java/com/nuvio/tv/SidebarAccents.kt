package com.nuvio.tv

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * The calm main menu: grey entries, a white pill under the remote, and one gold bar on the page
 * you're on. False (the profile row, or anything new from upstream) keeps Nuvio's own colours.
 */
internal fun isMenuEntry(iconRes: Int?, icon: ImageVector?): Boolean =
    icon == Icons.Default.Home || icon == Icons.Default.Explore || icon == Icons.Default.LiveTv ||
        icon == Icons.Default.EmojiEvents || icon == Icons.Default.VideoLibrary ||
        icon == Icons.Default.RadioButtonChecked || iconRes == R.raw.sidebar_search ||
        iconRes == R.raw.sidebar_library || iconRes == R.raw.sidebar_settings

internal val MenuIdle = Color(0xFFB4B8C4)
internal val MenuCurrent = Color.White
internal val MenuFocus = Color.White
internal val MenuFocusInk = Color(0xFF0B1020)
private val MenuGold = Color(0xFFE8B84B)

internal fun Modifier.currentPageBar(show: Boolean): Modifier = if (!show) this else drawBehind {
    val width = 3.dp.toPx()
    drawRoundRect(
        color = MenuGold,
        topLeft = Offset(4.dp.toPx(), size.height * 0.25f),
        size = Size(width, size.height * 0.5f),
        cornerRadius = CornerRadius(width / 2, width / 2)
    )
}
