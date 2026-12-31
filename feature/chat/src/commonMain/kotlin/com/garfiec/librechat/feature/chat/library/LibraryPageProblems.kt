package com.garfiec.librechat.feature.chat.library

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * What is wrong with a page by its own report, or null when nothing is. Port of upstream
 * `readArtifactFindings`: the page can have written any of it, so everything is cut and cleaned here.
 */
internal fun readProblems(findings: JsonObject): LibraryProblems? {
    val items = findings.entries("errors") { error ->
        val path = error.text("path", MAX_ADDRESS)
        val line = (error["line"] as? JsonPrimitive)?.intOrNull ?: 0
        val where = if (line > 0 && path.isNotEmpty()) "$path:$line" else path
        LibraryProblem(LibraryProblemKind.ERROR, error.text("message", MAX_MESSAGE), where.ifEmpty { null })
    } + findings.entries("failedRequests") { request ->
        LibraryProblem(LibraryProblemKind.FILE, request.text("url", MAX_ADDRESS), request.text("reason", MAX_WORD).ifEmpty { null })
    } + findings.entries("violations") { violation ->
        val directive = violation.text("directive", MAX_WORD)
        LibraryProblem(LibraryProblemKind.ADDRESS, violation.text("url", MAX_ADDRESS).ifEmpty { directive }, directive.ifEmpty { null })
    }
    return when ((findings["status"] as? JsonPrimitive)?.contentOrNull) {
        "timeout" -> null
        "blank" -> LibraryProblems(items)
        else -> items.takeIf { it.isNotEmpty() }?.let(::LibraryProblems)
    }
}

private fun JsonObject.entries(name: String, read: (JsonObject) -> LibraryProblem): List<LibraryProblem> =
    (this[name] as? JsonArray).orEmpty().asSequence().filterIsInstance<JsonObject>().take(MAX_ENTRIES).map(read).toList()

private fun JsonObject.text(name: String, max: Int): String {
    val text = (this[name] as? JsonPrimitive)?.contentOrNull ?: return ""
    return text.replace(UNSEEN, " ").replace(SIGNED, "").cut(max)
}

private fun String.cut(max: Int): String {
    val cut = trim().take(max)
    return if (cut.lastOrNull()?.isHighSurrogate() == true) cut.dropLast(1) else cut
}

/** A [title] that anyone who may edit the artifact wrote, to stand in quotes in a text of the user; null when nothing is left. */
internal fun quotableTitle(title: String?): String? =
    title?.replace(UNSEEN, " ")?.replace(QUOTES, "'")?.cut(MAX_TITLE_CHARS)?.ifEmpty { null }

private const val MAX_ENTRIES = 20
private const val MAX_MESSAGE = 500
private const val MAX_ADDRESS = 200
private const val MAX_WORD = 60

/** Control characters, line breaks, and marks that turn the direction of the text around. */
private val UNSEEN = Regex("[\\u0000-\\u001f\\u007f-\\u009f\\u2028\\u2029\\u202a-\\u202e\\u2066-\\u2069]+")

/** Every kind that one of the app's languages puts around a title. */
private val QUOTES = Regex("[\"\u201c-\u201f\u00ab\u00bb\u300c\u300d]")

/** Up to the path of a file: the signed address, which opens the version for anyone, also cut off. */
private val SIGNED = Regex("(?:https?://[^\\s/]+)?/exhibit/[\\w.~%-]*(?:/(?:files/)?)?", RegexOption.IGNORE_CASE)
