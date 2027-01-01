package com.tvremote.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performScrollTo

/** Unlike [performScrollTo], also fine on a page that is too short to scroll. */
internal fun SemanticsNodeInteraction.scrollThere(): SemanticsNodeInteraction = apply {
    if (generateSequence(fetchSemanticsNode()) { it.parent }.any { SemanticsActions.ScrollBy in it.config }) performScrollTo()
}
