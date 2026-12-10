package com.garfiec.librechat.core.common.locale

/**
 * The languages the device reads, most preferred first, as BCP-47 tags. On Android an in-app
 * language applied with `Locale.setDefault` leads the list once the UI has composed.
 */
expect fun deviceLocaleTags(): List<String>
