package com.garfiec.librechat.core.common.locale

import android.content.res.Resources

actual fun deviceLocaleTags(): List<String> {
    // The system configuration, not LocaleList.getDefault(): the in-app language moves the process
    // default with Locale.setDefault, and a live switch would then resolve against the old pick.
    // Null under plain JVM unit tests, where the android stubs return defaults.
    val locales = Resources.getSystem()?.configuration?.locales ?: return emptyList()
    return (0 until locales.size()).mapNotNull { locales.get(it)?.toLanguageTag() }
}
