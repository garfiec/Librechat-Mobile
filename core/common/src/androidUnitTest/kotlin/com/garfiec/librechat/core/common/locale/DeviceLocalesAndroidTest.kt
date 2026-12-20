package com.garfiec.librechat.core.common.locale

import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], qualifiers = "fr-rFR")
class DeviceLocalesAndroidTest {

    private val processDefault = Locale.getDefault()

    @After
    fun restoreDefault() = Locale.setDefault(processDefault)

    @Test
    fun theInAppLanguageDoesNotLeadTheDeviceList() {
        // What LocalAppLocale does when the user picks an in-app language.
        Locale.setDefault(Locale.GERMANY)

        assertEquals("fr-FR", deviceLocaleTags().first())
    }
}
