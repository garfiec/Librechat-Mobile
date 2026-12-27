package com.garfiec.librechat.core.common.extensions

import kotlin.test.Test
import kotlin.test.assertEquals

class UserNamePlaceholderTest {

    @Test
    fun aNameIsWrittenAsTyped() {
        assertEquals("Hi $1 & Co, hi $1 & Co", "Hi {{user.name}}, hi {{user.name}}".insertUserName("$1 & Co"))
        assertEquals("<p>Hi A &amp; &lt;b&gt;</p>", "<p>Hi {{user.name}}</p>".insertUserName("A & <b>", html = true))
    }

    @Test
    fun withoutANameThePlaceholderGoesWithItsComma() {
        assertEquals("Welcome!", "Welcome, {{user.name}}!".insertUserName(null))
        assertEquals("ask away", "{{user.name}}, ask away".insertUserName(""))
        assertEquals("<p>ask away</p>", "<p>{{user.name}}: ask away</p>".insertUserName(null))
        assertEquals("One\nask", "One\n{{user.name}}, ask".insertUserName(null))
        assertEquals("", "{{user.name}}".insertUserName(null))
    }

    @Test
    fun textWithoutThePlaceholderIsLeftAlone() {
        assertEquals("Hello, {{user.id}}", "Hello, {{user.id}}".insertUserName(null))
    }
}
