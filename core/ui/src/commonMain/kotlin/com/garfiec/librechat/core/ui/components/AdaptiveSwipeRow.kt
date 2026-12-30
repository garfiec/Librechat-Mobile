package com.garfiec.librechat.core.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.glass.GlassControlColors
import com.garfiec.librechat.core.ui.theme.isLiquidGlass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Something a list row can do. A [destructive] one goes last, is drawn in red, and asks before it acts. */
@Immutable
class RowAction(
    val label: String,
    val icon: ImageVector,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/** Which row of a list is swiped open; one at a time. */
@Stable
class SwipeRowsState internal constructor() {
    internal var openKey by mutableStateOf<Any?>(null)
}

/** Shared by the rows of the list at [listState]; scrolling it closes the open row. */
@Composable
fun rememberSwipeRowsState(listState: LazyListState): SwipeRowsState {
    val state = remember { SwipeRowsState() }
    LaunchedEffect(state, listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { if (it) state.openKey = null }
    }
    return state
}

/**
 * A full-width list row with one or two [actions].
 *
 * Material: icon buttons at the row's end. Liquid Glass: a swipe toward the row's start uncovers
 * them, and a press and hold opens them as a menu, announced as [actionsLabel].
 *
 * [key] is the row's list key. [content] fills the row's width before the actions.
 */
@Composable
fun AdaptiveSwipeRow(
    key: Any,
    state: SwipeRowsState,
    actions: List<RowAction>,
    actionsLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    if (isLiquidGlass) {
        GlassSwipeRow(key, state, actions, actionsLabel, onClick, modifier, content)
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        Spacer(Modifier.width(8.dp))
        actions.forEach { action ->
            AdaptiveIconButton(onClick = action.onClick) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = action.label,
                    tint = if (action.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun GlassSwipeRow(
    key: Any,
    state: SwipeRowsState,
    actions: List<RowAction>,
    actionsLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val openWidth = with(density) { (ActionSlot * actions.size + ActionsEndPadding).toPx() }
    val flingVelocity = with(density) { FlingVelocity.toPx() }
    val open = state.openKey == key
    val swipe = remember(scope) { RowSwipe(scope, if (open) openWidth else 0f) }
    val uncovered by remember(swipe) { derivedStateOf { swipe.distance > 0f } }
    // Closes only: the row is marked open as its drag starts, and the finger moves it from there.
    LaunchedEffect(open) { if (!open) swipe.settle(0f) }
    // Dragging the row closed goes the way that pulls the drawer in.
    if (uncovered) BlockDrawerGestures()

    var menuOpen by remember { mutableStateOf(false) }
    val menuDrag = rememberMenuDragSelection()
    val menuLift = rememberMenuLift(menuDrag)
    val openMenu = {
        state.openKey = null
        menuOpen = true
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    Box(
        modifier.pointerInput(swipe, state, key, rtl, openWidth) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val speed = VelocityTracker()
                speed.addPointerInputChange(down)
                fun towardStart(x: Float) = if (rtl) x else -x

                var past = 0f
                // A closed row leaves the other way alone: that swipe opens the drawer.
                val first = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                    past = towardStart(overSlop)
                    if (past > 0f || swipe.distance > 0f) change.consume()
                } ?: return@awaitEachGesture
                speed.addPointerInputChange(first)
                swipe.grab()
                state.openKey = key
                swipe.drag(past, openWidth)

                val lifted = horizontalDrag(first.id) { change ->
                    speed.addPointerInputChange(change)
                    swipe.drag(towardStart(change.positionChange().x), openWidth)
                    change.consume()
                }
                val velocity = if (lifted) towardStart(speed.calculateVelocity().x) else 0f
                val opens = settlesOpen(swipe.distance, openWidth, velocity, flingVelocity)
                if (!opens && state.openKey == key) state.openKey = null
                swipe.settle(if (opens) openWidth else 0f, velocity)
            }
        },
    ) {
        if (uncovered) {
            Row(
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = ActionsEndPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                actions.forEachIndexed { index, action ->
                    SwipeActionButton(
                        action = action,
                        // The one nearest the edge first, each once the row's text is clear of it.
                        shown = {
                            val slots = ActionSlot * (actions.lastIndex - index)
                            val clear = slots + ActionsEndPadding + ActionSlot / 2 - GlassRowEndPadding
                            ((swipe.distance - clear.toPx()) / GrowDistance.toPx()).coerceIn(0f, 1f)
                        },
                        onClick = {
                            state.openKey = null
                            action.onClick()
                        },
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .offset { IntOffset(-swipe.distance.roundToInt(), 0) }
                .menuDragAnchor(menuDrag, opensOnDrag = false, onOpen = openMenu, onCancel = { menuOpen = false })
                .fillMaxWidth()
                .combinedClickable(
                    role = Role.Button,
                    // With a row open, a tap on any row only closes it.
                    onClick = { if (state.openKey != null) state.openKey = null else onClick() },
                    onLongClickLabel = actionsLabel,
                    onLongClick = openMenu,
                    // menuDragAnchor already fires the hold haptic.
                    hapticFeedbackEnabled = false,
                )
                .semantics {
                    customActions = actions.map { action ->
                        CustomAccessibilityAction(action.label) {
                            action.onClick()
                            true
                        }
                    }
                }
                // Inside the tap area, so the lifted copy stays clear of the screen's edges.
                .padding(horizontal = LiftInset)
                .menuLiftSource(menuLift, glass = true, corner = 0.dp)
                .padding(start = 16.dp - LiftInset, end = GlassRowEndPadding - LiftInset, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
        if (menuOpen || menuLift.active) {
            AdaptiveDropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                dragSelection = menuDrag,
                lift = menuLift,
            ) {
                actions.forEachIndexed { index, action ->
                    if (action.destructive && index > 0) AdaptiveMenuGroupDivider()
                    val select = {
                        menuOpen = false
                        action.onClick()
                    }
                    AdaptiveDropdownMenuItem(
                        text = {
                            Text(
                                text = action.label,
                                color = if (action.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            )
                        },
                        onClick = select,
                        modifier = Modifier.menuDragTarget(menuDrag, onSelect = select),
                    )
                }
            }
        }
    }
}

@Composable
private fun SwipeActionButton(action: RowAction, shown: Density.() -> Float, onClick: () -> Unit) {
    val fill = if (action.destructive) MaterialTheme.colorScheme.error else GlassControlColors.tint
    val ink = if (action.destructive) MaterialTheme.colorScheme.onError else GlassControlColors.onTint
    Box(
        modifier = Modifier.size(ActionSlot).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    val share = shown()
                    alpha = share
                    scaleX = share
                    scaleY = share
                }
                .size(ActionCircle)
                .clip(CircleShape)
                .background(fill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(action.icon, contentDescription = action.label, tint = ink)
        }
    }
}

/** How far one row has slid toward its start, in px. */
@Stable
private class RowSwipe(private val scope: CoroutineScope, initial: Float) {
    private var pulled by mutableFloatStateOf(0f)
    private var settling: Job? = null
    private var target = initial

    var distance by mutableFloatStateOf(initial)
        private set

    fun grab() {
        settling?.cancel()
        pulled = distance
    }

    fun drag(delta: Float, openWidth: Float) {
        pulled = (pulled + delta).coerceAtLeast(0f)
        distance = pulled.coerceAtMost(openWidth) + rubberBand(pulled - openWidth, openWidth / 2, OVERPULL_SOFTNESS)
    }

    fun settle(target: Float, velocity: Float = 0f) {
        // Already on its way: starting over would drop the speed it was let go with.
        if (target == this.target && settling?.isActive == true) return
        settling?.cancel()
        this.target = target
        if (distance == target) return
        settling = scope.launch {
            animate(distance, target, velocity, SettleSpec) { value, _ -> distance = value.coerceAtLeast(0f) }
        }
    }
}

/** Whether a row let go at [distance] opens: a flick goes its own way, else it takes half the way. */
internal fun settlesOpen(distance: Float, openWidth: Float, velocity: Float, flingVelocity: Float): Boolean =
    if (abs(velocity) >= flingVelocity) velocity > 0f else distance >= openWidth / 2

private val ActionSlot = 56.dp
private val ActionCircle = 44.dp
private val ActionsEndPadding = 8.dp
private val GlassRowEndPadding = 20.dp
private val LiftInset = 8.dp
private val GrowDistance = 40.dp

/** Per second. */
private val FlingVelocity = 300.dp
private const val OVERPULL_SOFTNESS = 0.5f
private val SettleSpec = spring<Float>(dampingRatio = 0.85f, stiffness = 500f)
