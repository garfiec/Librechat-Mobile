package com.garfiec.librechat.core.ui.glass

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import com.garfiec.librechat.core.ui.platform.BarSide
import com.garfiec.librechat.core.ui.platform.VerticalBars

/** Where an overlay may be placed in the canvas: inside [safeArea] and clear of the vertical bar column. */
internal fun Density.overlayBounds(constraints: Constraints, safeArea: WindowInsets, bars: VerticalBars?, margin: Int): IntRect {
    // Absolute sides: the column ignores RTL.
    val column = bars?.columnWidth?.roundToPx() ?: 0
    val left = maxOf(safeArea.getLeft(this, LayoutDirection.Ltr), if (bars?.side == BarSide.LEFT) column else 0) + margin
    val right = constraints.maxWidth -
        maxOf(safeArea.getRight(this, LayoutDirection.Ltr), if (bars?.side == BarSide.RIGHT) column else 0) - margin
    return IntRect(
        left = left,
        top = safeArea.getTop(this) + margin,
        right = right,
        bottom = constraints.maxHeight - safeArea.getBottom(this) - margin,
    )
}

internal data class VerticalPlacement(val y: Int, val opensDown: Boolean)

/**
 * Puts an overlay of [height] at [below], or at [above] (its top when it ends over the anchor) when
 * only that fits between [top] and [bottom]. One that fits neither way opens down and is moved up.
 */
internal fun placeBesideAnchor(below: Int, above: Int, height: Int, top: Int, bottom: Int): VerticalPlacement {
    val opensDown = below + height <= bottom || above < top
    val y = (if (opensDown) below else above).coerceIn(top, (bottom - height).coerceAtLeast(top))
    return VerticalPlacement(y, opensDown)
}
