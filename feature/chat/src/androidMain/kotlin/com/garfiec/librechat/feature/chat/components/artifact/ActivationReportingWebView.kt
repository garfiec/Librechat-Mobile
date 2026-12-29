package com.garfiec.librechat.feature.chat.components.artifact

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.WebView

/**
 * A WebView that calls [onActivate] when the user activates something in the page, before the page
 * hears of it: a tap, a hardware Enter or Space, or a click from TalkBack or another accessibility
 * service, which reaches the page without a touch. Nothing the page's script does counts.
 */
@SuppressLint("ViewConstructor") // built in code only
internal class ActivationReportingWebView(context: Context, private val onActivate: () -> Unit) : WebView(context) {

    /** Reports every tap, a slow one and the second of a double tap included, and no scroll. */
    private val taps = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                onActivate()
                return false
            }
        },
    ).apply {
        setOnDoubleTapListener(null)
        setIsLongpressEnabled(false)
    }

    private var pageNodes: AccessibilityNodeProvider? = null
    private var reportingNodes: AccessibilityNodeProvider? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        taps.onTouchEvent(event)
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && event.keyCode in ACTIVATION_KEYS) onActivate()
        return super.dispatchKeyEvent(event)
    }

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? {
        val nodes = super.getAccessibilityNodeProvider() ?: return null
        if (nodes !== pageNodes) {
            pageNodes = nodes
            reportingNodes = ActivationReportingNodes(nodes, onActivate)
        }
        return reportingNodes
    }

    private companion object {
        val ACTIVATION_KEYS = setOf(
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_DPAD_CENTER,
        )
    }
}

/** [page]'s nodes, calling [onActivate] ahead of a click an accessibility service performs. */
internal class ActivationReportingNodes(
    private val page: AccessibilityNodeProvider,
    private val onActivate: () -> Unit,
) : AccessibilityNodeProvider() {
    override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
        if (action == AccessibilityNodeInfo.ACTION_CLICK) onActivate()
        return page.performAction(virtualViewId, action, arguments)
    }

    override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? =
        page.createAccessibilityNodeInfo(virtualViewId)

    override fun addExtraDataToAccessibilityNodeInfo(
        virtualViewId: Int,
        info: AccessibilityNodeInfo,
        extraDataKey: String,
        arguments: Bundle?,
    ) = page.addExtraDataToAccessibilityNodeInfo(virtualViewId, info, extraDataKey, arguments)

    override fun findAccessibilityNodeInfosByText(text: String, virtualViewId: Int): List<AccessibilityNodeInfo>? =
        page.findAccessibilityNodeInfosByText(text, virtualViewId)

    override fun findFocus(focus: Int): AccessibilityNodeInfo? = page.findFocus(focus)
}
