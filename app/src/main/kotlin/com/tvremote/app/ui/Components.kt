package com.tvremote.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import com.tvremote.app.R
import kotlinx.coroutines.delay

/** [content] gets at least the height of the screen, and scrolls when large text or a small phone needs more. */
@Composable
internal fun ScreenSurface(content: @Composable (Modifier) -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            content(
                Modifier
                    .widthIn(max = RemoteDimens.maxContentWidth)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = RemoteDimens.screenPadding, vertical = RemoteDimens.smallGap),
            )
        }
    }
}

@Composable
internal fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) = ScreenSurface { modifier ->
    Column(modifier, verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap), content = content)
}

private const val REPEAT_MILLIS = 120L
private const val PRESSED_SCALE = 0.94f
private const val LIGHT_ALPHA = 0.12f

@Composable
internal fun pressEffect(
    shape: Shape,
    light: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = LIGHT_ALPHA),
    pressedScale: Float = PRESSED_SCALE,
    lightsPress: Boolean = true,
) = PressEffect(shape, light, pressedScale, lightsPress)

/**
 * A press on the TV. Holding sends more presses instead of one long one, so losing the connection halfway
 * cannot leave a key stuck down on the TV. [onPress] returns false when the TV did not get it, which ends the repeating.
 * With an [inset] the key looks smaller than the area that reacts to a touch.
 */
@Composable
internal fun Modifier.pressable(repeats: Boolean, effect: PressEffect, inset: Dp = RemoteDimens.none, onPress: (isRepeat: Boolean) -> Boolean): Modifier {
    val interactions = remember { MutableInteractionSource() }
    val isPressed by interactions.collectIsPressedAsState()
    var isHeld by remember { mutableStateOf(false) }
    val latestOnPress by rememberUpdatedState(onPress)
    LaunchedEffect(isHeld, isPressed) {
        if (isHeld && isPressed) {
            do delay(REPEAT_MILLIS) while (latestOnPress(true))
        }
        isHeld = false
    }
    return combinedClickable(
        interactionSource = interactions,
        indication = null,
        role = Role.Button,
        hapticFeedbackEnabled = false,
        onLongClick = if (repeats) ({ isHeld = latestOnPress(false) }) else null,
        onClick = { latestOnPress(false) },
    ).padding(inset).indication(interactions, effect)
}

@Composable
internal fun Modifier.keySurface(shape: Shape, color: Color = MaterialTheme.colorScheme.surfaceContainer): Modifier =
    background(color, shape)

@Composable
internal fun RemoteKey(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onPress: (isRepeat: Boolean) -> Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(RemoteDimens.keyCorner),
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    tint: Color = contentColorFor(color),
    iconSize: Dp = RemoteDimens.keyIcon,
    inset: Dp = RemoteDimens.none,
    repeats: Boolean = false,
) {
    Box(
        modifier
            .heightIn(min = RemoteDimens.touchTarget)
            .clip(shape)
            .pressable(repeats, pressEffect(shape, light = tint.copy(alpha = LIGHT_ALPHA)), inset, onPress)
            .keySurface(shape, color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(iconSize), tint)
    }
}

/** For places that cannot grow: large text gets as large as fits. */
@Composable
internal fun FittingLabel(text: String, style: TextStyle, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    style = style,
    textAlign = TextAlign.Center,
    autoSize = TextAutoSize.StepBased(minFontSize = with(LocalDensity.current) { RemoteDimens.smallestLabel.toSp() }, maxFontSize = style.fontSize),
    maxLines = 1,
)

/** Each of these links opened its app on a real TV. */
internal enum class Shortcut(val appName: String, val link: String, @DrawableRes val logo: Int) {
    YOUTUBE("YouTube", "https://www.youtube.com", R.drawable.logo_youtube),
    NETFLIX("Netflix", "https://www.netflix.com/title", R.drawable.logo_netflix),
    PRIME_VIDEO("Prime Video", "https://app.primevideo.com", R.drawable.logo_prime_video),
    JIO_HOTSTAR("JioHotstar", "https://www.hotstar.com", R.drawable.logo_jiohotstar),
}

@Composable
internal fun AppKey(shortcut: Shortcut, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(RemoteDimens.keyCorner)
    Image(
        painterResource(shortcut.logo),
        shortcut.appName,
        modifier
            .height(RemoteDimens.keyHeight)
            .clickable(null, pressEffect(shape), role = Role.Button, onClick = onClick)
            .keySurface(shape),
        // Cuts only the empty sides of the wide logo files.
        contentScale = ContentScale.Crop,
    )
}

@Preview
@Composable
private fun KeysPreview() = RemoteTheme {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
        RemoteKey(R.drawable.ic_home, R.string.key_home, { true }, Modifier.size(RemoteDimens.keyHeight))
        AppKey(Shortcut.YOUTUBE, {}, Modifier.weight(1f))
    }
}
