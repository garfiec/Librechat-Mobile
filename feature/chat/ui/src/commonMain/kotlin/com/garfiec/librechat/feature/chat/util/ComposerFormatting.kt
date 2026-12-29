package com.garfiec.librechat.feature.chat.util

/** How the composer draws a run of a draft's markdown. */
enum class ComposerStyle { BOLD, ITALIC, BOLD_ITALIC, STRIKE, CODE, LINK, HEADING }

/**
 * Formatted text in a draft: [start] until [end] is the whole markdown, [contentStart] until
 * [contentEnd] the part the composer shows. A heading has no closing marker.
 */
data class ComposerSpan(
    val style: ComposerStyle,
    val start: Int,
    val contentStart: Int,
    val contentEnd: Int,
    val end: Int,
)

/** What the composer draws differently from the draft's own [text]: the markers it hides and why. */
class ComposerFormatting(val text: String) {
    /** In order of [ComposerSpan.start], an outer span before the ones inside it. */
    val spans: List<ComposerSpan> = parseSpans(text)

    /** The offsets of list dashes, each drawn as a bullet. */
    val bullets: List<Int> = parseBullets(text)

    /** The marker ranges the composer hides, start until end, in order. */
    val hidden: List<Pair<Int, Int>> = spans
        .flatMap { listOf(it.start to it.contentStart, it.contentEnd to it.end) }
        .filter { it.first < it.second }
        .sortedBy { it.first }

    private val hiddenAt = BooleanArray(text.length).also { flags ->
        hidden.forEach { (from, until) -> for (i in from until until) flags[i] = true }
    }

    private val length = text.length
    private val visible: List<Int> = text.indices.filterNot { hiddenAt[it] }

    fun isHidden(offset: Int): Boolean = hiddenAt.getOrElse(offset) { false }

    /** Whether the composer shows anything of the draft from [start] until [end]. */
    fun showsAny(start: Int, end: Int): Boolean = (start until end).any { !isHidden(it) }

    /** Where a caret at [offset] of the draft stands in the visible text. */
    fun toVisible(offset: Int): Int = visible.binarySearch(offset).let { if (it >= 0) it else -it - 1 }

    /**
     * Where a caret at [offset] of the visible text stands in the draft: right after the letter
     * before it, so inside the formatting that ends there. Past a heading's marker, whose start has
     * no letter before it.
     */
    fun toDraft(offset: Int): Int {
        val next = visible.getOrNull(offset)
        if (next != null && spans.any { it.style == ComposerStyle.HEADING && it.contentStart == next }) return next
        return if (offset <= 0) 0 else minOf(visible.getOrElse(offset - 1) { length - 1 } + 1, length)
    }

    /** What the composer shows of the draft from [start] until [end], and the markdown for just that. */
    fun selection(start: Int, end: Int): ComposerSelection {
        val chosen = (start until end).filterNot(::isHidden)
        if (chosen.isEmpty()) return ComposerSelection("", "")
        val kept = BooleanArray(length)
        chosen.forEach { kept[it] = true }
        spans.forEach { span ->
            val content = (span.contentStart until span.contentEnd).filterNot(::isHidden)
            // A heading's marker belongs to the start of its line.
            val taken = if (span.style == ComposerStyle.HEADING) kept[content.first()] else content.any { kept[it] }
            if (taken) {
                kept.fill(true, span.start, span.contentStart)
                kept.fill(true, span.contentEnd, span.end)
            }
        }
        return ComposerSelection(
            shown = chosen.map { if (bullets.binarySearch(it) >= 0) COMPOSER_BULLET else text[it] }.joinToString(""),
            markdown = text.filterIndexed { index, _ -> kept[index] },
        )
    }
}

/** Part of a draft: the text the composer [shown] for it, and its [markdown]. */
data class ComposerSelection(val shown: String, val markdown: String)

/** What stands for a list dash in the composer. */
const val COMPOSER_BULLET = '\u2022'

/** A draft after an edit, with the caret's offset. */
data class ComposerEdit(val text: String, val caret: Int)

/**
 * The edit a user meant by replacing [start] until [end] of [before] with [inserted], or null when
 * the edit is fine as it is.
 *
 * The keyboard sees only the visible text, so an edit beside a hidden marker takes the marker with
 * it: a correction to a bold word would leave it plain. Only the visible characters that differ are
 * changed here, and the markers stay. The exception is one backspace at the end of formatted text
 * (or the start of a heading), which removes the formatting and no letter. It must be a
 * [backspace]: deleting a selection, or forwards, is never that.
 */
fun keepComposerFormatting(before: String, start: Int, end: Int, inserted: String, backspace: Boolean = true): ComposerEdit? {
    val formatting = ComposerFormatting(before)
    val touched = formatting.hidden.any { (from, until) -> from <= end && start <= until }
    if (!touched) return formatting.edited(emptySet(), start, end, inserted).takeIf { it.text != before.replaceRange(start, end, inserted) }

    if (parseSpans(inserted).isNotEmpty()) return pasteComposerMarkdown(before, start, end, inserted)

    val visible = (start until end).filterNot(formatting::isHidden)
    var same = 0
    while (same < minOf(visible.size, inserted.length) && before[visible[same]] == inserted[same]) same++
    var sameAfter = 0
    while (sameAfter < minOf(visible.size, inserted.length) - same &&
        before[visible[visible.size - 1 - sameAfter]] == inserted[inserted.length - 1 - sameAfter]
    ) {
        sameAfter++
    }
    val removed = visible.subList(same, visible.size - sameAfter)
    val added = inserted.substring(same, inserted.length - sameAfter)

    if (backspace && added.isEmpty() && removed.size <= 1) {
        formatting.unformattedBy(start, end, removed.singleOrNull())?.let { span -> return before.without(span, end) }
    }
    val at = when {
        removed.isNotEmpty() -> removed.first()
        same > 0 -> formatting.insertionPoint(visible[same - 1] + 1, added)
        visible.isNotEmpty() -> visible.first()
        else -> formatting.insertionPoint(start, added)
    }
    val gone = removed.toHashSet()
    // Formatting left with nothing in it goes with its last letter.
    formatting.spans.filter { span ->
        val content = (span.contentStart until span.contentEnd).filterNot(formatting::isHidden)
        val keepsText = added.isNotBlank() && at in span.contentStart..span.contentEnd
        content.isNotEmpty() && !keepsText && content.all { it in gone }
    }.forEach { span ->
        gone += span.start until span.contentStart
        gone += span.contentEnd until span.end
    }
    return formatting.edited(gone, at, at, added)
}

/**
 * The draft without [gone] and with [added] in place of [start] until [end].
 *
 * Markdown's markers only count around text on one line, with no space just inside them. Where the
 * edit leaves formatting otherwise (its last word deleted, a line break inside it), the markers move
 * to the text they still format; left alone they would show as symbols. Text that is [pasted] has its
 * own formatting and takes none from around it.
 */
private fun ComposerFormatting.edited(
    gone: Set<Int>,
    start: Int,
    end: Int,
    added: String,
    pasted: Boolean = false,
): ComposerEdit {
    val moved = IntArray(text.length + 1)
    var insertedAt = 0
    val result = buildString {
        for (i in 0..text.length) {
            if (i == start) {
                insertedAt = length
                append(added)
            }
            moved[i] = length
            if (i < text.length && i !in gone && i !in start until end) append(text[i])
        }
    }
    val insertedEnd = insertedAt + added.length
    // Several lines put into the middle of formatted text are not part of it either.
    val apart = if (pasted || added.length > 1 && '\n' in added) insertedAt until insertedEnd else IntRange.EMPTY
    val runs = spans.filter { it.style != ComposerStyle.HEADING && it.start !in gone }.map { span ->
        FormattedRun(
            start = moved[span.contentStart - 1] + 1,
            end = moved[span.contentEnd],
            opening = text.substring(span.start, span.contentStart),
            closing = text.substring(span.contentEnd, span.end),
            apart = apart,
        )
    }
    val own = if (pasted) parseSpans(added).filter { it.style != ComposerStyle.HEADING } else emptyList()
    val ownRuns = own.map { span ->
        FormattedRun(
            start = insertedAt + span.contentStart,
            end = insertedAt + span.contentEnd,
            opening = added.substring(span.start, span.contentStart),
            closing = added.substring(span.contentEnd, span.end),
        )
    }
    return settled(result, insertedEnd, runs + ownRuns)
}

/** A [ComposerSpan] after an edit: its content's range, less what is [apart] from it, and its markers. */
private class FormattedRun(
    val start: Int,
    val end: Int,
    val opening: String,
    val closing: String,
    val apart: IntRange = IntRange.EMPTY,
)

private fun settled(text: String, caret: Int, runs: List<FormattedRun>): ComposerEdit {
    val marker = BooleanArray(text.length)
    runs.forEach { run ->
        marker.fill(true, run.start - run.opening.length, run.start)
        marker.fill(true, run.end, run.end + run.closing.length)
    }
    val broken = runs.any { run ->
        val shown = (run.start until run.end).filterNot { marker[it] }
        shown.isNotEmpty() &&
            (text[shown.first()].isWhitespace() || text[shown.last()].isWhitespace() || shown.any { text[it] == '\n' || it in run.apart })
    }
    // `**a****b**` is not two bold letters.
    val touching = runs.any { run ->
        runs.any { it.opening == run.closing && it.start - it.opening.length == run.end + run.closing.length }
    }
    if (!broken && !touching) return ComposerEdit(text, caret)

    // The markers beside each letter, outermost first in both.
    val opening = mutableMapOf<Int, List<String>>()
    val closing = mutableMapOf<Int, List<String>>()
    runs.forEach { run ->
        run.pieces(text, marker).forEach { (first, last) ->
            opening[first] = opening[first].orEmpty() + run.opening
            closing[last] = closing[last].orEmpty() + run.closing
        }
    }
    text.indices.filterNot { marker[it] }.zipWithNext { letter, next ->
        val closes = closing[letter].orEmpty()
        val opens = opening[next].orEmpty()
        val shared = closes.zip(opens).takeWhile { (close, open) -> close == open }.size
        closing[letter] = closes.drop(shared)
        opening[next] = opens.drop(shared)
    }
    var newCaret = 0
    val settled = buildString {
        for (i in 0..text.length) {
            if (i == caret) newCaret = length
            if (i == text.length || marker[i]) continue
            opening[i].orEmpty().forEach(::append)
            append(text[i])
            closing[i].orEmpty().asReversed().forEach(::append)
        }
    }
    return ComposerEdit(settled, newCaret)
}

/** The first and last letter of each part of this run that markdown can still format. */
private fun FormattedRun.pieces(text: String, marker: BooleanArray): List<Pair<Int, Int>> = buildList {
    var first = -1
    var last = -1
    for (i in start until end) {
        if (marker[i]) continue
        if (text[i] == '\n' || i in apart) {
            if (first >= 0) add(first to last)
            first = -1
        } else if (!text[i].isWhitespace()) {
            if (first < 0) first = i
            last = i
        }
    }
    if (first >= 0) add(first to last)
}

/**
 * [keepComposerFormatting] for a field that reports only its text before and after the edit, and the
 * [caret] after it.
 */
fun keepComposerFormatting(before: String, after: String, caret: Int, backspace: Boolean = true): ComposerEdit? {
    val tail = after.length - caret
    if (tail > before.length) return null
    var end = before.length - tail
    // A caret the field put elsewhere says nothing about where the edit was.
    if (!before.regionMatches(end, after, caret, tail)) end = before.length - before.commonSuffixWith(after).length
    val insertedEnd = after.length - (before.length - end)
    var start = 0
    while (start < minOf(end, insertedEnd) && before[start] == after[start]) start++
    return keepComposerFormatting(before, start, end, after.substring(start, insertedEnd), backspace)
}

/**
 * The edit that pastes [markdown] over [start] until [end] of [before]. A heading, list or other
 * block only counts as one on its own lines, so it is set apart from the text around it.
 */
fun pasteComposerMarkdown(before: String, start: Int, end: Int, markdown: String): ComposerEdit {
    val cleared = when (start) {
        end -> ComposerEdit(before, start)
        else -> keepComposerFormatting(before, start, end, "", backspace = false)
            ?: ComposerEdit(before.removeRange(start, end), start)
    }
    val formatting = ComposerFormatting(cleared.text)
    val block = '\n' in markdown || BLOCK_START.matchesAt(markdown, 0)
    val at = formatting.outside(cleared.caret, if (block) "\n" else "")
    val opening = if (block && cleared.text.substring(0, at).substringAfterLast('\n').isNotBlank()) "\n\n" else ""
    val closing = if (block && cleared.text.substring(at).substringBefore('\n').isNotBlank()) "\n\n" else ""
    return formatting.edited(emptySet(), at, at, opening + markdown + closing, pasted = true)
}

/** The nearest place to [offset] that is not between formatted text and its markers. */
private fun ComposerFormatting.outside(offset: Int, added: String): Int {
    var at = insertionPoint(offset, added)
    while (true) at = spans.firstOrNull { it.style != ComposerStyle.HEADING && at > it.start && at <= it.contentStart }?.start ?: return at
}

/** The formatting a one-letter delete of [letter] (null for a marker alone) removes in its place. */
private fun ComposerFormatting.unformattedBy(start: Int, end: Int, letter: Int?): ComposerSpan? =
    spans.lastOrNull { span ->
        if (span.style == ComposerStyle.HEADING) {
            // The caret sits at the heading's first letter: the delete is of what comes before it.
            end >= span.contentStart && start < span.contentStart && (letter == null || letter < span.start)
        } else {
            val last = (span.contentStart until span.contentEnd).lastOrNull { !isHidden(it) }
            if (letter == null) start < span.end && end > span.contentEnd else letter == last && end >= span.contentEnd
        }
    }

private fun String.without(span: ComposerSpan, end: Int): ComposerEdit {
    val content = substring(span.contentStart, span.contentEnd)
    val caret = if (span.style == ComposerStyle.HEADING) span.start else minOf(span.start + content.length, end)
    return ComposerEdit(substring(0, span.start) + content + substring(span.end), caret)
}

/** Letters typed at the end of formatted text carry it on; a space or punctuation steps out of it. */
private fun ComposerFormatting.insertionPoint(offset: Int, added: String): Int {
    val first = added.firstOrNull()
    val carriesOn = first != null && (first.isLetterOrDigit() || first in APOSTROPHES)
    val heading = spans.firstOrNull { it.style == ComposerStyle.HEADING && offset in it.start..it.contentStart }
    // A line break before a heading moves it down; anything else joins it.
    if (heading != null) return if (first == '\n') heading.start else heading.contentStart
    var at = offset
    if (carriesOn) {
        while (true) at = spans.firstOrNull { it.end == at && it.contentEnd < it.end }?.contentEnd ?: return at
    }
    while (true) at = spans.firstOrNull { at in it.contentEnd until it.end }?.end ?: return at
}

private const val APOSTROPHES = "'\u2019"
private val BLOCK_START = Regex("""#{1,6} |- |\d+\. |> |```|\| """)
