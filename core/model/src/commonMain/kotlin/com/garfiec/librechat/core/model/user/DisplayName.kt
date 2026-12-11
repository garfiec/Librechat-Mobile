package com.garfiec.librechat.core.model.user

import kotlinx.serialization.Serializable

/** Body of `PATCH /api/user/name`, and its answer: the name the server stored. */
@Serializable
data class DisplayNameBody(val name: String)

/** Upstream `displayNameSchema`'s length limit, after trimming. */
const val MAX_DISPLAY_NAME_LENGTH = 80

private val DISPLAY_NAME_PUNCTUATION = setOf('.', '\'', '’', 'ʼ', '-')

/**
 * Code points past the Basic Multilingual Plane that upstream's `\p{L}\p{M}\p{N}\p{Zs}` refuses:
 * emoji, pictographs and other symbol blocks, tags and private use. Other supplementary code points
 * (CJK extensions, historic scripts, math letters) are letters, marks or numbers and pass.
 */
private val REFUSED_SUPPLEMENTARY = listOf(
    0x1D000..0x1D0FF, // Byzantine musical symbols
    0x1F000..0x1F0FF, // Mahjong, domino and playing cards
    0x1F10D..0x1FAFF, // enclosed symbols, regional indicators, emoji and pictographs
    0x1FB00..0x1FBEF, // legacy computing symbols (its digits follow)
    0x1FBFA..0x1FFFF,
    0xE0000..0xE007F, // tags
    0xF0000..0x10FFFF, // private use planes
)

/**
 * [draft] trimmed when upstream's `displayNameSchema` would take it, else null: 1 to 80 UTF-16 units
 * of letters, marks, numbers, space separators and `.` `'` `’` `ʼ` `-`. A surrogate pair is judged
 * as its code point; a lone surrogate is refused.
 */
fun validDisplayNameOrNull(draft: String): String? {
    val trimmed = draft.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_DISPLAY_NAME_LENGTH) return null
    var i = 0
    while (i < trimmed.length) {
        val char = trimmed[i]
        if (char.isHighSurrogate()) {
            val low = trimmed.getOrNull(i + 1)?.takeIf { it.isLowSurrogate() } ?: return null
            val codePoint = 0x10000 + ((char.code - 0xD800) shl 10) + (low.code - 0xDC00)
            if (REFUSED_SUPPLEMENTARY.any { codePoint in it }) return null
            i += 2
        } else {
            if (!isDisplayNameChar(char)) return null
            i++
        }
    }
    return trimmed
}

private fun isDisplayNameChar(char: Char): Boolean = char in DISPLAY_NAME_PUNCTUATION || when (char.category) {
    CharCategory.UPPERCASE_LETTER, CharCategory.LOWERCASE_LETTER, CharCategory.TITLECASE_LETTER,
    CharCategory.MODIFIER_LETTER, CharCategory.OTHER_LETTER,
    CharCategory.NON_SPACING_MARK, CharCategory.ENCLOSING_MARK, CharCategory.COMBINING_SPACING_MARK,
    CharCategory.DECIMAL_DIGIT_NUMBER, CharCategory.LETTER_NUMBER, CharCategory.OTHER_NUMBER,
    CharCategory.SPACE_SEPARATOR,
    -> true
    else -> false
}
