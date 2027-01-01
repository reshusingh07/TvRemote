package com.tvremote.app.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.tvremote.androidtv.PAIRING_CODE_LENGTH
import com.tvremote.app.R
import com.tvremote.appletv.APPLE_PAIRING_CODE_LENGTH
import com.tvremote.core.TvType
import com.tvremote.firetv.FIRE_TV_PAIRING_CODE_LENGTH
import kotlinx.coroutines.flow.filter

private const val FOCUS_MILLIS = 180
private const val FADE_MILLIS = 120
private const val BLINK_MILLIS = 550
private const val TYPED_FROM_SCALE = 0.6f

private val shakes = keyframes {
    durationMillis = 250
    -1f at 50
    1f at 125
    -0.5f at 190
}

internal enum class CodeStatus { TYPING, CHECKING, WRONG }

private val TvType.codeLength: Int
    get() = when (this) {
        TvType.ANDROID_TV -> PAIRING_CODE_LENGTH
        TvType.APPLE_TV -> APPLE_PAIRING_CODE_LENGTH
        TvType.FIRE_TV -> FIRE_TV_PAIRING_CODE_LENGTH
    }

/** An Android TV shows 0-9 and A-F, the others only digits, so anything else is a slip. */
private val TvType.hasLetters get() = this == TvType.ANDROID_TV

internal fun cleanCode(typed: String, type: TvType = TvType.ANDROID_TV) =
    typed.uppercase().filter { it in '0'..'9' || type.hasLetters && it in 'A'..'F' }.take(type.codeLength)

/** Sends by itself once the code is complete. */
@Composable
internal fun EnterCodeScreen(
    tvName: String,
    wrongCodes: Int,
    onCode: (String) -> Unit,
    onCancel: () -> Unit,
    code: TextFieldState = rememberTextFieldState(),
    type: TvType = TvType.ANDROID_TV,
) {
    val haptics = LocalHapticFeedback.current
    val focus = remember { FocusRequester() }
    val shake = remember { Animatable(0f) }
    val latestWrongCodes by rememberUpdatedState(wrongCodes)
    var sent by remember { mutableStateOf<String?>(null) }
    var wrongCodesBefore by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(code) {
        snapshotFlow { code.text.toString() }.filter { it.length == type.codeLength }.collect {
            wrongCodesBefore = latestWrongCodes
            sent = it
            onCode(it)
        }
    }
    LaunchedEffect(wrongCodes) {
        if (wrongCodes > 0) {
            if (type == TvType.APPLE_TV) {
                // It shows a new code now, so there is nothing to correct.
                sent = ""
                code.clearText()
            }
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            shake.animateTo(0f, shakes)
        }
    }
    val status = when {
        code.text.toString() != sent -> CodeStatus.TYPING
        wrongCodes > wrongCodesBefore -> CodeStatus.WRONG
        else -> CodeStatus.CHECKING
    }
    EnterCodeContent(
        tvName,
        type,
        code,
        status,
        onCancel,
        Modifier.graphicsLayer { translationX = shake.value * RemoteDimens.shake.toPx() }.focusRequester(focus),
    )
}

@Composable
private fun EnterCodeContent(
    tvName: String,
    type: TvType,
    code: TextFieldState,
    status: CodeStatus,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    ScreenColumn {
        BackKey(onCancel)
        Text(stringResource(R.string.code_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(if (type.hasLetters) R.string.code_body else R.string.code_body_digits, tvName), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        CodeField(code, type, status, modifier.padding(top = RemoteDimens.gap))
        CodeMessage(status, if (type == TvType.APPLE_TV) R.string.code_wrong_apple else R.string.code_wrong)
        type.pairingHelp?.let { Text(stringResource(it), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun CodeField(code: TextFieldState, type: TvType, status: CodeStatus, modifier: Modifier) {
    val label = stringResource(R.string.code_label)
    BasicTextField(
        state = code,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = label },
        inputTransformation = {
            val clean = cleanCode(asCharSequence().toString(), type)
            if (clean != asCharSequence().toString()) replace(0, length, clean)
        },
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = if (type.hasLetters) KeyboardType.Ascii else KeyboardType.Number,
        ),
        decorator = { field ->
            Box {
                Box(Modifier.matchParentSize().alpha(0f)) { field() }
                Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
                    repeat(type.codeLength) {
                        CodeCell(code.text.getOrNull(it), isNext = it == code.text.length, status, Modifier.weight(1f))
                    }
                }
            }
        },
    )
}

@Composable
private fun CodeCell(character: Char?, isNext: Boolean, status: CodeStatus, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val isLit = isNext || status != CodeStatus.TYPING
    val edge by animateColorAsState(
        when {
            status == CodeStatus.WRONG -> colors.error
            isLit -> colors.primary
            else -> colors.outlineVariant
        },
        tween(FOCUS_MILLIS),
        label = "edge",
    )
    val width by animateDpAsState(if (isLit) RemoteDimens.codeCellLitEdge else RemoteDimens.edge, tween(FOCUS_MILLIS), label = "width")
    val shape = RoundedCornerShape(RemoteDimens.codeCellCorner)
    Box(
        modifier.heightIn(min = RemoteDimens.codeCellHeight).background(colors.surfaceContainer, shape).border(width, edge, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (isNext) Caret()
        AnimatedContent(
            character,
            transitionSpec = {
                val appear = fadeIn(tween(FADE_MILLIS)) + scaleIn(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), TYPED_FROM_SCALE)
                appear togetherWith fadeOut(tween(FADE_MILLIS)) using SizeTransform(clip = false)
            },
            contentAlignment = Alignment.Center,
            label = "character",
        ) { Text(it?.toString().orEmpty(), style = MaterialTheme.typography.titleLarge) }
    }
}

@Composable
private fun Caret() {
    val alpha by rememberInfiniteTransition(label = "caret").animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        infiniteRepeatable(tween(BLINK_MILLIS), RepeatMode.Reverse),
        label = "blink",
    )
    Box(
        Modifier
            .size(RemoteDimens.caretWidth, RemoteDimens.caretHeight)
            .graphicsLayer { this.alpha = alpha }
            .background(MaterialTheme.colorScheme.primary, CircleShape),
    )
}

/** One line that says what matters now, so nothing moves when it changes. */
@Composable
private fun CodeMessage(status: CodeStatus, @StringRes wrongCode: Int) {
    val colors = MaterialTheme.colorScheme
    AnimatedContent(
        status,
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        transitionSpec = { fadeIn(tween(FOCUS_MILLIS)) togetherWith fadeOut(tween(FADE_MILLIS)) },
        label = "message",
    ) { shown ->
        when (shown) {
            CodeStatus.TYPING -> PairOnceLine()
            CodeStatus.CHECKING -> Row(
                Modifier.heightIn(min = RemoteDimens.messageHeight),
                horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(RemoteDimens.messageIcon), strokeWidth = RemoteDimens.circleEdge)
                Text(stringResource(R.string.code_checking), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            CodeStatus.WRONG -> Text(
                stringResource(wrongCode),
                Modifier.heightIn(min = RemoteDimens.messageHeight).wrapContentHeight(),
                color = colors.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun EnterCodePreview(code: String, status: CodeStatus, type: TvType = TvType.ANDROID_TV) =
    RemoteTheme { EnterCodeContent("Living Room", type, TextFieldState(code), status, onCancel = {}, Modifier) }

@Preview
@Composable
private fun EnterCodeEmptyPreview() = EnterCodePreview("", CodeStatus.TYPING)

@Preview
@Composable
private fun EnterCodeTypingPreview() = EnterCodePreview("89C", CodeStatus.TYPING)

@Preview
@Composable
private fun EnterCodeCheckingPreview() = EnterCodePreview("89C853", CodeStatus.CHECKING)

@Preview
@Composable
private fun EnterCodeWrongPreview() = EnterCodePreview("89C853", CodeStatus.WRONG)

@Preview
@Composable
private fun EnterCodeAppleTvPreview() = EnterCodePreview("04", CodeStatus.TYPING, TvType.APPLE_TV)

@Preview
@Composable
private fun EnterCodeAppleTvWrongPreview() = EnterCodePreview("", CodeStatus.WRONG, TvType.APPLE_TV)

@Preview
@Composable
private fun EnterCodeFireTvPreview() = EnterCodePreview("04", CodeStatus.TYPING, TvType.FIRE_TV)
