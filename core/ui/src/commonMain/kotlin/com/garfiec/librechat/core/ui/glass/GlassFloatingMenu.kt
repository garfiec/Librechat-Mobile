package com.garfiec.librechat.core.ui.glass

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ui.GlassCapability
import com.garfiec.librechat.core.ui.components.DRAG_HIGHLIGHT_ALPHA
import com.garfiec.librechat.core.ui.components.GlassLiftedRow
import com.garfiec.librechat.core.ui.components.LiftBlur
import com.garfiec.librechat.core.ui.components.MenuDragSelection
import com.garfiec.librechat.core.ui.components.MenuLift
import com.garfiec.librechat.core.ui.components.MenuLiftEffect
import com.garfiec.librechat.core.ui.components.PlatformBackHandler
import com.garfiec.librechat.core.ui.components.consumeAll
import com.garfiec.librechat.core.ui.components.drawHighlight
import com.garfiec.librechat.core.ui.components.liftPlacement
import com.garfiec.librechat.core.ui.components.liftScrimAlpha
import com.garfiec.librechat.core.ui.components.rememberMenuDragEffects
import com.garfiec.librechat.core.ui.components.scrollFadingEdges
import com.garfiec.librechat.core.ui.components.topbar.CoversNativeBars
import com.garfiec.librechat.core.ui.platform.BarSide
import com.garfiec.librechat.core.ui.platform.LocalWindowFeatures
import com.garfiec.librechat.core.ui.theme.LocalDarkTheme
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import kotlin.math.roundToInt

/** Opens a glass menu in [host] while [expanded], anchored to this call's parent layout, as an M3 `DropdownMenu` is. */
@Composable
internal fun GlassMenuPortal(
    host: GlassSheetHostState,
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    offset: DpOffset,
    scrollState: ScrollState,
    containerColor: Color?,
    dragSelection: MenuDragSelection?,
    lift: MenuLift?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Only a lifted row has somewhere to travel back to; any other menu leaves at once, and starts
    // from a fresh state the next time it opens.
    val openState = remember(if (lift == null) expanded else Unit) { MutableTransitionState(false) }
    openState.targetState = expanded
    if (!expanded && (lift == null || (openState.isIdle && !openState.currentState))) return
    if (lift != null) MenuLiftEffect(lift)
    CoversNativeBars()
    var anchor by remember { mutableStateOf<Rect?>(null) }
    // A zero-size marker where M3's popup would sit; its parent's bounds are the anchor. Kept in
    // state, so a menu whose anchor moves (a scrolled list) follows it.
    Box(Modifier.size(0.dp).onPlaced { coordinates -> anchor = coordinates.parentLayoutCoordinates?.boundsInRoot() })
    // Read through state, so the portal's lambda stays the same and the open menu recomposes only
    // when one of these changes, not whenever its opener does.
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    val currentModifier by rememberUpdatedState(modifier)
    val currentOffset by rememberUpdatedState(offset)
    val currentContainer by rememberUpdatedState(containerColor)
    val currentDrag by rememberUpdatedState(dragSelection)
    val currentContent by rememberUpdatedState(content)
    GlassPortal(
        host,
        remember(scrollState, openState, lift) {
            {
                val bounds = anchor
                if (bounds != null) {
                    GlassFloatingMenu(
                        anchor = bounds,
                        openState = openState,
                        onDismissRequest = { currentOnDismiss() },
                        modifier = currentModifier,
                        offset = currentOffset,
                        scrollState = scrollState,
                        containerColor = currentContainer,
                        drag = currentDrag,
                        lift = lift,
                        content = currentContent,
                    )
                }
            }
        },
    )
}

/**
 * Below [anchor] (above when there's no room), aligned to its nearer edge. The dismissing touch is
 * consumed, as in M3. With [drag], a press-drag-release from the opener highlights rows under the
 * finger, and the panel leans toward it and stretches past its far edge, as the Material menu does.
 */
// [modifier] is the caller's, for the menu panel (a width, a max height), as on an M3 menu; the
// root here is the full-screen dismiss layer, which is not what it is meant for.
@Suppress("ModifierNotUsedAtRoot")
@Composable
private fun GlassFloatingMenu(
    anchor: Rect,
    openState: MutableTransitionState<Boolean>,
    onDismissRequest: () -> Unit,
    offset: DpOffset,
    scrollState: ScrollState,
    containerColor: Color?,
    drag: MenuDragSelection?,
    lift: MenuLift?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val style = rememberGlassStyle() ?: return
    val backdrop = LocalGlassBackdrop.current
    val dismiss by rememberUpdatedState(onDismissRequest)
    val open = openState.targetState
    PlatformBackHandler(enabled = open) { dismiss() }

    val transition = rememberTransition(openState, label = "GlassMenu")
    val shown = transition.animateFloat(
        transitionSpec = { if (targetState) ShowSpec else HideSpec },
        label = "shown",
    ) { if (it) 1f else 0f }
    var liftShift by remember { mutableFloatStateOf(0f) }
    // Where this overlay sits in the root, to turn the anchor's root bounds into local ones.
    var hostOrigin by remember { mutableStateOf(Offset.Zero) }
    var growFrom by remember { mutableStateOf(TransformOrigin(1f, 0f)) }
    val effects = rememberMenuDragEffects(drag, opening = open, opensDown = { growFrom.pivotFractionY == 0f })
    val highlightColor = MaterialTheme.colorScheme.onSurface.copy(alpha = DRAG_HIGHLIGHT_ALPHA)
    val fill = containerColor ?: GlassDefaults.panelThickening(MaterialTheme.colorScheme.surface, LocalDarkTheme.current)
    val safeArea = WindowInsets.safeDrawing
    val bars = LocalWindowFeatures.current.verticalBars

    Box(Modifier.fillMaxSize().onPlaced { hostOrigin = it.positionInRoot() }) {
        if (lift != null) LiftBackground(style, backdrop) { shown.value.coerceIn(0f, 1f) }
        if (open) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown()
                            if (waitForUpOrCancellation() != null) dismiss()
                        }
                    },
            )
        }
        Layout(
            content = {
                Column(
                    modifier = modifier
                        .width(IntrinsicSize.Max)
                        .onPlaced { effects.frame = it }
                        .graphicsLayer {
                            // Stretches from the edge nearest the anchor toward the finger.
                            val squeeze = 1f - CANCEL_SHRINK * effects.shrink.value
                            scaleX = squeeze
                            scaleY = squeeze * (1f + effects.stretch.value / size.height.coerceAtLeast(1f))
                            transformOrigin = TransformOrigin(0.5f, growFrom.pivotFractionY)
                            translationX = effects.lean.value.x
                            translationY = effects.lean.value.y
                        }
                        .graphicsLayer {
                            alpha = shown.value.coerceIn(0f, 1f)
                            val scale = START_SCALE + (1f - START_SCALE) * shown.value
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = growFrom
                        }
                        .glassSurface(style, GlassDefaults.MenuShape, backdrop)
                        .clip(GlassDefaults.MenuShape)
                        .background(fill)
                        .onPlaced { effects.inside = it }
                        .drawBehind { if (drag != null) drawHighlight(drag.highlight, effects.inside, highlightColor) }
                        // While closing, swallow taps so a row can't fire twice.
                        .then(if (open) Modifier else Modifier.pointerInput(Unit) { consumeAll() })
                        .scrollFadingEdges(scrollState)
                        .verticalScroll(scrollState)
                        .padding(vertical = 8.dp)
                        // The content behind is still in the tree, unlike behind a popup window.
                        .semantics { isTraversalGroup = true },
                ) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                        content()
                    }
                }
                if (lift != null) {
                    GlassLiftedRow(lift, style, opening = open, progress = { shown.value }, shiftPx = { liftShift })
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, constraints ->
            val margin = MenuMargin.roundToPx()
            val top = safeArea.getTop(this) + margin
            val bottom = constraints.maxHeight - safeArea.getBottom(this) - margin
            // Clear of a cutout or the vertical bar column on either side (absolute sides: the column ignores RTL).
            val column = bars?.columnWidth?.roundToPx() ?: 0
            val start = maxOf(safeArea.getLeft(this, LayoutDirection.Ltr), if (bars?.side == BarSide.LEFT) column else 0) + margin
            val end = constraints.maxWidth -
                maxOf(safeArea.getRight(this, LayoutDirection.Ltr), if (bars?.side == BarSide.RIGHT) column else 0) - margin
            val row = lift?.frame()?.translate(-hostOrigin)
            val rowSpace = if (row != null) row.height.roundToInt() + LiftGap.roundToPx() else 0
            val placeable = measurables.first().measure(
                Constraints(
                    minWidth = MenuMinWidth.roundToPx(),
                    maxWidth = minOf(MenuMaxWidth.roundToPx(), (end - start).coerceAtLeast(MenuMinWidth.roundToPx())),
                    maxHeight = (bottom - top - rowSpace).coerceAtLeast(0),
                ),
            )
            if (row != null) {
                val placement = liftPlacement(
                    rowTop = row.top.roundToInt(),
                    rowHeight = row.height.roundToInt(),
                    menuHeight = placeable.height,
                    gap = LiftGap.roundToPx(),
                    top = top,
                    bottom = bottom,
                )
                val rtl = layoutDirection == LayoutDirection.Rtl
                val rowPlaceable = measurables[1].measure(Constraints.fixed(row.width.roundToInt(), row.height.roundToInt()))
                val menuX = (if (rtl) row.right.roundToInt() - placeable.width else row.left.roundToInt())
                    .coerceIn(start, (end - placeable.width).coerceAtLeast(start))
                liftShift = placement.rowTop - row.top
                growFrom = TransformOrigin(if (rtl) 1f else 0f, if (placement.opensDown) 0f else 1f)
                return@Layout layout(constraints.maxWidth, constraints.maxHeight) {
                    rowPlaceable.place(row.left.roundToInt(), row.top.roundToInt())
                    placeable.place(menuX, placement.menuTop)
                }
            }
            val local = anchor.translate(-hostOrigin)
            val alignEnd = local.center.x > constraints.maxWidth / 2f
            val preferredX = if (alignEnd) local.right - placeable.width else local.left
            val x = (preferredX + offset.x.roundToPx()).toInt()
                .coerceIn(start, (end - placeable.width).coerceAtLeast(start))
            val below = local.bottom.toInt() + offset.y.roundToPx()
            val above = local.top.toInt() - offset.y.roundToPx() - placeable.height
            val opensDown = below + placeable.height <= bottom || above < top
            val y = (if (opensDown) below else above).coerceIn(top, (bottom - placeable.height).coerceAtLeast(top))
            growFrom = TransformOrigin(if (alignEnd) 1f else 0f, if (opensDown) 0f else 1f)
            layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(x, y) }
        }
    }
}

/** Blurs and dims the app behind a lifted row; without a [backdrop] to blur, it dims further instead. */
@Composable
private fun LiftBackground(style: GlassStyle, backdrop: GlassBackdrop?, amount: () -> Float) {
    val dark = LocalDarkTheme.current
    val modifier = if (backdrop == null || style.level == GlassCapability.FLAT) {
        Modifier.drawBehind { drawRect(Color.Black, alpha = liftScrimAlpha(dark, blurred = false) * amount()) }
    } else {
        // The blur keeps its radius and fades in: animating the radius would rebuild the effect every frame.
        Modifier
            .graphicsLayer { alpha = amount() }
            .drawBackdrop(
                backdrop = backdrop.layer,
                shape = { RectangleShape },
                effects = { blur(LiftBlur.toPx()) },
                highlight = null,
                shadow = null,
                onDrawSurface = { drawRect(Color.Black, alpha = liftScrimAlpha(dark, blurred = true)) },
            )
    }
    Box(Modifier.fillMaxSize().then(modifier))
}

private val LiftGap = 8.dp
private const val START_SCALE = 0.85f
private const val CANCEL_SHRINK = 0.03f
private val MenuMargin = 8.dp
private val MenuMinWidth = 112.dp
private val MenuMaxWidth = 280.dp
private val ShowSpec = spring<Float>(dampingRatio = 0.8f, stiffness = 600f)
private val HideSpec = spring<Float>(dampingRatio = 1f, stiffness = 700f)
