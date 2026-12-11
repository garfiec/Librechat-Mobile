package com.garfiec.librechat.core.model.user

import kotlinx.serialization.Serializable

/** Body of `PATCH /api/user/name`, and its answer: the name the server stored. */
@Serializable
data class DisplayNameBody(val name: String)

/** Upstream `displayNameSchema`'s length limit, after trimming. */
const val MAX_DISPLAY_NAME_LENGTH = 80

private val DISPLAY_NAME_PUNCTUATION = setOf('.', '\'', '’', 'ʼ', '-')

/**
 * [draft] trimmed when upstream's `displayNameSchema` would take it, else null: 1 to 80 characters
 * of letters, marks, numbers, space separators and `.` `'` `’` `ʼ` `-`. A character outside the
 * Basic Multilingual Plane is let through for the server to judge, since one UTF-16 unit can't say
 * whether its pair is a letter.
 */
fun validDisplayNameOrNull(draft: String): String? {
    val trimmed = draft.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_DISPLAY_NAME_LENGTH) return null
    return trimmed.takeIf { name -> name.all(::isDisplayNameChar) }
}

private fun isDisplayNameChar(char: Char): Boolean = char in DISPLAY_NAME_PUNCTUATION || when (char.category) {
    CharCategory.UPPERCASE_LETTER, CharCategory.LOWERCASE_LETTER, CharCategory.TITLECASE_LETTER,
    CharCategory.MODIFIER_LETTER, CharCategory.OTHER_LETTER,
    CharCategory.NON_SPACING_MARK, CharCategory.ENCLOSING_MARK, CharCategory.COMBINING_SPACING_MARK,
    CharCategory.DECIMAL_DIGIT_NUMBER, CharCategory.LETTER_NUMBER, CharCategory.OTHER_NUMBER,
    CharCategory.SPACE_SEPARATOR, CharCategory.SURROGATE,
    -> true
    else -> false
}
