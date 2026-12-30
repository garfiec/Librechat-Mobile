package com.garfiec.librechat.core.ui.components.topbar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect

/**
 * Native glass bars draw *above* the whole Compose canvas, so a Compose surface meant to cover them
 * (drawer, sheet or dialog scrim) lands underneath. Such surfaces register here and the bars hide.
 * Counted on every style, native bars or not: a hands-free chat doesn't listen under one of them.
 */
@Stable
class NativeOverlayGate {
    private val covers = mutableStateListOf<NativeBarCover>()

    /** Something is open over the page: a bar still in view takes no touches, so a tap on it dismisses. */
    val suppressed: Boolean get() = covers.isNotEmpty()

    /** Whether something open would be drawn under a bar at [bar] (in the root). */
    fun hides(bar: Rect?): Boolean = covers.any { it.reaches(bar) }

    internal fun acquire(cover: NativeBarCover) {
        covers += cover
    }

    internal fun release(cover: NativeBarCover) {
        covers -= cover
    }
}

/** One open surface. Without [bounds] it covers the whole screen. */
internal class NativeBarCover(private val bounds: (() -> Rect?)? = null) {
    fun reaches(bar: Rect?): Boolean {
        if (bounds == null || bar == null) return true
        // Not placed yet: hiding the bar for that frame would blink it.
        return bounds.invoke()?.overlaps(bar) == true
    }
}

val LocalNativeOverlayGate = staticCompositionLocalOf { NativeOverlayGate() }

/**
 * Hides native bars while [active]. The adaptive sheet and dialogs call this themselves; only a
 * surface drawn some other way (the drawer, a full-screen overlay) needs to. A panel that leaves the
 * page around it as it was passes its [bounds] in the root, and hides only a bar it reaches.
 */
@Composable
fun CoversNativeBars(active: Boolean = true, bounds: (() -> Rect?)? = null) {
    val gate = LocalNativeOverlayGate.current
    val currentBounds by rememberUpdatedState(bounds)
    val panel = bounds != null
    val cover = remember(panel) { NativeBarCover(if (panel) ({ currentBounds?.invoke() }) else null) }
    DisposableEffect(gate, active, cover) {
        if (active) gate.acquire(cover)
        onDispose { if (active) gate.release(cover) }
    }
}
