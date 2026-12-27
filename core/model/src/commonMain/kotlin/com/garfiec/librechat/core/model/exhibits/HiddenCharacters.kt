package com.garfiec.librechat.core.model.exhibits

/**
 * [text], written by somebody else, for a name inside a sentence: each character that a person
 * can't see, or that changes the order of the text around it, reads as its code (`[U+202E]`). Line
 * breaks and tabs are kept. Port of upstream `visible` (`packages/data-provider/src/hidden.ts`).
 */
fun visible(text: String): String = buildString(text.length) {
    var index = 0
    while (index < text.length) {
        val char = text[index]
        val isPair = char.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()
        val code = if (isPair) {
            SUPPLEMENTARY_START + ((char.code - HIGH_SURROGATE_START) shl SURROGATE_BITS) + (text[index + 1].code - LOW_SURROGATE_START)
        } else {
            char.code
        }
        val next = index + if (isPair) 2 else 1
        if (if (isPair) isHiddenSupplementary(code) else isHidden(char)) {
            append("[U+").append(code.toString(HEX).uppercase().padStart(CODE_DIGITS, '0')).append(']')
        } else {
            append(text, index, next)
        }
        index = next
    }
}

/** `tool (server)` with both names [visible], each kept from reordering what stands around it. */
fun liveToolLabel(server: String, tool: String): String = "${isolated(tool)} (${isolated(server)})"

/**
 * [name] made [visible] between a first-strong isolate and its end (the web's `<bdi>`), with each run
 * of whitespace as one space, as HTML draws it: a line break or a long run of spaces would let the
 * name pass for a line of the app's own.
 */
fun isolated(name: String): String = "\u2068${visible(name).replace(WHITESPACE_RUN, " ")}\u2069"

private val HIDDEN_CATEGORIES = setOf(
    CharCategory.CONTROL,
    CharCategory.FORMAT,
    CharCategory.SURROGATE,
    CharCategory.PRIVATE_USE,
    CharCategory.UNASSIGNED,
    CharCategory.SPACE_SEPARATOR,
    CharCategory.LINE_SEPARATOR,
    CharCategory.PARAGRAPH_SEPARATOR,
)

/**
 * `Default_Ignorable_Code_Point` outside [HIDDEN_CATEGORIES], which no Kotlin target can ask for by
 * name, and the blank braille pattern.
 */
private val IGNORABLE = listOf(
    '\u034F'..'\u034F',
    '\u115F'..'\u1160',
    '\u17B4'..'\u17B5',
    '\u180B'..'\u180F',
    '\u2800'..'\u2800',
    '\u3164'..'\u3164',
    '\uFE00'..'\uFE0F',
    '\uFFA0'..'\uFFA0',
)

/**
 * Format characters and ignorables above U+FFFF. Kotlin has no category for these, so an unassigned
 * one below U+40000 stays, which a font draws as a box; from there on nothing is assigned but
 * tags, variation selectors and private use.
 */
private val HIDDEN_SUPPLEMENTARY = listOf(
    0x110BD..0x110BD,
    0x110CD..0x110CD,
    0x13430..0x1343F,
    0x1BCA0..0x1BCA3,
    0x1D173..0x1D17A,
    0x40000..0x10FFFF,
)

private fun isHidden(char: Char): Boolean =
    char != ' ' && char != '\n' && char != '\t' && (char.category in HIDDEN_CATEGORIES || IGNORABLE.any { char in it })

private fun isHiddenSupplementary(code: Int): Boolean = HIDDEN_SUPPLEMENTARY.any { code in it }

private val WHITESPACE_RUN = Regex("[ \\n\\t]+")

private const val SUPPLEMENTARY_START = 0x10000
private const val HIGH_SURROGATE_START = 0xD800
private const val LOW_SURROGATE_START = 0xDC00
private const val SURROGATE_BITS = 10
private const val HEX = 16
private const val CODE_DIGITS = 4
