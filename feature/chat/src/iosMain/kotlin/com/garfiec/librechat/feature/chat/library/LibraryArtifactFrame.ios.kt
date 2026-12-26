package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import com.garfiec.librechat.feature.chat.components.mcpapp.McpAppRelayPage
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cValue
import platform.Foundation.NSURL
import platform.UIKit.UIColor
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.darwin.NSObject

private val IOS_PRELUDE = """
function __sb_post(m) { window.webkit.messageHandlers.${LibraryArtifactPage.BRIDGE_NAME}.postMessage(JSON.stringify(m)); }
""".trimIndent()

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun LibraryArtifactFrame(
    page: LibraryArtifactPage,
    onMessage: (raw: String, reply: (String) -> Unit) -> Unit,
    modifier: Modifier,
) {
    val forward by rememberUpdatedState(onMessage)
    val handler = remember { FrameMessageHandler { raw, reply -> forward(raw, reply) } }
    val navigation = remember(page) { HostNavigationPolicy(page.origin) }
    UIKitView(
        modifier = modifier,
        factory = {
            val controller = WKUserContentController()
            controller.addUserScript(
                WKUserScript(
                    source = LibraryArtifactPage.NO_PEER_CONNECTIONS,
                    injectionTime = WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                    forMainFrameOnly = false,
                ),
            )
            controller.addScriptMessageHandler(handler, name = LibraryArtifactPage.BRIDGE_NAME)
            val config = WKWebViewConfiguration().apply {
                userContentController = controller
                defaultWebpagePreferences.allowsContentJavaScript = true
            }
            val webView = WKWebView(frame = cValue { }, configuration = config)
            webView.setOpaque(false)
            webView.backgroundColor = UIColor.clearColor
            webView.navigationDelegate = navigation
            webView.loadHTMLString(page.html(IOS_PRELUDE), baseURL = NSURL(string = "${page.origin}/"))
            webView
        },
        onRelease = { webView ->
            webView.stopLoading()
            webView.configuration.userContentController.removeScriptMessageHandlerForName(LibraryArtifactPage.BRIDGE_NAME)
            webView.navigationDelegate = null
        },
    )
}

/** Only the host page's own messages: the artifact's frames see the same handler. */
private class FrameMessageHandler(
    private val forward: (raw: String, reply: (String) -> Unit) -> Unit,
) : NSObject(), WKScriptMessageHandlerProtocol {
    override fun userContentController(
        userContentController: WKUserContentController,
        didReceiveScriptMessage: WKScriptMessage,
    ) {
        if (!didReceiveScriptMessage.frameInfo.mainFrame) return
        val body = didReceiveScriptMessage.body as? String ?: return
        val webView = didReceiveScriptMessage.webView
        forward(body) { raw ->
            // Runs in the main frame, the host page.
            webView?.evaluateJavaScript("window.__sb_fromHost(${McpAppRelayPage.inlineScriptString(raw)})", completionHandler = null)
        }
    }
}

/** The host page loads once at the server's origin; the artifact's frame navigates freely. */
private class HostNavigationPolicy(private val origin: String) : NSObject(), WKNavigationDelegateProtocol {
    private var loaded = false

    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) {
        val action = decidePolicyForNavigationAction
        val mainFrame = action.targetFrame?.mainFrame ?: true
        val allow = when {
            !mainFrame -> true
            !loaded && action.request.URL?.absoluteString?.startsWith(origin) == true -> {
                loaded = true
                true
            }
            else -> false
        }
        decisionHandler(
            if (allow) WKNavigationActionPolicy.WKNavigationActionPolicyAllow else WKNavigationActionPolicy.WKNavigationActionPolicyCancel,
        )
    }
}
