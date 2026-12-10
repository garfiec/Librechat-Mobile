package com.garfiec.librechat.core.ui.theme

import kotlin.test.Test
import kotlin.test.assertEquals

class LocalAppLocaleTest {

    @Test
    fun turkishUppercasesDottedIToDottedCapital() {
        assertEquals("BİLDİRİMLER", "Bildirimler".uppercaseFor("tr"))
    }

    @Test
    fun androidLocaleStringAndRegionTagResolveToTheLanguage() {
        assertEquals("BİLDİRİMLER", "Bildirimler".uppercaseFor("tr_TR"))
        assertEquals("BİLDİRİMLER", "Bildirimler".uppercaseFor("tr-TR"))
    }

    @Test
    fun otherLanguagesKeepTheUsualCapitalI() {
        assertEquals("NOTIFICATIONS", "Notifications".uppercaseFor("en_US"))
        assertEquals("IMPOSTAZIONI", "impostazioni".uppercaseFor("it"))
    }
}
