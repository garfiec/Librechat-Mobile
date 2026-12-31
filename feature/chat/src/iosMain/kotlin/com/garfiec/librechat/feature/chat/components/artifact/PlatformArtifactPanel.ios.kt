package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import com.garfiec.librechat.core.ui.media.rememberShareFile
import com.garfiec.librechat.feature.chat.components.web.loadVendoredHtml
import com.garfiec.librechat.feature.chat.components.web.rememberWebAssetBaseUrl
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.artifact_dialog_ok
import com.garfiec.librechat.feature.chat.resources.artifact_dialog_stop
import com.garfiec.librechat.feature.chat.resources.cancel
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cValue
import org.jetbrains.compose.resources.stringResource
import platform.UIKit.UIColor
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration

/**
 * iOS preview surface — a `WKWebView` hosting the artifact's rendered HTML. The
 * shell, header, selector, and code body are shared in the common `ArtifactViewer`.
 */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun ArtifactPreviewSurface(
    artifact: Artifact,
    content: String,
    isDarkTheme: Boolean,
    modifier: Modifier,
    allowedLibraries: Set<String>,
) {
    val type = artifact.type
    val html = remember(content, type, isDarkTheme, allowedLibraries) {
        ArtifactWebContent.buildHtml(content, type, isDarkTheme, inline = false, allowedLibraries = allowedLibraries)
    }

    // Track what HTML is currently loaded to avoid reloading on every recomposition —
    // version-nav swipes and shell animations otherwise re-trigger loadHTMLString and
    // flash the WebView.
    var loadedHtml by remember { mutableStateOf("") }

    val assetBase = rememberWebAssetBaseUrl() ?: return
    val downloads = LocalArtifactDownloads.current
    val diagram = LocalDiagramExport.current
    DisposableEffect(diagram) { onDispose { diagram?.save = null } }
    val navigationPolicy = remember { LocalOnlyNavigationPolicy() }
    val okLabel = stringResource(Res.string.artifact_dialog_ok)
    val cancelLabel = stringResource(Res.string.cancel)
    val stopLabel = stringResource(Res.string.artifact_dialog_stop)
    val scriptDialogs = remember { ArtifactScriptDialogs(okLabel, cancelLabel, stopLabel) }

    val dataStore = rememberArtifactDataStore(artifact) ?: return

    key(dataStore) {
        UIKitView(
            modifier = modifier.fillMaxSize(),
            factory = {
                val config = WKWebViewConfiguration().apply {
                    websiteDataStore = dataStore
                    defaultWebpagePreferences.allowsContentJavaScript = true
                    installArtifactDownloads(userContentController, downloads)
                }
                val webView = WKWebView(
                    frame = cValue { },
                    configuration = config,
                )
                installDiagramDrawn(config.userContentController) {
                    diagram?.save = { format, title ->
                        downloads.onDiagramAsked()
                        webView.evaluateJavaScript(MermaidWebContent.saveCall(format, title), completionHandler = null)
                    }
                }
                webView.showPageBackground(type)
                webView.navigationDelegate = navigationPolicy
                webView.UIDelegate = scriptDialogs
                webView.loadVendoredHtml(html, assetBase)
                loadedHtml = html
                webView
            },
            update = { webView ->
                webView.showPageBackground(type)
                if (html != loadedHtml) {
                    diagram?.save = null
                    scriptDialogs.limit.onPageLoaded()
                    webView.loadVendoredHtml(html, assetBase)
                    loadedHtml = html
                }
            },
            onRelease = { webView ->
                removeArtifactDownloads(webView.configuration.userContentController)
                removeDiagramDrawn(webView.configuration.userContentController)
            },
        )
    }
}

internal fun WKWebView.showPageBackground(type: String) {
    val white = ArtifactWebContent.bringsOwnLook(type)
    setOpaque(white)
    backgroundColor = if (white) UIColor.whiteColor else UIColor.clearColor
}

@Composable
actual fun rememberShareArtifact(): (Artifact) -> Unit {
    val shareFile = rememberShareFile()
    return remember(shareFile) {
        { artifact ->
            val file = artifactFileName(artifact)
            shareFile(artifact.content.encodeToByteArray(), file, artifactFileMime(file))
        }
    }
}

// iOS has no API to place a home-screen launcher icon, so the affordance is unavailable.
@Composable
actual fun rememberAddArtifactToHomeScreen(): ((artifact: Artifact, label: String, emoji: String?) -> Unit)? = null
