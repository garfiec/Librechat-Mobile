package com.garfiec.librechat.core.ui.glass

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.platform.BarSide
import com.garfiec.librechat.core.ui.platform.VerticalBars
import kotlin.test.Test
import kotlin.test.assertEquals

class OverlayPlacementTest {
    @Test
    fun opensDownWhenItFitsBelow() {
        assertEquals(
            VerticalPlacement(120, opensDown = true),
            placeBesideAnchor(below = 120, above = 0, height = 100, top = 10, bottom = 500),
        )
    }

    @Test
    fun opensUpWhenOnlyThatFits() {
        assertEquals(
            VerticalPlacement(300, opensDown = false),
            placeBesideAnchor(below = 450, above = 300, height = 100, top = 10, bottom = 500),
        )
    }

    @Test
    fun movesUpWhenItFitsNeitherWay() {
        assertEquals(
            VerticalPlacement(100, opensDown = true),
            placeBesideAnchor(below = 260, above = -160, height = 400, top = 10, bottom = 500),
        )
    }

    @Test
    fun tallerThanTheRoomStartsAtTheTop() {
        assertEquals(
            VerticalPlacement(10, opensDown = true),
            placeBesideAnchor(below = 260, above = -400, height = 640, top = 10, bottom = 500),
        )
    }

    @Test
    fun boundsKeepOutOfInsetsAndTheBarColumn() {
        val bounds = Density(1f).overlayBounds(
            constraints = Constraints.fixed(400, 800),
            safeArea = WindowInsets(left = 5, top = 24, right = 0, bottom = 16),
            bars = VerticalBars(BarSide.RIGHT, columnWidth = 60.dp, systemZoneHeight = 0.dp),
            margin = 8,
        )
        assertEquals(IntRect(left = 13, top = 32, right = 332, bottom = 776), bounds)
    }
}
