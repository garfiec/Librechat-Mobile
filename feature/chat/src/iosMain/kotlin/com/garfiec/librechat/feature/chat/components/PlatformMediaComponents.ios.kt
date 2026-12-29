package com.garfiec.librechat.feature.chat.components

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitView
import androidx.compose.ui.window.DialogProperties
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.network.client.accepts
import com.garfiec.librechat.core.network.client.credentialFor
import com.garfiec.librechat.core.ui.components.AdaptiveDialog
import com.garfiec.librechat.core.ui.theme.chatColors
import com.garfiec.librechat.core.ui.theme.themeShapes
import com.garfiec.librechat.feature.chat.components.web.loadVendoredHtml
import com.garfiec.librechat.feature.chat.components.web.rememberWebAssetBaseUrl
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import platform.AVFAudio.AVAudioPlayer
import platform.AVFoundation.AVAssetResourceLoader
import platform.AVFoundation.AVAssetResourceLoaderDelegateProtocol
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerLayer
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.resourceLoader
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.NSURLAuthenticationChallenge
import platform.Foundation.NSURLAuthenticationMethodClientCertificate
import platform.Foundation.NSURLAuthenticationMethodServerTrust
import platform.Foundation.NSURLCredential
import platform.Foundation.create
import platform.Foundation.credentialForTrust
import platform.Foundation.serverTrust
import platform.Security.SecTrustEvaluateWithError
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.darwin.NSObject
import platform.darwin.dispatch_queue_create

// MultipleEmitters: early returns, so exactly one branch emits
// TooGenericExceptionCaught: a player that fails to initialise degrades to no playback
@Suppress("MultipleEmitters", "TooGenericExceptionCaught")
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
@Composable
actual fun AudioContent(
    data: String?,
    format: String?,
    modifier: Modifier,
) {
    if (data == null) {
        Text(stringResource(Res.string.audio_no_data), modifier = modifier)
        return
    }
    // Decode base64 audio data off the composition thread, then play via AVAudioPlayer.
    // `decodeState`: null = still decoding, Result wraps the decoded NSData (or null on failure).
    val decodeState by produceState<Result<NSData?>?>(initialValue = null, data) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                NSData.create(base64EncodedString = data, options = 0u)
            }.onFailure { Logger.e(it) { "Failed to decode audio data" } }
        }
    }

    // While decoding, render nothing to avoid flashing a failure message.
    val decodeResult = decodeState ?: return
    val audioData = decodeResult.getOrNull()
    if (audioData == null) {
        Text(stringResource(Res.string.audio_decode_failed), modifier = modifier)
        return
    }

    val player = remember(audioData) {
        try {
            AVAudioPlayer(data = audioData, error = null)?.apply {
                prepareToPlay()
            }
        } catch (e: Exception) {
            Logger.e(e) { "Failed to create AVAudioPlayer" }
            null
        }
    }

    var isPlaying by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }

    DisposableEffect(player) {
        onDispose {
            player?.stop()
        }
    }

    LaunchedEffect(isPlaying) {
        while (isPlaying && player != null) {
            val duration = player.duration
            if (duration > 0.0) {
                progress = (player.currentTime / duration).toFloat()
            }
            delay(250L)
            if (!player.isPlaying()) {
                isPlaying = false
                progress = 0f
            }
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(
                onClick = {
                    if (player == null) return@IconButton
                    if (isPlaying) {
                        player.pause()
                        isPlaying = false
                    } else {
                        player.play()
                        isPlaying = true
                    }
                },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = stringResource(if (isPlaying) Res.string.cd_pause else Res.string.cd_play),
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
                val durationSec = player?.duration?.toInt() ?: 0
                val currentSec = (progress * durationSec).toInt()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    Text(
                        text = formatDurationIos(currentSec),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = formatDurationIos(durationSec),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun VideoContent(
    url: String,
    modifier: Modifier,
) {
    val nsUrl = remember(url) { NSURL.URLWithString(url) }
    val trustStore = koinInject<ServerTrustStore>()
    val clientCertStore = koinInject<ClientCertificateStore>()
    // The resource loader's delegate is weak: the remembered one keeps it alive with the player.
    val trustDelegate =
        remember(trustStore, clientCertStore) { AppTrustResourceLoaderDelegate(trustStore, clientCertStore) }
    val player = remember(url) {
        nsUrl?.let { address ->
            val asset = AVURLAsset(uRL = address, options = null)
            asset.resourceLoader.setDelegate(trustDelegate, queue = dispatch_queue_create("com.garfiec.librechat.video.trust", null))
            AVPlayer(playerItem = AVPlayerItem(asset = asset))
        }
    }
    var isPlaying by remember { mutableStateOf(false) }

    DisposableEffect(player) {
        onDispose {
            player?.pause()
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (player != null) {
            UIKitView(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
                factory = {
                    val view = UIView()
                    val playerLayer = AVPlayerLayer.playerLayerWithPlayer(player)
                    playerLayer.videoGravity = AVLayerVideoGravityResizeAspect
                    view.layer.addSublayer(playerLayer)
                    view
                },
                update = { view ->
                    val layer = view.layer.sublayers?.firstOrNull() as? AVPlayerLayer
                    layer?.setFrame(view.bounds)
                },
            )
        }

        if (!isPlaying) {
            IconButton(
                onClick = {
                    player?.play()
                    isPlaying = true
                },
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = stringResource(Res.string.cd_play_video),
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
actual fun LatexBlock(
    latex: String,
    modifier: Modifier,
    useKatex: Boolean,
) {
    KatexWebView(
        latex = latex,
        displayMode = true,
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        initialHeight = 80.dp,
    )
}

@Composable
actual fun LatexInline(
    latex: String,
    modifier: Modifier,
    useKatex: Boolean,
) {
    KatexWebView(
        latex = latex,
        displayMode = false,
        modifier = modifier,
        initialHeight = 24.dp,
    )
}

@OptIn(ExperimentalForeignApi::class)
@Composable
private fun KatexWebView(
    latex: String,
    displayMode: Boolean,
    initialHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val chat = chatColors()
    val bgComposeColor = chat.canvas
    val textColor = remember(chat.messageText) { colorToCssHex(chat.messageText) }
    val bgColor = remember(bgComposeColor) { colorToCssHex(bgComposeColor) }
    // Dynamic Type: the page's font is in CSS px, which the system text size doesn't reach.
    val fontScale = LocalDensity.current.fontScale
    val html = remember(latex, textColor, bgColor, fontScale) {
        buildKatexHtml(latex, displayMode = displayMode, textColor = textColor, bgColor = bgColor, fontScale = fontScale)
    }

    var contentHeight by remember(fontScale) { mutableStateOf(initialHeight * fontScale) }

    val assetBase = rememberWebAssetBaseUrl() ?: return

    // The height measurement below recomposes this view, so an unguarded `update` would
    // reload on a recomposition its own navigation triggered.
    var loadedHtml by remember { mutableStateOf("") }

    UIKitView(
        modifier = modifier
            .height(contentHeight),
        factory = {
            val config = WKWebViewConfiguration()
            val webView = WKWebView(frame = cValue { }, configuration = config)
            val nativeBg = UIColor(
                red = bgComposeColor.red.toDouble(),
                green = bgComposeColor.green.toDouble(),
                blue = bgComposeColor.blue.toDouble(),
                alpha = 1.0,
            )
            webView.setBackgroundColor(nativeBg)
            webView.scrollView.setBackgroundColor(nativeBg)
            // A display equation wider than the bubble scrolls sideways (see buildKatexHtml). The page
            // is exactly as tall as the view, so there is nothing to scroll vertically.
            webView.scrollView.setScrollEnabled(displayMode)
            webView.scrollView.setBounces(false)
            webView.scrollView.setShowsVerticalScrollIndicator(false)
            webView.navigationDelegate = object : NSObject(), WKNavigationDelegateProtocol {
                override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
                    webView.evaluateJavaScript("document.body.scrollHeight") { result, _ ->
                        val height = (result as? Number)?.toDouble()
                        if (height != null && height > 0) {
                            contentHeight = height.dp
                        }
                    }
                }
            }
            webView.loadVendoredHtml(html, assetBase)
            loadedHtml = html
            webView
        },
        update = { webView ->
            if (html != loadedHtml) {
                webView.loadVendoredHtml(html, assetBase)
                loadedHtml = html
            }
        },
    )
}

private const val KATEX_FONT_PX = 16

private fun colorToCssHex(color: Color): String {
    val r = (color.red * 255).toInt()
    val g = (color.green * 255).toInt()
    val b = (color.blue * 255).toInt()
    return "#${r.toString(16).padStart(2, '0')}${g.toString(16).padStart(2, '0')}${b.toString(16).padStart(2, '0')}"
}

private fun buildKatexHtml(
    latex: String,
    displayMode: Boolean,
    textColor: String,
    bgColor: String,
    fontScale: Float,
): String {
    val escapedLatex = latex
        .replace("\\", "\\\\")
        .replace("`", "\\`")
        .replace("\"", "\\\"")
        .replace("<", "\\u003c")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
    val displayModeJs = if (displayMode) "true" else "false"
    return """
        <!DOCTYPE html>
        <html>
        <head>
            <meta name="viewport" content="width=device-width, initial-scale=1.0">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-inline' file:; style-src 'self' 'unsafe-inline' file:; font-src 'self' file: data:; img-src data:; form-action 'none';">
            <link rel="stylesheet" href="katex/katex.min.css">
            <style>
                body {
                    margin: 0; padding: 0;
                    display: flex;
                    justify-content: flex-start;
                    align-items: center;
                    background: $bgColor;
                    color: $textColor;
                    overflow-x: ${if (displayMode) "auto" else "hidden"};
                    overflow-y: hidden;
                    min-height: 100%;
                }
                #output { font-size: ${KATEX_FONT_PX * fontScale}px;${if (displayMode) " margin: 0 auto;" else ""} }
                .katex { color: $textColor; }
                .error { color: #f44336; font-family: monospace; font-size: 12px; padding: 4px; }
            </style>
        </head>
        <body>
            <div id="output"></div>
            <script src="katex/katex.min.js"></script>
            <script>
                try {
                    katex.render("$escapedLatex", document.getElementById('output'), {
                        displayMode: $displayModeJs,
                        throwOnError: false,
                        trust: false,
                        strict: false
                    });
                } catch(e) {
                    var out = document.getElementById('output');
                    out.textContent = '';
                    var errEl = document.createElement('div');
                    errEl.className = 'error';
                    errEl.textContent = e.message;
                    out.appendChild(errEl);
                }
            </script>
        </body>
        </html>
    """.trimIndent()
}

@OptIn(ExperimentalForeignApi::class)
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
                TextButton(onClick = { showCode = !showCode }) {
                    Icon(
                        imageVector = if (showCode) Icons.Default.Image else Icons.Default.Code,
                        contentDescription = stringResource(if (showCode) Res.string.cd_show_diagram else Res.string.cd_view_code),
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(if (showCode) Res.string.label_diagram else Res.string.label_code),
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

        // As tall as the rendered diagram, up to [MERMAID_MAX_INLINE_HEIGHT]. Kept outside the content and
        // saved, so a row rebuilt by scrolling back or by the Code toggle keeps its measured height.
        var diagramHeight by rememberSaveable(code) { mutableFloatStateOf(MERMAID_MAX_INLINE_HEIGHT.value) }

        // Content
        AnimatedContent(
            targetState = showCode,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "mermaid_content",
        ) { isCode ->
            if (isCode) {
                CodeBlock(code = code, language = "mermaid")
            } else {
                MermaidWKWebView(
                    code = code,
                    theme = diagram.mermaidTheme,
                    onContentHeight = {
                        diagramHeight = it.toFloat()
                            .coerceIn(MERMAID_MIN_INLINE_HEIGHT.value, MERMAID_MAX_INLINE_HEIGHT.value)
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
                MermaidWKWebView(
                    code = code,
                    theme = diagram.mermaidTheme,
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                )
                IconButton(
                    onClick = { showFullscreen = false },
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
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

@OptIn(ExperimentalForeignApi::class)
@Composable
private fun MermaidWKWebView(
    code: String,
    theme: String,
    modifier: Modifier = Modifier,
    onContentHeight: ((Int) -> Unit)? = null,
) {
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
    val errorPrefix = stringResource(Res.string.diagram_error_prefix)
    val html = remember(escapedCode, theme, errorPrefix) { buildMermaidHtml(escapedCode, theme, errorPrefix) }

    val assetBase = rememberWebAssetBaseUrl() ?: return

    var loadedHtml by remember { mutableStateOf("") }

    UIKitView(
        modifier = modifier,
        factory = {
            val config = WKWebViewConfiguration()
            // The page posts its rendered height once Mermaid's async render settles, and again on
            // resize (see buildMermaidHtml); didFinishNavigation fires before the diagram exists.
            config.userContentController.addScriptMessageHandler(
                object : NSObject(), WKScriptMessageHandlerProtocol {
                    override fun userContentController(
                        userContentController: WKUserContentController,
                        didReceiveScriptMessage: WKScriptMessage,
                    ) {
                        val height = (didReceiveScriptMessage.body as? Number)?.toInt()
                        if (height != null && height > 0) reportHeight?.invoke(height)
                    }
                },
                name = MERMAID_HEIGHT_HANDLER,
            )
            val webView = WKWebView(frame = cValue { }, configuration = config)
            webView.setOpaque(false)
            webView.loadVendoredHtml(html, assetBase)
            loadedHtml = html
            webView
        },
        update = { webView ->
            if (html != loadedHtml) {
                webView.loadVendoredHtml(html, assetBase)
                loadedHtml = html
            }
        },
        // Unregistered on release so the handler, and the state it captured, go with the view.
        onRelease = { webView ->
            webView.configuration.userContentController.removeScriptMessageHandlerForName(MERMAID_HEIGHT_HANDLER)
        },
    )
}

private const val MERMAID_HEIGHT_HANDLER = "mermaidHeight"

private fun buildMermaidHtml(escapedCode: String, theme: String, errorPrefix: String): String {
    val prefix = jsStringBody(errorPrefix)
    return """
        <!DOCTYPE html>
        <html>
        <head>
            <meta name="viewport" content="width=device-width, initial-scale=1.0">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-inline' file:; style-src 'unsafe-inline'; img-src data:; form-action 'none';">
            <style>
                body {
                    margin: 0; padding: 8px;
                    display: flex; justify-content: center; align-items: center;
                    background: transparent; overflow: hidden;
                }
                .mermaid { width: 100%; }
                .mermaid svg { max-width: 100%; height: auto; }
                .error { color: #f44336; font-family: monospace; font-size: 12px; padding: 8px; }
            </style>
        </head>
        <body>
            <div class="mermaid" id="diagram"></div>
            <script src="mermaid/mermaid.min.js"></script>
            <script>
                mermaid.initialize({ startOnLoad: false, theme: '$theme', securityLevel: 'strict', flowchart: { useMaxWidth: true } });
                // Re-reported on resize: a fold or rotation rescales the diagram to the new width.
                function reportHeight() {
                    window.webkit.messageHandlers.$MERMAID_HEIGHT_HANDLER.postMessage(Math.ceil(document.body.scrollHeight));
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

private fun formatDurationIos(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return "$m:${s.toString().padStart(2, '0')}"
}

/** [prefix] as the body of a single-quoted JavaScript string inside an inline script. */
private fun jsStringBody(prefix: String): String =
    prefix.replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("<", "\\u003c")
        .replace("\n", "\\n")
        .replace("\r", "\\r")

/**
 * Lets a video from a server the user trusted a certificate for, or configured a client
 * certificate for, play like the rest of its content. Every other challenge gets default handling.
 */
@OptIn(ExperimentalForeignApi::class)
private class AppTrustResourceLoaderDelegate(
    private val trustStore: ServerTrustStore,
    private val clientCertStore: ClientCertificateStore,
) : NSObject(), AVAssetResourceLoaderDelegateProtocol {
    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        shouldWaitForResponseToAuthenticationChallenge: NSURLAuthenticationChallenge,
    ): Boolean {
        val challenge = shouldWaitForResponseToAuthenticationChallenge
        val space = challenge.protectionSpace
        if (space.authenticationMethod == NSURLAuthenticationMethodClientCertificate) {
            val credential = clientCertStore.credentialFor(space.host, space.port.toInt()) ?: return false
            challenge.sender?.useCredential(credential, forAuthenticationChallenge = challenge)
            return true
        }
        val trust = space.serverTrust ?: return false
        if (space.authenticationMethod != NSURLAuthenticationMethodServerTrust) return false
        if (SecTrustEvaluateWithError(trust, null) || !trustStore.accepts(space.host, space.port.toInt(), trust)) return false
        challenge.sender?.useCredential(NSURLCredential.credentialForTrust(trust), forAuthenticationChallenge = challenge)
        return true
    }
}
