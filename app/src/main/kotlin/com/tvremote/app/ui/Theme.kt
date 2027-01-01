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

internal val Typography.menuRow get() = bodyLarge.copy(fontSize = 13.sp, lineHeight = 19.sp)

internal val Typography.hintRow get() = bodyMedium.copy(fontSize = 12.6.sp, lineHeight = 18.sp)

internal val Typography.sheetTitle get() = titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)

/** What the pad needs on top of the theme, measured in the Google TV app too. */
internal object PadColors {
    val hint = Color(0xFF777977)
}

/** Behind the remote. The strength is part of the colour. */
internal object AmbientColors {
    val background = Color(0xFF191C20)
    val mint = Color(0xFF45DBA5).copy(alpha = 0.06f)
    val blue = Color(0xFF5F91EF).copy(alpha = 0.045f)
    val violet = Color(0xFF7B60D6).copy(alpha = 0.04f)
    val teal = Color(0xFF26B894).copy(alpha = 0.085f)
}

internal object GlassColors {
    val key = Glass(
        base = Color(0xFF15191D).copy(alpha = 0.28f),
        top = Color.White.copy(alpha = 0.09f),
        bottom = Color.White.copy(alpha = 0.035f),
        edge = Color.White.copy(alpha = 0.1f),
    )
    val home = Glass(
        base = Color(0xFF37504C).copy(alpha = 0.24f),
        top = Color.White.copy(alpha = 0.13f),
        bottom = Color.White.copy(alpha = 0.05f),
        edge = Color.White.copy(alpha = 0.14f),
    )
    val pad = Glass(
        base = Color(0xFF0C1318).copy(alpha = 0.55f),
        top = Color(0xFFD6FFEF).copy(alpha = 0.03f),
        bottom = Color(0xFF94B9FE).copy(alpha = 0.03f),
        edge = Color.White.copy(alpha = 0.07f),
    )
    val bar = Glass(
        base = Color(0xFF123527).copy(alpha = 0.33f),
        top = Color(0xFFB5F5D5).copy(alpha = 0.14f),
        bottom = Color(0xFF8EE7BB).copy(alpha = 0.06f),
        edge = Color(0xFFB0FFCF).copy(alpha = 0.16f),
    )
    val divider = Color.White.copy(alpha = 0.1f)

    /** From the top left of the microphone to the bottom right, while it is on. */
    val micTop = Color(0xFFB4EEC9)
    val micBottom = Color(0xFF8AD3A8)
    val micIcon = Color(0xFF103725)
    val micHalo = Color(0xFF64EEBC).copy(alpha = 0.16f)
    val barText = Color(0xFFC3F9DE)

    /** Lies over the keys, so it lets almost nothing through. */
    val menu = Color(0xFF242B30)
    val menuEdge = Color.White.copy(alpha = 0.09f)
}

/** The dot on the touchpad. [center] to [edge] is its glass, from the middle outwards. */
internal object LiquidColors {
    val mint = Color(0xFF70E9B8)
    val cyan = Color(0xFF6FAEEF)
    val trail = Color(0xFF6CEDC4)
    val center = Color(0xFFD7FFF3)
    val inner = Color(0xFF9DDECA)
    val outer = Color(0xFF5FA194)
    val edge = Color(0xFFBCFAE4)
    val shine = Color(0xFFF0FFFC)
    val core = Color(0xFFD8FFEF)
}

/** The lights of the voice glow. They are added to the dark pad, so they look softer there than here. */
internal object GlowColors {
    val lights = listOf(
        Color(0xFFF958B3),
        Color(0xFFFCA64C),
        Color(0xFFFFDD83),
        Color(0xFF42E2EA),
        Color(0xFF9A70FF),
        Color(0xFFF06BAF),
        Color(0xFF3FE7B8),
    )
    val haze = Color(0xFFA5D9FF)
    val core = Color(0xFFD8F0FF)
    val edge = Color(0xFFBDE6FF)
    val label = Snow
}

internal object RemoteDimens {
    val none = 0.dp
    val screenPadding = 20.dp
    val remotePadding = 16.dp
    val gap = 12.dp
    val smallGap = 8.dp
    val tinyGap = 4.dp
    val padGap = 16.dp
    val largeGap = 24.dp
    val edge = 1.dp

    val keyHeight = 56.dp
    val lowKeyHeight = 48.dp
    val keyCorner = 18.dp
    val keyIcon = 24.dp
    val pictureIcon = 36.dp
    val smallestLabel = 9.dp
    val touchTarget = 48.dp

    val pillIcon = 20.dp
    val menuWidth = 200.dp
    val menuCorner = 20.dp
    val menuIcon = 19.dp
    val hintCorner = 16.dp
    val hintHeight = 43.dp

    val padMin = 200.dp
    val dpadMax = 296.dp
    val arrowIcon = 32.dp
    val arrowInset = 27.dp
    val arrowReach = 12.dp
    val arrowStroke = 5.3.dp
    val circleEdge = 2.dp
    val touchpadCorner = 36.dp
    val tapRipple = 72.dp
    val swipeTurn = 48.dp

    val homeIcon = 26.dp
    val keyDivider = 20.dp
    val halo = 24.dp
    val glowEdge = 2.dp
    val glowEdgeStep = 3.dp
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
