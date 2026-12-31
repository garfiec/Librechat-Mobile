package com.garfiec.librechat.feature.chat.components.artifact

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.net.http.SslError
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.data.repository.ArtifactShortcutRepository
import com.garfiec.librechat.core.data.repository.WebStores
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.feature.chat.components.web.rememberWebAssetBaseUrl
import com.garfiec.librechat.feature.chat.components.web.skipDrawWhenClippedOut
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.artifact_preview_failed
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Android preview surface — a `WebView` hosting the artifact's rendered HTML.
 * The shell, header, selector, and code body are shared in the common
 * `ArtifactViewer`.
 */
@Composable
actual fun ArtifactPreviewSurface(
    artifact: Artifact,
    content: String,
    isDarkTheme: Boolean,
    modifier: Modifier,
    allowedLibraries: Set<String>,
) {
    val origin = rememberInChatOrigin(artifact) ?: return
    key(origin) {
        ArtifactWebPage(
            origin = origin,
            content = content,
            type = artifact.type,
            isDarkTheme = isDarkTheme,
            allowedLibraries = allowedLibraries,
            backThroughHistory = false,
            modifier = modifier,
        )
    }
}

/**
 * The preview `WebView`, at [origin] (see [ArtifactSite]). With [backThroughHistory], Back steps through
 * the page's own history (`pushState`, hash links) before it reaches the screen: only where the page is
 * the whole screen.
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
internal fun ArtifactWebPage(
    origin: String?,
    content: String,
    type: String,
    isDarkTheme: Boolean,
    allowedLibraries: Set<String>,
    backThroughHistory: Boolean,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (ArtifactWebContent.bringsOwnLook(type)) Color.WHITE else MaterialTheme.colorScheme.surface.toArgb()
    val errorTitle = stringResource(Res.string.artifact_preview_failed)
    val errorColors = ErrorPageColors(
        background = MaterialTheme.colorScheme.surface.toArgb(),
        text = MaterialTheme.colorScheme.onSurface.toArgb(),
        secondaryText = MaterialTheme.colorScheme.onSurfaceVariant.toArgb(),
        error = MaterialTheme.colorScheme.error.toArgb(),
    )
    var isLoading by remember { mutableStateOf(true) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    BackHandler(enabled = backThroughHistory && canGoBack) { webView?.goBack() }
    val downloads = LocalArtifactDownloads.current
    val diagram = LocalDiagramExport.current
    DisposableEffect(diagram) { onDispose { diagram?.save = null } }
    val assetBase = rememberWebAssetBaseUrl() ?: return
    val assets = LocalContext.current.assets
    val site = remember(origin, assetBase) { ArtifactSite(origin, assetBase, assets) }

    val html = remember(content, type, isDarkTheme, allowedLibraries) {
        ArtifactWebContent.buildHtml(content, type, isDarkTheme, inline = false, allowedLibraries = allowedLibraries)
    }

    // Track what HTML is currently loaded to avoid reloading on every recomposition.
    // Without this, the isLoading state changes from WebView callbacks trigger
    // recompositions that call update, which reloads the page, creating an infinite loop
    // that prevents external scripts (like mermaid.js) from ever finishing.
    var loadedHtml by remember { mutableStateOf("") }

    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                ActivationReportingWebView(context, downloads::onTap).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    addJavascriptInterface(ArtifactDownloadJsBridge(downloads), ARTIFACT_DOWNLOAD_ANDROID_BRIDGE)
                    val onDrawn = MermaidJsBridge {
                        post {
                            diagram?.save = { format, title ->
                                downloads.onDiagramAsked()
                                evaluateJavascript(MermaidWebContent.saveCall(format, title), null)
                            }
                        }
                    }
                    addJavascriptInterface(onDrawn, "MermaidBridge")
                    // Prevent touch events from propagating to the bottom sheet
                    setOnTouchListener { v, event ->
                        when (event.action) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                                v.parent?.requestDisallowInterceptTouchEvent(false)
                        }
                        false // let the WebView handle the event normally
                    }
                    skipDrawWhenClippedOut()
                    setBackgroundColor(bgColor)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webChromeClient = object : ArtifactScriptDialogs() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            if (newProgress >= 80) isLoading = false
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            isLoading = true
                        }

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            site.refuses(request)

                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest,
                        ): WebResourceResponse? = site.answer(request)

                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                            canGoBack = view.canGoBack()
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            if (request?.isForMainFrame == true) {
                                view?.loadDataWithBaseURL(
                                    null,
                                    buildErrorHtml(errorTitle, error?.description?.toString(), errorColors),
                                    "text/html",
                                    "UTF-8",
                                    null,
                                )
                            }
                        }

                        override fun onReceivedSslError(
                            view: WebView?,
                            handler: SslErrorHandler?,
                            error: SslError?,
                        ) {
                            handler?.cancel()
                            Logger.w { "SSL error in artifact WebView: ${error?.primaryError}" }
                        }
                    }
                    site.show(this, html)
                    loadedHtml = html
                    webView = this
                }
            },
            update = { webView ->
                webView.setBackgroundColor(bgColor)
                if (html != loadedHtml) {
                    diagram?.save = null
                    site.show(webView, html)
                    loadedHtml = html
                }
            },
        )

        if (isLoading) {
            AdaptiveCircularProgressIndicator(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(32.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
            )
        }
    }
}

@Composable
actual fun rememberShareArtifact(): (Artifact) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context) {
        { artifact ->
            scope.launch { ArtifactDownloadHelper.share(context = context, artifact = artifact) }
        }
    }
}

@OptIn(ExperimentalUuidApi::class)
@Composable
actual fun rememberAddArtifactToHomeScreen(): ((artifact: Artifact, label: String, emoji: String?) -> Unit)? {
    val context = LocalContext.current
    val repository = koinInject<ArtifactShortcutRepository>()
    val webStores = koinInject<WebStores>()
    val accounts = koinInject<ActiveAccountProvider>()
    val home = LocalArtifactHome.current
    val scope = rememberCoroutineScope()
    return remember(context, repository, webStores, accounts, home) {
        { artifact, label, emoji ->
            // The chat's own, so the pin carries on with what the artifact saved there.
            val storageOrigin = artifactOrigin(artifactStoreKey(accounts.currentAccountId(), home, artifact))
            webStores.pinRequested(storageOrigin)
            val shortcut = buildArtifactShortcut(
                id = Uuid.random().toString(),
                label = label,
                emoji = emoji,
                artifact = artifact,
                storageOrigin = storageOrigin,
            )
            // The snapshot is persisted from the launcher's pin-confirmation callback (see
            // requestPinArtifactShortcut), so declining the system prompt leaves no orphan row.
            scope.launch {
                requestPinArtifactShortcut(context, shortcut) { repository.save(it) }
            }
        }
    }
}

/** The app theme's colours as ARGB, so the error page matches light and dark mode. */
private class ErrorPageColors(val background: Int, val text: Int, val secondaryText: Int, val error: Int)

private fun cssColor(argb: Int, alphaHex: String = ""): String = "#%06X".format(argb and 0xFFFFFF) + alphaHex

/** [errorMessage] is WebView's own description, shown under the title when there is one. */
private fun buildErrorHtml(title: String, errorMessage: String?, colors: ErrorPageColors): String {
    val safeTitle = ArtifactWebContent.escapeHtml(title)
    val detail = errorMessage?.let {
        """<br><span style="font-size:13px;color:${cssColor(colors.secondaryText)};">${ArtifactWebContent.escapeHtml(it)}</span>"""
    }.orEmpty()
    return """
        <!DOCTYPE html>
        <html>
        <head><meta name="viewport" content="width=device-width, initial-scale=1.0"></head>
        <body style="margin:0;padding:16px;font-family:sans-serif;background:${cssColor(colors.background)};color:${cssColor(colors.text)};">
            <div style="padding:16px;background:${cssColor(colors.error, "22")};border:1px solid ${cssColor(colors.error)};border-radius:8px;">
                <strong>$safeTitle</strong>$detail
            </div>
        </body>
        </html>
    """.trimIndent()
}
