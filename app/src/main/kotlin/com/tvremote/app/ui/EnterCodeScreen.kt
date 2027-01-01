package com.tvremote.app.ui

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

internal enum class CodeStatus { TYPING, CHECKING, WRONG, EXPIRED }

/** The TV shows 0-9 and A-F, so anything else is a slip. */
internal fun cleanCode(typed: String) = typed.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }.take(PAIRING_CODE_LENGTH)

/** Sends by itself once the code is complete. */
@Composable
internal fun EnterCodeScreen(
    tvName: String,
    wrongCodes: Int,
    isExpired: Boolean,
    onCode: (String) -> Unit,
    onNewCode: () -> Unit,
    onCancel: () -> Unit,
    code: TextFieldState = rememberTextFieldState(),
) {
    val haptics = LocalHapticFeedback.current
    val focus = remember { FocusRequester() }
    val shake = remember { Animatable(0f) }
    val latestWrongCodes by rememberUpdatedState(wrongCodes)
    var sent by remember { mutableStateOf<String?>(null) }
    var wrongCodesBefore by remember { mutableIntStateOf(0) }
    LaunchedEffect(isExpired) { if (isExpired) code.clearText() else focus.requestFocus() }
    LaunchedEffect(code) {
        snapshotFlow { code.text.toString() }.filter { it.length == PAIRING_CODE_LENGTH }.collect {
            wrongCodesBefore = latestWrongCodes
            sent = it
            onCode(it)
        }
    }
    LaunchedEffect(wrongCodes) {
        if (wrongCodes > 0) {
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            shake.animateTo(0f, shakes)
        }
    }
    val status = when {
        isExpired -> CodeStatus.EXPIRED
        code.text.toString() != sent -> CodeStatus.TYPING
        wrongCodes > wrongCodesBefore -> CodeStatus.WRONG
        else -> CodeStatus.CHECKING
    }
    EnterCodeContent(
        tvName,
        code,
        status,
        onNewCode,
        onCancel,
        Modifier.graphicsLayer { translationX = shake.value * RemoteDimens.shake.toPx() }.focusRequester(focus),
    )
}

@Composable
private fun EnterCodeContent(
    tvName: String,
    code: TextFieldState,
    status: CodeStatus,
    onNewCode: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    ScreenColumn {
        BackKey(onCancel)
        Text(stringResource(R.string.code_title), style = MaterialTheme.typography.headlineSmall)
        if (status != CodeStatus.EXPIRED) {
            Text(stringResource(R.string.code_body, tvName), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            CodeField(code, status, modifier.padding(top = RemoteDimens.gap))
        }
        CodeMessage(status)
        if (status == CodeStatus.EXPIRED) SetupButton(stringResource(R.string.action_new_code), onNewCode)
    }
}

@Composable
private fun CodeField(code: TextFieldState, status: CodeStatus, modifier: Modifier) {
    val label = stringResource(R.string.code_label)
    BasicTextField(
        state = code,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = label },
        inputTransformation = {
            val clean = cleanCode(asCharSequence().toString())
            if (clean != asCharSequence().toString()) replace(0, length, clean)
        },
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
        ),
        decorator = { field ->
            Box {
                Box(Modifier.matchParentSize().alpha(0f)) { field() }
                Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
                    repeat(PAIRING_CODE_LENGTH) {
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
private fun CodeMessage(status: CodeStatus) {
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
            CodeStatus.WRONG, CodeStatus.EXPIRED -> Text(
                stringResource(if (shown == CodeStatus.WRONG) R.string.code_wrong else R.string.code_expired),
                Modifier.heightIn(min = RemoteDimens.messageHeight).wrapContentHeight(),
                color = colors.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun EnterCodePreview(code: String, status: CodeStatus) = RemoteTheme { EnterCodeContent("Living Room", TextFieldState(code), status, {}, {}, Modifier) }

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
private fun EnterCodeExpiredPreview() = EnterCodePreview("", CodeStatus.EXPIRED)
