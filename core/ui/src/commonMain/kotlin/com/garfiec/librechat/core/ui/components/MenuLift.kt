package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import com.garfiec.librechat.core.ui.glass.GlassStyle
import com.garfiec.librechat.core.ui.glass.LocalGlassBackdrop
import com.garfiec.librechat.core.ui.glass.glassSurface
import com.garfiec.librechat.core.ui.theme.LocalDarkTheme
import com.garfiec.librechat.core.ui.theme.chromeColors
import androidx.compose.ui.graphics.lerp as lerpColor

/**
 * Shows which list row a long-press menu belongs to. The row applies [menuLiftSource] and the menu
 * takes the state through `AdaptiveDropdownMenu(lift = …)`: while the menu is open the row's drawing
 * moves into the menu's overlay, above the blurred and dimmed app, and slides only as far as it must
 * for the menu to clear it. The list itself never scrolls.
 *
 * Keep the menu composed while [active], so the row can travel back after `expanded` turns false.
 */
@Stable
class MenuLift internal constructor(private val drag: MenuDragSelection) {
    /** Records the row's drawing for the overlay; null while no menu is open. */
    internal var layer by mutableStateOf<GraphicsLayer?>(null)

    /**
     * Which side draws the row: the list until this is true, then the overlay. Both read it while
     * drawing, so the row is never missing or doubled; the overlay is composed a frame after [layer].
     */
    internal var shown by mutableStateOf(false)

    internal var source: LayoutCoordinates? = null

    /** The row is in the overlay: the menu is open or still closing. */
    val active: Boolean get() = layer != null

    /** How far a hold has come, 0..1. Starts late, so a tap or the start of a scroll shows nothing. */
    internal val hold: Float
        get() = when {
            // The opener springs back as the menu opens; the row waits for the overlay as it was held.
            active -> 1f
            else -> ((drag.press.value - HOLD_SHOWS_FROM) / (1f - HOLD_SHOWS_FROM)).coerceIn(0f, 1f)
        }

    /** The whole row in root coordinates, including any part the list clips. */
    internal fun frame(): Rect? = source?.takeIf { it.isAttached }?.let { Rect(it.positionInRoot(), it.size.toSize()) }
}

@Composable
fun rememberMenuLift(drag: MenuDragSelection): MenuLift = remember(drag) { MenuLift(drag) }

/**
 * On the row's visible shape, before its background; clips it to a capsule in [glass], else to
 * [corner]. Answers a hold by rounding its corners (Material) or dipping (Liquid Glass).
 */
fun Modifier.menuLiftSource(lift: MenuLift, glass: Boolean, corner: Dp): Modifier =
    onPlaced { lift.source = it }
        .graphicsLayer {
            clip = true
            if (glass) {
                shape = CircleShape
                val scale = lerp(1f, HELD_SCALE, lift.hold)
                scaleX = scale
                scaleY = scale
            } else {
                shape = RoundedCornerShape(lerp(corner, HeldCorner, lift.hold))
            }
        }
        .drawWithContent {
            val layer = lift.layer
            if (layer == null) {
                drawContent()
            } else {
                layer.record { this@drawWithContent.drawContent() }
                if (!lift.shown) drawLayer(layer)
            }
        }

/** Takes the row's drawing into the overlay for as long as this is composed. */
@Composable
internal fun MenuLiftEffect(lift: MenuLift) {
    val graphics = LocalGraphicsContext.current
    DisposableEffect(lift, graphics) {
        val layer = graphics.createGraphicsLayer()
        lift.layer = layer
        onDispose {
            lift.layer = null
            lift.shown = false
            graphics.releaseGraphicsLayer(layer)
        }
    }
}

/** Hands the row's drawing from the list to this overlay, once the overlay is laid out. */
@Composable
private fun TakeOverEffect(lift: MenuLift) {
    LaunchedEffect(lift) {
        withFrameNanos { }
        lift.shown = true
    }
}

/** The lifted row as a raised card that pairs with the menu. [progress] is 0 in the list, 1 lifted. */
@Composable
internal fun MaterialLiftedRow(
    lift: MenuLift,
    containerColor: Color,
    progress: () -> Float,
    shiftPx: () -> Float,
    modifier: Modifier = Modifier,
) {
    TakeOverEffect(lift)
    // Shadows barely show in dark, so there the row is a step lighter than the menu instead.
    val container = if (LocalDarkTheme.current) MaterialTheme.colorScheme.surfaceContainerHighest else containerColor
    val border = chromeColors().menuBorder
    Box(
        modifier
            .graphicsLayer {
                alpha = if (lift.shown) 1f else 0f
                val lifted = progress()
                val formed = lifted.coerceIn(0f, 1f)
                translationY = shiftPx() * lifted
                shape = RoundedCornerShape(lerp(HeldCorner, LiftedCorner, formed))
                clip = true
                // Only once the card is opaque: a shadow shows through a translucent one.
                shadowElevation = LiftElevation.toPx() * ((formed - CARD_OPAQUE_AT) / (1f - CARD_OPAQUE_AT)).coerceAtLeast(0f)
            }
            .drawBehind { drawRect(container, alpha = (progress() / CARD_OPAQUE_AT).coerceIn(0f, 1f)) }
            .drawLift(lift)
            .border(MenuBorderWidth, border, RoundedCornerShape(LiftedCorner)),
    )
}

/** The lifted row as a glass capsule, [GlassGrowth] wider on each side than in the list. */
@Composable
internal fun GlassLiftedRow(
    lift: MenuLift,
    style: GlassStyle,
    opening: Boolean,
    progress: () -> Float,
    shiftPx: () -> Float,
    modifier: Modifier = Modifier,
) {
    TakeOverEffect(lift)
    val scheme = MaterialTheme.colorScheme
    val fill = if (LocalDarkTheme.current) {
        lerpColor(scheme.surface, scheme.onSurface, DARK_FILL_LIFT).copy(alpha = DARK_FILL_ALPHA)
    } else {
        scheme.surface.copy(alpha = LIGHT_FILL_ALPHA)
    }
    Box(
        modifier.graphicsLayer {
            alpha = if (lift.shown) 1f else 0f
            val lifted = progress()
            translationY = shiftPx() * lifted
            // Rises from the dip of the hold, but lands at the size it has in the list.
            val inList = if (opening) HELD_SCALE else 1f
            val raised = 1f + 2 * GlassGrowth.toPx() / size.width.coerceAtLeast(1f)
            val scale = lerp(inList, raised, lifted)
            scaleX = scale
            scaleY = scale
        },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress().coerceIn(0f, 1f) }
                .glassSurface(style, CircleShape, LocalGlassBackdrop.current)
                .background(fill, CircleShape),
        )
        Box(Modifier.fillMaxSize().clip(CircleShape).drawLift(lift))
    }
}

private fun Modifier.drawLift(lift: MenuLift): Modifier = drawBehind {
    lift.layer?.takeIf { it.size != IntSize.Zero }?.let { drawLayer(it) }
}

/** Where the lifted row and its menu go, as tops in the same coordinates as the input. */
internal data class LiftPlacement(val rowTop: Int, val menuTop: Int, val opensDown: Boolean)

/**
 * Puts the menu [gap] below the row, or above it, whichever moves the row least from [rowTop] while
 * both stay within [top]..[bottom]. The caller caps the menu's height so that row, gap and menu fit.
 */
internal fun liftPlacement(rowTop: Int, rowHeight: Int, menuHeight: Int, gap: Int, top: Int, bottom: Int): LiftPlacement {
    val lowestWithMenuBelow = bottom - menuHeight - gap - rowHeight
    val highestWithMenuAbove = top + menuHeight + gap
    val opensDown = rowTop <= lowestWithMenuBelow || rowTop - lowestWithMenuBelow <= highestWithMenuAbove - rowTop
    return if (opensDown) {
        val y = rowTop.coerceAtMost(lowestWithMenuBelow).coerceAtLeast(top)
        LiftPlacement(rowTop = y, menuTop = y + rowHeight + gap, opensDown = true)
    } else {
        val y = rowTop.coerceAtLeast(highestWithMenuAbove).coerceAtMost((bottom - rowHeight).coerceAtLeast(top))
        LiftPlacement(rowTop = y, menuTop = y - gap - menuHeight, opensDown = false)
    }
}

/** How dark the app gets behind a lifted row; more where it can't be [blurred]. */
internal fun liftScrimAlpha(dark: Boolean, blurred: Boolean): Float = when {
    blurred -> if (dark) 0.35f else 0.16f
    else -> if (dark) 0.5f else 0.32f
}

/** How much the app blurs behind a lifted row. */
internal val LiftBlur = 12.dp

/** Between a lifted menu and the edges of the safe area. */
internal val LiftScreenMargin = 8.dp

private const val HOLD_SHOWS_FROM = 0.6f
private const val CARD_OPAQUE_AT = 0.3f
private const val HELD_SCALE = 0.96f
private const val LIGHT_FILL_ALPHA = 0.7f
private const val DARK_FILL_ALPHA = 0.6f
private const val DARK_FILL_LIFT = 0.2f
private val HeldCorner = 12.dp
private val LiftedCorner = 16.dp
private val LiftElevation = 6.dp
private val GlassGrowth = 4.dp
