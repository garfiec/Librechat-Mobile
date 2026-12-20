package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Opens a skill's page (owned by the skills feature) by id from a skill call's card. Provided by the
 * navigation host, which owns the route, so this module never depends on the skills feature. Null
 * where no host is in scope (previews, tests); the card then draws no Open action.
 */
val LocalOpenSkill = staticCompositionLocalOf<((skillId: String) -> Unit)?> { null }
