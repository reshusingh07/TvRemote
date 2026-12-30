package com.tvremote.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val MatteBlack = Color(0xFF0B0D11)
private val Panel = Color(0xFF14171D)
private val Key = Color(0xFF1B1F26)
private val KeyRaised = Color(0xFF252A32)
private val KeyEdge = Color(0xFF343B47)
private val FieldEdge = Color(0xFF6B7685)
private val Blue = Color(0xFF67B4FF)
private val BlueDeep = Color(0xFF233B55)
private val Snow = Color(0xFFF3F5FA)
private val Fog = Color(0xFF929BA9)
private val Frost = Color(0xFFE4EDF8)
private val Green = Color(0xFF55DCA0)
private val Red = Color(0xFFFF777D)

/** Always dark: the remote is used in a dark room next to a bright TV. Text on [Blue] has to be dark to be readable. */
private val remoteColors = darkColorScheme(
    primary = Blue,
    onPrimary = MatteBlack,
    primaryContainer = BlueDeep,
    onPrimaryContainer = Snow,
    secondaryContainer = BlueDeep,
    onSecondaryContainer = Snow,
    tertiary = Green,
    onTertiary = MatteBlack,
    background = MatteBlack,
    onBackground = Snow,
    surface = MatteBlack,
    onSurface = Snow,
    onSurfaceVariant = Fog,
    surfaceContainerLow = Panel,
    surfaceContainer = Key,
    surfaceContainerHigh = KeyRaised,
    surfaceContainerHighest = KeyRaised,
    inverseSurface = Frost,
    inverseOnSurface = MatteBlack,
    outline = FieldEdge,
    outlineVariant = KeyEdge,
    error = Red,
    onError = MatteBlack,
)

private val remoteTypography = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

internal object RemoteDimens {
    val screenPadding = 20.dp
    val gap = 12.dp
    val smallGap = 8.dp
    val tinyGap = 4.dp
    val padGap = 16.dp
    val largeGap = 24.dp
    val edge = 1.dp

    val keyHeight = 56.dp
    val keyCorner = 18.dp
    val keyIcon = 24.dp
    val playIcon = 36.dp
    val smallestLabel = 9.dp
    val touchTarget = 48.dp

    val tvBadge = 44.dp
    val tvBadgeCorner = 14.dp
    val statusLight = 8.dp

    val switchCorner = 16.dp
    val switchIcon = 18.dp

    val padMin = 200.dp
    val padMax = 285.dp
    val okWell = 6.dp
    val arrowIcon = 32.dp
    val arrowInset = 16.dp
    val touchpadCorner = 32.dp
    val touchpadIcon = 40.dp
    val swipeStep = 48.dp

    val rockerWidth = 72.dp
    val rockerHeight = 148.dp
    val rockerCorner = 28.dp
    val levelWidth = 40.dp
    val levelHeight = 4.dp

    val shortcutHeight = 64.dp
    val shortcutCorner = 16.dp
    val appBadge = 26.dp
    val appBadgeCorner = 8.dp

    val rings = 190.dp
    val ringCore = 72.dp
    val ringStroke = 1.5.dp

    val codeCellHeight = 60.dp
    val codeCellCorner = 14.dp
    val codeCellBorder = 2.dp
    val shake = 8.dp
    val rowCorner = 20.dp
    val rowHeight = 72.dp
    val maxContentWidth = 440.dp
}

@Composable
internal fun RemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = remoteColors, typography = remoteTypography, content = content)
}
