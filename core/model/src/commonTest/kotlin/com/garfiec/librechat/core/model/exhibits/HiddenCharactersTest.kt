package com.garfiec.librechat.core.model.exhibits

import kotlin.test.Test
import kotlin.test.assertEquals

class HiddenCharactersTest {
    @Test
    fun ordinaryTextInAnyScriptStaysAsItIs() {
        listOf("get_stock", "Données à jour", "库存 📦", "a\tb\nc", "مخزون").forEach { assertEquals(it, visible(it)) }
    }

    @Test
    fun charactersNobodySeesReadAsTheirCodes() {
        val hidden = mapOf(
            "\u202E" to "202E",
            "\u2069" to "2069",
            "\u200B" to "200B",
            "\u00A0" to "00A0",
            "\u2028" to "2028",
            "\u0007" to "0007",
            "\r" to "000D",
            "\u00AD" to "00AD",
            "\uE000" to "E000",
            "\uD800" to "D800",
            // Default_Ignorable_Code_Point, outside the categories above.
            "\u034F" to "034F",
            "\u115F" to "115F",
            "\u17B5" to "17B5",
            "\u180F" to "180F",
            "\u2065" to "2065",
            "\u3164" to "3164",
            "\uFE0F" to "FE0F",
            "\uFFA0" to "FFA0",
            "\uFFF0" to "FFF0",
            "\u2800" to "2800",
            // Pairs: a musical format character, a tag, a variation selector, private use.
            "\uD834\uDD73" to "1D173",
            "\uDB40\uDC41" to "E0041",
            "\uDB40\uDD00" to "E0100",
            "\uDB80\uDC00" to "F0000",
        )
        hidden.forEach { (char, code) -> assertEquals("a[U+$code]b", visible("a${char}b")) }
    }

    @Test
    fun aNameStaysOnOneLine() {
        assertEquals("\u2068Sales Made by You\u2069", isolated("Sales\nMade by\tYou"))
        assertEquals("\u2068Sales Made by You\u2069", isolated("Sales" + " ".repeat(90) + "\n Made by  You"))
    }

    @Test
    fun aToolsNameCannotLeaveItsIsolate() {
        assertEquals(
            "\u2068read[U+2069][U+202E]x\u2069 (\u2068store\u2069)",
            liveToolLabel(server = "store", tool = "read\u2069\u202Ex"),
        )
    }
}
