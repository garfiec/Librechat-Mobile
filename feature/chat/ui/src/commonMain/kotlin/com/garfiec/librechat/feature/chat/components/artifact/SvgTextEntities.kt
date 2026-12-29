package com.garfiec.librechat.feature.chat.components.artifact

/**
 * [svg] with the character references in its text written out, `&` and `<` as CDATA: AndroidSVG drops
 * every reference it meets in text. It reads those in attributes, and in a document that declares its
 * own entities, so both are left alone.
 *
 * [escapedTwice]: the text is escaped twice, as Mermaid does (`&amp;lt;`) for labels drawn as SVG text.
 */
internal fun writeOutSvgTextEntities(svg: String, escapedTwice: Boolean = false): String {
    if ('&' !in svg || "<!ENTITY" in svg) return svg
    val out = StringBuilder(svg.length)
    var i = 0
    while (i < svg.length) {
        val end = when {
            svg.startsWith("<!--", i) -> svg.endOf("-->", i)
            svg.startsWith("<![CDATA[", i) -> svg.endOf("]]>", i)
            svg[i] == '<' -> svg.endOfTag(i)
            else -> i
        }
        if (end > i) {
            out.appendRange(svg, i, end)
            i = end
            continue
        }
        var semicolon = if (svg[i] == '&') svg.indexOf(';', i) else -1
        var text = if (semicolon < 0) null else referencedText(svg.substring(i + 1, semicolon))
        if (escapedTwice && text == "&") {
            val next = svg.indexOf(';', semicolon + 1)
            val inner = if (next < 0) null else referencedText(svg.substring(semicolon + 1, next))
            if (inner != null) {
                text = inner
                semicolon = next
            }
        }
        if (text == null) {
            out.append(svg[i])
            i++
        } else {
            if (text == "&" || text == "<") out.append("<![CDATA[").append(text).append("]]>") else out.append(text)
            i = semicolon + 1
        }
    }
    return out.toString()
}

private fun String.endOf(terminator: String, from: Int): Int =
    indexOf(terminator, from).let { if (it < 0) length else it + terminator.length }

/** Past the `>` that ends the tag at [from], not one inside a quoted attribute. */
private fun String.endOfTag(from: Int): Int {
    var quote: Char? = null
    for (i in from until length) {
        val c = this[i]
        when {
            quote != null -> if (c == quote) quote = null
            c == '"' || c == '\'' -> quote = c
            c == '>' -> return i + 1
        }
    }
    return length
}

private fun referencedText(name: String): String? = when (name) {
    "amp" -> "&"
    "lt" -> "<"
    "gt" -> ">"
    "quot" -> "\""
    "apos" -> "'"
    else -> when {
        name.startsWith("#x") -> name.drop(2).toIntOrNull(16)
        name.startsWith("#") -> name.drop(1).toIntOrNull()
        else -> null
    }?.let(::codePointText)
}

/** Null for what XML allows in no form: control characters, lone surrogates and out-of-range numbers. */
private fun codePointText(code: Int): String? = when (code) {
    0x9, 0xA, 0xD, in 0x20..0xD7FF, in 0xE000..0xFFFD -> code.toChar().toString()
    in 0x10000..0x10FFFF -> {
        val offset = code - 0x10000
        charArrayOf((0xD800 + (offset shr 10)).toChar(), (0xDC00 + (offset and 0x3FF)).toChar()).concatToString()
    }
    else -> null
}
