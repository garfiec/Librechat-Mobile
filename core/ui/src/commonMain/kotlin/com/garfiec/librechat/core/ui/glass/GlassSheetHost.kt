package com.garfiec.librechat.core.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import com.garfiec.librechat.core.ui.theme.isLiquidGlass
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * Where Liquid Glass overlays are drawn, as a portal. They can't use a window (it can't sample the
 * content behind it), and composed in place they'd be clipped to their parent.
 *
 * Null outside a host, where overlays fall back to their opaque M3 window; see also
 * `LocalInSeparateWindow`.
 */
internal val LocalGlassSheetHost = staticCompositionLocalOf<GlassSheetHostState?> { null }

@Stable
internal class GlassSheetHostState {
    internal val overlays = mutableStateListOf<GlassOverlayEntry>()

    /** Blurs the app under the overlays by this many pixels, read as it draws; null when nothing does. */
    internal var contentBlur: (() -> Float)? by mutableStateOf(null)

    internal var originInRoot = Offset.Zero
    private var touch = Offset.Zero
    private var touchedAt: TimeSource.Monotonic.ValueTimeMark? = null

    internal fun onTouch(position: Offset) {
        touch = originInRoot + position
        touchedAt = TimeSource.Monotonic.markNow()
    }

    /**
     * Where the touch that led here was, in the root. Null when none just happened: the overlay was
     * opened by a keyboard, a screen reader, a native bar's button or an answer that took a while.
     */
    internal fun recentTouch(): Offset? = touch.takeIf { (touchedAt?.elapsedNow() ?: Duration.INFINITE) < RecentTouch }
}

private val RecentTouch = 700.milliseconds

@Stable
internal class GlassOverlayEntry {
    var locals: CompositionLocalContext? by mutableStateOf(null)
    var overlay: @Composable () -> Unit by mutableStateOf({})
}

/** Records [content] as the overlays' backdrop only while one is open, so it's free the rest of the time. */
@Composable
fun GlassSheetHost(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val state = remember { GlassSheetHostState() }
    val backdrop = rememberGlassBackdrop()
    CompositionLocalProvider(LocalGlassSheetHost provides state) {
        Box(modifier.recordTouches(state), propagateMinConstraints = true) {
            GlassBackdropRecorder(
                backdrop,
                modifier = state.contentBlur?.let { Modifier.contentBlur(it) } ?: Modifier,
                recording = state.overlays.isNotEmpty(),
                content = content,
            )
            // In opening order, so a menu opened from a sheet stacks above it.
            state.overlays.forEach { entry ->
                key(entry) {
                    // A null check, not `?: return@key`: a labelled return out of the inline key()
                    // compiles to a method name D8 cannot dex.
                    val locals = entry.locals
                    if (locals != null) {
                        CompositionLocalProvider(locals) {
                            // Inside the opener's locals, so the app-wide backdrop wins over any the
                            // opener's screen provides for its own chrome.
                            CompositionLocalProvider(LocalGlassBackdrop provides backdrop, content = entry.overlay)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Sheets, dialogs and menus opened in [content] are opaque windows in Liquid Glass too. For a screen
 * that shows a page in a `WebView`: Android's renderer crashes when it draws one again as the backdrop
 * of a tall sheet, and a page must not tint what the app asks about it.
 */
@Composable
fun OpaqueOverlays(content: @Composable () -> Unit) {
    val host = LocalGlassSheetHost.current.takeUnless { isLiquidGlass }
    CompositionLocalProvider(LocalGlassSheetHost provides host, content = content)
}

/** Watches the Initial pass, so it sees a touch that a child consumes, and consumes none itself. */
private fun Modifier.recordTouches(state: GlassSheetHostState): Modifier =
    onPlaced { state.originInRoot = it.positionInRoot() }.pointerInput(state) {
        awaitPointerEventScope {
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                if (change.pressed || change.previousPressed) state.onTouch(change.position)
            }
        }
    }

private fun Modifier.contentBlur(radiusPx: () -> Float): Modifier = graphicsLayer {
    val radius = radiusPx()
    // Clamp, so the screen's edges don't fade to transparent.
    renderEffect = if (radius > 0f) BlurEffect(radius, radius, TileMode.Clamp) else null
}

/** Draws [overlay] in [host] while this call is composed, under the locals captured here. */
@Composable
internal fun GlassPortal(host: GlassSheetHostState, overlay: @Composable () -> Unit) {
    val entry = remember { GlassOverlayEntry() }
    // Updated on every recomposition: the locals object changes whenever any local does. The host
    // draws its overlays after the content, so these writes always precede its read in a frame.
    entry.locals = currentCompositionLocalContext
    entry.overlay = overlay
    DisposableEffect(host, entry) {
        host.overlays.add(entry)
        onDispose { host.overlays.remove(entry) }
    }
}
