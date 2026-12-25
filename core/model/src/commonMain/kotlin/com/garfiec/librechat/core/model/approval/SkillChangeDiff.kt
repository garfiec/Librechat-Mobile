package com.garfiec.librechat.core.model.approval

import com.garfiec.librechat.core.model.skills.skillChangeTitle
import com.garfiec.librechat.core.model.skills.skillEditTitle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Mirrors `SKILL_FILE_PREFIX` in `@librechat/api`. */
private const val SKILL_FILE_PREFIX = "skills/"

/** The skill a `skills/{name}/...` path belongs to. Mirrors `SKILL_FILE_PREFIX` in `@librechat/api`. */
internal fun skillOf(path: String?): String? {
    if (path == null || !path.startsWith(SKILL_FILE_PREFIX)) return null
    return path.removePrefix(SKILL_FILE_PREFIX).substringBefore('/').ifEmpty { null }
}

internal class ChangeDiff(val body: String, val title: String?)

internal fun skillChange(kind: ApprovalPreview.Kind, target: String?, parsed: JsonObject?): ChangeDiff? =
    if (skillOf(target) != null && parsed != null) changeDiff(kind, parsed) else null

/** One side of a change as diff rows: an empty side has none, and a trailing newline ends a row. */
private fun diffRows(text: String, marker: Char): List<String> =
    if (text.isEmpty()) emptyList() else text.removeSuffix("\n").split('\n').map { "$marker$it" }

/** A bare `@@` opens each change and every row keeps its marker, so no file line reads as a header. */
private fun hunk(removed: String, added: String): String =
    (listOf("@@") + diffRows(removed, '-') + diffRows(added, '+')).joinToString("\n")

/** A JSON value models may send as JSON text, read as JSON when it parses. */
private fun jsonValue(value: JsonElement?): JsonElement? {
    if (value !is JsonPrimitive || !value.isString) return value
    return runCatching { Json.parseToJsonElement(value.content) }.getOrDefault(value)
}

/**
 * The change a create or an edit proposes, as diff text, or null when its arguments name none, a
 * create overwrites a file, or one of its edits replaces every match. MIRRORED from upstream
 * `changeDiff`.
 */
private fun changeDiff(kind: ApprovalPreview.Kind, args: JsonObject): ChangeDiff? {
    var title = skillEditTitle((args["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
    if (kind == ApprovalPreview.Kind.CREATE) {
        if ((args["overwrite"] as? JsonPrimitive)?.takeIf { !it.isString }?.content == "true") return null
        val content = stringField(args, "content")
        return if (content.isNotEmpty()) ChangeDiff(hunk("", content), title) else null
    }
    val list = if (args.containsKey("edits")) jsonValue(args["edits"]) else JsonArray(listOf(args))
    if (list !is JsonArray) return null
    val hunks = mutableListOf<String>()
    for (item in list) {
        val edit = jsonValue(item) as? JsonObject ?: continue
        if ((edit["replace_all"] as? JsonPrimitive)?.takeIf { !it.isString }?.content == "true") return null
        val removed = (edit["old_text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val added = (edit["new_text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (removed != null && added != null && (removed.isNotEmpty() || added.isNotEmpty())) {
            // Rows drop a final newline, so an edit that only adds or removes one keeps the argument preview.
            if (removed != added && removed.removeSuffix("\n") == added.removeSuffix("\n")) return null
            title = title ?: skillChangeTitle(removed, added)
            hunks += hunk(removed, added)
        }
    }
    return if (hunks.isNotEmpty()) ChangeDiff(hunks.joinToString("\n"), title) else null
}
