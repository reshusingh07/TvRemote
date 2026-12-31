package com.tvremote.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvremote.app.R

private val Grey = Color(0xFF333537)
private val Key = Color(0xFF1B1B1B)
private val Panel = Color(0xFF1E1F20)
private val PanelRaised = Color(0xFF282A2C)
private val Raised = Color(0xFF444746)
private val Line = Color(0xFF8F918F)
private val Snow = Color(0xFFE3E3E3)
private val Fog = Color(0xFFC4C7C5)
private val Green = Color(0xFF6DD58C)
private val GreenInk = Color(0xFF0A3818)
private val GreenDeep = Color(0xFF0F5223)
private val GreenPale = Color(0xFFC4EED0)
private val Red = Color(0xFFFF777D)

/** The colours of the remote in the Google TV app, measured there. Always dark, as it is used next to a bright TV. */
private val remoteColors = darkColorScheme(
    primary = Green,
    onPrimary = GreenInk,
    primaryContainer = GreenDeep,
    onPrimaryContainer = GreenPale,
    secondaryContainer = GreenDeep,
    onSecondaryContainer = GreenPale,
    tertiary = Green,
    onTertiary = GreenInk,
    background = Grey,
    onBackground = Snow,
    surface = Grey,
    onSurface = Snow,
    onSurfaceVariant = Fog,
    surfaceContainerLow = Panel,
    surfaceContainer = Key,
    surfaceContainerHigh = PanelRaised,
    surfaceContainerHighest = PanelRaised,
    inverseSurface = Snow,
    inverseOnSurface = Key,
    outline = Line,
    outlineVariant = Raised,
    error = Red,
    onError = Key,
)

/** Only has the Latin letters. Android fills in the others. */
private val googleSans = FontFamily(Font(R.font.google_sans_regular), Font(R.font.google_sans_medium, FontWeight.Medium))

private val remoteTypography = Typography().run {
    fun TextStyle.google(weight: FontWeight = FontWeight.Normal) = copy(fontFamily = googleSans, fontWeight = weight, letterSpacing = 0.1.sp)
    copy(
        headlineLarge = headlineLarge.google(),
        headlineMedium = headlineMedium.google(),
        headlineSmall = headlineSmall.google(),
        titleLarge = titleLarge.google(),
        titleMedium = titleMedium.google(FontWeight.Medium),
        bodyLarge = bodyLarge.google(),
        bodyMedium = bodyMedium.google(),
        bodySmall = bodySmall.google(),
        labelLarge = labelLarge.google(FontWeight.Medium),
        labelMedium = labelMedium.google(FontWeight.Medium),
        labelSmall = labelSmall.google(FontWeight.Medium),
    )
}

internal val Typography.sheetTitle get() = titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)

/** What the pad needs on top of the theme, measured in the Google TV app too. */
internal object PadColors {
    val hint = Color(0xFF777977)
}

internal object RemoteDimens {
    val none = 0.dp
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
    val pictureIcon = 36.dp
    val smallestLabel = 9.dp
    val touchTarget = 48.dp

    val pillIcon = 20.dp
    val pillGap = 2.dp
    val pillInnerCorner = 4.dp
    val menuWidth = 200.dp
    val menuCorner = 20.dp
    val hintCorner = 16.dp

    val padMin = 200.dp
    val padMax = 296.dp
    val touchpadMax = 363.dp
    val touchpadInset = 12.dp
    val arrowIcon = 32.dp
    val arrowInset = 27.dp
    val arrowReach = 12.dp
    val arrowStroke = 5.3.dp
    val circleEdge = 2.dp
    val touchpadCorner = 48.dp
    val touchpadDot = 48.dp
    val touchpadHintIcon = 18.dp
    val swipeTurn = 48.dp

    val backKey = 80.dp
    val homeHeight = 92.dp
    val homeGap = 14.7.dp
    val homeIcon = 29.1.dp
    val voiceBar = 4.dp
    val voiceBarStep = 8.dp
    val voiceBarMax = 30.dp
    val muteWidth = 72.dp
    val volumeInnerCorner = 14.dp
    val linkDot = 6.dp
    val pictureSpace = 48.dp
    val setupButtonHeight = 45.dp

    val rings = 190.dp
    val ringCore = 72.dp
    val ringStroke = 1.5.dp

    val codeCellHeight = 56.dp
    val codeCellCorner = 12.dp
    val codeCellLitEdge = 1.5.dp
    val caretWidth = 2.dp
    val caretHeight = 22.dp
    val messageHeight = 24.dp
    val messageIcon = 16.dp
    val flushButton = PaddingValues(0.dp)
    val shake = 8.dp
    val rowHeight = 56.dp
    val rowCorner = 12.dp
    val maxContentWidth = 440.dp
}

@Composable
internal fun RemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = remoteColors, typography = remoteTypography, content = content)
}
