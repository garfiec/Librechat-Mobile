package com.garfiec.librechat.feature.chat.components.web

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView

/**
 * Software-renders a WebView that lives in a lazy list, so it has no GL functor for HWUI to draw into
 * an offscreen layer (see [skipDrawWhenClippedOut]). Only for views smaller than the drawing cache:
 * View draws nothing for a larger software layer.
 */
internal fun configureLazyListWebView(webView: WebView) {
    webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
}

/**
 * For a hardware WebView in an `AndroidView`. HWUI crashes in `SkSurface::getCanvas()` when it draws a
 * WebView's GL functor into an offscreen layer, such as a glass backdrop, with nothing of it inside the
 * clip. It skips only a node clipped to its bounds: `AndroidView`'s holder turns that
 * off for its child, and Compose clips by outline, which doesn't count.
 */
internal fun WebView.skipDrawWhenClippedOut() {
    addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                (v.parent as? ViewGroup)?.clipChildren = true
            }

            override fun onViewDetachedFromWindow(v: View) = Unit
        },
    )
}

internal fun safelyDestroyWebView(webView: WebView) {
    webView.stopLoading()
    webView.destroy()
}
