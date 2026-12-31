package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import com.garfiec.librechat.core.ui.media.rememberSaveFile
import com.garfiec.librechat.feature.chat.components.LocalFileNotice
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.file_download_failed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal class ArtifactDownload(val name: String, val mime: String?, val bytes: ByteArray)

/**
 * Saves the files an artifact page hands over through [ARTIFACT_DOWNLOAD_SCRIPT], where the user picks.
 *
 * SECURITY: the page is untrusted and can call the bridge itself, so every rule is checked here: one
 * file per tap the platform saw ([onTap]), a `data:` address only, the size, and a name with no path.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class ArtifactDownloads(
    private val scope: CoroutineScope,
    private val save: (ArtifactDownload) -> Unit,
    private val onFailed: suspend (name: String) -> Unit,
    private val diagram: DiagramExport = DiagramExport(),
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    /** Until when the last tap lets the page hand over a file. */
    private val unusedTap = AtomicReference<TimeMark?>(null)

    /** Ends the wait for a diagram that never comes. */
    private var waiting: Job? = null

    /** The user activated something in the page. Never called for a click the page made up. */
    fun onTap() = allow(TAP_LASTS)

    /** The user asked for the page's diagram as a file, which a large one takes a while to draw. */
    fun onDiagramAsked() {
        allow(DRAWING_LASTS)
        diagram.isSaving = true
        waiting?.cancel()
        waiting = scope.launch {
            delay(DRAWING_LASTS)
            diagram.isSaving = false
        }
    }

    /** A tap in the page while it draws the diagram must not shorten the time it has for that. */
    private fun allow(lasts: Duration) {
        do {
            val held = unusedTap.load()
            if (held != null && -held.elapsedNow() > lasts) return
        } while (!unusedTap.compareAndSet(held, timeSource.markNow() + lasts))
    }

    /**
     * Callable from any thread. A file with no tap behind it is dropped, and one too big is let go
     * of, before anything waits for the main thread: a page can call this in a loop.
     */
    fun onDownload(name: String, address: String) {
        val tap = unusedTap.exchange(null) ?: return
        val kept = address.takeIf { !tap.hasPassedNow() && fitsArtifactDownload(it) }.orEmpty()
        scope.launch {
            waiting?.cancel()
            diagram.isSaving = false
            val download = withContext(Dispatchers.Default) { readArtifactDownload(name, kept) }
            if (download != null) save(download) else onFailed(artifactDownloadName(name, mime = null))
        }
    }

    private companion object {
        /** As long as a tap lets a page act in Chromium. */
        val TAP_LASTS = 5.seconds
        val DRAWING_LASTS = 60.seconds
    }
}

/**
 * The [ArtifactDownloads] of the screen that hosts the viewer, for the reason `LocalArtifactFileActions`
 * is: the save picker's result can land after the viewer closed or the Activity was recreated.
 */
internal val LocalArtifactDownloads = staticCompositionLocalOf<ArtifactDownloads> {
    error("LocalArtifactDownloads not provided")
}

/** Goes where it stays composed while the viewer comes and goes. */
@Composable
internal fun ProvideArtifactDownloads(content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val save by rememberUpdatedState(rememberSaveFile())
    val notice by rememberUpdatedState(LocalFileNotice.current)
    val diagram = remember { DiagramExport() }
    val downloads = remember(scope) {
        ArtifactDownloads(
            scope = scope,
            save = { save(it.bytes, it.name, it.mime) },
            onFailed = { notice(getString(Res.string.file_download_failed, it)) },
            diagram = diagram,
        )
    }
    CompositionLocalProvider(LocalArtifactDownloads provides downloads, LocalDiagramExport provides diagram, content = content)
}

/** Whether [address] is short enough to hold [maxBytes] at most, before any of it is decoded. */
internal fun fitsArtifactDownload(address: String, maxBytes: Int = MAX_ARTIFACT_DOWNLOAD_BYTES): Boolean {
    val header = address.take(MAX_DATA_HEADER_CHARS).substringBefore(',')
    return address.length <= maxDataAddressChars(header.isBase64(), maxBytes)
}

/** The file a `data:` [address] holds, or null for any other address and one over [maxBytes]. */
internal fun readArtifactDownload(
    name: String,
    address: String,
    maxBytes: Int = MAX_ARTIFACT_DOWNLOAD_BYTES,
): ArtifactDownload? {
    if (!address.startsWith("data:", ignoreCase = true) || !fitsArtifactDownload(address, maxBytes)) return null
    val comma = address.indexOf(',')
    if (comma !in 0..<MAX_DATA_HEADER_CHARS) return null
    val header = address.substring("data:".length, comma)
    val start = comma + 1
    val end = address.indexOf('#', start).takeIf { it >= 0 } ?: address.length
    val bytes = if (header.isBase64()) {
        runCatching {
            if (address.indexOf('%', start) in start..<end) {
                percentDecode(address, start, end, maxBytes = end - start)?.let { LENIENT_BASE64.decode(it) }
            } else {
                LENIENT_BASE64.decode(address, start, end)
            }
        }.getOrNull()
    } else {
        percentDecode(address, start, end, maxBytes)
    }
    if (bytes == null || bytes.size > maxBytes) return null
    val mime = header.substringBefore(';').trim().lowercase().takeIf { MIME.matches(it) }
    return ArtifactDownload(artifactDownloadName(name, mime), mime, bytes)
}

private fun String.isBase64(): Boolean = trimEnd().endsWith(";base64", ignoreCase = true)

/**
 * [name] as one plain file name: no folders, no hidden file, nothing that reorders how it reads. One
 * without an extension gets [mime]'s.
 */
internal fun artifactDownloadName(name: String, mime: String?): String {
    val clean = name.map { if (it in FORBIDDEN_IN_NAME || it.isISOControl() || it in REORDERS_TEXT) '_' else it }
        .joinToString("")
        .trim()
        .trimStart('.')
        .trimEnd('.', ' ')
        .ifEmpty { "download" }
    val extension = if ('.' in clean) {
        clean.substringAfterLast('.').takeIf { it.length <= MAX_EXTENSION_CHARS }?.let { ".$it" }.orEmpty()
    } else {
        extensionFor(mime)
    }
    return clean.removeSuffix(extension).take(MAX_NAME_CHARS - extension.length) + extension
}

private fun extensionFor(mime: String?): String {
    val subtype = mime?.substringAfter('/')?.substringBefore('+') ?: return ""
    return when {
        subtype == "plain" -> ".txt"
        subtype.all { it.isLetterOrDigit() } -> ".$subtype"
        else -> ""
    }
}

/**
 * The bytes of [text]'s range, sized before anything is allocated; null when they are over [maxBytes]
 * or a character isn't ASCII, which no link's address has. A `%` that doesn't start a `%XX` stays as
 * it is, as in a browser.
 */
private fun percentDecode(text: String, start: Int, end: Int, maxBytes: Int): ByteArray? {
    fun escaped(at: Int) = text[at] == '%' && at + 2 < end && text[at + 1].isHexDigit() && text[at + 2].isHexDigit()

    var size = 0
    var at = start
    while (at < end) {
        if (text[at].code > MAX_ASCII) return null
        at += if (escaped(at)) 3 else 1
        size++
    }
    if (size > maxBytes) return null
    at = start
    return ByteArray(size) {
        if (escaped(at)) {
            (text[at + 1].digitToInt(16) * 16 + text[at + 2].digitToInt(16)).toByte().also { at += 3 }
        } else {
            text[at++].code.toByte()
        }
    }
}

private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

private const val MAX_ASCII = 0x7F
private const val MAX_NAME_CHARS = 120
private const val MAX_EXTENSION_CHARS = 10
private const val FORBIDDEN_IN_NAME = "/\\:*?\"<>|"
private val REORDERS_TEXT = setOf('‎', '‏') + ('‪'..'‮') + ('⁦'..'⁩')
private val MIME = Regex("[a-z0-9.+-]+/[a-z0-9.+-]+")
private val LENIENT_BASE64 = Base64.Mime.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
