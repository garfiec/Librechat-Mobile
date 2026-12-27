package com.garfiec.librechat.feature.chat.components

import android.annotation.SuppressLint
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.ui.components.AdaptiveDialog
import com.garfiec.librechat.core.ui.theme.DiagramColors
import com.garfiec.librechat.core.ui.theme.chatColors
import com.garfiec.librechat.core.ui.theme.themeShapes
import com.garfiec.librechat.feature.chat.components.web.rememberWebAssetBaseUrl
import com.garfiec.librechat.feature.chat.components.web.safelyDestroyWebView
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import org.jetbrains.compose.resources.stringResource

@Composable
actual fun MermaidDiagram(
    code: String,
    modifier: Modifier,
) {
    var showCode by remember { mutableStateOf(false) }
    var showFullscreen by remember { mutableStateOf(false) }

    val diagram = chatColors().diagram
    val diagramShape = themeShapes().diagram

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(diagramShape)
            .background(diagram.canvas)
            .border(1.dp, diagram.border, diagramShape),
    ) {
        // Header
        DisableSelection {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(diagram.header)
                    .drawBehind {
                        val y = size.height - 1.dp.toPx() / 2
                        drawLine(diagram.border, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.label_mermaid),
                    style = MaterialTheme.typography.labelSmall,
                    color = diagram.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { showCode = !showCode },
                ) {
                    Icon(
                        imageVector = if (showCode) Icons.Default.Image else Icons.Default.Code,
                        contentDescription = stringResource(if (showCode) Res.string.cd_show_diagram else Res.string.cd_view_code),
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(if (showCode) Res.string.label_diagram else Res.string.code),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                IconButton(onClick = { showFullscreen = true }) {
                    Icon(
                        imageVector = Icons.Default.Fullscreen,
                        contentDescription = stringResource(Res.string.cd_fullscreen),
                        modifier = Modifier.size(18.dp),
                        tint = diagram.label,
                    )
                }
            }
        }

        // As tall as the rendered diagram, up to [MERMAID_MAX_INLINE_HEIGHT]: a wide chart scaled
        // to the bubble is short, and is read in fullscreen rather than by an empty box. Kept outside
        // the content and saved, so a row rebuilt by scrolling back or by the Code toggle keeps its
        // measured height instead of jumping through the default.
        var diagramHeight by rememberSaveable(code) { mutableFloatStateOf(MERMAID_MAX_INLINE_HEIGHT.value) }

        // Content
        AnimatedContent(
            targetState = showCode,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "mermaid_content",
        ) { isCode ->
            if (isCode) {
                CodeBlock(
                    code = code,
                    language = "mermaid",
                )
            } else {
                MermaidWebView(
                    code = code,
                    diagram = diagram,
                    onContentHeight = {
                        diagramHeight = it.toFloat().coerceIn(MERMAID_MIN_INLINE_HEIGHT.value, MERMAID_MAX_INLINE_HEIGHT.value)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp)
                        .height(diagramHeight.dp),
                )
            }
        }
    }

    if (showFullscreen) {
        AdaptiveDialog(
            onDismissRequest = { showFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface),
            ) {
                MermaidWebView(
                    code = code,
                    diagram = diagram,
                    zoomable = true,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                )
                IconButton(
                    onClick = { showFullscreen = false },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(Res.string.cd_close_fullscreen),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MermaidWebView(
    code: String,
    diagram: DiagramColors,
    modifier: Modifier = Modifier,
    onContentHeight: ((Int) -> Unit)? = null,
    // Fullscreen only: zoomed inside the thread, a vertical swipe on the diagram pans it instead of
    // scrolling the list.
    zoomable: Boolean = false,
) {
    val bgColor = diagram.canvas.toArgb()
    val reportHeight by rememberUpdatedState(onContentHeight)
    val escapedCode = remember(code) {
        code.replace("\\", "\\\\")
            .replace("`", "\\`")
            .replace("$", "\\$")
            .replace("\"", "\\\"")
            .replace("<", "\\u003c")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
    }
    val theme = diagram.mermaidTheme

    val errorPrefix = stringResource(Res.string.diagram_error_prefix)
    val html = remember(escapedCode, theme, errorPrefix) {
        buildMermaidHtml(escapedCode, theme, errorPrefix)
    }
    val assetBase = rememberWebAssetBaseUrl() ?: return

    var loadedHtml by remember { mutableStateOf("") }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(bgColor)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.setSupportZoom(zoomable)
                settings.builtInZoomControls = zoomable
                settings.displayZoomControls = false
                // The page reports its rendered height through the title (see buildMermaidHtml).
                webChromeClient = object : WebChromeClient() {
                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        title?.removePrefix(HEIGHT_TITLE_PREFIX)?.takeIf { it != title }?.toIntOrNull()
                            ?.let { reportHeight?.invoke(it) }
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun onReceivedSslError(
                        view: WebView?,
                        handler: SslErrorHandler?,
                        error: SslError?,
                    ) {
                        handler?.cancel()
                        Logger.w { "SSL error in Mermaid WebView: ${error?.primaryError}" }
                    }
                }
                loadDataWithBaseURL(
                    assetBase,
                    html,
                    "text/html",
                    "UTF-8",
                    null,
                )
                loadedHtml = html
            }
        },
        update = { webView ->
            webView.setBackgroundColor(bgColor)
            if (html != loadedHtml) {
                webView.loadDataWithBaseURL(
                    assetBase,
                    html,
                    "text/html",
                    "UTF-8",
                    null,
                )
                loadedHtml = html
            }
        },
        onRelease = ::safelyDestroyWebView,
    )
}

private const val HEIGHT_TITLE_PREFIX = "height:"

/**
 * `internal` rather than private so `VendoredAssetReferenceTest` can assert that every
 * referenced path is one the vendoring script actually ships — a wrong relative path here
 * renders a blank box with no error anywhere in Kotlin.
 */
internal fun buildMermaidHtml(escapedCode: String, theme: String, errorPrefix: String): String {
    val prefix = jsStringBody(errorPrefix)
    return """
        <!DOCTYPE html>
        <html>
        <head>
            <meta name="viewport" content="width=device-width, initial-scale=1.0">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-inline' file:; style-src 'unsafe-inline'; img-src data:; form-action 'none';">
            <style>
                html, body { max-width: 100%; }
                body {
                    margin: 0;
                    padding: 8px;
                    display: flex;
                    justify-content: center;
                    align-items: center;
                    background: transparent;
                    overflow: visible;
                }
                .mermaid { width: 100%; }
                .mermaid svg {
                    max-width: 100%;
                    height: auto;
                }
                .error {
                    color: #f44336;
                    font-family: monospace;
                    font-size: 12px;
                    padding: 8px;
                }
            </style>
        </head>
        <body>
            <div class="mermaid" id="diagram"></div>
            <script>
                if (typeof structuredClone === 'undefined') {
                    window.structuredClone = function(obj) {
                        return JSON.parse(JSON.stringify(obj));
                    };
                }
                if (!Object.hasOwn) {
                    Object.hasOwn = function(obj, prop) {
                        return Object.prototype.hasOwnProperty.call(obj, prop);
                    };
                }
                if (typeof Array.prototype.at === 'undefined') {
                    Array.prototype.at = function(n) {
                        n = Math.trunc(n) || 0;
                        if (n < 0) n += this.length;
                        return this[n];
                    };
                }
                if (typeof String.prototype.at === 'undefined') {
                    String.prototype.at = function(n) {
                        n = Math.trunc(n) || 0;
                        if (n < 0) n += this.length;
                        return this[n];
                    };
                }
                if (typeof String.prototype.replaceAll === 'undefined') {
                    String.prototype.replaceAll = function(search, replacement) {
                        return this.split(search).join(replacement);
                    };
                }
            </script>
            <script src="mermaid/mermaid.min.js"></script>
            <script>
                mermaid.initialize({
                    startOnLoad: false,
                    theme: '$theme',
                    securityLevel: 'strict',
                    flowchart: { useMaxWidth: true },
                });
                // Re-reported on resize: a fold or rotation rescales the diagram to the new width.
                function reportHeight() {
                    document.title = '$HEIGHT_TITLE_PREFIX' + Math.ceil(document.body.scrollHeight);
                }
                try {
                    var code = "$escapedCode";
                    mermaid.render('rendered', code).then(function(result) {
                        document.getElementById('diagram').innerHTML = result.svg;
                    }).catch(function(err) {
                        var container = document.getElementById('diagram');
                        container.textContent = '';
                        var errEl = document.createElement('div');
                        errEl.className = 'error';
                        errEl.textContent = '$prefix ' + err.message;
                        container.appendChild(errEl);
                    }).then(function() {
                        reportHeight();
                        window.addEventListener('resize', reportHeight);
                    });
                } catch(e) {
                    var container = document.getElementById('diagram');
                    container.textContent = '';
                    var errEl = document.createElement('div');
                    errEl.className = 'error';
                    errEl.textContent = '$prefix ' + e.message;
                    container.appendChild(errEl);
                }
            </script>
        </body>
        </html>
    """.trimIndent()
}

/** [prefix] as the body of a single-quoted JavaScript string inside an inline script. */
private fun jsStringBody(prefix: String): String =
    prefix.replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("<", "\\u003c")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
