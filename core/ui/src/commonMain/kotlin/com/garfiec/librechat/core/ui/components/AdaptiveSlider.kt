package com.garfiec.librechat.core.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.garfiec.librechat.core.ui.glass.GlassControlColors
import com.garfiec.librechat.core.ui.glass.GlassDefaults
import com.garfiec.librechat.core.ui.glass.refracts
import com.garfiec.librechat.core.ui.glass.rememberGlassStyle
import com.garfiec.librechat.core.ui.glass.tiltedHighlight
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.shadow.Shadow
import kotlin.math.roundToInt

/**
 * An M3 [Slider]. In Liquid Glass, the iOS slider: a thin track and a white capsule knob that swells
 * into clear glass while it is held, where the device can refract. [colors] apply in Material only.
 *
 * Only M3's plain `Slider` may be called here. The overloads with thumb and track slots, and
 * `SliderState`, differ between the Material 3 this compiles against and the one the Android app
 * ships, and crash there with a NoSuchMethodError.
 */
@Composable
fun AdaptiveSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: SliderColors = SliderDefaults.colors(),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val style = rememberGlassStyle()
    if (style == null) {
        Slider(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier,
            enabled = enabled,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
            colors = colors,
            interactionSource = interactionSource,
        )
        return
    }
    val span = valueRange.endInclusive - valueRange.start
    val fraction = if (span > 0f) ((value - valueRange.start) / span).coerceIn(0f, 1f) else 0f
    // The knob refracts the track alone: the page behind it is the knob's own ancestor.
    val trackLayer = rememberLayerBackdrop()
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else GlassDefaults.DISABLED_ALPHA)
            .glassSliderInput(value, onValueChange, enabled, valueRange, steps, onValueChangeFinished, interactionSource)
            .fillMaxWidth()
            .height(TouchHeight),
        contentAlignment = Alignment.CenterStart,
    ) {
        GlassSliderTrack(fraction, Modifier.layerBackdrop(trackLayer))
        GlassSliderKnob(
            interactionSource = interactionSource,
            track = trackLayer,
            refracts = style.refracts,
            modifier = Modifier.layout { measurable, constraints ->
                val knob = measurable.measure(constraints.copy(minWidth = 0))
                layout(constraints.maxWidth, knob.height) {
                    knob.placeRelative(((constraints.maxWidth - knob.width) * fraction).roundToInt(), 0)
                }
            },
        )
    }
}

/**
 * A drag moves the knob by as much as the finger, from wherever it starts, as on iOS; a tap moves the
 * knob there. Arrow keys and a screen reader's own adjustment move it one step.
 */
@Composable
private fun Modifier.glassSliderInput(
    value: Float,
    onValueChange: (Float) -> Unit,
    enabled: Boolean,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: (() -> Unit)?,
    interactionSource: MutableInteractionSource,
): Modifier {
    val current by rememberUpdatedState(value)
    val currentRange by rememberUpdatedState(valueRange)
    val currentSteps by rememberUpdatedState(steps)
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val knobWidth = with(LocalDensity.current) { KnobWidth.toPx() }
    var width by remember { mutableIntStateOf(0) }
    // Unsnapped, so a slow drag still crosses to the next step.
    var dragged by remember { mutableFloatStateOf(0f) }

    fun set(to: Float): Boolean {
        val next = snapToStep(to, currentRange, currentSteps)
        if (next == current) return false
        currentOnChange(next)
        return true
    }
    fun valueOf(px: Float): Float =
        px / (width - knobWidth).coerceAtLeast(1f) * (currentRange.endInclusive - currentRange.start)

    val dragState = rememberDraggableState { delta ->
        dragged = (dragged + valueOf(delta)).coerceIn(currentRange)
        set(dragged)
    }
    return this
        .onSizeChanged { width = it.width }
        .progressSemantics(value.coerceIn(valueRange), valueRange, steps)
        .semantics {
            if (!enabled) disabled()
            setProgress { to -> enabled && set(to).also { if (it) currentOnFinished?.invoke() } }
        }
        .onKeyEvent { event ->
            val forward = when (event.key) {
                Key.DirectionRight -> !rtl
                Key.DirectionLeft -> rtl
                else -> return@onKeyEvent false
            }
            if (enabled && event.type == KeyEventType.KeyDown) {
                val span = currentRange.endInclusive - currentRange.start
                val step = span / (if (currentSteps > 0) currentSteps + 1 else KEY_STEPS)
                if (set(current + if (forward) step else -step)) currentOnFinished?.invoke()
            }
            enabled
        }
        .focusable(enabled, interactionSource)
        .pointerInput(enabled, rtl) {
            if (!enabled) return@pointerInput
            detectTapGestures(
                onPress = { position ->
                    val press = PressInteraction.Press(position)
                    interactionSource.emit(press)
                    val released = tryAwaitRelease()
                    interactionSource.emit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                },
                onTap = { position ->
                    val x = if (rtl) size.width - position.x else position.x
                    set(currentRange.start + valueOf(x - knobWidth / 2))
                    currentOnFinished?.invoke()
                },
            )
        }
        .draggable(
            state = dragState,
            orientation = Orientation.Horizontal,
            enabled = enabled,
            interactionSource = interactionSource,
            reverseDirection = rtl,
            onDragStarted = { dragged = current },
            onDragStopped = { currentOnFinished?.invoke() },
        )
}

/** The nearest of the values [steps] stops between the ends of [range] allow; any value when it is 0. */
internal fun snapToStep(value: Float, range: ClosedFloatingPointRange<Float>, steps: Int): Float {
    val inRange = value.coerceIn(range)
    val span = range.endInclusive - range.start
    if (steps <= 0 || span <= 0f) return inRange
    val stops = steps + 1
    return range.start + ((inRange - range.start) / span * stops).roundToInt() * span / stops
}

@Composable
private fun GlassSliderTrack(fraction: Float, modifier: Modifier = Modifier) {
    val fill = GlassControlColors.tint
    val rest = GlassControlColors.fill
    // The whole knob's height, so what the glass knob samples is recorded around the track too.
    Canvas(modifier.fillMaxWidth().height(KnobHeight)) {
        val thickness = TrackThickness.toPx()
        val radius = CornerRadius(thickness / 2)
        val top = (size.height - thickness) / 2
        val knob = KnobWidth.toPx()
        val filled = knob / 2 + (size.width - knob) * fraction
        val left = if (layoutDirection == LayoutDirection.Rtl) size.width - filled else 0f
        drawRoundRect(rest, Offset(0f, top), Size(size.width, thickness), radius)
        drawRoundRect(fill, Offset(left, top), Size(filled, thickness), radius)
    }
}

@Composable
private fun GlassSliderKnob(
    interactionSource: MutableInteractionSource,
    track: Backdrop,
    refracts: Boolean,
    modifier: Modifier = Modifier,
) {
    val pressed by interactionSource.collectIsPressedAsState()
    val dragged by interactionSource.collectIsDraggedAsState()
    val held = animateFloatAsState(if (pressed || dragged) 1f else 0f, KnobSpec, label = "sliderKnob")
    Box(
        modifier
            .size(KnobWidth, KnobHeight)
            // Resized rather than scaled, so its round ends stay round; read in layout.
            .layout { measurable, constraints ->
                val swell = 1f + KNOB_SWELL * held.value
                val placeable = measurable.measure(
                    Constraints.fixed((constraints.maxWidth * swell).roundToInt(), (constraints.maxHeight * swell).roundToInt()),
                )
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place((constraints.maxWidth - placeable.width) / 2, (constraints.maxHeight - placeable.height) / 2)
                }
            }
            .drawBackdrop(
                backdrop = track,
                shape = { CircleShape },
                effects = {
                    val amount = held.value.coerceIn(0f, 1f)
                    if (refracts && amount > 0f) lens(LensHeight.toPx() * amount, LensAmount.toPx() * amount)
                },
                highlight = {
                    val amount = held.value.coerceIn(0f, 1f)
                    if (refracts && amount > 0f) tiltedHighlight(0f, amount) else null
                },
                // Nearly centred, so the knob's top edge shows on a white card.
                shadow = {
                    Shadow.Default.copy(
                        radius = lerp(RestShadow, Shadow.Default.radius, held.value.coerceIn(0f, 1f)),
                        offset = DpOffset(0.dp, 1.dp),
                        color = Color.Black.copy(alpha = KNOB_SHADOW_ALPHA),
                    )
                },
                onDrawSurface = {
                    val clear = if (refracts) held.value.coerceIn(0f, 1f) else 0f
                    drawRect(Color.White, alpha = 1f - CLEAR_AMOUNT * clear)
                },
            ),
    )
}

private val KnobSpec = spring<Float>(dampingRatio = 0.6f, stiffness = 500f)
private val KnobWidth = 38.dp
private val KnobHeight = 24.dp
private val TouchHeight = 48.dp
private val TrackThickness = 6.dp
private val LensHeight = 8.dp
private val LensAmount = 12.dp
private val RestShadow = 6.dp

/** How many presses of an arrow key cross a slider without steps. */
private const val KEY_STEPS = 100
private const val KNOB_SHADOW_ALPHA = 0.18f
private const val KNOB_SWELL = 0.35f
private const val CLEAR_AMOUNT = 0.9f
