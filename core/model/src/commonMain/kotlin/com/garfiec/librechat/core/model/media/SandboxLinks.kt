package com.garfiec.librechat.core.model.media

import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.Message

/**
 * Upstream `buildFilesByName`: every attachment with a `filepath`, whatever its type, by the same
 * key and rule as [buildAttachmentsByName], for a link (`[report](/mnt/data/report.pptx)`). An
 * ambiguous name stays with a null value, so a wider lookup never answers a name this turn left
 * ambiguous.
 */
fun buildFilesByName(attachments: List<Attachment>?): Map<String, Attachment?> =
    indexByName(attachments, keepAmbiguous = true) { attachment ->
        attachment.filename?.takeIf { !attachment.filepath.isNullOrEmpty() }?.let(::mediaNameKey)?.ifEmpty { null }
    }

/**
 * The files the turns of the displayed branch produced, for a link that names a file an earlier
 * turn made: upstream `buildConversationFilesIndex`, whose ancestry walk is the branch on screen.
 * Indexed on first use, since few replies carry such a link.
 */
class ConversationFiles(private val messages: List<Message>) {
    private val index by lazy {
        val positions = HashMap<String, Int>(messages.size)
        messages.forEachIndexed { i, message -> positions[message.messageId] = i }
        positions to messages.map { buildFilesByName(it.attachments) }
    }

    /**
     * The file [key] names in the nearest turn before [messageId] that names it, or null when that
     * turn names it ambiguously or none does. A message not on the branch (the live reply) looks at
     * the whole branch.
     */
    fun before(messageId: String?, key: String): Attachment? {
        val (positions, files) = index
        val start = messageId?.let(positions::get) ?: files.size
        for (i in start - 1 downTo 0) {
            val own = files[i]
            if (key in own) return own[key]
        }
        return null
    }

    companion object {
        val EMPTY = ConversationFiles(emptyList())
    }
}

/** A link to a file in the code sandbox; [attachment] is the file it names, null when there is none. */
data class SandboxLink(val attachment: Attachment?)

/**
 * Upstream `resolveSandboxLink`: a `/mnt/data/…` path (or `sandbox:` wrapping one) is where the code
 * interpreter wrote a file, never an address. Null for any other link. The file is the turn's own
 * ([turnFiles]) first, then the nearest earlier turn's on the branch, which isn't asked when the turn
 * names it ambiguously.
 */
fun resolveSandboxLink(
    href: String?,
    turnFiles: Map<String, Attachment?>,
    conversation: ConversationFiles?,
    messageId: String?,
): SandboxLink? {
    val trimmed = href?.trim().orEmpty()
    val normalized = stripSandboxScheme(trimmed) ?: trimmed
    val end = normalized.indexOfFirst { it == '?' || it == '#' }
    val pathOnly = if (end < 0) normalized else normalized.substring(0, end)
    val decoded = percentDecode(pathOnly) ?: pathOnly
    if (!decoded.startsWith(SANDBOX_PATH_PREFIX)) return null
    val key = mediaNameKey(decoded)
    if (key.isEmpty()) return SandboxLink(null)
    return SandboxLink(if (key in turnFiles) turnFiles[key] else conversation?.before(messageId, key))
}

/**
 * Upstream `stripSandboxScheme`: the bare `/mnt/data/…` path a `sandbox:` URL (with an optional
 * empty `//` authority) wraps, or null for any other URL.
 */
fun stripSandboxScheme(url: String): String? {
    val trimmed = url.trim()
    if (!trimmed.startsWith(SANDBOX_SCHEME, ignoreCase = true)) return null
    val rest = trimmed.substring(SANDBOX_SCHEME.length)
    return when {
        rest.startsWith("//$SANDBOX_PATH_PREFIX", ignoreCase = true) -> rest.substring(2)
        rest.startsWith(SANDBOX_PATH_PREFIX, ignoreCase = true) -> rest
        else -> null
    }
}

/** Where the code interpreter writes files; a path there is never an address the app can load. */
const val SANDBOX_PATH_PREFIX = "/mnt/data/"
private const val SANDBOX_SCHEME = "sandbox:"
