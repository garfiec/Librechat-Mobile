package com.garfiec.librechat.core.common.locale

import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages

actual fun deviceLocaleTags(): List<String> = NSLocale.preferredLanguages.filterIsInstance<String>()
