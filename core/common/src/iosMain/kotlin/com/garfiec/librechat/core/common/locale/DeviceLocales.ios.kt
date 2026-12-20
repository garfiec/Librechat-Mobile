package com.garfiec.librechat.core.common.locale

import platform.Foundation.NSGlobalDomain
import platform.Foundation.NSLocale
import platform.Foundation.NSUserDefaults
import platform.Foundation.preferredLanguages

// The global domain's list, not NSLocale.preferredLanguages: LocalAppLocale writes the in-app
// language to this app's AppleLanguages, which preferredLanguages then reports as the device's.
actual fun deviceLocaleTags(): List<String> {
    val device = NSUserDefaults.standardUserDefaults.persistentDomainForName(NSGlobalDomain)?.get("AppleLanguages")
    return ((device as? List<*>) ?: NSLocale.preferredLanguages).filterIsInstance<String>()
}
