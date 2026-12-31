package com.garfiec.librechat.feature.chat.components.artifact

import android.webkit.JavascriptInterface

/**
 * Android thin adapter that exposes [onDrawn] to JavaScript
 * as `window.MermaidBridge.onSvg(svg)`. Registered via
 * `WebView.addJavascriptInterface(this, "MermaidBridge")` before `loadDataWithBaseURL`
 * so the binding is available when mermaid's IIFE runs.
 */
internal class MermaidJsBridge(private val onDrawn: (svg: String) -> Unit) {
    @JavascriptInterface
    fun onSvg(svg: String) = onDrawn(svg)
}
