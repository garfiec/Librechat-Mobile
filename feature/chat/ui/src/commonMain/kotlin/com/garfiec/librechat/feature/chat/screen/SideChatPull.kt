package com.garfiec.librechat.feature.chat.screen

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.platform.rememberReduceMotion
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.side_chat_pull
import com.garfiec.librechat.feature.chat.resources.side_chat_release
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Opens the side chat the way pull-to-refresh refreshes, upward: an upward drag that starts with
 * the thread at its bottom pulls a hint up from the composer, and letting go past [thresholdPx]
 * opens the side chat. Letting go short of it, or pulling back, opens nothing. A mouse wheel or
 * trackpad scroll pulls the same way, and lets go once it pauses for [WHEEL_IDLE_MS].
 *
 * [distance] is the pull, half the finger's travel ([RESISTANCE]). The thread lifts by more than
 * that ([LIFT]), opening room above the composer where [SideChatPullIndicator] shows.
 * Apply [listModifier] to the thread's message list and draw [SideChatPullIndicator] above it.
 */
@Stable
class SideChatPullState internal constructor(
    private val thresholdPx: Float,
    private val maxPx: Float,
    private val scope: CoroutineScope,
) {
    var distance by mutableFloatStateOf(0f)
        private set

    val armed: Boolean get() = distance >= thresholdPx

    /** 0 to 1 over the travel to the threshold. */
    val progress: Float get() = (distance / thresholdPx).coerceIn(0f, 1f)

    internal var enabled: () -> Boolean = { false }
    internal var onArmed: () -> Unit = {}
    internal var onOpen: () -> Unit = {}

    /** The list consumed scroll during this gesture: a drag that scrolled down to the bottom never pulls. */
    private var listScrolled = false
    private var releasing = false
    private var pointerDown = false

    /** Lets go of a wheel pull once the wheel pauses; null between wheel bursts. */
    private var wheelIdle: Job? = null

    /** Upward finger travel past the bottom; returns what it took. */
    internal fun pull(fingerUp: Float): Float {
        if (releasing || listScrolled || !enabled()) return 0f
        val wasArmed = armed
        distance = (distance + fingerUp * RESISTANCE).coerceAtMost(maxPx)
        if (armed && !wasArmed) onArmed()
        return fingerUp
    }

    /** Downward finger travel while pulled; returns what it took to lower the hint. */
    internal fun unpull(fingerDown: Float): Float {
        if (distance <= 0f || releasing) return 0f
        val taken = fingerDown.coerceAtMost(distance / RESISTANCE)
        distance -= taken * RESISTANCE
        return taken
    }

    internal fun release() {
        if (distance <= 0f || releasing) return
        releasing = true
        val open = armed
        if (open) onOpen()
        scope.launch {
            animate(distance, 0f) { value, _ -> distance = value }
            releasing = false
        }
    }

    internal fun onGestureStart() {
        listScrolled = false
    }

    internal fun onListScrolled() {
        listScrolled = true
    }

    /** A scroll with no pointer down (a wheel, or a fling's tail): a burst is one gesture, ended by a pause. */
    internal fun onWheelScroll() {
        if (wheelIdle == null) onGestureStart()
        wheelIdle?.cancel()
        wheelIdle = scope.launch {
            delay(WHEEL_IDLE_MS)
            wheelIdle = null
            release()
        }
    }

    // The list scrolls first; only what it leaves at its bottom pulls (onPostScroll), and a pulled
    // hint is lowered before the list scrolls back (onPreScroll).
    private val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (available.y > 0f) Offset(0f, unpull(available.y)) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (!pointerDown) onWheelScroll()
            if (consumed.y != 0f) onListScrolled()
            return if (source == NestedScrollSource.UserInput && available.y < 0f) {
                Offset(0f, -pull(-available.y))
            } else {
                Offset.Zero
            }
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (distance <= 0f) return Velocity.Zero
            release()
            return available
        }
    }

    /**
     * For the thread's message list: the pull, the lift and a pointer-up release (a drag that ends
     * without a fling still lets go).
     */
    val listModifier: Modifier = Modifier
        .nestedScroll(connection)
        .pointerInput(this) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                pointerDown = true
                onGestureStart()
                waitForUpOrCancellation()
                pointerDown = false
                release()
            }
        }
        // The list ignores a wheel it can't scroll with, so nested scroll never sees it at the bottom.
        .pointerInput(this) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != PointerEventType.Scroll) continue
                    val change = event.changes.firstOrNull() ?: continue
                    if (change.isConsumed) continue
                    // Counted as dp of finger travel: a browser reports CSS pixels.
                    val down = change.scrollDelta.y.dp.toPx()
                    if (down > 0f) {
                        onWheelScroll()
                        if (pull(down) > 0f) change.consume()
                    }
                }
            }
        }
        .graphicsLayer { translationY = -distance * LIFT }

    internal companion object {
        const val RESISTANCE = 0.5f
        const val LIFT = 1.25f
        const val WHEEL_IDLE_MS = 150L
    }
}

/** A side chat pull for this screen; [enabled] and [onOpen] are read when the finger moves. */
@Composable
fun rememberSideChatPullState(enabled: () -> Boolean, onOpen: () -> Unit): SideChatPullState {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val state = remember(density, scope) {
        with(density) { SideChatPullState(thresholdPx = 80.dp.toPx(), maxPx = 120.dp.toPx(), scope = scope) }
    }
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnOpen by rememberUpdatedState(onOpen)
    state.enabled = { currentEnabled() }
    state.onOpen = { currentOnOpen() }
    state.onArmed = { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
    return state
}

/**
 * The hint the pull reveals above the composer. It reads the pull in the draw phase only, so a pull
 * recomposes nothing but the label's flip.
 */
@Composable
fun SideChatPullIndicator(state: SideChatPullState, modifier: Modifier = Modifier) {
    val armed by remember(state) { derivedStateOf { state.armed } }
    val visible by remember(state) { derivedStateOf { state.distance > 0f } }
    if (!visible) return
    val density = LocalDensity.current
    val risePx = with(density) { SIDE_CHAT_HINT_RISE.toPx() }
    val ring = MaterialTheme.colorScheme.primary
    val ringWidthPx = with(density) { 3.dp.toPx() }
    val reduceMotion = rememberReduceMotion()
    val colors = MaterialTheme.colorScheme
    val colorSpec = if (reduceMotion) snap() else tween<Color>(COLOR_MS)
    val labelColor by animateColorAsState(if (armed) colors.primary else colors.onSurfaceVariant, colorSpec)
    val fill by animateColorAsState(if (armed) colors.primary else colors.surfaceContainerHigh, colorSpec)
    val iconTint by animateColorAsState(if (armed) colors.onPrimary else colors.primary, colorSpec)
    // Reaching the threshold pops the button: it grows, then springs back.
    val pop = remember(state) { Animatable(1f) }
    LaunchedEffect(armed) {
        if (armed && !reduceMotion) {
            pop.animateTo(POP_SCALE, spring(stiffness = Spring.StiffnessMedium))
            pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
        } else {
            pop.snapTo(1f)
        }
    }
    Column(
        modifier = modifier.graphicsLayer {
            val shown = state.progress
            alpha = shown
            translationY = risePx * (1f - shown)
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // On a pill of its own: it rises over the thread's text.
        Text(
            text = stringResource(if (armed) Res.string.side_chat_release else Res.string.side_chat_pull),
            style = MaterialTheme.typography.labelLarge,
            color = labelColor,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 12.dp, vertical = 4.dp),
        )
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .size(44.dp)
                .graphicsLayer {
                    scaleX = pop.value
                    scaleY = pop.value
                }
                // Drawn armed too, as a full ring the fill fades in under, so nothing blinks out.
                .drawWithContent {
                    drawContent()
                    val inset = ringWidthPx / 2
                    drawArc(
                        color = ring,
                        startAngle = -90f,
                        sweepAngle = 360f * state.progress,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - ringWidthPx, size.height - ringWidthPx),
                        style = Stroke(width = ringWidthPx),
                    )
                }
                .clip(CircleShape)
                .background(fill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Forum,
                contentDescription = null,
                tint = iconTint,
            )
        }
    }
}

private val SIDE_CHAT_HINT_RISE = 32.dp
private const val POP_SCALE = 1.2f
private const val COLOR_MS = 200
