package com.garfiec.librechat.core.ui.components.topbar

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How far a page drifts, as a share of its width, while another slides over it. */
const val PAGE_PARALLAX = 0.3f

/**
 * A page that slides inside [container]. The page sliding over it can't cover its native bar, which
 * is drawn above the canvas, so the bar reads where its page is and clips itself ([barClipShift]).
 */
class SlidingPage(private val container: () -> LayoutCoordinates?) {
    /** Set where the page's own offset has been applied. */
    var coordinates: LayoutCoordinates? = null

    internal fun barClipShift(bar: LayoutCoordinates, rtl: Boolean): Int {
        val container = container()?.takeIf { it.isAttached } ?: return 0
        val page = coordinates?.takeIf { it.isAttached } ?: return 0
        return barClipShift(
            width = container.size.width,
            pageX = container.localPositionOf(page, Offset.Zero).x,
            barX = container.localPositionOf(bar, Offset.Zero).x,
            barWidth = bar.size.width,
            rtl = rtl,
        )
    }
}

val LocalSlidingPage = staticCompositionLocalOf<SlidingPage?> { null }

/**
 * How far to move a bar-sized clip so it ends where the page above begins; 0 when nothing covers the
 * page. Only a page being covered sits on the start side of its place, [PAGE_PARALLAX] of the width
 * when fully covered, which is what tells how far the page above has come.
 */
internal fun barClipShift(width: Int, pageX: Float, barX: Float, barWidth: Int, rtl: Boolean): Int {
    val drift = if (rtl) pageX else -pageX
    if (width <= 0 || drift <= 0f) return 0
    val uncovered = width * (1f - drift / (width * PAGE_PARALLAX)).coerceIn(0f, 1f)
    return if (rtl) {
        max(0f, width - uncovered - barX).roundToInt()
    } else {
        min(0f, uncovered - barX - barWidth).roundToInt()
    }
}
