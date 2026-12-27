package com.garfiec.librechat.core.common.identity

/** A link to a page of LibreChat's web client that is addressed by one id. */
internal data class WebIdLink(
    /** The deployment the link lives on, subpath included. */
    val serverUrl: String,
    val id: String,
    /** Without the `?`; empty when there is none. */
    val query: String,
)

/**
 * [url] as `<server><segment><id>`, or null when it is anything else: not http(s), no host, a path
 * that doesn't end in one id after [segment] (a trailing slash aside), or more text than the link.
 */
internal fun parseWebIdLink(url: String, segment: String): WebIdLink? {
    val trimmed = url.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    val schemeSep = trimmed.indexOf("://")
    if (schemeSep <= 0) return null
    val scheme = trimmed.substring(0, schemeSep).lowercase()
    if (scheme != "http" && scheme != "https") return null
    val whole = trimmed.substring(schemeSep + SCHEME_SEPARATOR_LENGTH).substringBefore('#')
    val rest = whole.substringBefore('?')
    val pathStart = rest.indexOf('/')
    if (pathStart <= 0) return null
    val authority = rest.substring(0, pathStart)
    val path = rest.substring(pathStart).removeSuffix("/")
    val marker = path.lastIndexOf(segment)
    if (marker < 0) return null
    val id = path.substring(marker + segment.length)
    if (id.isEmpty() || !id.all(::isIdChar)) return null
    val serverUrl = trimmed.substring(0, schemeSep + SCHEME_SEPARATOR_LENGTH) + authority + path.substring(0, marker)
    return WebIdLink(serverUrl = serverUrl, id = id, query = whole.substringAfter('?', ""))
}

internal fun normalizedOrNull(serverUrl: String): String? =
    runCatching { normalizeServerUrl(serverUrl) }.getOrNull()

// Ids are nanoid/uuid strings. Anything else (a `%`, a `.`) is not a link LibreChat made.
private fun isIdChar(c: Char): Boolean =
    c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_'

private const val SCHEME_SEPARATOR_LENGTH = 3
