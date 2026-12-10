package com.garfiec.librechat.core.common.locale

import android.os.LocaleList

actual fun deviceLocaleTags(): List<String> {
    // Null under plain JVM unit tests, where the android stubs return defaults.
    val locales = LocaleList.getDefault() ?: return emptyList()
    return (0 until locales.size()).mapNotNull { locales.get(it)?.toLanguageTag() }
}
