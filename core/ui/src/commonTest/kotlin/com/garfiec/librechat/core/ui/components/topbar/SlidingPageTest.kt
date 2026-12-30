package com.garfiec.librechat.core.ui.components.topbar

import kotlin.test.Test
import kotlin.test.assertEquals

class SlidingPageTest {
    private fun shift(pageX: Float, barX: Float = pageX, rtl: Boolean = false) =
        barClipShift(width = 1000, pageX = pageX, barX = barX, barWidth = 1000, rtl = rtl)

    @Test
    fun pageAtRestOrInFrontIsNotClipped() {
        assertEquals(0, shift(0f))
        assertEquals(0, shift(400f))
        assertEquals(0, shift(-400f, rtl = true))
    }

    @Test
    fun clipEndsWhereThePageAboveBegins() {
        // Half covered: the page above starts at 500, this bar runs from -150 to 850.
        assertEquals(-350, shift(-150f))
        assertEquals(350, shift(150f, rtl = true))
    }

    @Test
    fun fullyCoveredBarIsClippedAway() {
        assertEquals(-700, shift(-300f))
        assertEquals(700, shift(300f, rtl = true))
    }
}
