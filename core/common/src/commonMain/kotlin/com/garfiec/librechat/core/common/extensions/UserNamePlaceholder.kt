package com.garfiec.librechat.core.common.extensions

private const val USER_NAME_PLACEHOLDER = "{{user.name}}"

/** A line or element that opens on the placeholder, with the punctuation that follows it. */
private val OPENING = Regex("(^|>|\\n)\\{\\{user\\.name\\}\\}[,،、，:]?[ \\t]*")

/** The placeholder with the space and comma that introduce it. */
private val INTRODUCED = Regex("[ \\t]*[,،、，]?[ \\t]*\\{\\{user\\.name\\}\\}")

/** Whether [insertUserName] would change this text. */
fun String.namesUser(): Boolean = USER_NAME_PLACEHOLDER in this

/**
 * Writes [name] wherever configured text says `{{user.name}}`, exactly as typed; pass [html] when
 * the result is parsed as markup, decided on the text before the name is in it. Without a name the
 * placeholder goes with the comma that addressed it: "Welcome, {{user.name}}!" reads "Welcome!".
 *
 * MIRRORED from upstream `insertUserName` (`client/src/utils/name.ts`); registered in
 * `scripts/mirrors.json`.
 */
fun String.insertUserName(name: String?, html: Boolean = false): String {
    if (!namesUser()) return this
    if (name.isNullOrEmpty()) {
        return INTRODUCED.replace(OPENING.replace(this) { it.groupValues[1] }, "")
    }
    return replace(USER_NAME_PLACEHOLDER, if (html) name.escapeHtml() else name)
}

private fun String.escapeHtml(): String = replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&#39;")
