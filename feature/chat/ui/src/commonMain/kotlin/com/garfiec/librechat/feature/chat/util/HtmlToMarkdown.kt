package com.garfiec.librechat.feature.chat.util

/**
 * The markdown for a formatted clip's [html], or null when it carries no formatting markdown can
 * hold (coloured text, a plain page, a code editor's copy), so the caller pastes the clip's own
 * plain text untouched.
 */
fun htmlToMarkdown(html: String): String? {
    val root = parseHtml(html)
    if (root.isCode()) return null
    val writer = MarkdownWriter(classStyles(html))
    writer.blocks(root, InlineStyle())
    return writer.result().takeIf { writer.formatted && it.isNotBlank() }
}

private sealed interface HtmlNode {
    class Text(val text: String) : HtmlNode
    class Element(val tag: String, val attributes: Map<String, String>) : HtmlNode {
        val children = mutableListOf<HtmlNode>()
    }
}

/** Whether a clip is all code, which a browser copies as `<pre>` and VS Code as preformatted boxes. */
private fun HtmlNode.Element.isCode(): Boolean {
    if (tag == "pre" || PREFORMATTED.containsMatchIn(attributes["style"].orEmpty())) return true
    val kept = children.filterNot { it is HtmlNode.Text && it.text.isBlank() || it is HtmlNode.Element && it.tag in VOID_TAGS }
    return kept.isNotEmpty() && kept.all { it is HtmlNode.Element && (it.tag == "pre" || it.tag in WRAPPER_TAGS) && it.isCode() }
}

private val PREFORMATTED = Regex("""white-space:\s*pre\s*(;|$)""", RegexOption.IGNORE_CASE)

private fun parseHtml(html: String): HtmlNode.Element {
    val root = HtmlNode.Element("body", emptyMap())
    val open = ArrayDeque<HtmlNode.Element>().apply { addLast(root) }
    var at = 0
    while (at < html.length) {
        val tagStart = html.indexOf('<', at).let { if (it < 0) html.length else it }
        if (tagStart > at) open.last().children += HtmlNode.Text(decodeEntities(html.substring(at, tagStart)))
        if (tagStart == html.length) break
        if (html.startsWith("<!--", tagStart)) {
            at = html.indexOf("-->", tagStart).let { if (it < 0) html.length else it + 3 }
            continue
        }
        val tagEnd = tagEnd(html, tagStart)
        val body = html.substring(tagStart + 1, tagEnd)
        at = minOf(tagEnd + 1, html.length)
        val closing = body.startsWith("/")
        val name = body.removePrefix("/").takeWhile { it.isLetterOrDigit() || it == ':' || it == '-' }.lowercase()
        when {
            name.isEmpty() -> Unit
            closing -> open.closeTo(name)
            name in SKIPPED_TAGS -> {
                val end = html.indexOf("</$name", at, ignoreCase = true)
                at = if (end < 0) html.length else minOf(tagEnd(html, end) + 1, html.length)
            }
            else -> {
                IMPLIED_END[name]?.let { (closes, within) -> open.closeImplied(closes, within) }
                val element = HtmlNode.Element(name, parseAttributes(body.drop(name.length)))
                open.last().children += element
                if (name !in VOID_TAGS && !body.endsWith("/")) open.addLast(element)
            }
        }
    }
    return root
}

/** The `>` that ends the tag at [start], past any inside a quoted attribute. */
private fun tagEnd(html: String, start: Int): Int {
    var quote: Char? = null
    for (i in start + 1 until html.length) {
        val char = html[i]
        when {
            quote != null -> if (char == quote) quote = null
            char == '"' || char == '\'' -> if (html[i - 1] == '=') quote = char
            char == '>' -> return i
        }
    }
    return html.length
}

private fun ArrayDeque<HtmlNode.Element>.closeTo(name: String) {
    val at = indexOfLast { it.tag == name }
    if (at > 0) while (size > at) removeLast()
}

private fun ArrayDeque<HtmlNode.Element>.closeImplied(closes: Set<String>, within: Set<String>) {
    val at = indexOfLast { it.tag in closes }
    if (at > 0 && at > indexOfLast { it.tag in within }) while (size > at) removeLast()
}

private val ATTRIBUTE = Regex("""([a-zA-Z:-]+)\s*=\s*("[^"]*"|'[^']*'|[^\s"'>]+)""")

private fun parseAttributes(source: String): Map<String, String> =
    ATTRIBUTE.findAll(source).associate { match ->
        match.groupValues[1].lowercase() to decodeEntities(match.groupValues[2].trim('"', '\''))
    }

private val CLASS_RULE = Regex("""\.([\w-]+)\s*\{([^}]*)\}""")

/** The rules a clip's `<style>` gives single classes, which is where Apple's rich text keeps bold. */
private fun classStyles(html: String): Map<String, String> {
    val start = html.indexOf("<style", ignoreCase = true)
    if (start < 0) return emptyMap()
    val end = html.indexOf("</style", start, ignoreCase = true).let { if (it < 0) html.length else it }
    return CLASS_RULE.findAll(html.substring(start, end)).associate { it.groupValues[1] to it.groupValues[2] }
}

private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")

private fun decodeEntities(text: String): String =
    if ('&' !in text) text else ENTITY.replace(text) { decodeEntity(it.groupValues[1]) ?: it.value }

private fun decodeEntity(name: String): String? {
    if (name[0] != '#') return NAMED_ENTITIES[name]
    val code = if (name[1] == 'x' || name[1] == 'X') name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
    return when (code) {
        null, 0, in 0xD800..0xDFFF -> null
        in 1..0xFFFF -> code.toChar().toString()
        in 0x10000..0x10FFFF -> {
            val offset = code - 0x10000
            charArrayOf((0xD800 + (offset shr 10)).toChar(), (0xDC00 + (offset and 0x3FF)).toChar()).concatToString()
        }
        else -> null
    }
}

private data class InlineStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    val link: String? = null,
)

/** A tag's own meaning, then its CSS over it: Google Docs wraps a clip in `<b style="font-weight:normal">`. */
private fun InlineStyle.within(element: HtmlNode.Element, classes: Map<String, String>): InlineStyle {
    val fromClasses = element.attributes["class"]?.split(' ')?.mapNotNull(classes::get).orEmpty()
    val css = (fromClasses + element.attributes["style"].orEmpty()).joinToString(";").lowercase().split(';').mapNotNull { rule ->
        val colon = rule.indexOf(':')
        if (colon < 0) null else rule.substring(0, colon).trim() to rule.substring(colon + 1).trim()
    }.toMap()
    val weight = css["font-weight"]
    val decoration = css["text-decoration"] ?: css["text-decoration-line"]
    return InlineStyle(
        bold = when {
            weight == null -> bold || element.tag in BOLD_TAGS
            weight == "bold" || weight == "bolder" -> true
            else -> (weight.toIntOrNull() ?: 0) >= BOLD_WEIGHT
        },
        italic = when (css["font-style"]) {
            null -> italic || element.tag in ITALIC_TAGS
            "italic", "oblique" -> true
            else -> false
        },
        strike = strike || element.tag in STRIKE_TAGS || decoration?.contains("line-through") == true,
        code = code || element.tag in CODE_TAGS,
        link = if (element.tag == "a") element.attributes["href"]?.takeIf(::isWebLink) else link,
    )
}

private fun isWebLink(href: String): Boolean =
    LINK_SCHEMES.any { href.startsWith(it, ignoreCase = true) } && href.none { it.isWhitespace() }

private class Run(val text: String, val style: InlineStyle)

private class MarkdownWriter(private val classes: Map<String, String>) {
    var formatted = false
        private set

    private val out = StringBuilder()
    private val runs = mutableListOf<Run>()

    // What starts each line of the block being written: quote markers and list indents.
    private var prefix = ""

    // The marker the next line opens with in place of its indent ("- ", "1. ").
    private var marker: String? = null
    private var tight = false
    private var itemDepth = 0

    fun result(): String = out.toString().trim('\n')

    fun blocks(parent: HtmlNode.Element, style: InlineStyle) {
        parent.children.forEach { node ->
            when (node) {
                is HtmlNode.Text -> runs += Run(node.text, style)
                is HtmlNode.Element -> element(node, style.within(node, classes))
            }
        }
        if (parent.tag in BLOCK_TAGS || parent.tag in BLOCK_CONTAINERS) endBlock()
    }

    private fun element(node: HtmlNode.Element, style: InlineStyle) {
        when (node.tag) {
            "br" -> runs += Run(LINE_BREAK, style)
            "ul", "ol" -> list(node, style)
            "li" -> item(node, style, "- ")
            "blockquote" -> {
                endBlock()
                formatted = true
                nested("> ") { blocks(node, style) }
            }
            "pre" -> fence(node)
            "table" -> table(node, style)
            "hr" -> {
                endBlock()
                line("---")
            }
            in HEADING_TAGS -> {
                endBlock()
                // The whole heading is drawn bold, so bold inside it adds nothing but symbols.
                blocksAs(node, "#".repeat(node.tag[1].digitToInt()) + " ")
            }
            in BLOCK_TAGS -> {
                endBlock()
                blocks(node, style)
            }
            else -> blocks(node, style)
        }
    }

    private fun blocksAs(heading: HtmlNode.Element, opening: String) {
        collectInline(heading, InlineStyle())
        val text = inline(runs.map { Run(it.text.replace(LINE_BREAK, " "), it.style.copy(bold = false)) })
        runs.clear()
        if (text.isNotBlank()) {
            formatted = true
            line(opening + text.trim())
        }
    }

    private fun collectInline(parent: HtmlNode.Element, style: InlineStyle) {
        parent.children.forEach { node ->
            when (node) {
                is HtmlNode.Text -> runs += Run(node.text, style)
                is HtmlNode.Element -> {
                    val apart = node.tag in BLOCK_TAGS || node.tag in BLOCK_CONTAINERS
                    if (apart) runs += Run(" ", style)
                    if (node.tag == "br") runs += Run(LINE_BREAK, style) else collectInline(node, style.within(node, classes))
                    if (apart) runs += Run(" ", style)
                }
            }
        }
    }

    private fun list(node: HtmlNode.Element, style: InlineStyle) {
        endBlock()
        formatted = true
        val wasTight = tight
        if (itemDepth > 0) tight = true
        var number = node.attributes["start"]?.toIntOrNull() ?: 1
        node.children.filterIsInstance<HtmlNode.Element>().forEach { child ->
            // Docs and Word nest a list beside its item rather than inside it.
            if (child.tag != "li") {
                nested("  ") { element(child, style.within(child, classes)) }
            } else {
                item(child, style.within(child, classes), if (node.tag == "ol") "${number++}. " else "- ")
            }
            tight = true
        }
        tight = wasTight
    }

    private fun item(node: HtmlNode.Element, style: InlineStyle, opening: String) {
        endBlock()
        formatted = true
        val outer = prefix
        marker = outer + opening
        prefix = outer + " ".repeat(opening.length)
        itemDepth++
        blocks(node, style)
        itemDepth--
        prefix = outer
        marker = null
        tight = true
    }

    private fun nested(indent: String, write: () -> Unit) {
        val outer = prefix
        val outerMarker = marker
        prefix = outer + indent
        if (outerMarker != null) marker = outerMarker + indent
        write()
        prefix = outer
    }

    private fun fence(node: HtmlNode.Element) {
        endBlock()
        val code = node.plainText().trim('\n')
        if (code.isBlank()) return
        formatted = true
        val ticks = "`".repeat(maxOf(FENCE_LENGTH, longestBacktickRun(code) + 1))
        line("$ticks\n$code\n$ticks")
    }

    private fun table(node: HtmlNode.Element, style: InlineStyle) {
        endBlock()
        val rows = node.descendants("tr").map { row ->
            row.children.filterIsInstance<HtmlNode.Element>().filter { it.tag == "td" || it.tag == "th" }
        }.filter { it.isNotEmpty() }
        val columns = rows.maxOfOrNull { it.size } ?: return
        // A one-column table is a page's layout, not data.
        if (columns < 2) {
            rows.forEach { row ->
                blocks(row.single(), style.within(row.single(), classes))
                endBlock()
            }
            return
        }
        formatted = true
        fun row(cells: List<String>) = (0 until columns).joinToString(" | ", "| ", " |") { cells.getOrElse(it) { "" } }
        val cells = rows.map { it.map(::cell) }
        val lines = listOf(row(cells.first()), row(List(columns) { "---" })) + cells.drop(1).map(::row)
        line(lines.joinToString("\n"))
    }

    private fun cell(node: HtmlNode.Element): String {
        collectInline(node, InlineStyle())
        val text = inline(runs.map { Run(it.text.replace(LINE_BREAK, " "), it.style) }).trim().replace("|", "\\|")
        runs.clear()
        return text
    }

    private fun endBlock() {
        if (runs.isEmpty()) return
        val text = inline(runs).split('\n').joinToString("\n") { it.trim() }.trim()
        runs.clear()
        if (text.isNotEmpty()) line(text)
    }

    private fun line(text: String) {
        if (out.isNotEmpty()) {
            out.append('\n')
            if (!tight) out.append(prefix.trimEnd()).append('\n')
        }
        tight = false
        text.split('\n').forEachIndexed { index, each ->
            if (index > 0) out.append('\n')
            out.append(marker ?: prefix).append(each)
            marker = null
        }
    }

    /** [runs] as one inline text: whitespace collapsed as HTML does, markers hugging their words. */
    private fun inline(runs: List<Run>): String {
        val merged = mutableListOf<Run>()
        var afterSpace = true
        runs.forEach { run ->
            val text = buildString {
                run.text.forEach { char ->
                    when {
                        char == LINE_BREAK_CHAR -> {
                            append('\n')
                            afterSpace = true
                        }
                        char.isHtmlSpace() -> {
                            if (!afterSpace) append(' ')
                            afterSpace = true
                        }
                        else -> {
                            append(if (char == NO_BREAK_SPACE) ' ' else char)
                            afterSpace = false
                        }
                    }
                }
            }
            if (text.isEmpty()) return@forEach
            val last = merged.lastOrNull()
            // Spaces between two runs of one style belong to it, whatever style they carry.
            if (last != null && last.style == run.style) {
                merged[merged.lastIndex] = Run(last.text + text, run.style)
            } else {
                merged += Run(text, run.style)
            }
        }
        val lines = mutableListOf(mutableListOf<Run>())
        merged.forEach { run ->
            run.text.split('\n').forEachIndexed { index, part ->
                if (index > 0) lines += mutableListOf<Run>()
                if (part.isNotEmpty()) lines.last() += Run(part, run.style)
            }
        }
        return lines.joinToString("\n") { marked(it, MARKS) }
    }

    /**
     * [runs] of one line with [marks] applied, outermost first. Neighbours that share a mark share
     * its markers: `**a****b**` is not bold.
     */
    private fun marked(runs: List<Run>, marks: List<Mark>): String {
        val mark = marks.firstOrNull() ?: return runs.joinToString("") { it.text }
        val text = StringBuilder()
        var from = 0
        while (from < runs.size) {
            val value = mark.of(runs[from].style)
            var until = from + 1
            while (until < runs.size && mark.of(runs[until].style) == value) until++
            val inner = marked(runs.subList(from, until), marks.drop(1))
            from = until
            val core = inner.trim()
            val wrapped = if (value == null || core.isEmpty()) core else mark.wrap(core, value)
            if (wrapped != core) formatted = true
            text.append(if (core.isEmpty()) inner else inner.replaceRange(inner.indexOf(core), inner.indexOf(core) + core.length, wrapped))
        }
        return text.toString()
    }
}

/** One kind of inline formatting: its value in a style (null when absent), and the text wrapped in it. */
private class Mark(val of: (InlineStyle) -> String?, val wrap: (String, String) -> String)

private val MARKS = listOf(
    Mark({ if (it.bold) "**" else null }) { text, marker -> marker + text + marker },
    Mark({ if (it.italic) "*" else null }) { text, marker -> marker + text + marker },
    Mark({ if (it.strike) "~~" else null }) { text, marker -> marker + text + marker },
    // A link whose text is its own address needs no markup.
    Mark({ it.link }) { text, address ->
        if (address.trimEnd('/') == text.trimEnd('/')) text else "[$text](${address.replace("(", "%28").replace(")", "%29")})"
    },
    Mark({ if (it.code) "`" else null }) { text, _ -> codeSpan(text) },
)

private fun codeSpan(text: String): String {
    val run = longestBacktickRun(text)
    if (run == 0) return "`$text`"
    val ticks = "`".repeat(run + 1)
    return "$ticks $text $ticks"
}

private fun longestBacktickRun(text: String): Int = Regex("`+").findAll(text).maxOfOrNull { it.value.length } ?: 0

private fun HtmlNode.Element.plainText(): String = buildString {
    children.forEach { node ->
        when (node) {
            is HtmlNode.Text -> append(node.text)
            is HtmlNode.Element -> {
                if (node.tag == "br") append('\n') else append(node.plainText())
                if (node.tag == "div" && !endsWith('\n')) append('\n')
            }
        }
    }
}

/** Elements named [tag] under this one, without looking inside a match or a nested table. */
private fun HtmlNode.Element.descendants(tag: String): List<HtmlNode.Element> =
    children.filterIsInstance<HtmlNode.Element>().flatMap {
        when (it.tag) {
            tag -> listOf(it)
            "table" -> emptyList()
            else -> it.descendants(tag)
        }
    }

private fun Char.isHtmlSpace() = this == ' ' || this == '\n' || this == '\t' || this == '\r'

// Stands for `<br>` until whitespace is collapsed, so it is told apart from the source's newlines.
private const val LINE_BREAK_CHAR = '\u2028'
private const val LINE_BREAK = "\u2028"
private const val NO_BREAK_SPACE = '\u00A0'
private const val FENCE_LENGTH = 3
private const val BOLD_WEIGHT = 600

private val WRAPPER_TAGS = setOf("html", "body", "div", "span", "meta", "b")
private val SKIPPED_TAGS = setOf("head", "style", "script", "title", "svg", "template")
private val VOID_TAGS = setOf("br", "hr", "img", "meta", "link", "input", "col", "wbr", "area", "base", "source")
private val BOLD_TAGS = setOf("b", "strong")
private val ITALIC_TAGS = setOf("i", "em")
private val STRIKE_TAGS = setOf("s", "del", "strike")
private val CODE_TAGS = setOf("code", "kbd", "samp", "tt")
private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
private val BLOCK_TAGS = setOf(
    "p", "div", "section", "article", "header", "footer", "main", "aside", "nav", "figure", "figcaption",
    "address", "dl", "dt", "dd", "details", "summary", "form", "fieldset", "center",
)
private val BLOCK_CONTAINERS = setOf("body", "li", "blockquote")
private val LINK_SCHEMES = listOf("http://", "https://", "mailto:")

/** Tags whose end HTML lets a page leave out: opening one closes the open one in the same container. */
private val IMPLIED_END: Map<String, Pair<Set<String>, Set<String>>> = mapOf(
    "li" to (setOf("li") to setOf("ul", "ol")),
    "p" to (setOf("p") to setOf("li", "blockquote", "td", "th", "div")),
    "tr" to (setOf("tr") to setOf("table")),
    "td" to (setOf("td", "th") to setOf("tr", "table")),
    "th" to (setOf("td", "th") to setOf("tr", "table")),
)

private val NAMED_ENTITIES = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
    "ndash" to "–", "mdash" to "—", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“",
    "rdquo" to "”", "bull" to "•", "middot" to "·", "copy" to "©", "reg" to "®", "trade" to "™",
    "euro" to "€", "pound" to "£", "deg" to "°", "times" to "×", "laquo" to "«", "raquo" to "»",
)
