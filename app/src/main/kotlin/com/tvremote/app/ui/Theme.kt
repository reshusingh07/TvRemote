package com.tvremote.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val Walnut = Color(0xFF1E1613)
private val Rubber = Color(0xFF32261F)
private val RubberRaised = Color(0xFF453529)
private val Linen = Color(0xFFF3E7D7)
private val Dust = Color(0xFFC2AE99)
private val Lamp = Color(0xFFF0B45B)
private val Ember = Color(0xFFF08A70)

/** Warm and dim on purpose: the remote is used in a dark room next to a bright TV. */
private val remoteColors = darkColorScheme(
    primary = Lamp,
    onPrimary = Walnut,
    secondaryContainer = RubberRaised,
    onSecondaryContainer = Linen,
    background = Walnut,
    onBackground = Linen,
    surface = Walnut,
    onSurface = Linen,
    onSurfaceVariant = Dust,
    surfaceContainerLow = Rubber,
    surfaceContainer = Rubber,
    surfaceContainerHigh = RubberRaised,
    surfaceContainerHighest = RubberRaised,
    outline = Dust,
    outlineVariant = RubberRaised,
    error = Ember,
    onError = Walnut,
)

internal object RemoteDimens {
    val screenPadding = 20.dp
    val gap = 12.dp
    val smallGap = 8.dp
    val tinyGap = 4.dp
    val largeGap = 24.dp
    val keyHeight = 56.dp
    val shortcutHeight = 48.dp
    val padSize = 244.dp
    val padGlow = 20.dp
    val okSize = 96.dp
    val arrowSize = 76.dp
    val arrowIcon = 32.dp
    val touchpadCorner = 40.dp
    val swipeStep = 48.dp
    val statusLight = 10.dp
    val codeCellHeight = 60.dp
    val codeCellCorner = 12.dp
    val rowCorner = 20.dp
    val rowHeight = 72.dp
    val codeCellBorder = 2.dp
    val progress = 20.dp
    val progressStroke = 2.dp
    val maxContentWidth = 440.dp
}

@Composable
internal fun RemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = remoteColors, content = content)
}
