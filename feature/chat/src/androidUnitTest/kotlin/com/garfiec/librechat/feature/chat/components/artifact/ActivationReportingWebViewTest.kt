package com.garfiec.librechat.feature.chat.components.artifact

import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import io.mockk.every
import io.mockk.mockk
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActivationReportingWebViewTest {

    private var activations = 0
    private val webView = ActivationReportingWebView(RuntimeEnvironment.getApplication()) { activations++ }

    private fun touch(action: Int, y: Float) {
        val now = SystemClock.uptimeMillis()
        webView.dispatchTouchEvent(MotionEvent.obtain(now, now, action, 10f, y, 0))
    }

    @Test
    fun `every tap counts and a scroll doesn't`() {
        repeat(2) {
            touch(MotionEvent.ACTION_DOWN, 10f)
            touch(MotionEvent.ACTION_UP, 10f)
        }
        assertEquals(2, activations)

        touch(MotionEvent.ACTION_DOWN, 10f)
        touch(MotionEvent.ACTION_MOVE, 400f)
        touch(MotionEvent.ACTION_UP, 400f)
        assertEquals(2, activations)
    }

    @Test
    fun `an activation key counts once per press`() {
        webView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        webView.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 1))
        webView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        webView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB))
        assertEquals(1, activations)
    }

    @Test
    fun `a click from an accessibility service counts before the page gets it`() {
        val seenByPage = mutableListOf<Int>()
        val page = mockk<AccessibilityNodeProvider> {
            every { performAction(any(), any(), any()) } answers { seenByPage.add(activations) }
        }
        val nodes = ActivationReportingNodes(page) { activations++ }
        nodes.performAction(7, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        nodes.performAction(7, AccessibilityNodeInfo.ACTION_CLICK, null)
        assertEquals(listOf(0, 1), seenByPage)
    }
}
