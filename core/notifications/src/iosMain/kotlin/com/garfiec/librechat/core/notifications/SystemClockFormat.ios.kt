package com.garfiec.librechat.core.notifications

import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.autoupdatingCurrentLocale

// The "j" template asks for the preferred hour cycle, which carries the Settings toggle. Judged by the
// hour field with quoted literals dropped, as `rememberSystemIs24HourReader` in :core:ui does.
internal actual fun systemUses24HourClock(): Boolean {
    val pattern = NSDateFormatter.dateFormatFromTemplate("j", 0u, NSLocale.autoupdatingCurrentLocale)
    return pattern == null || QuotedLiteral.replace(pattern, "").none { it == 'h' || it == 'K' }
}

private val QuotedLiteral = Regex("'[^']*'")
