package com.garfiec.librechat.core.ui.components.topbar

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NativeOverlayGateTest {
    private val bar = Rect(0f, 0f, 400f, 100f)

    @Test
    fun surfaceWithoutBoundsHidesTheBar() {
        val gate = NativeOverlayGate()
        val sheet = NativeBarCover()
        gate.acquire(sheet)
        assertTrue(gate.hides(bar))
        gate.release(sheet)
        assertFalse(gate.hides(bar))
        assertFalse(gate.suppressed)
    }

    @Test
    fun panelHidesOnlyABarItReachesButAlwaysSuppresses() {
        val gate = NativeOverlayGate()
        var panel: Rect? = null
        gate.acquire(NativeBarCover { panel })
        assertFalse(gate.hides(bar))
        panel = Rect(100f, 300f, 300f, 500f)
        assertFalse(gate.hides(bar))
        assertTrue(gate.suppressed)
        panel = Rect(100f, 80f, 300f, 500f)
        assertTrue(gate.hides(bar))
    }
}
