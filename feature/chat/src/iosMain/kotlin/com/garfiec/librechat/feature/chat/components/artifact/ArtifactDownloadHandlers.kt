package com.garfiec.librechat.feature.chat.components.artifact

import platform.WebKit.WKContentWorld
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.darwin.NSObject

/**
 * Binds [downloads] to the pages [controller] loads. SECURITY: taps are reported from a content world
 * of the app's own, where the page can neither reach the handler nor forge `isTrusted`.
 */
internal fun installArtifactDownloads(controller: WKUserContentController, downloads: ArtifactDownloads) {
    controller.addScriptMessageHandler(
        ScriptMessages { body ->
            val file = body as? List<*>
            downloads.onDownload(file?.getOrNull(0) as? String ?: "", file?.getOrNull(1) as? String ?: "")
        },
        ARTIFACT_DOWNLOAD_IOS_HANDLER,
    )
    val world = WKContentWorld.worldWithName(TAP_WORLD)
    controller.addScriptMessageHandler(ScriptMessages { downloads.onTap() }, contentWorld = world, name = TAP_HANDLER)
    controller.addUserScript(
        WKUserScript(
            source = TAP_SCRIPT,
            injectionTime = WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
            forMainFrameOnly = true,
            inContentWorld = world,
        ),
    )
}

/** The content controller retains its handlers, which retain the screen's state. */
internal fun removeArtifactDownloads(controller: WKUserContentController) {
    controller.removeScriptMessageHandlerForName(ARTIFACT_DOWNLOAD_IOS_HANDLER)
    controller.removeScriptMessageHandlerForName(TAP_HANDLER, contentWorld = WKContentWorld.worldWithName(TAP_WORLD))
}

/** Tells [onDrawn] when a page [controller] loads has drawn its diagram, through the bridge `MermaidWebContent` looks for. */
internal fun installDiagramDrawn(controller: WKUserContentController, onDrawn: () -> Unit) {
    controller.addScriptMessageHandler(ScriptMessages { onDrawn() }, DIAGRAM_HANDLER)
    controller.addUserScript(
        WKUserScript(
            source = "window.MermaidBridge = { onSvg: () => window.webkit.messageHandlers.$DIAGRAM_HANDLER.postMessage(0) };",
            injectionTime = WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
            forMainFrameOnly = true,
        ),
    )
}

internal fun removeDiagramDrawn(controller: WKUserContentController) =
    controller.removeScriptMessageHandlerForName(DIAGRAM_HANDLER)

private class ScriptMessages(private val onMessage: (body: Any?) -> Unit) : NSObject(), WKScriptMessageHandlerProtocol {
    override fun userContentController(
        userContentController: WKUserContentController,
        didReceiveScriptMessage: WKScriptMessage,
    ) = onMessage(didReceiveScriptMessage.body)
}

private const val TAP_WORLD = "switchboard-artifact-taps"
private const val TAP_HANDLER = "artifactTap"
private const val DIAGRAM_HANDLER = "diagramDrawn"

/** WebKit marks some clicks a script makes as trusted, so the user must also have just acted. */
private val TAP_SCRIPT = """
    window.addEventListener('click', (event) => {
      const active = !navigator.userActivation || navigator.userActivation.isActive;
      if (event.isTrusted && active) window.webkit.messageHandlers.$TAP_HANDLER.postMessage(0);
    }, true);
""".trimIndent()
