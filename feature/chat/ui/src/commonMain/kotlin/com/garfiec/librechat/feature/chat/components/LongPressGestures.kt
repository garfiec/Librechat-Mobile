package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * A long-press on a control whose own click can't take one (an M3 chip, a drag-select row). Watched
 * in the Initial pass, so the hold's release is consumed before the control sees it and its click
 * doesn't also fire. Null [onLongPress] adds nothing.
 */
@Composable
internal fun Modifier.longPressOverClick(onLongPress: (() -> Unit)?): Modifier {
    if (onLongPress == null) return this
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(onLongPress)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!heldPastLongPress(down)) return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            current()
            consumeUntilUp()
        }
    }
}

/** Whether [down] stays down, within touch slop, for the long-press timeout. */
internal suspend fun AwaitPointerEventScope.heldPastLongPress(down: PointerInputChange): Boolean {
    val slop = viewConfiguration.touchSlop
    val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        var released = false
        while (!released) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
            released = change == null || !change.pressed || (change.position - down.position).getDistance() > slop
        }
        true
    }
    return ended == null
}

/** Swallows the rest of a long-press, so its release doesn't also click what it was held on. */
internal suspend fun AwaitPointerEventScope.consumeUntilUp() {
    do {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        event.changes.forEach { it.consume() }
    } while (event.changes.any { it.pressed })
}
