package com.garfiec.librechat.core.model.steer

/** A passage from the chat and the reply written to it. */
data class QuoteReply(val quote: String, val reply: String)

/**
 * The message a set of replies is sent as: each passage as a blockquote with its reply below, then
 * [text]. MIRRORED from upstream `mergeReplies` (`packages/chat/src/core/turns/replies.ts`): the
 * server has no reply field, so both clients must write the same Markdown.
 */
fun mergeReplies(text: String, replies: List<QuoteReply>): String {
    if (replies.isEmpty()) return text
    val blocks = replies.map { "${toBlockquote(it.quote)}\n\n${contain(it.reply.trim())}" }
    return (if (text.isBlank()) blocks else blocks + text).joinToString("\n\n")
}

private fun toBlockquote(quote: String): String =
    quote.split(LINE_BREAK).joinToString("\n") { if (it.isEmpty()) ">" else "> $it" }

/** A Markdown block that runs to the end of the message unless a line ends it. */
private class RunOn(val opens: Regex, val ends: (opener: String) -> Regex)

private val LINE_BREAK = Regex("\\r\\n?|\\n")

private val RUN_ON = listOf(
    RunOn(Regex("^( {0,3})(`{3,}(?=[^`]*$)|~{3,}|\\\${2,}(?=[^\\$]*$))")) { opener ->
        Regex("^ {0,3}\\${opener[0]}{${opener.length},}\\s*$")
    },
    RunOn(Regex("^( {0,3})(<!--)")) { Regex("-->") },
    RunOn(Regex("^( {0,3})(<\\?)")) { Regex("\\?>") },
    RunOn(Regex("^( {0,3})(<!\\[CDATA\\[)")) { Regex("\\]\\]>") },
    RunOn(Regex("^( {0,3})(<![A-Za-z])")) { Regex(">") },
    RunOn(Regex("^( {0,3})(<(?:script|pre|style|textarea)(?=[\\s>]|$))", RegexOption.IGNORE_CASE)) {
        Regex("</(?:script|pre|style|textarea)>", RegexOption.IGNORE_CASE)
    },
)

/** Closes or escapes a block [reply] leaves open, which would swallow the passages after it. */
private fun contain(reply: String): String {
    val lines = reply.split(LINE_BREAK).toMutableList()
    var at = 0
    while (at < lines.size) {
        val kind = RUN_ON.firstOrNull { it.opens.containsMatchIn(lines[at]) }
        val found = kind?.opens?.find(lines[at])
        if (kind != null && found != null) {
            val (indent, opener) = found.destructured
            val fence = opener[0] != '<'
            val end = kind.ends(opener)
            val firstEnd = if (fence) at + 1 else at
            val last = (firstEnd..lines.lastIndex).firstOrNull { end.containsMatchIn(lines[it]) }
            when {
                last != null -> at = last
                fence && indent.isEmpty() -> {
                    lines += opener
                    return lines.joinToString("\n")
                }
                else -> {
                    val escaped = if (fence) opener.map { "\\$it" }.joinToString("") else "\\$opener"
                    lines[at] = indent + escaped + lines[at].substring(indent.length + opener.length)
                }
            }
        }
        at++
    }
    return lines.joinToString("\n")
}
