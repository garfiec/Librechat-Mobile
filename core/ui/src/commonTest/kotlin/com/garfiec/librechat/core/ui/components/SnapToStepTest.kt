package com.garfiec.librechat.core.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

class SnapToStepTest {
    @Test
    fun picksTheNearestStop() {
        assertEquals(1f, snapToStep(1.4f, 0f..3f, steps = 2))
        assertEquals(2f, snapToStep(1.6f, 0f..3f, steps = 2))
    }

    @Test
    fun countsStopsFromTheStartOfTheRange() {
        assertEquals(15f, snapToStep(13f, 5f..25f, steps = 1))
    }

    @Test
    fun keepsAnyValueInRangeWithoutSteps() {
        assertEquals(0.37f, snapToStep(0.37f, 0f..1f, steps = 0))
        assertEquals(1f, snapToStep(4f, 0f..1f, steps = 0))
    }

    @Test
    fun leavesAnEmptyRangeAtItsOnlyValue() {
        assertEquals(2f, snapToStep(9f, 2f..2f, steps = 3))
    }
}
