package com.garfiec.librechat.feature.chat.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measured
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.preferences.StepLineStyle
import com.garfiec.librechat.core.ui.platform.rememberReduceMotion
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** Which line joins the steps of an [ActivityGroup] (Settings › Appearance › Chat appearance). */
val LocalStepLineStyle = compositionLocalOf { StepLineStyle.CURVED }

/** How far an opened [ActivityRow]'s body stays clear of a line that runs through its icon. */
internal val LocalStepBodyInset = compositionLocalOf { 0.dp }

/** The middle of a row's header, where its line arrives however tall its opened body is. */
private val StepCenter = HorizontalAlignmentLine(::min)

/** [StepCenter] again, for a row that is still running. */
private val RunningStepCenter = HorizontalAlignmentLine(::min)

/** The top of a card that may hold rows of its own, so their [StepCenter] isn't taken for the card's. */
private val CardTop = HorizontalAlignmentLine(::min)

/** Marks a card that can be a step and has [ActivityRow]s inside it. */
internal fun Modifier.stepCard(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height, mapOf(CardTop to 0)) { placeable.place(0, 0) }
}

/** The middle of this step's row header, or [AlignmentLine.Unspecified] for a card. */
internal fun Measured.stepCenter(): Int =
    if (this[CardTop] == AlignmentLine.Unspecified) this[StepCenter] else AlignmentLine.Unspecified

/** Marks a row's header as what a [StepTree] draws this step's line to. */
internal fun Modifier.stepHeader(running: Boolean): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val center = placeable.height / 2
    val lines = buildMap<AlignmentLine, Int> {
        put(StepCenter, center)
        if (running) put(RunningStepCenter, center)
    }
    layout(placeable.width, placeable.height, lines) { placeable.place(0, 0) }
}

/** Where one step's line may touch it, in px from the top of the tree. */
internal data class StepAnchor(
    val center: Float,
    /** The edges of the icon, or of the whole card for a step that has none. */
    val top: Float,
    val bottom: Float,
)

@Stable
private class StepState(arriving: Boolean) {
    /** Null for a step that draws nothing. */
    var anchor by mutableStateOf<StepAnchor?>(null)

    /** 0 to 1 as a step added to an open tree grows into it. */
    var arrival by mutableFloatStateOf(if (arriving) 0f else 1f)

    /** How far the running colour has built up. */
    var heat by mutableFloatStateOf(0f)
    var running by mutableStateOf(false)
        private set
    private var measured = arriving

    fun measured(anchor: StepAnchor?, running: Boolean) {
        this.anchor = anchor
        this.running = running
        // A running step that was here before the tree was drawn is already lit.
        if (!measured && running) heat = 1f
        measured = true
    }
}

/**
 * The steps under an [ActivityGroup]'s header and the lines that lead to them. Opening draws the
 * lines down as the list grows, closing takes them back, and a step added while it is open draws
 * its own part.
 *
 * [steps] emits exactly one layout for each of [stepKeys], which say which step is which when one
 * joins ahead of the others.
 */
@Composable
internal fun StepTree(
    expanded: Boolean,
    stepKeys: List<Any>,
    modifier: Modifier = Modifier,
    steps: @Composable () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    val progress = remember { Animatable(if (expanded) 1f else 0f) }
    LaunchedEffect(expanded) {
        val target = if (expanded) 1f else 0f
        val full = if (expanded) stepTreeOpenMillis(stepKeys.size) else CLOSE_MILLIS
        if (reduceMotion) {
            progress.snapTo(target)
        } else {
            progress.animateTo(
                targetValue = target,
                animationSpec = tween(
                    durationMillis = (full * abs(target - progress.value)).roundToInt(),
                    easing = if (expanded) EaseOutGently else EaseOut,
                ),
            )
        }
    }
    val showing by remember { derivedStateOf { progress.value > 0f } }
    if (expanded || showing) {
        OpenStepTree({ progress.value }, stepKeys, reduceMotion, modifier, steps)
    }
}

@Composable
private fun OpenStepTree(
    progress: () -> Float,
    stepKeys: List<Any>,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    steps: @Composable () -> Unit,
) {
    val style = LocalStepLineStyle.current
    val drawn = remember { booleanArrayOf(false) }
    val states = stepKeys.map { stepKey ->
        key(stepKey) {
            remember { StepState(arriving = drawn[0] && !reduceMotion) }.also { StepMotion(it, reduceMotion) }
        }
    }
    SideEffect { drawn[0] = true }

    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val runningColor = MaterialTheme.colorScheme.primary
    val path = remember { Path() }
    CompositionLocalProvider(LocalStepBodyInset provides if (style == StepLineStyle.THREAD) 24.dp else 0.dp) {
        Layout(
            content = steps,
            modifier = modifier
                .graphicsLayer { clip = progress() < 1f || states.any { it.arrival < 1f } }
                .drawBehind {
                    val open = progress()
                    val front = if (open < 1f) size.height else Float.POSITIVE_INFINITY
                    scale(scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, scaleY = 1f) {
                        drawStepLines(style, states, front, path, lineColor, runningColor)
                    }
                },
        ) { measurables, constraints ->
            val indent = if (style == StepLineStyle.CURVED) INDENT.roundToPx() else 0
            val stepConstraints = constraints.copy(
                minWidth = 0,
                maxWidth = (constraints.maxWidth - indent).coerceAtLeast(0),
                minHeight = 0,
            )
            val placeables = measurables.map { it.measure(stepConstraints) }
            val tops = IntArray(placeables.size)
            var height = 0f
            placeables.forEachIndexed { index, placeable ->
                val top = height.roundToInt()
                tops[index] = top
                val state = states.getOrNull(index)
                val center = placeable.stepCenter()
                state?.measured(
                    anchor = stepAnchor(top, placeable.height, center, density),
                    running = center != AlignmentLine.Unspecified && placeable[RunningStepCenter] == center,
                )
                height += placeable.height * (state?.arrival ?: 1f)
            }
            val full = height + BOTTOM_PADDING.toPx()
            layout(constraints.maxWidth, (full * progress()).roundToInt()) {
                placeables.forEachIndexed { index, placeable ->
                    placeable.placeRelativeWithLayer(indent, tops[index]) {
                        val state = states.getOrNull(index)
                        val open = progress()
                        val shown = when {
                            state == null -> 1f
                            open < 1f -> min(
                                stepReveal(full * open, state.anchor?.center ?: 0f, density),
                                branchReach(state.arrival),
                            )
                            else -> branchReach(state.arrival)
                        }
                        alpha = shown
                        val away = if (layoutDirection == LayoutDirection.Rtl) 6.dp else (-6).dp
                        translationX = away.toPx() * (1f - shown)
                        // No offscreen buffer: an opened step can be far taller than the screen.
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                }
            }
        }
    }
}

@Composable
private fun StepMotion(state: StepState, reduceMotion: Boolean) {
    LaunchedEffect(state) {
        if (state.arrival < 1f) {
            animate(state.arrival, 1f, animationSpec = tween(ARRIVE_MILLIS, easing = EaseOut)) { value, _ ->
                state.arrival = value
            }
        }
    }
    LaunchedEffect(state, state.running) {
        val target = if (state.running) 1f else 0f
        if (reduceMotion) {
            state.heat = target
        } else if (state.heat != target) {
            val millis = if (state.running) HEAT_MILLIS else COOL_MILLIS
            animate(state.heat, target, animationSpec = tween(millis, easing = EaseOut)) { value, _ ->
                state.heat = value
            }
        }
    }
}

/** [front] is how far down the lines have been drawn. */
private fun DrawScope.drawStepLines(
    style: StepLineStyle,
    states: List<StepState>,
    front: Float,
    path: Path,
    lineColor: Color,
    runningColor: Color,
) {
    val steps = states.filter { it.anchor != null }
    // One path for every grey line, so a translucent colour isn't darker where two of them meet.
    path.rewind()
    when (style) {
        StepLineStyle.CURVED -> {
            var trunkEnd = 0f
            steps.forEach { step ->
                val start = branchStart(step)
                trunkEnd += (start - trunkEnd) * trunkReach(step.arrival)
                path.addBranch(start, branchFraction(front, start, density) * branchReach(step.arrival), density)
            }
            val top = LINE_WIDTH.toPx() / 2
            if (steps.isNotEmpty() && min(trunkEnd, front) > top) {
                path.moveTo(TRUNK_X.toPx(), top)
                path.lineTo(TRUNK_X.toPx(), min(trunkEnd, front))
            }
        }
        StepLineStyle.THREAD -> threadSegments(steps.mapNotNull { it.anchor }).forEachIndexed { index, segment ->
            path.addThread(segment, front, steps[index].arrival, TRUNK_X.toPx())
        }
    }
    drawPath(path, lineColor, style = Stroke(LINE_WIDTH.toPx(), cap = StrokeCap.Round))

    steps.forEachIndexed { index, step ->
        if (step.heat <= 0f) return@forEachIndexed
        path.rewind()
        val center = step.anchor?.center ?: return@forEachIndexed
        val x = TRUNK_X.toPx()
        val (from, to) = when (style) {
            StepLineStyle.CURVED -> {
                val start = branchStart(step)
                val top = (start - GLOW_LENGTH.toPx()).coerceAtLeast(LINE_WIDTH.toPx() / 2)
                val before = steps.getOrNull(index - 1)?.let { branchStart(it) } ?: 0f
                val end = min(before + (start - before) * trunkReach(step.arrival), front)
                if (end <= top) return@forEachIndexed
                path.moveTo(x, top)
                path.lineTo(x, end)
                path.addBranch(start, branchFraction(front, start, density) * branchReach(step.arrival), density, join = true)
                Offset(x, top) to Offset(BRANCH_END_X.toPx(), center)
            }
            StepLineStyle.THREAD -> {
                val segment = threadSegments(steps.mapNotNull { it.anchor })[index] ?: return@forEachIndexed
                path.addThread(segment, front, step.arrival, x)
                Offset(x, segment.start) to Offset(x, segment.endInclusive)
            }
        }
        drawPath(
            path = path,
            brush = Brush.linearGradient(listOf(runningColor.copy(alpha = 0f), runningColor), from, to),
            alpha = step.heat,
            style = Stroke(RUNNING_LINE_WIDTH.toPx(), cap = StrokeCap.Round),
        )
    }
}

private fun DrawScope.branchStart(step: StepState): Float =
    ((step.anchor?.center ?: 0f) - BRANCH_RADIUS.toPx()).coerceAtLeast(0f)

/** The first [fraction] of a branch: a quarter turn out of the trunk, then a short run to the icon. */
private fun Path.addBranch(start: Float, fraction: Float, density: Float, join: Boolean = false) {
    if (fraction <= 0f) return
    val x = TRUNK_X.value * density
    val radius = BRANCH_RADIUS.value * density
    val turn = (PI / 2).toFloat() * radius
    val length = fraction * (turn + (BRANCH_END_X - TRUNK_X - BRANCH_RADIUS).value * density)
    arcTo(
        rect = Rect(x, start - radius, x + 2 * radius, start + radius),
        startAngleDegrees = 180f,
        sweepAngleDegrees = -90f * (length / turn).coerceAtMost(1f),
        forceMoveTo = !join,
    )
    if (length > turn) lineTo(x + radius + length - turn, start + radius)
}

private fun Path.addThread(segment: ClosedFloatingPointRange<Float>?, front: Float, arrival: Float, x: Float) {
    if (segment == null || front <= segment.start) return
    moveTo(x, segment.start)
    lineTo(x, segment.start + (min(front, segment.endInclusive) - segment.start) * arrival)
}

/**
 * Null for a step that draws nothing. One without a row header (a card, a line of commentary) is met
 * where a header's middle would be, and at its edges by a line that runs through the icons.
 */
internal fun stepAnchor(top: Int, height: Int, center: Int, density: Float): StepAnchor? {
    if (height == 0) return null
    if (center == AlignmentLine.Unspecified) {
        return StepAnchor(top + min(height / 2f, 24 * density), top.toFloat(), (top + height).toFloat())
    }
    val middle = (top + center).toFloat()
    val clearance = ICON_CLEARANCE.value * density
    return StepAnchor(middle, middle - clearance, middle + clearance)
}

/** The thread's piece leading to each step, from the step before it; null where they touch. */
internal fun threadSegments(anchors: List<StepAnchor>): List<ClosedFloatingPointRange<Float>?> =
    anchors.mapIndexed { index, anchor ->
        val from = anchors.getOrNull(index - 1)?.bottom ?: 0f
        if (anchor.top > from) from..anchor.top else null
    }

internal fun stepTreeOpenMillis(stepCount: Int): Int = min(240 + 36 * stepCount, 480)

/** How much of the branch starting at [start] is drawn once the lines have come down to [front]. */
internal fun branchFraction(front: Float, start: Float, density: Float): Float =
    ((front - start) / (22 * density)).coerceIn(0f, 1f)

/** How visible a step centred at [center] is once the lines have come down to [front]. */
internal fun stepReveal(front: Float, center: Float, density: Float): Float =
    ((front - center + 4 * density) / (18 * density)).coerceIn(0f, 1f)

// An arriving step's line comes down the trunk first and turns out to the step after.
private fun trunkReach(arrival: Float): Float = (arrival / TRUNK_SHARE).coerceAtMost(1f)

private fun branchReach(arrival: Float): Float = ((arrival - TRUNK_SHARE) / (1 - TRUNK_SHARE)).coerceIn(0f, 1f)

private val EaseOut = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)

// Slower off the mark, so the first branches can be seen drawing.
private val EaseOutGently = CubicBezierEasing(0.5f, 1f, 0.89f, 1f)

// Under the centre of the header's 16dp icon.
private val TRUNK_X = 8.dp
private val BRANCH_RADIUS = 8.dp
private val BRANCH_END_X = 17.dp
private val INDENT = 20.dp
private val BOTTOM_PADDING: Dp = 8.dp
private val ICON_CLEARANCE = 13.dp
private val GLOW_LENGTH = 24.dp
private val LINE_WIDTH = 1.5.dp
private val RUNNING_LINE_WIDTH = 2.25.dp

private const val TRUNK_SHARE = 0.6f
private const val CLOSE_MILLIS = 220
private const val ARRIVE_MILLIS = 320
private const val HEAT_MILLIS = 1_200
private const val COOL_MILLIS = 300
